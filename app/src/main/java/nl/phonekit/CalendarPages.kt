package nl.phonekit

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.util.Linkify
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle as Names
import java.util.Calendar
import java.util.Locale

/** A page over the calendar. */
@Composable
fun Sheet(title: String, view: CalendarView, more: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) = Box(
    Modifier.fillMaxSize().background(LocalKit.current.paper).clickable(null, null) { }, Alignment.TopCenter,
) {
    Column(Modifier.widthIn(max = 640.dp).fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).union(WindowInsets.ime))) {
        Row(Modifier.fillMaxWidth().padding(8.dp, 8.dp, 8.dp, 8.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Tap(Marks.BACK, "Back") { view.back() }
            if (title.isNotEmpty()) Words(title, 21, 28, 600, Modifier.weight(1f).padding(horizontal = 10.dp).semantics { heading() })
            more()
        }
        content()
    }
}

@Composable
fun CalendarPages(view: CalendarView, page: CalendarPage) = when (page) {
    CalendarPage.Search -> FindEvent(view)
    CalendarPage.Settings -> CalendarSettings(view)
    CalendarPage.Accounts -> AddAccount(view)
    CalendarPage.Google -> GoogleSteps(view)
    CalendarPage.Outlook -> OutlookSteps(view)
    CalendarPage.Phone -> PhoneCalendars(view)
    is CalendarPage.Event -> EventPage(view, page)
    is CalendarPage.Edit -> EditPage(view, page)
}

private object Icons {
    const val CLOCK = "M12 3.500a8.500 8.500 0 1 0 0 17a8.500 8.500 0 0 0 0-17zM12 7.500V12l3 2"
    const val REPEAT = "M5 11a5 5 0 0 1 5-5h9M16 3l3 3l-3 3M19 13a5 5 0 0 1-5 5H5M8 21l-3-3l3-3"
    const val BELL = "M6 16.500V11a6 6 0 0 1 12 0v5.500l1.500 1.500h-15zM10 20.500h4"
    const val PLACE = "M12 21c-4.500-4.600-6.800-7.900-6.800-11a6.800 6.800 0 0 1 13.600 0c0 3.100-2.300 6.400-6.800 11zM9.600 10a2.400 2.400 0 1 0 4.800 0a2.400 2.400 0 1 0-4.800 0z"
    const val NOTES = "M5 6h14M5 12h14M5 18h8"
    const val PEOPLE = "M8.200 8.300a3.800 3.800 0 1 0 7.600 0a3.800 3.800 0 1 0-7.600 0zM4.800 20c.6-4 3.500-5.600 7.200-5.600s6.600 1.600 7.200 5.600"
    const val PEN = "M4.500 19.500l1-4.500L16 5a2.100 2.100 0 0 1 3 3L8.500 18.500zM14 7l3 3"
    const val BIN = "M4.500 6.500h15M9.500 6.500v-2h5v2M6.500 6.500l.8 13h9.400l.8-13M10.500 10.500v5.500M13.500 10.500v5.500"
}

// ---- One event ----

/** A line about an event, with a drawing in front. */
@Composable
private fun Fact(mark: String, label: String, text: String, press: (() -> Unit)? = null, color: Color = Color(LocalKit.current.text)) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).then(if (press == null) Modifier else Modifier.clickable(role = Role.Button, onClick = press))
        .semantics(true) { }.heightIn(min = 52.dp).padding(8.dp, 10.dp),
    Arrangement.spacedBy(18.dp),
) {
    Drawing(mark, Color(LocalKit.current.quiet), 1.8f, Modifier.size(22.dp).semantics { contentDescription = label })
    Words(text, 16, 23, 400, Modifier.weight(1f), color)
}

