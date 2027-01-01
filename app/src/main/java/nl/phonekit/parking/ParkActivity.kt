package nl.phonekit

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color.TRANSPARENT
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where you can park, what it costs, and what the cheapest way is to get somewhere. It is an app of its own in the list of apps. */
class ParkActivity : ComponentActivity() {
    private lateinit var view: ParkView
    private var kit by mutableStateOf<Kit?>(null)
    private val askPlace = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got ->
        if (got.values.any { it }) view.locate() else if (!shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }
    private var then: (() -> Unit)? = null
    private val askTell = registerForActivityResult(ActivityResultContracts.RequestPermission()) { then?.invoke(); then = null }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(TRANSPARENT), SystemBarStyle.dark(TRANSPARENT))
        window.isNavigationBarContrastEnforced = false
        kit = Kit(this)
        ParkTimer.load(this)
        view = ParkView(applicationContext, lifecycleScope)
        setContent {
            kit?.let {
                KitTheme(it) {
                    ParkScreen(view, { askPlace.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }, ::told)
                }
            }
        }
    }

    /** The timer can only warn when it may show notifications. */
    private fun told(go: () -> Unit) {
        if (ParkTimer.allowed(this)) return go()
        then = go
        askTell.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onStart() {
        super.onStart()
        view.seen()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        kit = Kit(this)
    }

    companion object {
        fun intent(c: Context): Intent = Intent(c, ParkActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

enum class ParkOver { NOTHING, SEARCH, TIME, CAR, LIMITS }

/** What the parking screen shows. */
class ParkView(private val c: Context, private val scope: CoroutineScope) {
    var car by mutableStateOf(ParkBox.loadCar(c))
        private set
    var me by mutableStateOf<ParkSpot?>(null)
        private set
    /** How many metres that can be wrong. */
    var blur by mutableIntStateOf(0)
        private set
    var to by mutableStateOf<ParkPlace?>(null)
        private set
    /** Null is now. */
    var later by mutableStateOf<LocalDateTime?>(null)
    var now by mutableStateOf(minute())
        private set
    val come get() = later ?: now
    var stay by mutableIntStateOf(120)
    var over by mutableStateOf(ParkOver.NOTHING)
    var choices by mutableStateOf<List<ParkChoice>>(emptyList())
        private set
    /** The best ones of [choices], for what was asked then. */
    var tips by mutableStateOf<List<ParkTip>>(emptyList())
        private set
    var asked by mutableStateOf<ParkAsk?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var chosen by mutableStateOf<ParkChoice?>(null)
    /** A place that was tapped on the map. */
    var spot by mutableStateOf<ParkSpot?>(null)
    var back by mutableIntStateOf(0)
        private set
    private var planning: Job? = null
    /** What [choices] were made with. */
    private var planned: ParkData? = null
    private var cost: Pair<String, Double>? = null

    private fun minute() = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)

    fun seen() {
        // After a short look at another app it stays as it was.
        if (ChronoUnit.MINUTES.between(now, minute()) >= 5) now = minute()
        if (later?.isBefore(minute()) == true) later = null
        scope.launch { ParkBox.ask(c) }
        locate()
    }

    fun locate() {
        scope.launch { ParkBox.where(c)?.let { (at, far) -> val first = me == null; me = at; blur = far; if (first && to == null) back++ } }
    }

    fun home() { spot = null; chosen = null; back++; locate() }

    fun again() = scope.launch { ParkBox.ask(c, true) }

    fun go(p: ParkPlace?) {
        to = p
        chosen = null
        spot = null
        choices = emptyList()
        tips = emptyList()
        over = ParkOver.NOTHING
        back++
    }

    fun change(v: ParkCar) { car = v; ParkBox.saveCar(c, v) }

    /** Works out all ways again. First with guessed distances, so there is something at once. */
    fun plan() {
        val d = ParkBox.data
        val to = to
        val last = asked
        // Other limits for the same trip: the roads are known already.
        if (!busy && last != null && to != null && d != null && d === planned && choices.isNotEmpty() && last.to == to.at && last.copy(walk = car.walk, spend = car.spend, ride = car.ride) ==
            last.copy(come = come, stay = stay, people = car.people, walk = car.walk, card = car.card, leave = later == null, spend = car.spend, ride = car.ride) && car.walk <= last.walk && cost == car.fuel to car.uses) {
            asked = last.copy(spend = car.spend, ride = car.ride, walk = car.walk)
            tips = ParkPlan.tips(choices, asked!!)
            return
        }
        planning?.cancel()
        if (d == null || to == null) return
        planned = d
        cost = car.fuel to car.uses
        planning = scope.launch {
            busy = true
            val ask = ParkAsk(to.at, come, stay, car.people, car.walk, car.card, me, ParkBox.perKm(c, car), later == null, car.spend, car.ride)
            asked = ask
            val all = withContext(Dispatchers.Default) { ParkPlan.start(d, ask) }
            renew(ParkPlan.finish(d, all, ask), false)
            delay(700) // Not for every tap on a plus.
            renew(ParkBox.routes(d, all, ask) { renew(it, false) }, true)
            busy = false
        }
    }

    /** What was chosen stays chosen, with its new price. When it isn't there any more at the [end], the list comes back. */
    private fun renew(all: List<ParkChoice>, end: Boolean) {
        choices = all
        tips = asked?.let { ParkPlan.tips(all, it) }.orEmpty()
        chosen?.let { c -> chosen = all.find { it.sort == c.sort && it.zone?.id == c.zone?.id && it.name == c.name } ?: c.takeIf { !end } }
    }

    /** The colour goes by what an hour costs there, without the driving. */
    fun colour(ch: ParkChoice) = parkColour(ch.there?.let { it * 60 / stay.coerceAtLeast(60) })

    /** What is at a place, as if it were chosen. */
    fun at(p: ParkSpot): ParkChoice? {
        val d = ParkBox.data ?: return null
        val (zone, cost) = ParkPlan.here(d, p, come, stay) ?: return null
        return ParkChoice(ParkSort.STREET, zone.name, p, zone, null, cost, cost?.cents)
    }
}

private val BACK = Color(0xFF14181E)
private val CARD = Color(0xFF222832)
private val BLUE = Color(0xFF2F6FE4)
private val WARN = Color(0xFFFFCB3D)
private const val AIM = "M5.500 12a6.500 6.500 0 1 0 13 0a6.500 6.500 0 1 0-13 0zM12 2.500v3M12 18.500v3M2.500 12h3M18.500 12h3"

fun euro(cents: Int): String = if (cents == 0) "Free" else "€" + String.format(Locale.ROOT, "%.2f", cents / 100.0)
fun long(minutes: Int) = when {
    minutes < 60 -> "$minutes min"
    minutes % 60 == 0 -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${minutes % 60} min"
}

@Composable
private fun ParkScreen(v: ParkView, askPlace: () -> Unit, told: (() -> Unit) -> Unit) {
    val c = LocalContext.current
    val d = ParkBox.data
    LaunchedEffect(d, v.to, v.come, v.stay, v.car, v.me != null) { v.plan() }
    BackHandler(v.over != ParkOver.NOTHING || v.chosen != null || v.spot != null || v.to != null) {
        when {
            v.over != ParkOver.NOTHING -> v.over = ParkOver.NOTHING
            v.chosen != null -> v.chosen = null
            v.spot != null -> v.spot = null
            else -> v.go(null)
        }
    }
    Box(Modifier.fillMaxSize().background(BACK)) {
        if (v.over == ParkOver.SEARCH) return@Box ParkSearch(v)
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))) {
            Top(v)
            val look = v.spot ?: v.to?.at ?: v.me ?: ParkSpot(52.15, 5.35)
            val labels = remember(v.choices, v.chosen) {
                v.choices.filter { it.total != null }.map { ch -> ParkLabel(ch.at, euro(ch.there!!).removeSuffix(".00"), v.colour(ch), ch === v.chosen) }
            }
            val here = v.spot ?: v.me.takeIf { v.to == null }
            val zone = v.chosen?.zone ?: remember(here, d, v.come, v.stay) { here?.let(v::at)?.zone }
            val parked = ParkTimer.now
            // The meter for what is shown below: a place that was chosen, or else the car.
            val meter = remember(d, zone, here, v.chosen, parked) {
                if (d == null) return@remember null
                val (z, at) = if (parked != null && v.chosen == null && v.spot == null) d.zones.find { it.id == parked.zone } to parked.at else zone to (v.chosen?.at ?: here)
                if (z?.kind == ParkKind.STREET && at != null) ParkPlan.meter(d, z, at) else null
            }
            Box(Modifier.fillMaxWidth().weight(if (v.to == null) .85f else .55f)) {
                ParkMap(d, v.come, v.me, v.to?.at, look, v.back, if (v.to == null) emptyList() else labels, zone?.id, meter?.at, { p ->
                    // A tap on a price is for that one.
                    val near = v.choices.filter { it.total != null }.minByOrNull { it.at.far(p) }?.takeIf { it.at.far(p) < 45 }
                    v.chosen = near
                    v.spot = if (near == null) p else null
                }, Modifier.fillMaxSize())
                Box(Modifier.align(Alignment.BottomEnd).padding(12.dp).size(48.dp).clip(CircleShape).background(CARD).clickable(role = Role.Button) { if (ParkBox.allowed(c)) v.home() else askPlace() }
                    .semantics { contentDescription = "Where I am" }, Alignment.Center) { Drawing(AIM, Color.White, 1.9f, Modifier.size(24.dp)) }
                Legend(Modifier.align(Alignment.BottomStart).padding(12.dp))
            }
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(key(v.chosen, v.spot, v.to) { rememberScrollState() }).padding(12.dp, 10.dp), Arrangement.spacedBy(8.dp)) {
                ParkTimer.now?.let { ParkedCard(v, it) }
                val chosen = v.chosen
                when {
                    d == null -> Fetching(v)
                    chosen != null -> { ParkDetail(v, chosen, told); DayCard(v, chosen) }
                    v.spot != null -> Here(v, v.spot!!, 0, told)
                    v.to != null -> Choices(v)
                    v.me != null -> Here(v, v.me!!, v.blur, told)
                    else -> {
                        Say("Look for a place, or tap a street on the map.", 16f, 500, Modifier.padding(8.dp, 6.dp))
                        if (!ParkBox.allowed(c)) ParkButton("Use where I am", Modifier.fillMaxWidth(), BLUE, askPlace)
                    }
                }
                if (d != null && ParkBox.failed) Say("The prices could not be renewed. These are from ${LocalDate.ofEpochDay(d.asked / 86_400_000)}.", 13f, 400, Modifier.padding(8.dp, 4.dp), quiet = true)
            }
        }
        if (v.over == ParkOver.TIME) ParkSheet("When", v) { TimeSheet(v) }
        if (v.over == ParkOver.LIMITS) ParkSheet("What you want to spend", v) { LimitSheet(v) }
        if (v.over == ParkOver.CAR) ParkSheet("Your car and you", v) { CarSheet(v) }
    }
}

