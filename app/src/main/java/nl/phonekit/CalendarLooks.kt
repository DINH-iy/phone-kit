package nl.phonekit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.Year
import java.time.YearMonth
import java.time.format.TextStyle as Names
import java.time.temporal.ChronoUnit.DAYS
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// ---- Year ----

@Composable
fun ColumnScope.YearLook(view: CalendarView, wide: Boolean) {
    var shown by remember { mutableIntStateOf(view.day.year) }
    CalendarTop(view, if (wide) "$shown" else "")
    if (!wide) BigTitle("$shown")
    Turn(MONTHS / 12, view.day.year - FIRST_MONTH.year, Modifier.weight(1f), { shown = FIRST_MONTH.year + it }, {
        val y = FIRST_MONTH.year + it
        view.day = if (y == CalendarBox.today.year) CalendarBox.today else LocalDate.of(y, 1, 1)
    }) { page ->
        val across = if (wide) 6 else 3
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 6.dp)) {
            for (row in Year.of(FIRST_MONTH.year + page).let { y -> (1..12).map(y::atMonth) }.chunked(across)) Row(Modifier.weight(1f)) {
                for (m in row) SmallMonth(m, Modifier.weight(1f).fillMaxHeight()) {
                    view.day = if (YearMonth.from(CalendarBox.today) == m) CalendarBox.today else m.atDay(1)
                    view.show(Span.MONTH)
                }
            }
        }
    }
}

@Composable
private fun SmallMonth(m: YearMonth, modifier: Modifier, press: () -> Unit) {
    val kit = LocalKit.current
    val today = CalendarBox.today
    val sunday = CalendarBox.choices.sundayFirst
    val here = YearMonth.from(today) == m
    val measure = rememberTextMeasurer(0)
    val name = m.month.getDisplayName(Names.FULL, Locale.ENGLISH)
    val density = LocalDensity.current.let { Density(it.density, 1f) }
    BoxWithConstraints(modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = press).padding(5.dp).clearAndSetSemantics { contentDescription = "$name ${m.year}" }) {
        val top = 24.dp
        val size = minOf(maxWidth / 7f * .62f, (maxHeight - top) / 6f * .66f, 13.dp).value.coerceAtLeast(6f)
        val numbers = remember(size, density) {
            val style = TextStyle(fontSize = size.sp, fontWeight = FontWeight(500), fontFamily = figtree)
            List(31) { measure.measure("${it + 1}", style, density = density) }
        }
        CompositionLocalProvider(LocalDensity provides Density(density.density, LocalDensity.current.fontScale.coerceAtMost(1.2f))) {
            Line(m.month.getDisplayName(Names.SHORT, Locale.ENGLISH), 14, 600, color = if (here) Color(kit.accent) else Color(kit.text))
        }
        Box(Modifier.fillMaxSize().padding(top = top).drawBehind {
            val first = m.atDay(1).weekStart(sunday)
            val wide = this.size.width / 7
            val high = min(this.size.height / 6, wide * 1.25f)
            for (d in 1..m.lengthOfMonth()) {
                val day = m.atDay(d)
                val at = DAYS.between(first, day).toInt()
                val t = numbers[d - 1]
                val x = at % 7 * wide + wide / 2
                val y = at / 7 * high + high / 2
                if (day == today) (min(wide, high) * 1.06f).let { drawRoundRect(Color(kit.text), Offset(x - it / 2, y - it / 2), Size(it, it), CornerRadius(it * .3f)) }
                drawText(t, if (day == today) kit.paper else if (day.sunday) kit.red else Color(kit.text), Offset(x - t.size.width / 2f, y - t.size.height / 2f))
            }
        })
    }
}

// ---- Week and day ----

/** An event in the hours of a day, in minutes. Events at the same time share the width. */
private class Stay(val event: Happening, val from: Int, val to: Int) {
    var column = 0
    var columns = 1
}