@Composable
private fun EventPage(view: CalendarView, p: CalendarPage.Event) {
    val kit = LocalKit.current
    val c = LocalContext.current
    val d = p.detail
    val cal = CalendarBox.calendar(p.at.calendar)
    Sheet("", view, {
        Spacer(Modifier.weight(1f))
        if (d?.canChange == true) Tap(Icons.PEN, "Change") { view.change(p) }
        if (d?.canDelete == true) Tap(Icons.BIN, "Delete") { view.delete(p) }
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp, 4.dp, 20.dp, 24.dp)) {
            Row(Modifier.height(IntrinsicSize.Min).padding(8.dp, 4.dp, 8.dp, 14.dp)) {
                Box(Modifier.width(6.dp).fillMaxHeight().clip(CircleShape).background(Color(p.at.colour)))
                Words(p.at.title, 25, 33, 600, Modifier.padding(start = 16.dp).semantics { heading() })
            }
            Fact(Icons.CLOCK, "When", whenWords(p.at))
            if (d != null) Rule.read(d.line, p.at.first)?.let { Fact(Icons.REPEAT, "Repeats", it.words()) }
            if (p.at.place.isNotEmpty()) Fact(Icons.PLACE, "Place", p.at.place, {
                val web = p.at.place.takeIf { it.startsWith("https://") }
                c.go(Intent(Intent.ACTION_VIEW, Uri.parse(web ?: ("geo:0,0?q=" + Uri.encode(p.at.place)))))
            }, Color(kit.accent))
            if (d != null && d.reminders.isNotEmpty()) Fact(Icons.BELL, "Reminder", d.reminders.joinToString("\n") { reminderWords(it, d.allDay) })
            if (d != null && d.guests > 1) Fact(Icons.PEOPLE, "Guests", "${d.guests} guests")
            if (d != null && d.notes.isNotBlank()) Notes(d.notes)
            if (cal != null) Fact(Span.MONTH.mark, "Calendar", cal.name + if (cal.local || cal.account == cal.name) "" else "\n${cal.account}")
            if (d?.canChange == false) Words(if (d.canDelete) "Only the organiser can change this event." else "You can't change events in this calendar.", 14, 20, 400, Modifier.padding(8.dp, 14.dp), Color(kit.quiet))
        }
    }
}

private fun whenWords(h: Happening): String {
    val c24 = CalendarBox.clock24
    return when {
        h.allDay && !h.long -> h.first.whole() + "\nAll day"
        h.allDay -> "${h.first.withDay()} – ${h.last.withDay()}\nAll day"
        h.long -> "${h.first.withDay()}, ${h.from.exact(c24)} –\n${h.to.toLocalDate().withDay()}, ${h.to.exact(c24)}"
        else -> h.first.whole() + "\n" + h.time(c24)
    }
}