@Composable
private fun Top(v: ParkView) = Column(Modifier.fillMaxWidth().padding(12.dp, 8.dp), Arrangement.spacedBy(8.dp)) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(min = 52.dp).clip(CircleShape).background(CARD).clickable(role = Role.Button) { v.over = ParkOver.SEARCH }.padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Drawing(GLASS, Color.White, 1.9f, Modifier.size(22.dp))
            Say(v.to?.full ?: "Where are you going?", 16f, 500, Modifier.weight(1f).padding(horizontal = 12.dp), quiet = v.to == null, lines = 1)
            if (v.to != null) Press(Marks.CLOSE, "Clear") { v.go(null) }
        }
        Box(Modifier.size(52.dp).clip(CircleShape).background(CARD), Alignment.Center) { Press(Marks.CAR, "Your car and you") { v.over = ParkOver.CAR } }
    }
    val clock24 = DateFormat.is24HourFormat(LocalContext.current)
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(CircleShape).background(CARD).clickable(role = Role.Button) { v.over = ParkOver.TIME }.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Say(v.later?.let { "${day(it.toLocalDate())}, ${it.exact(clock24)}" } ?: "From now", 15f, 600, Modifier.weight(1f), lines = 1)
        Say("for ${long(v.stay)}", 15f, 600, lines = 1)
    }
    if (v.to != null) Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(CircleShape).background(CARD).clickable(role = Role.Button, onClickLabel = "Change") { v.over = ParkOver.LIMITS }.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        val car = v.car
        Say(if (car.spend == 0) "Any price" else "Up to ${euro(car.spend).removeSuffix(".00")}", 15f, 600, Modifier.weight(1f), lines = 1)
        Say("walk ${car.walk} min" + when (car.ride) { 0 -> ", no transit"; Int.MAX_VALUE -> ""; else -> ", transit ${car.ride} min" }, 15f, 600, lines = 1)
    }
}