private fun spots(day: LocalDate, all: List<Happening>): List<Stay> {
    val list = all.filter { !it.wide && day in it.first..it.last }.map {
        val from = if (it.first < day) 0 else it.from.toLocalTime().let { t -> t.hour * 60 + t.minute }
        val to = if (it.last > day || it.to.toLocalDate() > day) 1440 else it.to.toLocalTime().let { t -> t.hour * 60 + t.minute }
        // Very short ones still have to be readable. When the clocks go back an end can be before the start.
        Stay(it, min(from, 1440 - SHORT), max(to, min(from, 1440 - SHORT) + SHORT))
    }.sortedWith(compareBy({ it.from }, { -it.to }))
    var group = ArrayList<Stay>()
    var ends = ArrayList<Int>()
    fun done() = group.forEach { it.columns = ends.size }
    for (s in list) {
        if (ends.all { it <= s.from }) {
            done()
            group = ArrayList()
            ends = ArrayList()
        }
        val free = ends.indexOfFirst { it <= s.from }
        s.column = if (free >= 0) free else ends.size
        if (free >= 0) ends[free] = s.to else ends += s.to
        group += s
    }
    done()
    return list
}

private const val SHORT = 26
private val HOUR = 54.dp
private val CLOCK = 46.dp

@Composable
fun ColumnScope.HoursLook(view: CalendarView, days: Int) {
    val sunday = CalendarBox.choices.sundayFirst
    val base = FIRST_MONTH.atDay(1).let { if (days == 1) it else it.plusDays(6).weekStart(sunday) }
    fun first(page: Int) = base.plusDays(page.toLong() * days)
    var shown by remember(days) { mutableStateOf(view.day) }
    if (days == 1) CalendarTop(view, shown.withDay()) else {
        CalendarTop(view, YearMonth.from(shown.plusDays(3)).title())
    }
    // All pages are at the same hour. A page that isn't on the screen follows when the turning is done.
    val hour = remember { mutableIntStateOf(-1) }
    key(sunday, days) {
        Turn(MONTHS * 31 / days, (DAYS.between(base, view.day) / days).toInt(), Modifier.weight(1f), { shown = first(it) }, {
            val f = first(it)
            view.day = if (CalendarBox.today in f..f.plusDays(days - 1L)) CalendarBox.today else f
        }) { Hours(view, first(it), days, hour) }
    }
}