/** Notes can have links in them, and those from an account are sometimes a web page. */
@Composable
private fun Notes(text: String) {
    val c = LocalContext.current
    val plain = remember(text) {
        val t = if ('<' in text && Regex("</?(p|br|a|div|span|b|ul|li|html)\\b", RegexOption.IGNORE_CASE) in text) android.text.Html.fromHtml(text, android.text.Html.FROM_HTML_MODE_COMPACT).toString() else text
        t.trim()
    }
    val links = remember(plain) {
        android.text.SpannableString(plain).also { Linkify.addLinks(it, Linkify.WEB_URLS) }.let { s ->
            s.getSpans(0, s.length, android.text.style.URLSpan::class.java).map { it.url }.distinct().take(5)
        }
    }
    Fact(Icons.NOTES, "Notes", plain)
    for (l in links) Row(
        Modifier.padding(start = 48.dp, bottom = 6.dp).clip(CircleShape).background(Color(LocalKit.current.card)).clickable(role = Role.Button) { c.go(Intent(Intent.ACTION_VIEW, Uri.parse(l))) }
            .heightIn(min = 48.dp).padding(18.dp, 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { Line(l.removePrefix("https://").removePrefix("http://"), 15, 500, color = Color(LocalKit.current.accent)) }
}

fun Context.go(i: Intent) = runCatching { startActivity(i) }.isSuccess

// ---- Making and changing ----

@Composable
private fun EditPage(view: CalendarView, p: CalendarPage.Edit) {
    val kit = LocalKit.current
    val c = LocalContext.current
    val d = p.draft
    val set = { new: Draft -> p.draft = new }
    val c24 = CalendarBox.clock24
    val title = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (p.old == null && d.title.isEmpty()) title.requestFocus() }
    val cal = CalendarBox.calendar(d.calendar)

    fun day(old: LocalDate, use: (LocalDate) -> Unit) = DatePickerDialog(c, { _, y, m, n -> use(LocalDate.of(y, m + 1, n)) }, old.year, old.monthValue - 1, old.dayOfMonth).apply {
        datePicker.firstDayOfWeek = if (CalendarBox.choices.sundayFirst) Calendar.SUNDAY else Calendar.MONDAY
    }.show()
    fun time(old: LocalTime, use: (LocalTime) -> Unit) = TimePickerDialog(c, { _, h, m -> use(LocalTime.of(h, m)) }, old.hour, old.minute, c24).show()

    /** The end moves along with the start, and the repeat with the day. */
    fun start(new: java.time.LocalDateTime) = set(d.copy(
        start = new, end = new.plus(Duration.between(d.start, d.end).coerceAtLeast(Duration.ZERO)), rule = d.rule?.moved(d.start.toLocalDate(), new.toLocalDate()),
    ))

    Sheet(if (p.old == null) "New event" else "Change event", view) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp), Arrangement.spacedBy(10.dp)) {
            Type(d.title, "Title", Modifier.focusRequester(title), 20) { set(d.copy(title = it)) }
            Card {
                SwitchRow("All day", d.allDay) { on ->
                    // Reminders of a whole day count from midnight, so other ones make sense.
                    set(d.copy(allDay = on, reminders = if (d.reminders == listOf(10) && on) emptyList() else if (d.reminders.isEmpty() && !on && p.old == null) listOf(10) else d.reminders))
                }
                When("Start", d.start.toLocalDate(), if (d.allDay) null else d.start.toLocalTime(), false, { day(d.start.toLocalDate()) { start(it.atTime(d.start.toLocalTime())) } }) {
                    time(d.start.toLocalTime()) { start(d.start.toLocalDate().atTime(it)) }
                }
                When("End", d.end.toLocalDate(), if (d.allDay) null else d.end.toLocalTime(), d.wrong, { day(d.end.toLocalDate()) { set(d.copy(end = it.atTime(d.end.toLocalTime()))) } }) {
                    time(d.end.toLocalTime()) { set(d.copy(end = d.end.toLocalDate().atTime(it))) }
                }
            }
            // An event with guests, or one that repeats, stays in its own calendar.
            val movable = p.old == null || !p.old.repeats && p.old.of == null && p.old.guests < 2
            Card {
                val into = CalendarBox.calendars.orEmpty().filter { it.canWrite }
                PickRow("Calendar", cal?.name ?: "", cal?.colour, movable && into.size > 1) {
                    view.question = Asking("Calendar", into.map { k -> (k.name + if (k.local || k.account == k.name) "" else "\n${k.account}") to { set(p.draft.copy(calendar = k.id)) } }, into.indexOfFirst { it.id == d.calendar })
                }
            }
            if (p.old?.of == null) Repeat(view, p)
            Card {
                for (m in d.reminders) Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                    Words(reminderWords(m, d.allDay), 16, 22, 500, Modifier.weight(1f))
                    Tap(Marks.CLOSE, "Remove this reminder", color = Color(kit.quiet)) { set(d.copy(reminders = d.reminders - m)) }
                }
                if (d.reminders.size < 5) PickRow(if (d.reminders.isEmpty()) "Reminder" else "Add reminder", if (d.reminders.isEmpty()) "None" else "", null, true) {
                    val list = (if (d.allDay) DAY_REMINDERS else REMINDERS) - d.reminders.toSet()
                    view.question = Asking("Reminder", list.map { m -> reminderWords(m, d.allDay) to { set(p.draft.copy(reminders = (p.draft.reminders + m).sorted())) } })
                }
            }
            Type(d.place, "Place") { set(d.copy(place = it)) }
            Type(d.notes, "Notes", many = true) { set(d.copy(notes = it)) }
            Spacer(Modifier.height(6.dp))
        }
        Row(Modifier.fillMaxWidth().padding(20.dp, 8.dp, 20.dp, 12.dp), Arrangement.spacedBy(12.dp)) {
            RoundButton("Cancel", { view.back() }, Modifier.weight(1f).height(54.dp), kit.control, kit.text, 17)
            RoundButton("Save", { view.save(p) }, Modifier.weight(1f).height(54.dp), kit.accent, kit.onAccent, 17)
        }
    }
}