fun day(d: LocalDate): String = when (ChronoUnit.DAYS.between(LocalDate.now(), d)) {
    0L -> "Today"
    1L -> "Tomorrow"
    else -> "${d.short()} ${d.dayOfMonth} ${d.month.getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH)}"
}

/** What the colours are. */
@Composable
private fun Legend(modifier: Modifier) = Row(modifier.clip(CircleShape).background(Color(0xCC14181E)).padding(10.dp, 5.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
    for ((t, p) in listOf("free" to 0, "€2" to 200, "€4" to 400, "€6" to 600, "more" to 700)) Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(Color(parkColour(p))))
        Say(t, 11f, 500, Modifier.padding(start = 3.dp), lines = 1)
    }
    Say("an hour", 11f, 400, quiet = true, lines = 1)
}

@Composable
private fun Fetching(v: ParkView) = Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
    if (ParkBox.failed && !ParkBox.busy) {
        Say("The prices could not be fetched. Is there internet?", 16f, 500, align = TextAlign.Center)
        ParkButton("Try again", Modifier, BLUE) { v.again() }
    } else {
        Say("Fetching the parking prices of the Netherlands. The first time takes a moment.", 16f, 500, align = TextAlign.Center)
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(CARD)) { Box(Modifier.fillMaxWidth(ParkBox.part.coerceIn(.02f, 1f)).fillMaxHeight().clip(CircleShape).background(BLUE)) }
    }
}

