package nl.phonekit

import android.app.ActivityOptions
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color.TRANSPARENT
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.CalendarContract.Events
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.lifecycle.lifecycleScope
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The calendar: a screen of its own, that also opens from the month on the home screen. */
class CalendarActivity : ComponentActivity() {
    private lateinit var view: CalendarView
    private var kit by mutableStateOf<Kit?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        colours()
        window.isNavigationBarContrastEnforced = false
        CalendarBox.load(this)
        WeatherBox.load(this)
        view = CalendarView(applicationContext, lifecycleScope)
        if (savedInstanceState == null) go(intent) else view.day = LocalDate.ofEpochDay(savedInstanceState.getLong(DAY))
        setContent { kit?.let { KitTheme(it) { CalendarScreen(view) } } }
    }

    private fun colours() {
        enableEdgeToEdge(SystemBarStyle.auto(TRANSPARENT, TRANSPARENT), SystemBarStyle.auto(TRANSPARENT, TRANSPARENT))
        kit = Kit(this)
    }

    override fun onStart() {
        super.onStart()
        val was = CalendarBox.today
        CalendarBox.watch()
        view.seen(was)
    }

    override fun onStop() {
        CalendarBox.leave()
        super.onStop()
        Out.again(this, listOf(Own.CALENDAR))
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putLong(DAY, view.day.toEpochDay())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        go(intent)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        colours()
    }

    /** Where to start: the month on the home screen, a reminder and other apps can ask for something. */
    private fun go(i: Intent) {
        val data = i.data
        val kind = data?.pathSegments?.firstOrNull()
        val begin = i.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, 0)
        when {
            i.action == Intent.ACTION_INSERT || i.action == Intent.ACTION_EDIT && kind != "events" -> view.addFrom(i)
            kind == "time" -> data.lastPathSegment?.toLongOrNull()?.let { view.home(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate()) }
            kind == "events" -> data.lastPathSegment?.toLongOrNull()?.let { view.openEvent(it, begin) }
            i.hasExtra(DAY) -> {
                view.home(LocalDate.ofEpochDay(i.getLongExtra(DAY, 0)))
                if (i.getBooleanExtra(NEW, false)) view.add()
            }
        }
    }

    companion object {
        private const val DAY = "day"
        private const val NEW = "new"

        fun intent(c: Context, day: LocalDate, new: Boolean = false): Intent =
            Intent(c, CalendarActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(DAY, day.toEpochDay()).putExtra(NEW, new)

        /** It grows out of the place on the screen where you tapped. With [new] it starts with a new event. */
        fun open(from: View, at: Rect, day: LocalDate, new: Boolean = false) = from.context.startActivity(
            intent(from.context, day, new),
            ActivityOptions.makeScaleUpAnimation(from, at.left.toInt(), at.top.toInt(), at.width.toInt(), at.height.toInt()).toBundle(),
        )

        fun event(c: Context, id: Long, begin: Long): Intent = Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(Events.CONTENT_URI, id), c, CalendarActivity::class.java)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

/** The five ways to look at the calendar. */
enum class Span(val label: String, val mark: String) {
    YEAR("Year", "$SHEET M8 11.500h.01M12 11.500h.01M16 11.500h.01M8 15.500h.01M12 15.500h.01M16 15.500h.01"),
    MONTH("Month", "$SHEET M8 11.500h8M8 15.500h5"),
    WEEK("Week", "$SHEET M8 13h8"),
    DAY("Day", "$SHEET M8 11.500h.6v.6h-.6z"),
    SCHEDULE("Schedule", "M9 6h11M9 12h11M9 18h11M4.500 6h.01M4.500 12h.01M4.500 18h.01"),
}

const val SHEET = "M6.500 5h11a2.500 2.500 0 0 1 2.500 2.500v10a2.500 2.500 0 0 1-2.500 2.500h-11a2.500 2.500 0 0 1-2.500-2.500v-10a2.500 2.500 0 0 1 2.500-2.500zM8 3v3.500M16 3v3.500"

/** What is over the calendar. */
sealed interface CalendarPage {
    data object Search : CalendarPage
    data object Settings : CalendarPage
    data object Accounts : CalendarPage
    data object Google : CalendarPage
    data object Outlook : CalendarPage
    data object Phone : CalendarPage

    /** One event. [detail] comes a moment later. */
    class Event(val at: Happening) : CalendarPage {
        var detail by mutableStateOf<Detail?>(null)
    }

    /** Making a new event, or changing [old]. */
    class Edit(val start: Draft, val old: Detail? = null, val at: Happening? = null) : CalendarPage {
        var draft by mutableStateOf(start)
        var busy by mutableStateOf(false)
    }
}

/** Something to choose from, or to be sure about. */
class Asking(val title: String, val options: List<Pair<String, () -> Unit>>, val chosen: Int = -1)

/** Where you are in the calendar. */
class CalendarView(private val c: Context, private val scope: CoroutineScope) {
    private val choices = CalendarBox.choices

    var span by mutableStateOf(Span.entries.find { it.name == choices.look } ?: Span.MONTH)
        private set
    var day: LocalDate by mutableStateOf(CalendarBox.today)
    var menu by mutableStateOf(false)
    /** Each is over the one before. */
    val pages = mutableStateListOf<CalendarPage>()
    var question by mutableStateOf<Asking?>(null)
    /** The calendar that gets another colour. */
    var colouring by mutableStateOf<Cal?>(null)
    var message by mutableStateOf("")
        private set

    /** 0 is a small month with the list of a day, 1 is the whole month with the names. */
    val whole = Animatable(if (choices.whole) 1f else 0f)

    /** Set by the screen. Animations started in here follow the "remove animations" setting. */
    lateinit var moves: CoroutineScope

    /** After midnight it doesn't stay on yesterday. */
    fun seen(was: LocalDate) {
        if (day == was) day = CalendarBox.today
    }

    fun show(s: Span) {
        span = s
        choices.look = s.name
        menu = false
    }

    fun today() {
        day = CalendarBox.today
    }

    /** From the home screen: this day, with its list. */
    fun home(d: LocalDate) {
        pages.clear()
        question = null
        day = d
        show(Span.MONTH)
        if (choices.whole) scope.launch { whole.snapTo(0f) }
        choices.whole = false
    }

    fun back() {
        when {
            colouring != null -> colouring = null
            question != null -> question = null
            pages.isNotEmpty() -> close()
            menu -> menu = false
        }
    }

    /** Asks first when something was typed. */
    private fun close() {
        val p = pages.last()
        if (p is CalendarPage.Edit && p.draft != p.start && !p.busy) {
            question = Asking("Throw away what you typed?", listOf("Throw away" to { pages -= p }, "Keep typing" to { }))
        } else pages -= p
    }

    fun open(p: CalendarPage) {
        pages += p
    }

    // ---- The month ----

    private var sliding: Job? = null

    /** A tap on a day in the month. */
    fun press(d: LocalDate) {
        day = d
        if (whole.value > 0f) slide(false)
    }

    /** Down is more than 0. [by] is a part of the whole way. */
    fun pull(by: Float) {
        sliding?.cancel()
        sliding = moves.launch { whole.snapTo((whole.value + by).coerceIn(0f, 1f)) }
    }

    fun letGo(speed: Float) = slide(if (abs(speed) > .8f) speed > 0 else whole.value > if (choices.whole) .7f else .3f, speed)

    fun slide(open: Boolean, speed: Float = 0f) {
        choices.whole = open
        sliding?.cancel()
        sliding = moves.launch { whole.animateTo(if (open) 1f else 0f, spring(Spring.DampingRatioNoBouncy, 420f, .001f), speed) }
    }

    // ---- Events ----

    fun open(h: Happening) {
        val p = CalendarPage.Event(h)
        pages += p
        look(p)
    }

    private fun look(p: CalendarPage.Event) = scope.launch {
        val d = withContext(Dispatchers.IO) { CalendarWrite.load(c, p.at.event) }
        if (d != null) p.detail = d else if (p in pages) {
            pages -= p
            say("This event is gone")
        }
    }

    /** From a reminder or another app. Without [begin] it is the first time that the event happens. */
    fun openEvent(id: Long, begin: Long) = scope.launch {
        val h = withContext(Dispatchers.IO) {
            val start = if (begin > 0) begin else CalendarWrite.load(c, id)?.start ?: return@withContext null
            val d = Instant.ofEpochMilli(start).atZone(ZoneId.systemDefault()).toLocalDate()
            CalendarBox.read(d.minusDays(1), d.plusDays(1)).filter { it.event == id }.minByOrNull { abs(it.begin - start) }
        } ?: return@launch say("This event is gone")
        home(h.first)
        open(h)
    }

    /** The calendar for a new event: the last one you used, or else the first that you can write in. */
    private fun calendar(): Long? {
        val all = CalendarBox.calendars.orEmpty().filter { it.canWrite }
        return (all.find { it.id == choices.last } ?: all.find { it.primary && choices.shows(it) } ?: all.find(choices::shows) ?: all.firstOrNull())?.id
    }

    /** A new event on the day you are on. Without a [time] it starts at the next whole hour. */
    fun add(time: LocalTime? = null) {
        val start = day.atTime(time ?: LocalTime.of((LocalTime.now().hour + 1).coerceAtMost(23), 0))
        begin(Draft(-1, start, start.plusHours(1), reminders = listOf(10)))
    }

    private fun begin(d: Draft) {
        if (!CalendarBox.allowed) return
        scope.launch {
            // Right after the start they may not have been read yet.
            var tries = 0
            while (CalendarBox.calendars == null && tries++ < 40) delay(50)
            val into = calendar()
            pages += if (into == null) CalendarPage.Accounts else CalendarPage.Edit(d.copy(calendar = into))
            if (into == null) say("First add a calendar")
        }
    }

    /** Another app has something for the calendar. */
    fun addFrom(i: Intent) {
        pages.clear()
        question = null
        val allDay = i.getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, false)
        fun at(ms: Long) = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), if (allDay) ZoneOffset.UTC else ZoneId.systemDefault())
        val from = i.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, 0).takeIf { it > 0 }?.let(::at)
            ?: LocalDateTime.now().plusHours(1).truncatedTo(ChronoUnit.HOURS)
        var to = i.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, 0).takeIf { it > 0 }?.let(::at) ?: from.plusHours(1)
        // Other apps give the end of a whole day as the midnight after it.
        if (allDay && to > from) to = to.minusNanos(1).toLocalDate().atStartOfDay()
        if (to < from) to = from
        day = from.toLocalDate()
        begin(Draft(
            -1, from, if (allDay && to.toLocalDate() < from.toLocalDate()) from else to, allDay, i.getStringExtra(Events.TITLE).orEmpty(), i.getStringExtra(Events.EVENT_LOCATION).orEmpty(),
            i.getStringExtra(Events.DESCRIPTION).orEmpty(), Rule.read(i.getStringExtra(Events.RRULE), from.toLocalDate()), if (allDay) emptyList() else listOf(10),
        ))
    }

    fun change(p: CalendarPage.Event) {
        val d = p.detail ?: return
        pages += CalendarPage.Edit(CalendarWrite.draft(d, p.at), d, p.at)
    }

    fun save(p: CalendarPage.Edit) {
        val d = p.draft
        if (p.busy) return
        if (d.wrong) return say("The end is before the start")
        val old = p.old
        if (old?.repeats != true || p.at == null) return write(p, Reach.ALL)
        // Another repeat can't be for one day.
        // The later ones become a new event, and that would have no guests.
        val list = (if (d.rule != p.start.rule) listOf(Reach.NEXT, Reach.ALL) else Reach.entries).filter { it != Reach.NEXT || old.guests < 2 }
        question = Asking("Change which?", list.map { it.label to { write(p, it) } })
    }

    private fun write(p: CalendarPage.Edit, reach: Reach) {
        p.busy = true
        val d = p.draft
        // Not in the scope of the screen: it has to be finished, also when you leave.
        MainScope().launch {
            val done = withContext(Dispatchers.IO) { CalendarWrite.save(c, d, p.old, p.at, reach) }
            p.busy = false
            CalendarBox.changed()
            if (!done) return@launch say("This calendar didn't take it")
            choices.last = d.calendar
            pages.removeAll { it is CalendarPage.Edit || it is CalendarPage.Event }
            day = d.start.toLocalDate()
            say("Saved")
        }
    }

    fun delete(p: CalendarPage.Event) {
        val d = p.detail ?: return
        fun go(reach: Reach): () -> Unit = {
            MainScope().launch {
                val done = withContext(Dispatchers.IO) { CalendarWrite.delete(c, d, p.at, reach) }
                CalendarBox.changed()
                if (done) pages -= p
                say(if (done) "Deleted" else "This calendar didn't take it")
            }
        }
        question = if (d.repeats) Asking("Delete which?", Reach.entries.map { it.label to go(it) })
        else Asking("Delete this event?", listOf("Delete" to go(Reach.ALL), "Keep it" to { }))
    }

    fun newCalendar(name: String, colour: Int) = scope.launch {
        val done = withContext(Dispatchers.IO) { CalendarWrite.newCalendar(c, name, colour) }
        CalendarBox.changed()
        say(if (done) "Calendar added" else "That didn't work")
    }

    fun removeCalendar(cal: Cal) {
        question = Asking("Remove ${cal.name} and all its events?", listOf("Remove" to {
            scope.launch {
                withContext(Dispatchers.IO) { CalendarWrite.removeCalendar(c, cal) }
                CalendarBox.changed()
            }
            Unit
        }, "Keep it" to { }))
    }

    // ---- Short messages ----

    private var talking: Job? = null

    fun say(text: String) {
        talking?.cancel()
        talking = scope.launch {
            message = text
            delay(2000)
            message = ""
        }
    }
}

/** The first month that you can go to. */
val FIRST_MONTH: YearMonth = YearMonth.of(1970, 1)