@Composable
private fun Type(text: String, hint: String, modifier: Modifier = Modifier, size: Int = 16, many: Boolean = false, change: (String) -> Unit) {
    val kit = LocalKit.current
    BasicTextField(
        text, change, modifier.fillMaxWidth().semantics { contentDescription = hint }, singleLine = !many,
        textStyle = TextStyle(Color(kit.text), size.sp, FontWeight(500), fontFamily = figtree, lineHeight = (size * 1.4f).sp), cursorBrush = SolidColor(Color(kit.accent)),
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
        decorationBox = { field ->
            Box(Modifier.clip(RoundedCornerShape(28.dp)).background(Color(kit.card)).heightIn(min = if (many) 104.dp else 60.dp).padding(20.dp, 14.dp), if (many) Alignment.TopStart else Alignment.CenterStart) {
                if (text.isEmpty()) Words(hint, size, (size * 1.4f).toInt(), 400, Modifier.clearAndSetSemantics { }, Color(kit.quiet))
                field()
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun When(label: String, date: LocalDate, time: LocalTime?, wrong: Boolean, day: () -> Unit, clock: () -> Unit) {
    val kit = LocalKit.current
    val color = if (wrong) kit.red else Color(kit.text)
    // With big letters the time goes under the day.
    FlowRow(Modifier.fillMaxWidth().heightIn(min = 56.dp), Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Words(label, 16, 22, 500, Modifier.weight(1f).widthIn(min = 56.dp).clearAndSetSemantics { })
        Small(date.withDay(), "$label, ${date.whole()}", color, day)
        if (time != null) date.atTime(time).exact(CalendarBox.clock24).let { Small(it, "$label, $it", color, clock) }
    }
}

@Composable
private fun Small(text: String, spoken: String, color: Color, press: () -> Unit) = Box(
    Modifier.padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp)).background(Color(LocalKit.current.tile)).clickable(role = Role.Button, onClick = press).semantics { contentDescription = spoken }
        .heightIn(min = 48.dp).padding(14.dp, 8.dp),
    Alignment.Center,
) { Words(text, 16, 22, 600, Modifier.clearAndSetSemantics { }, color) }

/** Something you choose from a list. */
@Composable
private fun PickRow(label: String, now: String, colour: Int?, on: Boolean, press: () -> Unit) {
    val kit = LocalKit.current
    Row(
        Modifier.fillMaxWidth().then(if (on) Modifier.clickable(role = Role.Button, onClick = press) else Modifier).semantics(true) { }.heightIn(min = 52.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Words(label, 16, 22, 500, Modifier.weight(1f))
        if (colour != null) Box(Modifier.size(12.dp).clip(CircleShape).background(Color(colour)))
        if (now.isNotEmpty()) Line(now, 16, 500, Modifier.widthIn(max = 210.dp), Color(if (on) kit.accent else kit.quiet))
        else Drawing(CROSSED, Color(kit.accent), 2f, Modifier.size(20.dp))
    }
}

@Composable
private fun Repeat(view: CalendarView, p: CalendarPage.Edit) {
    val kit = LocalKit.current
    val c = LocalContext.current
    val d = p.draft
    val r = d.rule
    val set = { new: Rule? -> p.draft = p.draft.copy(rule = new) }
    Card {
        val names = listOf("Doesn't repeat") + Often.entries.map { it.label }
        PickRow("Repeat", if (r == null) names[0] else r.often.label.takeIf { r.every == 1 } ?: "Every ${r.every} ${r.often.word}s", null, true) {
            view.question = Asking("Repeat", names.mapIndexed { i, n ->
                n to {
                    val often = if (i == 0) null else Often.entries[i - 1]
                    // Choosing what it already was changes nothing.
                    if (often != p.draft.rule?.often) set(often?.let { Rule(it, days = if (it == Often.WEEKLY) setOf(p.draft.start.dayOfWeek) else emptySet(), until = r?.until, times = r?.times) })
                }
            }, r?.often?.let { it.ordinal + 1 } ?: 0)
        }
        if (r == null) return@Card
        if (r.rest.isNotEmpty()) Words("On the same special days as before.", 14, 20, 400, Modifier.padding(bottom = 8.dp), Color(kit.quiet))
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Words("Every", 16, 22, 500, Modifier.weight(1f))
            Count(r.every, "${r.often.word}s", 1..99) { set(r.copy(every = it)) }
        }
        if (r.often == Often.WEEKLY) Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.SpaceBetween) {
            val on = r.days.ifEmpty { setOf(d.start.dayOfWeek) }
            val first = if (CalendarBox.choices.sundayFirst) DayOfWeek.SUNDAY else DayOfWeek.MONDAY
            for (w in (0..6L).map(first::plus)) Box(
                Modifier.weight(1f, false).widthIn(max = 44.dp).aspectRatio(.9f).clip(CircleShape).background(Color(if (w in on) kit.accent else kit.tile))
                    .toggleable(w in on, role = Role.Checkbox) { yes -> if (yes) set(r.copy(days = on + w)) else if (on.size > 1) set(r.copy(days = on - w)) }
                    .semantics { contentDescription = w.getDisplayName(Names.FULL, Locale.ENGLISH) },
                Alignment.Center,
            ) { Line(w.name.take(1), 14, 600, Modifier.clearAndSetSemantics { }, Color(if (w in on) kit.onAccent else kit.text)) }
        }
        fun until() {
            val old = r.until ?: d.start.toLocalDate().plusMonths(if (r.often == Often.YEARLY) 60 else 3)
            DatePickerDialog(c, { _, y, m, n -> set(p.draft.rule?.copy(until = LocalDate.of(y, m + 1, n), times = null)) }, old.year, old.monthValue - 1, old.dayOfMonth).apply {
                datePicker.minDate = d.start.toLocalDate().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            }.show()
        }
        PickRow("Ends", r.until?.dayMonth() ?: if (r.times != null) "After a number" else "Never", null, true) {
            view.question = Asking("Ends", listOf(
                "Never" to { set(p.draft.rule?.copy(until = null, times = null)) },
                "On a day" to ::until,
                "After a number of times" to { set(p.draft.rule?.copy(until = null, times = r.times ?: 10)) },
            ), if (r.until != null) 1 else if (r.times != null) 2 else 0)
        }
        if (r.times != null) Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Words("After", 16, 22, 500, Modifier.weight(1f))
            Count(r.times, "times", 1..999) { set(r.copy(times = it)) }
        }
    }
}