@Composable
private fun Choices(v: ParkView) {
    val today = v.come.toLocalDate().number()
    val (known, rest) = v.choices.partition { it.total != null }
    val (old, sure) = known.partition { it.old(today) || it.over(v.stay) }
    if (v.choices.isEmpty()) return Say(if (v.busy) "Looking for the cheapest way…" else "No paid parking is known around here. It is probably free, but check the signs.", 16f, 500, Modifier.padding(8.dp))
    val ask = v.asked ?: return
    val (fit, not) = sure.partition { ParkPlan.over(it, ask) == null }
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Say(if (v.tips.isEmpty()) "Nothing fits in your limits" else "Where to park", 17f, 600, Modifier.weight(1f).semantics { heading() })
        if (v.busy) Say("Looking at the roads…", 13f, 400, quiet = true)
    }
    v.tips.forEach { ChoiceRow(v, it.choice, it.why) }
    val rest1 = fit.filter { ch -> v.tips.none { it.choice === ch } }
    if (v.tips.isEmpty()) not.sortedBy { it.total!! + 30 * it.minutes }.take(3).forEach { ChoiceRow(v, it, null, ParkPlan.over(it, ask)) }
    DayCard(v, null)
    if (rest1.isNotEmpty()) Say("Other places, cheapest first", 15f, 600, Modifier.padding(8.dp, 6.dp, 8.dp, 2.dp).semantics { heading() })
    rest1.forEach { ChoiceRow(v, it) }
    if (v.tips.isNotEmpty() && not.isNotEmpty()) {
        Say("Just over your limits", 15f, 600, Modifier.padding(8.dp, 6.dp, 8.dp, 2.dp).semantics { heading() })
        not.take(3).forEach { ChoiceRow(v, it, null, ParkPlan.over(it, ask)) }
    }
    if (old.isNotEmpty()) Say("Less sure: the garage last gave this price long ago, or you can't stay that long.", 13f, 400, Modifier.padding(8.dp, 4.dp), quiet = true)
    old.forEach { ChoiceRow(v, it) }
    if (rest.isNotEmpty()) Say("These don't say what they cost:", 13f, 400, Modifier.padding(8.dp, 4.dp), quiet = true)
    rest.forEach { ChoiceRow(v, it) }
    if (ParkBox.guessed && !v.busy) Say("The roads could not be looked up, so the walks are a guess and free streets are left out.", 12.5f, 400, Modifier.padding(8.dp, 4.dp), quiet = true)
    Say("Driving times are without traffic jams, and public transport is an estimate.", 12f, 400, Modifier.padding(8.dp, 4.dp, 8.dp, 0.dp), quiet = true)
    Say("The prices are from the municipalities and garages and can be wrong. The sign on the street counts.", 12f, 400, Modifier.padding(8.dp, 4.dp), quiet = true)
}