@Composable
private fun Hours(view: CalendarView, first: LocalDate, days: Int, hour: MutableIntState) {
    val kit = LocalKit.current
    val version = CalendarBox.version
    val today = CalendarBox.today
    val last = first.plusDays(days - 1L)
    LaunchedEffect(first) { CalendarBox.need(YearMonth.from(last)); CalendarBox.need(YearMonth.from(first)) }
    val all = remember(first, days, version) { CalendarBox.between(first, last) }
    val real = LocalDensity.current
    // Seven columns can't hold big letters. With one day there is more room.
    val density = Density(real.density, real.fontScale.coerceAtMost(if (days == 1) 1.7f else 1.2f))
    val now = minute()
    CompositionLocalProvider(LocalDensity provides density) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(end = 6.dp)) {
            val day = (maxWidth - CLOCK) / days
            Column(Modifier.fillMaxSize()) {
                if (days > 1) Row(Modifier.padding(start = CLOCK, top = 6.dp, bottom = 6.dp)) {
                    for (i in 0L until days) first.plusDays(i).let { d -> DayNumber(d, d == view.day, Modifier.width(day)) { view.day = d; view.show(Span.DAY) } }
                }
                val bars = remember(all) { lanes(first, all.filter { it.wide }, days) }
                if (bars.isNotEmpty()) Box(Modifier.fillMaxWidth().heightIn(max = 24.dp * 5.5f * density.fontScale).verticalScroll(rememberScrollState()).padding(start = CLOCK, bottom = 6.dp, top = 2.dp)) {
                    val line = (if (days == 1) 30.dp else 20.dp) * density.fontScale
                    Box(Modifier.fillMaxWidth().height((line + 2.dp) * (bars.maxOf { it.lane } + 1)))
                    for (b in bars) EventBlock(b.event, days == 1, Modifier.offset(day * b.from + 1.dp, (line + 2.dp) * b.lane).size(day * (b.to - b.from + 1) - 2.dp, line), one = true) { view.open(b.event) }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(kit.hair))
                val low = this@BoxWithConstraints.maxHeight < 400.dp
                val start = with(density) { HOUR.toPx() } * if (today in first..last) (LocalTime.now().hour - if (low) 1 else 2).coerceAtLeast(0) else 7
                val scroll = rememberScrollState(if (hour.intValue < 0) start.toInt() else hour.intValue)
                // Turned sideways there is much less to see, so it goes to now again.
                LaunchedEffect(low) { if (hour.intValue < 0) scroll.scrollTo(start.toInt()) }
                LaunchedEffect(scroll) { snapshotFlow { scroll.value to scroll.isScrollInProgress }.collect { (v, moving) -> if (moving) hour.intValue = v } }
                LaunchedEffect(scroll) { snapshotFlow { hour.intValue }.collect { if (it >= 0 && !scroll.isScrollInProgress) scroll.scrollTo(it) } }
                var spot by remember { mutableStateOf<LocalDateTime?>(null) }
                Box(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).height(HOUR * 24 + 16.dp).padding(top = 8.dp)
                        .pointerInput(first, days) {
                            detectTapGestures { at ->
                                val x = at.x - CLOCK.toPx()
                                if (x < 0) return@detectTapGestures
                                val d = first.plusDays((x / day.toPx()).toLong().coerceIn(0, days - 1L))
                                spot = d.atTime((at.y / HOUR.toPx()).toInt().coerceIn(0, 23), 0)
                                view.day = d
                            }
                        }
                        .drawBehind {
                            for (h in 0..24) drawLine(kit.hair, Offset(CLOCK.toPx(), h * HOUR.toPx()), Offset(size.width, h * HOUR.toPx()), density.density, alpha = .6f)
                            if (days > 1) for (i in 0..days) (CLOCK + day * i).toPx().let { drawLine(kit.hair, Offset(it, 0f), Offset(it, 24 * HOUR.toPx()), density.density, alpha = .35f) }
                        },
                ) {
                    CompositionLocalProvider(LocalDensity provides Density(real.density, real.fontScale.coerceAtMost(1.2f))) {
                        for (h in 1..23) Line(
                            LocalDateTime.of(first, LocalTime.of(h, 0)).clock(CalendarBox.clock24), 11, 500, Modifier.width(CLOCK - 6.dp).offset(y = HOUR * h - 7.dp).clearAndSetSemantics { }, Color(kit.quiet), TextAlign.End,
                        )
                    }
                    for (i in 0 until days) {
                        val d = first.plusDays(i.toLong())
                        for (s in remember(all, d) { spots(d, all) }) key(s.event.key) {
                            val wide = (day - 2.dp) / s.columns
                            EventBlock(
                                s.event, days == 1,
                                Modifier.offset(CLOCK + day * i + 1.dp + wide * s.column, HOUR * (s.from / 60f) + .5.dp).size(wide - 1.dp, HOUR * ((s.to - s.from) / 60f) - 1.dp),
                            ) { view.open(s.event) }
                        }
                    }
                    spot?.takeIf { it.toLocalDate() in first..last }?.let { at ->
                        val i = DAYS.between(first, at.toLocalDate()).toInt()
                        Box(
                            Modifier.offset(CLOCK + day * i + 1.dp, HOUR * at.hour + 1.dp).size(day - 2.dp, HOUR - 2.dp).clip(RoundedCornerShape(8.dp)).background(Color(kit.control))
                                .clickable(role = Role.Button) { spot = null; view.add(at.toLocalTime()) }.semantics { contentDescription = "Add event at ${at.exact(CalendarBox.clock24)}" },
                            Alignment.Center,
                        ) { Drawing(CROSSED, Color(kit.accent), 2.4f, Modifier.size(20.dp)) }
                    }
                    if (today in first..last) {
                        val y = HOUR * (now.value / 60f)
                        val i = DAYS.between(first, today).toInt()
                        Box(Modifier.offset(CLOCK + day * i, y - .75.dp).size(day, 1.5.dp).background(kit.red))
                        Box(Modifier.offset(CLOCK + day * i - 3.5.dp, y - 3.5.dp).size(7.dp).clip(CircleShape).background(kit.red))
                    }
                }
            }
        }
    }
}

/** Minutes since midnight, for the line of now. It only counts along while you look. */
@Composable
private fun minute(): State<Int> {
    fun now() = LocalTime.now().let { it.hour * 60 + it.minute }
    val minute = remember { mutableIntStateOf(now()) }
    val life = LocalLifecycleOwner.current
    LaunchedEffect(life) {
        life.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                minute.intValue = now()
                delay(60_100L - LocalTime.now().second * 1000)
            }
        }
    }
    return minute
}

