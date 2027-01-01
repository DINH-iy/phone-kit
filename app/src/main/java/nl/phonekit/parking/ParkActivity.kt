package nl.phonekit

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Color.TRANSPARENT
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.lifecycle.lifecycleScope
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where you can park, what it costs, and what the cheapest way is to get somewhere. It is an app of its own in the list of apps. */
class ParkActivity : ComponentActivity() {
    private lateinit var view: ParkView
    private val askPlace = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got ->
        if (got.values.any { it }) view.locate() else if (!shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }
    private var then: (() -> Unit)? = null
    private val askTell = registerForActivityResult(ActivityResultContracts.RequestPermission()) { then?.invoke(); then = null }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(TRANSPARENT), SystemBarStyle.dark(TRANSPARENT))
        window.isNavigationBarContrastEnforced = false
        ParkTimer.load(this)
        view = ParkView(applicationContext, lifecycleScope)
        setContent {
            ParkTheme { ParkScreen(view, { askPlace.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }, ::told) }
        }
    }

    /** The timer can only warn when it may show notifications. */
    private fun told(go: () -> Unit) {
        if (ParkTimer.allowed(this)) return go()
        then = go
        if (Build.VERSION.SDK_INT >= 33) askTell.launch(Manifest.permission.POST_NOTIFICATIONS) else go()
    }

    override fun onStart() {
        super.onStart()
        view.seen()
    }

    companion object {
        fun intent(c: Context): Intent = Intent(c, ParkActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

enum class ParkOver { NOTHING, SEARCH, /** To find a place to compare with. */ OWN, TIME, CAR, LIMITS, PAY, /** To change when the parked car leaves. */ UNTIL }

/** What it takes to find the best place, in this order. */
enum class ParkStep(private val word: String) { PRICES("Prices"), DRIVE("Drive"), WALK("Walk"), DONE(""); val label get() = say(word) }

/** What the parking screen shows. */
class ParkView(private val c: Context, private val scope: CoroutineScope) {
    var car by mutableStateOf(ParkBox.loadCar(c))
        private set
    /** All cars, and which one of them is [car]. */
    var cars by mutableStateOf(listOf(car))
        private set
    var which by mutableIntStateOf(0)
        private set
    init { ParkBox.loadCars(c, car).let { (all, i) -> cars = all; which = i } }
    var me by mutableStateOf<ParkSpot?>(null)
        private set
    /** How many metres that can be wrong. */
    var blur by mutableIntStateOf(0)
        private set
    var to by mutableStateOf<ParkPlace?>(null)
        private set
    /** Null is now. */
    var later by mutableStateOf<LocalDateTime?>(null)
        private set
    var now by mutableStateOf(minute())
        private set
    val come get() = later ?: now
    /** When you leave, if you chose that instead of how long you stay. */
    var until by mutableStateOf<LocalDateTime?>(null)
        private set
    /** How long you stay when nothing else says so. */
    var length by mutableIntStateOf(120)
        private set
    /** You only want to see what an hour costs at [come], without saying when you leave. */
    var peek by mutableStateOf(false)
        private set
    /** The time to leave, for after looking at prices. */
    private var left: LocalDateTime? = null
    /** In minutes. */
    var stay: Int
        get() = if (peek) 60 else until?.let { ChronoUnit.MINUTES.between(come, it).toInt() }?.takeIf { it > 0 } ?: length
        set(v) { length = v; until = null; peek = false }

    fun peek(on: Boolean) {
        if (on == peek) return
        if (on) left = until
        peek = on
        until = if (on) null else left?.takeIf { it.isAfter(come) }
    }

    /** You come then, or now with null. When you leave stays the same if it can. */
    fun arrive(t: LocalDateTime?) {
        val before = stay
        later = t
        if (until?.isAfter(come) == false) until = come.plusMinutes(before.toLong())
    }

    fun leave(t: LocalDateTime) { until = if (t.isAfter(come)) t else come.plusHours(1) }
    var over by mutableStateOf(ParkOver.NOTHING)
    var choices by mutableStateOf<List<ParkChoice>>(emptyList())
        private set
    /** Only streets, garages or P+R, or all of them. */
    var group by mutableStateOf(ParkGroup.ALL)
    /** What is in the list and on the map. */
    val shown by derivedStateOf { choices.filter(group::has) }
    /** To park at one place first and at another one later. Null when that is no better. */
    var move by mutableStateOf<ParkChoice?>(null)
        private set
    /** A place you want to compare with the rest. */
    var own by mutableStateOf<ParkPlace?>(null)
        private set
    /** The best ones of [shown], for what was asked then. */
    val tips by derivedStateOf { asked?.let { ParkPlan.tips(shown, it, move.takeIf { group == ParkGroup.ALL }) }.orEmpty() }
    var asked by mutableStateOf<ParkAsk?>(null)
        private set
    /** What is being worked out now. Null when there is nothing to do. */
    var step by mutableStateOf<ParkStep?>(null)
        private set
    val busy get() = step != null && step != ParkStep.DONE
    var chosen by mutableStateOf<ParkChoice?>(null)
    /** How far the panel is pulled up. */
    var panel by mutableStateOf(PanelAt.MIDDLE)
    /** A place that was tapped on the map. */
    var spot by mutableStateOf<ParkSpot?>(null)
    /** The map goes to [look] each time this changes. Otherwise it stays where you put it. */
    var back by mutableIntStateOf(0)
        private set
    var look by mutableStateOf<ParkSpot?>(null)
        private set

    /** Where the map was, for when it comes back after a search. */
    val eye = ParkEye()

    private fun show(at: ParkSpot?) { look = at ?: return; back++ }

    private var planning: Job? = null
    /** What [choices] were made with. */
    private var planned: ParkData? = null
    private var cost: Pair<String, Double>? = null

    private fun minute() = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)

    fun seen() {
        // After a short look at another app it stays as it was.
        if (ChronoUnit.MINUTES.between(now, minute()) >= 5) now = minute()
        if (later?.isBefore(minute()) == true) later = null
        if (until?.isAfter(come) == false) until = null
        scope.launch { ParkBox.ask(c) }
        locate()
    }

    /** Finds out where you are. The map only goes there when you ask for that, or when it shows nothing yet. */
    fun locate(go: Boolean = false) {
        scope.launch {
            val (at, far) = ParkBox.where(c) ?: return@launch
            val old = me
            me = at
            blur = far
            if (go && (old == null || look != old || old.far(at) > 30) || look == null) show(at)
        }
    }

    fun home() { spot = null; chosen = null; show(me); locate(true) }

    fun again() = scope.launch { ParkBox.ask(c, true) }

    fun go(p: ParkPlace?) {
        to = p
        chosen = null
        spot = null
        choices = emptyList()
        move = null
        own = null
        keep = null
        finding = false
        lost = false
        asks++
        group = ParkGroup.ALL
        over = ParkOver.NOTHING
        panel = PanelAt.MIDDLE
        show(p?.at)
    }

    /** You want to go to this place on the map. Its address comes a moment later. */
    fun point(at: ParkSpot) {
        val new = ParkPlace(say("Point on the map"), at)
        go(new)
        scope.launch { ParkBox.address(at)?.let { if (to === new) to = it } }
    }

    /** Goes up with each new place to go to, also when it is the same one again. */
    var asks by mutableIntStateOf(0)
        private set
    var trips by mutableStateOf(ParkTrip.load(c))
        private set
    /** The trip that was opened. */
    var keep by mutableStateOf<ParkTrip?>(null)
        private set
    /** It still has to be found in what comes out. */
    private var finding = false
    /** The saved place is closed, gone, or no longer better than the rest. */
    var lost by mutableStateOf(false)
        private set

    /** What is on the screen now, to save. */
    fun trip(ch: ParkChoice, title: String) = ParkTrip(
        title, to, ch.sort, ch.zone?.id, ch.name, ch.at, ch.ride?.own == true, ch.move != null, later, stay, until != null, car.people, ch.there, LocalDateTime.now(), about(ch),
    )

    /** All options for where you are going. */
    fun trip(to: ParkPlace, ask: ParkAsk): ParkTrip {
        val least = ParkPlan.least(choices, ask)
        return ParkTrip(
            to.name, to, ParkSort.FREE, null, own?.name.orEmpty(), own?.at ?: to.at, own != null, false, later, stay, until != null, car.people, least?.cents, LocalDateTime.now(), least?.about == true, true,
        )
    }

    fun save(t: ParkTrip) = hold((listOf(t) + trips).sortedByDescending { it.saved }.take(50))
    fun drop(t: ParkTrip) = hold(trips - t)
    private fun hold(all: List<ParkTrip>) { trips = all; ParkTrip.save(c, all) }

    fun open(t: ParkTrip) {
        now = minute()
        go(t.to)
        later = t.next(now)
        stay = t.stay
        if (t.until && later != null) until = come.plusMinutes(t.stay.toLong())
        if (car.people != t.people) change(car.copy(people = t.people))
        if (t.to == null) { spot = t.at; return show(t.at) }
        if (t.own) own = ParkPlace(t.name, t.at)
        if (t.whole) return
        keep = t
        finding = true
        show(t.at)
    }

    /** From one place back to all of them. */
    fun all() {
        chosen = null
        spot = null
        finding = false
        if (look != to?.at) show(to?.at)
    }

    var favourites by mutableStateOf(ParkBox.favourites(c))
        private set
    /** The favourite you give another name now. */
    var naming by mutableStateOf<ParkFavourite?>(null)
    fun favourite(p: ParkPlace) = favourites.find { it.at.far(p.at) < 15 }

    /** Makes it a favourite. When it is one already you can give it another name, or remove it. */
    fun star(p: ParkPlace) {
        val old = favourite(p)
        if (old != null) naming = old else keep(favourites + ParkFavourite(p.full, p.at, p.full))
    }

    fun name(f: ParkFavourite, name: String) {
        val new = f.copy(name = name.trim().ifEmpty { f.full })
        keep(favourites.map { if (it == f) new else it })
        if (to?.at == f.at) to = new.place
    }

    fun unstar(f: ParkFavourite) = keep(favourites - f)

    private fun keep(all: List<ParkFavourite>) {
        favourites = all
        naming = null
        ParkBox.saveFavourites(c, all)
    }

    fun compare(p: ParkPlace?) {
        own = p
        chosen = null
        over = ParkOver.NOTHING
    }

    fun change(v: ParkCar) {
        car = v
        cars = cars.mapIndexed { i, o -> if (i == which) v else o }
        ParkBox.saveCar(c, v)
        ParkBox.saveCars(c, cars, which)
    }

    fun drive(i: Int) { which = i; change(car.inside(cars[i])) }

    /** Another car. One that is still empty is used first. */
    fun addCar() {
        if (cars.none { it.plate.isEmpty() }) cars = cars + ParkCar()
        drive(cars.indexOfFirst { it.plate.isEmpty() })
    }

    fun removeCar() {
        if (cars.size < 2) return
        cars = cars.filterIndexed { i, _ -> i != which }
        drive((which - 1).coerceAtLeast(0))
    }

    /** A number plate was looked up for the car of now. It can be one that is in the list already. */
    fun found(v: ParkCar) {
        val same = cars.withIndex().find { (i, o) -> i != which && o.plate == v.plate }?.index ?: return change(v)
        val empty = which.takeIf { car.plate.isEmpty() }
        drive(same)
        if (empty != null) {
            cars = cars.filterIndexed { i, _ -> i != empty }
            drive(if (same > empty) same - 1 else same)
        }
    }

    /** Works out all ways again. First with guessed distances, so there is something at once. */
    fun plan() {
        val d = ParkBox.data
        val to = to
        val last = asked
        // Other limits for the same trip: the roads are known already.
        if (!busy && last != null && to != null && d != null && d === planned && choices.isNotEmpty() && last.to == to.at && last.copy(walk = car.walk, spend = car.spend, ride = car.ride, minute = car.minute) ==
            last.copy(come = come, stay = stay, people = car.people, walk = car.walk, card = car.card, leave = later == null, spend = car.spend, ride = car.ride, minute = car.minute, own = own, until = until) && car.walk <= last.walk && cost == car.fuel to car.uses) {
            val ask = last.copy(spend = car.spend, ride = car.ride, walk = car.walk, minute = car.minute)
            asked = ask
            planning?.cancel()
            step = null
            planning = scope.launch { turn(d, ask) }
            return
        }
        planning?.cancel()
        if (d == null || to == null) { step = null; return }
        planned = d
        cost = car.fuel to car.uses
        planning = scope.launch {
            step = ParkStep.PRICES
            val ask = ParkAsk(to.at, come, stay, car.people, car.walk, car.card, me, ParkBox.perKm(c, car), later == null, car.spend, car.ride, car.minute, own, until, keep)
            asked = ask
            if (chosen?.move == null) move = null
            val all = withContext(Dispatchers.Default) { ParkPlan.start(d, ask) }
            renew(ParkPlan.finish(d, all, ask), false)
            delay(700) // Not for every tap on a plus.
            step = ParkStep.DRIVE
            renew(ParkBox.routes(d, all, ask) { renew(it, false); step = ParkStep.WALK }, true)
            turn(d, ask)
            if (finding) { finding = false; lost = true }
            if (!ParkBox.guessed) {
                step = ParkStep.DONE
                delay(900)
            }
            step = null
        }
    }

    /** If it helps to move the car halfway. */
    private suspend fun turn(d: ParkData, ask: ParkAsk) {
        val all = choices
        move = withContext(Dispatchers.Default) { ParkPlan.move(d, all, ask) }
        if (chosen?.move != null || finding && chosen == null && keep?.move == true && move != null) { chosen = move; finding = false }
    }

    /** What was chosen stays chosen, with its new price. When it isn't there any more at the [end], the list comes back. */
    private fun renew(all: List<ParkChoice>, end: Boolean) {
        choices = all
        keep?.takeIf { finding && !it.move && chosen == null && spot == null }?.let { k -> all.find(k::fits)?.let { chosen = it; finding = false } }
        chosen?.takeIf { it.move == null }?.let { c -> chosen = all.find { it.sort == c.sort && it.zone?.id == c.zone?.id && it.name == c.name } ?: c.takeIf { !end } }
    }

    /** The colour goes by what an hour costs there, without the driving. */
    /** To park in the street right where you want to be. */
    val near by derivedStateOf { to?.at?.let { t -> shown.filter { it.sort == ParkSort.STREET && it.total != null && it.at.far(t) < 120 }.minByOrNull { it.at.far(t) } } }
    /** Why it is one of the best, in one word for on the map. */
    fun word(ch: ParkChoice) = tips.find { it.choice === ch }?.why?.let { why -> listOf("Yours", "Best", "Cheapest", "Fastest").find(why::contains) }

    fun about(ch: ParkChoice) = ch.about((ch.come ?: come).toLocalDate().number())
    /** Parking and tickets, with a "~" when that is an estimate. */
    fun price(ch: ParkChoice) = price(ch.there, about(ch))

    fun colour(ch: ParkChoice) = parkColour(ch.there?.let { it * 60 / stay.coerceAtLeast(60) })

    /** What is at a place, as if it were chosen. */
    fun at(p: ParkSpot): ParkChoice? {
        val d = ParkBox.data ?: return null
        val (zone, cost) = ParkPlan.here(d, p, come, stay) ?: return null
        return ParkChoice(ParkSort.STREET, zone.name, p, zone, null, cost, cost?.cents)
    }
}

fun euro(cents: Int): String = if (cents == 0) say("Free") else "€" + String.format(ParkWords.locale, "%.2f", cents / 100.0)
/** Without the cents when those are 0. */
fun whole(amount: String) = amount.removeSuffix(".00").removeSuffix(",00")
fun long(minutes: Int) = when {
    minutes < 60 -> say("{n} min", minutes)
    minutes % 60 == 0 -> say("{n} h", minutes / 60)
    else -> say("{h} h {min}", minutes / 60, "%02d".format(Locale.ROOT, minutes % 60))
}

/** As [long], with days. */
fun lasts(minutes: Int): String {
    val days = minutes / 1440
    val hours = minutes % 1440 / 60
    return if (days == 0) long(minutes) else (if (days == 1) say("1 day") else say("{n} days", days)) + if (hours == 0) "" else " " + say("{n} h", hours)
}

fun day(d: LocalDate): String = when (ChronoUnit.DAYS.between(LocalDate.now(), d)) {
    0L -> say("Today")
    1L -> say("Tomorrow")
    else -> java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", ParkWords.locale).format(d).replace(".", "")
}