fun ParkChoice.title() = if (sort == ParkSort.FREE) name.ifEmpty { "Outside the paid zones" } else name.ifEmpty { sort.label }

fun ParkChoice.way() = if (ride != null) "about $walk min by ${ride.by.label}" else "$walk min walk"

@Composable
private fun ChoiceRow(v: ParkView, ch: ParkChoice, why: String? = null, not: String? = null) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(if (why != null) Color(0xFF22384F) else CARD).clickable(role = Role.Button) { v.chosen = ch }.padding(14.dp, 11.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = 10.dp), Arrangement.spacedBy(2.dp)) {
        if (why != null) Words(why, 13, 17, 600, color = Color(0xFF8DBBFF))
        Say(ch.title(), 15.5f, 600, lines = 2)
        Say(listOfNotNull(ch.sort.label, ch.drive?.let { "${long(it)} drive" }, ch.way()).joinToString(" · "), 13f, 400, quiet = true)
        ch.drive?.let { Say("${long(ch.minutes)} in total, there at ${there(v, ch).exact(DateFormat.is24HourFormat(LocalContext.current))}", 13f, 500) }
        val parts = listOfNotNull(ch.park?.takeIf { it > 0 && ch.ov > 0 }?.let { "parking ${euro(it)}" }, ch.ov.takeIf { it > 0 }?.let { "tickets about ${euro(it)}" })
        if (parts.isNotEmpty()) Say(parts.joinToString(" + "), 12.5f, 400, quiet = true)
        if (not != null) Words(not.replaceFirstChar { it.uppercase() }, 13, 17, 500, color = WARN)
    }
    Column(horizontalAlignment = Alignment.End) {
        Words(ch.there?.let(::euro) ?: "?", 19, 24, 600, color = Color(v.colour(ch)))
        if (ch.fuel > 0) Say("+ ${euro(ch.fuel)} driving", 11.5f, 400, quiet = true, lines = 1)
    }
}

/** When you are where you want to be. */
private fun there(v: ParkView, ch: ParkChoice) = (ch.come ?: v.come).plusMinutes(ch.walk.toLong())

/** What parking costs at one place. [blur] is how far off that place can be. */
@Composable
private fun Here(v: ParkView, at: ParkSpot, blur: Int, told: (() -> Unit) -> Unit) {
    val d = ParkBox.data ?: return
    val ch = remember(d, at, v.come, v.stay) { v.at(at) }
    if (ch != null) {
        val other = remember(d, at, blur) {
            val far = (blur + 15.0).coerceAtMost(80.0)
            (0 until 8).firstNotNullOfOrNull { i -> at.moved(far * kotlin.math.cos(i * Math.PI / 4), far * kotlin.math.sin(i * Math.PI / 4)).let { p -> ParkPlan.here(d, p, v.come, v.stay)?.first }?.takeIf { it.id != ch.zone!!.id } }
        }
        ParkDetail(v, ch, told, other)
        return DayCard(v, ch)
    }
    val zone = remember(d, at) { d.zones.filter { it.has(at.lat, at.lon) }.minByOrNull { if (it.kind == ParkKind.BLUE) 0 else 1 } }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(CARD).padding(16.dp), Arrangement.spacedBy(6.dp)) {
        Say(when (zone?.kind) { ParkKind.BLUE -> "Blue zone"; ParkKind.PERMIT -> "Only with a permit"; else -> "No paid parking known here" }, 19f, 600)
        Say(
            when (zone?.kind) {
                ParkKind.BLUE -> "Parking is free with a parking disc" + (ParkPlan.disc(d, zone, v.come, v.stay)?.let { if (it == Int.MAX_VALUE) ". At this time you don't need it." else ", for ${long(it)} at most." } ?: ". The sign says for how long.")
                ParkKind.PERMIT -> "Visitors probably can't park here. Look at the signs."
                else -> "It is probably free, but not every place tells its prices. Look at the signs."
            }, 14.5f, 400, quiet = true,
        )
        if (v.spot == null) Say("Tap a street on the map to see what it costs there.", 14.5f, 400, quiet = true)
    }
}