@Composable
private fun DayNumber(d: LocalDate, chosen: Boolean, modifier: Modifier, press: () -> Unit) {
    val kit = LocalKit.current
    val today = d == CalendarBox.today
    val color = if (d.sunday) kit.red else Color(kit.text)
    Column(
        modifier.clip(RoundedCornerShape(10.dp)).background(if (chosen && !today) Color(kit.card) else Color.Transparent).clickable(role = Role.Button, onClick = press)
            .clearAndSetSemantics { contentDescription = d.whole() + if (today) ", today" else "" }.heightIn(min = 48.dp).padding(vertical = 4.dp),
        Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally,
    ) {
        Words(d.dayOfWeek.name.take(1), 11, 14, 600, color = if (d.sunday) kit.red else Color(kit.quiet))
        Box(Modifier.clip(RoundedCornerShape(7.dp)).background(if (today) Color(kit.text) else Color.Transparent).padding(horizontal = 5.dp)) {
            Words("${d.dayOfMonth}", 15, 22, 600, color = if (today) kit.paper else color)
        }
    }
}

@Composable
private fun EventBlock(h: Happening, big: Boolean, modifier: Modifier, one: Boolean = false, press: () -> Unit) = BoxWithConstraints(
    modifier.clip(RoundedCornerShape(if (big) 8.dp else 5.dp)).background(Color(h.colour)).clickable(role = Role.Button, onClick = press)
        .clearAndSetSemantics { contentDescription = "${h.title}, ${h.time(CalendarBox.clock24)}" + if (h.place.isEmpty()) "" else ", ${h.place}" }
        .padding(horizontal = if (big) 8.dp else 2.dp, vertical = if (one) 0.dp else 2.dp),
    if (one) Alignment.CenterStart else Alignment.TopStart,
) {
    val size = if (big) 14 else 10
    val lines = if (one) 1 else (maxHeight / (size * 1.3f * LocalDensity.current.fontScale).dp).toInt().coerceAtLeast(1)
    Column {
        Line(h.title, size, 500, color = Color.White, lines = if (big) min(lines, 2) else lines, cut = !big)
        if (big && lines > 2) Line(h.time(CalendarBox.clock24) + if (h.place.isEmpty()) "" else "  " + h.place, 12, 400, color = Color(0xD9FFFFFF), lines = lines - 2)
    }
}

// ---- Schedule and search ----

/** Everything in a row. Each event is once in the list: on its first day, or on today while it goes on. */
@Composable
fun ColumnScope.ScheduleLook(view: CalendarView) {
    val version = CalendarBox.version
    val today = CalendarBox.today
    var from by remember { mutableStateOf(minOf(view.day, today).minusMonths(2).withDayOfMonth(1)) }
    var to by remember { mutableStateOf(maxOf(view.day, today).plusMonths(12)) }
    val raw by produceState<List<Happening>?>(null, from, to, version) { value = withContext(Dispatchers.IO) { CalendarBox.read(from, to) } }
    val days = remember(raw, version) { raw?.let { CalendarBox.visible(it) }?.let { byDay(it, from, today) } }
    val list = rememberLazyListState()
    val month by remember(days) { derivedStateOf { days?.getOrNull(list.firstVisibleItemIndex)?.first ?: view.day } }
    CalendarTop(view, YearMonth.from(month).title())
    if (days == null) return Spacer(Modifier.weight(1f))
    // Starts at the day you were on, and goes there again after a tap on Today.
    fun place(d: LocalDate) = days.indexOfFirst { it.first >= d }.let { if (it < 0) days.lastIndex else it }.coerceAtLeast(0)
    LaunchedEffect(view.day, days.isEmpty()) { list.scrollToItem(place(view.day)) }
    // More of it when you get to the end.
    val end by remember(days) { derivedStateOf { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= days.size - 2 } }
    LaunchedEffect(end, days) { if (end && to < today.plusYears(8)) to = to.plusMonths(18) }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, PaddingValues(bottom = 12.dp)) {
        days(days, today, view::open) { view.day = it }
        if (days.size < 2) item { Words("No events", 15, 21, 400, Modifier.padding(32.dp, 12.dp), Color(LocalKit.current.quiet)) }
    }
}

private fun byDay(all: List<Happening>, from: LocalDate, today: LocalDate?): List<Pair<LocalDate, List<Happening>>> {
    val days = all.groupBy { h -> if (today != null && today in h.first..h.last) today else maxOf(h.first, from) }.toSortedMap()
    if (today != null) days.putIfAbsent(today, emptyList())
    return days.map { (d, list) -> d to list.sortedWith(compareByDescending<Happening> { it.allDay }.thenBy { it.begin }) }
}