/** A number with a button for less and for more. */
@Composable
private fun Count(n: Int, what: String, range: IntRange, set: (Int) -> Unit) {
    val kit = LocalKit.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Tap("M5 12h14", "Fewer $what") { if (n > range.first) set(n - 1) }
        Words(if (n == 1) "1 ${what.dropLast(1)}" else "$n $what", 16, 22, 600, Modifier.widthIn(min = 76.dp), Color(kit.accent), androidx.compose.ui.text.style.TextAlign.Center)
        Tap(CROSSED, "More $what") { if (n < range.last) set(n + 1) }
    }
}

private val REMINDERS = listOf(0, 5, 10, 15, 30, 60, 120, 1440, 2880, 10080)
/** In minutes before the midnight that the day starts with. */
private val DAY_REMINDERS = listOf(0, 360, 900, 1440 + 900, 6 * 1440 + 900)

fun reminderWords(minutes: Int, allDay: Boolean): String {
    fun many(n: Int, what: String) = if (n == 1) "1 $what" else "$n ${what}s"
    if (allDay) {
        val days = (minutes + 1439) / 1440
        val time = LocalTime.MIDNIGHT.minusMinutes(minutes % 1440L).atDate(LocalDate.EPOCH).exact(CalendarBox.clock24)
        return if (days == 0) "When the day starts" else if (days == 1) "The day before at $time" else if (days == 7) "A week before at $time" else "$days days before at $time"
    }
    return when {
        minutes == 0 -> "When it starts"
        minutes % 10080 == 0 -> many(minutes / 10080, "week") + " before"
        minutes % 1440 == 0 -> many(minutes / 1440, "day") + " before"
        minutes % 60 == 0 -> many(minutes / 60, "hour") + " before"
        else -> many(minutes, "minute") + " before"
    }
}