/** One way to park, with what you can do there. */
@Composable
private fun ParkDetail(v: ParkView, ch: ParkChoice, told: (() -> Unit) -> Unit, other: ParkZone? = null) {
    val c = LocalContext.current
    val clock24 = DateFormat.is24HourFormat(c)
    val cost = ch.cost
    var room by remember(ch.zone) { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(ch.zone) { if (ch.sort == ParkSort.GARAGE || ch.sort == ParkSort.LOT) room = ch.zone?.let { ParkBox.room(it) } }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(CARD).padding(16.dp), Arrangement.spacedBy(9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Say(ch.title(), 18f, 600, Modifier.semantics { heading() })
                Say(listOfNotNull(ch.sort.label, ch.zone?.manager?.let { ParkBox.data?.managers?.get(it) }?.takeIf { ch.sort == ParkSort.STREET }, if (v.chosen != null) ch.way() else null).joinToString(" · "), 13.5f, 400, quiet = true)
            }
            Column(horizontalAlignment = Alignment.End) {
                Words(ch.there?.let(::euro) ?: "Not known", 24, 30, 600, color = Color(v.colour(ch)))
                if (ch.total != null && ch.fuel > 0) Say("+ ${euro(ch.fuel)} driving", 12f, 400, quiet = true)
            }
        }
        ch.drive?.takeIf { v.chosen != null }?.let { drive ->
            val come = ch.come ?: v.come
            Line("Leave at ${come.minusMinutes(drive.toLong()).exact(clock24)}, park at ${come.exact(clock24)}", "${long(drive)} drive")
            Line("There at ${there(v, ch).exact(clock24)}", ch.way())
        }
        val zero = (ch.come ?: v.come).toLocalDate().atStartOfDay()
        cost?.pieces?.forEach { p -> Line("${zero.plusMinutes(p.from.toLong()).exact(clock24)} – ${zero.plusMinutes(p.to.toLong()).exact(clock24)}" + if (p.ticket) ", day ticket" else "", euro(p.cents)) }
        if (ch.ride != null) Line("Parking", if (ch.park == 0) "Free" else euro(ch.park ?: 0))
        if (ch.ride != null) Line("${ch.ride.by.label.replaceFirstChar { it.uppercase() }} there and back, ${v.car.people} ${if (v.car.people == 1) "person" else "people"}", if (ch.ov == 0) "Included" else "about ${euro(ch.ov)}")
        if (ch.fuel > 0) Line("Driving there and back, ${(ch.km!! * 2).toInt()} km", euro(ch.fuel))
        room?.let { Line("Free places now", "${it.first} of ${it.second}") }
        ch.zone?.height?.takeIf { it > 0 && ch.sort == ParkSort.GARAGE }?.let { h ->
            val low = v.car.height > 0 && v.car.height + 5 > h
            if (low) Warning("Your car is ${v.car.height} cm high, and the garage is for cars up to $h cm.") else Line("Highest car", "$h cm")
        }
        val codes = ch.zone?.codes.orEmpty()
        if (ch.sort == ParkSort.STREET) {
            if (codes.size == 1) Row(verticalAlignment = Alignment.CenterVertically) {
                Say("Zone code", 14.5f, 400, Modifier.weight(1f), quiet = true)
                Say(codes[0], 22f, 600)
                Press(COPY, "Copy the zone code") { copy(c, codes[0]) }
            } else Say(if (codes.isEmpty()) "The zone code is on the sign on the street." else "The zone code is different for each street here. Look at the sign.", 14.5f, 500)
        }
        if (ch.sort == ParkSort.STREET) ch.zone?.let { MeterRow(it, ch.at) }
        if (cost != null && cost.longest in 1..<v.stay) Warning("You may park here for ${long(cost.longest)} at most.")
        if (cost?.unsure == true) Warning("It is ${holidayAt(v)}. This place doesn't say if that has other prices.")
        if (ch.old(v.come.toLocalDate().number())) Warning("This price is from ${cost!!.since / 10_000}. It is probably higher now.")
        if (other != null) Warning("You are close to another zone: ${other.name}${if (other.codes.size == 1) " (${other.codes[0]})" else ""}. Check the sign.")
        if (ch.sort == ParkSort.FREE) Warning("No paid parking is known in this street. Check the signs before you leave the car.")
        if (ch.sort == ParkSort.BLUE) Warning("You need a parking disc here.")
        ch.ride?.let { Say("${it.rule} Source: ${it.from}.", 13.5f, 400, quiet = true) }
        val code = codes.singleOrNull().orEmpty()
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            if (v.chosen != null || v.spot != null) ParkButton("Drive there", Modifier.weight(1f), BLUE) { open(c, "google.navigation:q=${ch.at.lat},${ch.at.lon}", "geo:0,0?q=${ch.at.lat},${ch.at.lon}") }
            if (ch.ride != null) ParkButton("See the trip", Modifier.weight(1f)) {
                val to = v.to!!.at
                open(c, "https://www.google.com/maps/dir/?api=1&origin=${ch.at.lat},${ch.at.lon}&destination=${to.lat},${to.lon}&travelmode=transit")
            }
            else ParkButton("Park here", Modifier.weight(1f), if (v.chosen == null && v.spot == null) BLUE else SOFT) {
                told {
                    val now = System.currentTimeMillis()
                    ParkTimer.start(c, Parked(ch.title(), code, ch.zone?.id.orEmpty(), v.me?.takeIf { it.far(ch.at) < 300 } ?: ch.at, now, now + v.stay * 60_000L))
                    v.chosen = null
                    v.spot = null
                }
            }
        }
    }
}