private fun LazyListScope.days(days: List<Pair<LocalDate, List<Happening>>>, today: LocalDate, open: (Happening) -> Unit, choose: (LocalDate) -> Unit) {
    // The first day of every month has its name above it.
    val heads = days.map { it.first }.distinctBy { YearMonth.from(it) }.toSet()
    items(days, { it.first.toEpochDay() }) { (d, list) -> DayGroup(d, list, today, d in heads, open) { choose(d) } }
}

@Composable
private fun DayGroup(d: LocalDate, list: List<Happening>, today: LocalDate, head: Boolean, open: (Happening) -> Unit, choose: () -> Unit) {
    val kit = LocalKit.current
    Column {
        if (head) Words(
            YearMonth.from(d).let { m -> m.month.getDisplayName(Names.FULL, Locale.ENGLISH) + if (m.year == today.year) "" else " ${m.year}" }, 15, 20, 600,
            Modifier.padding(start = 24.dp, top = 18.dp, bottom = 4.dp).semantics { heading() }, Color(kit.accent),
        )
        Row(Modifier.fillMaxWidth().padding(end = 16.dp)) {
            Column(
                Modifier.widthIn(min = 66.dp).padding(start = 8.dp, top = 6.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = choose)
                    .clearAndSetSemantics { contentDescription = d.whole() + if (d == today) ", today" else "" }.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Words(d.short(), 12, 16, 500, color = if (d.sunday) kit.red else Color(kit.quiet))
                Box(Modifier.clip(RoundedCornerShape(8.dp)).background(if (d == today) Color(kit.text) else Color.Transparent).padding(horizontal = 6.dp)) {
                    Words("${d.dayOfMonth}", 19, 26, 600, color = if (d == today) kit.paper else if (d.sunday) kit.red else Color(kit.text))
                }
            }
            Column(Modifier.weight(1f).heightIn(min = 60.dp), Arrangement.Center) {
                if (list.isEmpty()) Words("No events today", 15, 21, 400, Modifier.padding(horizontal = 8.dp), Color(kit.quiet))
                for (h in list) key(h.key) { EventRow(h) { open(h) } }
            }
        }
    }
}

/** Finds events by their name, place or notes, from a year ago until three years ahead. */
@Composable
fun FindEvent(view: CalendarView) {
    val kit = LocalKit.current
    var words by remember { mutableStateOf("") }
    /** Null while there is nothing to show yet. */
    var found by remember { mutableStateOf<List<Happening>?>(null) }
    val field = remember { FocusRequester() }
    val version = CalendarBox.version
    val today = CalendarBox.today
    LaunchedEffect(Unit) { field.requestFocus() }
    LaunchedEffect(words, version) {
        val ask = words.trim()
        if (ask.length < 2) return@LaunchedEffect Unit.also { found = null }
        delay(200) // Not for every letter.
        found = CalendarBox.visible(withContext(Dispatchers.IO) { CalendarBox.read(today.minusYears(1), today.plusYears(3), ask) })
    }
    Sheet("", view, {
        BasicTextField(
            words, { words = it }, Modifier.weight(1f).padding(start = 6.dp, end = 12.dp).focusRequester(field).semantics { contentDescription = "Search events" },
            singleLine = true, textStyle = TextStyle(Color(kit.text), 17.sp, fontFamily = figtree), cursorBrush = SolidColor(Color(kit.accent)),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            decorationBox = { text ->
                Box(Modifier.clip(RoundedCornerShape(26.dp)).background(Color(kit.card)).padding(horizontal = 20.dp).heightIn(min = 52.dp), Alignment.CenterStart) {
                    if (words.isEmpty()) Words("Search", 17, 22, 400, color = Color(kit.quiet))
                    text()
                }
            },
        )
    }) {
        val days = remember(found) { found?.let { byDay(it, LocalDate.MIN, null) } }
        if (days?.isEmpty() == true) Words("No events with that name", 15, 21, 400, Modifier.padding(28.dp, 14.dp).semantics { liveRegion = LiveRegionMode.Polite }, Color(kit.quiet))
        val list = rememberLazyListState()
        // What comes first is what is still to come.
        LaunchedEffect(days) { days?.indexOfFirst { it.first >= today }?.let { list.scrollToItem(if (it < 0) max(0, days.lastIndex) else it) } }
        LazyColumn(Modifier.weight(1f), list) { days(days.orEmpty(), today, view::open) { view.home(it) } }
    }
}