private fun holidayAt(v: ParkView) = (0..(v.stay / 1440 + 1)).firstNotNullOfOrNull { holiday(v.come.toLocalDate().plusDays(it.toLong())) } ?: "a holiday"

private const val COPY = "M9 9h10v11H9zM5 15V4h10"
private val SOFT = Color(0xFF38414F)

@Composable
private fun Line(what: String, amount: String) = Row(Modifier.fillMaxWidth()) {
    Say(what, 14.5f, 400, Modifier.weight(1f).padding(end = 8.dp), quiet = true)
    Say(amount, 14.5f, 600)
}

@Composable
private fun Warning(text: String) = Words(text, 14, 19, 500, color = WARN)

@Composable
fun ParkButton(label: String, modifier: Modifier = Modifier, colour: Color = SOFT, press: () -> Unit) = Box(
    modifier.heightIn(min = 48.dp).clip(CircleShape).background(colour).clickable(role = Role.Button, onClick = press).padding(16.dp, 8.dp), Alignment.Center,
) { Say(label, 15f, 600, align = TextAlign.Center) }

/** Where the nearest meter is, and the way to it. */
@Composable
private fun MeterRow(z: ParkZone, at: ParkSpot, button: Color = SOFT) {
    val c = LocalContext.current
    val d = ParkBox.data ?: return
    val m = remember(d, z, at) { ParkPlan.meter(d, z, at) } ?: return
    val far = (at.far(m.at) / 10).roundToInt() * 10
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Say("Nearest known meter", 13f, 400, quiet = true)
            Say(m.name.ifEmpty { "See the P on the map" }, 15.5f, 600, lines = 2)
            // Some cities give one point for a whole area.
            val only = remember(d, z) { m.name.isEmpty() && d.meters.count { it.manager == z.manager && it.code == m.code } == 1 }
            Say(if (far < 20) "Right here" else "$far m, ${ParkPlan.walk(at, m.at).coerceAtLeast(1)} min walk", 13f, 400, quiet = true)
            if (only) Say("One point for the whole zone. There can be a closer one.", 13f, 400, quiet = true)
        }
        ParkButton("Walk there", colour = button) { open(c, "google.navigation:q=${m.at.lat},${m.at.lon}&mode=w", "geo:0,0?q=${m.at.lat},${m.at.lon}") }
    }
}

/** The car is parked. Paying is done at a meter or in another app, without a fee. */
@Composable
private fun ParkedCard(v: ParkView, p: Parked) {
    val c = LocalContext.current
    val clock24 = DateFormat.is24HourFormat(c)
    var t by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(p) { while (true) { t = System.currentTimeMillis(); delay(20_000) } }
    val from = remember(p) { LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(p.from), java.time.ZoneId.systemDefault()) }
    val until = remember(p) { LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(p.until), java.time.ZoneId.systemDefault()) }
    val d = ParkBox.data
    val gone = ((t - p.from) / 60_000).toInt().coerceAtLeast(0)
    val zone = remember(d, p) { d?.zones?.find { it.id == p.zone } }
    val cost = remember(d, zone, gone) { if (d == null || zone == null || gone == 0) null else d.price(zone, from, gone) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(0xFF1F3B2D)).padding(16.dp), Arrangement.spacedBy(8.dp)) {
        Say("Parked: ${p.name}", 17f, 600, Modifier.semantics { heading() })
        Line("Since ${from.exact(clock24)}", long(gone) + (cost?.let { ", about ${euro(it.cents)}" } ?: ""))
        Line("Reminder", if (t > p.until) "Time is over" else until.exact(clock24))
        if (p.code.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            Say("Zone code", 14.5f, 400, Modifier.weight(1f), quiet = true)
            Say(p.code, 22f, 600)
            Press(COPY, "Copy the zone code") { copy(c, p.code) }
        }
        if (d != null && zone?.kind == ParkKind.STREET) {
            MeterRow(zone, p.at, BLUE)
            // At a meter you pay ahead.
            val left = ((p.until - maxOf(t, p.from) + 59_999) / 60_000).toInt()
            val ahead = remember(d, zone, left) { if (left <= 0) null else d.price(zone, LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(p.until), java.time.ZoneId.systemDefault()).minusMinutes(left.toLong()), left) }
            if (ahead != null) Line("At the meter, until ${until.exact(clock24)}", if (ahead.cents == 0) "Free" else "about ${euro(ahead.cents)}")
            if (v.car.plate.isNotEmpty()) Line("Your number plate", v.car.plate)
        }
        Say((if (zone?.kind == ParkKind.STREET) "Pay at a meter with your bank card, or in one of these apps." else "Start and stop paying in one of these.") + " They say they ask no fee. This app can't see if you paid.", 13.5f, 400, quiet = true)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            ParkButton("ParkBee", Modifier.weight(1f), if (zone?.kind == ParkKind.STREET) SOFT else BLUE) { pay(c, "ParkBee", "market://details?id=com.parkbee.mobile", p.code) }
            ParkButton("Q-Park", Modifier.weight(1f)) { pay(c, "Q-Park", "market://search?q=Q-Park&c=apps", p.code) }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            ParkButton("30 min more", Modifier.weight(1f)) { ParkTimer.start(c, Parked(p.name, p.code, p.zone, p.at, p.from, maxOf(p.until, System.currentTimeMillis()) + 1_800_000)) }
            ParkButton("I'm leaving", Modifier.weight(1f)) { ParkTimer.stop(c); Toast.makeText(c, "Stop it in the app you paid with too", Toast.LENGTH_LONG).show() }
        }
        ParkButton("Walk to the car", Modifier.fillMaxWidth()) { open(c, "google.navigation:q=${p.at.lat},${p.at.lon}&mode=w", "geo:0,0?q=${p.at.lat},${p.at.lon}") }
    }
}

private fun copy(c: Context, code: String) = c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Zone code", code))

private fun open(c: Context, vararg ways: String) {
    for (w in ways) if (runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(w)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    Toast.makeText(c, "There is no app for that", Toast.LENGTH_SHORT).show()
}

/** Opens that app with the zone code ready to paste, or the Play Store when it isn't there. */
private fun pay(c: Context, name: String, shop: String, code: String) {
    if (code.isNotEmpty()) copy(c, code)
    val apps = c.packageManager
    val it = apps.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).find { it.loadLabel(apps).toString().startsWith(name, true) }?.activityInfo?.packageName
    val start = it?.let(apps::getLaunchIntentForPackage)
    if (start != null) c.startActivity(start) else open(c, shop, shop.replace("market://", "https://play.google.com/store/"))
}
