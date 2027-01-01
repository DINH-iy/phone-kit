package nl.phonekit

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit.DAYS
import java.time.temporal.IsoFields
import java.time.temporal.TemporalAdjusters
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Colours that only the calendar uses, next to the ones in [Kit]. */
val Kit.paper get() = Color(if (dark) 0xFF000000 else 0xFFFFFFFF)
val Kit.red get() = Color(if (dark) 0xFFF0524F else 0xFFD32F2F)
val Kit.hair get() = Color(if (dark) 0xFF454545 else 0xFFCDCDCD)

val LocalDate.sunday get() = dayOfWeek == DayOfWeek.SUNDAY

/** The first day of the week that this day is in. */
fun LocalDate.weekStart(sundayFirst: Boolean): LocalDate = with(TemporalAdjusters.previousOrSame(if (sundayFirst) DayOfWeek.SUNDAY else DayOfWeek.MONDAY))

/** The number as people use it in Europe: week 1 has the first Thursday. */
fun LocalDate.weekNumber() = with(TemporalAdjusters.nextOrSame(DayOfWeek.THURSDAY)).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)

fun YearMonth.weeks(sundayFirst: Boolean) = (DAYS.between(atDay(1).weekStart(sundayFirst), atEndOfMonth()) / 7).toInt() + 1

/** An event in one week, from column [from] up to and including [to]. [lane] counts from the top. */
class Bar(val event: Happening, val from: Int, val to: Int, val lane: Int)

/** Gives each event of the week a place of its own. The long ones come first, so they make one straight bar. */
fun lanes(start: LocalDate, all: List<Happening>, columns: Int = 7): List<Bar> {
    val end = start.plusDays(columns - 1L)
    val taken = ArrayList<BooleanArray>()
    return all.filter { it.first <= end && it.last >= start }.sortedWith(BY_LENGTH).map { h ->
        val from = max(0, DAYS.between(start, h.first)).toInt()
        val to = min(columns - 1L, DAYS.between(start, h.last)).toInt()
        val free = taken.indexOfFirst { lane -> (from..to).none { lane[it] } }
        val lane = if (free >= 0) free else taken.size.also { taken += BooleanArray(columns) }
        for (d in from..to) taken[lane][d] = true
        Bar(h, from, to, lane)
    }
}

private val BY_LENGTH = compareByDescending<Happening> { it.long }.thenBy { if (it.long) it.first else null }.thenByDescending { if (it.long) it.last else null }
    .thenByDescending { it.allDay }.thenBy { it.begin }.thenBy { it.title }

/** Where the columns of a month are. */
class Columns(wide: Dp, numbers: Boolean) {
    val start = if (numbers) 24.dp else 6.dp
    val day = (wide - start - 6.dp) / 7
}

@Composable
fun WeekLetters(columns: Columns, modifier: Modifier = Modifier, size: Int = 12) {
    val kit = LocalKit.current
    Row(modifier.fillMaxWidth().padding(start = columns.start, end = 6.dp).clearAndSetSemantics { }) {
        val first = if (CalendarBox.choices.sundayFirst) DayOfWeek.SUNDAY else DayOfWeek.MONDAY
        for (i in 0..6L) first.plus(i).let { d ->
            Words(d.name.take(1), size, size + 4, 600, Modifier.weight(1f), if (d == DayOfWeek.SUNDAY) kit.red else Color(kit.quiet), TextAlign.Center)
        }
    }
}

/** An event as it is drawn, both as a thin bar and with its name. Sizes are in pixels. */
private class Block(
    val x: Float, val wide: Float, val thinY: Float, val fullY: Float, val fullHigh: Float,
    val color: Color, val faint: Float, val text: TextLayoutResult, val middle: Boolean, val thin: Boolean, val full: Boolean,
)
private class More(val middle: Float, val y: Float, val text: TextLayoutResult)
private class Week(val blocks: List<Block>, val more: List<More>)

/**
 * One month. [open] goes from 0, where every event is a thin bar and a week is [thin] high, to 1, where they have their
 * names and the whole month is [high]. In between everything moves along, so only the drawing has to be done again.
 */
@Composable
fun MonthGrid(month: YearMonth, thin: Dp, high: Dp, chosen: LocalDate?, open: () -> Float, modifier: Modifier = Modifier, press: (LocalDate) -> Unit) {
    val kit = LocalKit.current
    val choices = CalendarBox.choices
    val version = CalendarBox.version
    val today = CalendarBox.today
    LaunchedEffect(month) { CalendarBox.need(month) }
    val first = month.atDay(1).weekStart(choices.sundayFirst)
    val weeks = month.weeks(choices.sundayFirst)
    val bars = remember(month, version, first) { CalendarBox.month(month).let { all -> List(weeks) { lanes(first.plusWeeks(it.toLong()), all) } } }
    val report = if (choices.weather) WeatherBox.report else null
    val skies = remember(report, today) { report?.days.orEmpty().filter { it.date >= today }.associateBy { it.date } }
    val measure = rememberTextMeasurer(0)
    // The squares can't grow along with big letters. The list of the day does.
    val real = LocalDensity.current
    val density = Density(real.density, real.fontScale.coerceAtMost(1.25f))
    BoxWithConstraints(modifier) {
        val columns = Columns(maxWidth, choices.numbers)
        val day = with(density) { columns.day.toPx() }
        val left = with(density) { columns.start.toPx() }
        val full = with(density) { high.toPx() } / weeks
        val thinHigh = with(density) { thin.toPx() }
        val ink = remember(density, kit) { Ink(density, kit, measure) }
        val numbers = remember(first, weeks, ink) { List(weeks * 7) { ink.number(first.plusDays(it.toLong()).dayOfMonth.toString()) } }
        val weekNumbers = remember(first, weeks, ink, choices.numbers) { if (choices.numbers) List(weeks) { ink.small(first.plusWeeks(it.toLong()).weekNumber().toString()) } else emptyList() }
        val drawn = remember(bars, ink, day, full, thinHigh, skies) {
            bars.mapIndexed { w, list ->
                val start = first.plusWeeks(w.toLong())
                ink.week(list, left, day, full, thinHigh, BooleanArray(7) { start.plusDays(it.toLong()) in skies }) { from, to ->
                    (from..to).none { YearMonth.from(start.plusDays(it.toLong())) == month }
                }
            }
        }
        val line = kit.hair
        val text = Color(kit.text)
        val quiet = Color(kit.quiet)
        Layout({
            for (i in 0 until weeks * 7) {
                val d = first.plusDays(i.toLong())
                val spoken = remember(d, version, today) { spoken(d, month, today) }
                Box(
                    Modifier.spot(Spots.DAY + d).clickable(null, null, role = Role.Button) { press(d) }.semantics { contentDescription = spoken; selected = d == chosen },
                    Alignment.TopCenter,
                ) {
                    skies[d]?.let { sky ->
                        SkyDrawing(
                            sky.sky, true, kit.cloud, SKY, false,
                            Modifier.padding(top = NUMBER).graphicsLayer { alpha = open() * if (YearMonth.from(d) == month) 1f else FAINT }, !kit.dark,
                        )
                    }
                }
            }
        }, Modifier.drawBehind {
            val o = open()
            val row = thinHigh + (full - thinHigh) * o
            val hair = density.density
            if (o < 1) drawLine(line, Offset(left - 2 * hair, 0f), Offset(left - 2 * hair, row * weeks), hair, alpha = 1 - o)
            for (w in 0 until weeks) {
                val top = w * row
                if (o > 0) drawLine(line, Offset(left - 2 * hair, top), Offset(size.width - 4 * hair, top), hair, alpha = o)
                weekNumbers.getOrNull(w)?.let { drawText(it, quiet, Offset((left - 3 * hair - it.size.width) / 2, top + 7 * hair)) }
                for (i in 0..6) {
                    val d = first.plusDays(w * 7L + i)
                    val number = numbers[w * 7 + i]
                    val x = left + i * day
                    val inside = YearMonth.from(d) == month
                    if (d == chosen) drawRoundRect(quiet, Offset(x + hair / 2, top + hair), Size(day - hair, row - 2 * hair), CornerRadius(6 * hair), Stroke(hair), alpha = .75f)
                    val middle = top + 14 * hair
                    if (d == today) {
                        val wide = max(number.size.width + 8 * hair, 22 * hair)
                        drawRoundRect(text, Offset(x + (day - wide) / 2, middle - 10.5f * hair), Size(wide, 21 * hair), CornerRadius(6 * hair), alpha = if (inside) 1f else FAINT)
                    }
                    val color = if (d == today) kit.paper else if (d.sunday) kit.red else text
                    drawText(number, color, Offset(x + (day - number.size.width) / 2, middle - number.size.height / 2f), if (inside || d == today) 1f else FAINT)
                }
                drawn[w].blocks.forEach { draw(it, top, o, ink) }
                if (o > .5f) drawn[w].more.forEach { drawText(it.text, quiet, Offset(it.middle - it.text.size.width / 2, top + it.y), (o - .5f) * 2) }
            }
        }) { children, limits ->
            val row = thinHigh + (full - thinHigh) * open()
            val places = children.map { it.measure(Constraints.fixed(day.toInt(), row.toInt())) }
            layout(limits.maxWidth, limits.maxHeight) { places.forEachIndexed { i, p -> p.place((left + i % 7 * day).toInt(), (i / 7 * row).toInt()) } }
        }
    }
}

private fun DrawScope.draw(b: Block, top: Float, open: Float, ink: Ink) {
    // What only fits in one of the two fades in or out.
    val there = (if (b.thin) 1 - open else 0f) + if (b.full) open else 0f
    if (there <= 0f) return
    val thin = ink.thin
    val y = top + if (!b.thin) b.fullY else if (!b.full) b.thinY else b.thinY + (b.fullY - b.thinY) * open
    val high = if (!b.thin) b.fullHigh else if (!b.full) thin else thin + (b.fullHigh - thin) * open
    drawRoundRect(b.color, Offset(b.x, y), Size(b.wide, high), CornerRadius(min(high / 2, ink.round)), alpha = there * b.faint)
    if (open <= .4f || !b.full) return
    clipRect(b.x, y, b.x + b.wide, y + high) {
        val x = if (b.middle) max(ink.edge, (b.wide - b.text.size.width) / 2) else ink.edge
        drawText(b.text, if (b.faint < 1) ink.faint else Color.White, Offset(b.x + x, y + ink.above), (open - .4f) / .6f * if (b.faint < 1) .6f else 1f)
    }
}

/** Words and sizes in a month. */
private class Ink(private val density: Density, kit: Kit, private val measure: TextMeasurer) {
    private val dp = density.density
    /** For a name on a pale block. */
    val faint = Color(kit.text)
    val thin = 4 * dp
    val round = 3.5f * dp
    val edge = 2 * dp
    val above = 1 * dp
    private val gap = 2 * dp
    private val name = TextStyle(Color.White, 10.5.sp, FontWeight(500), fontFamily = figtree, lineHeight = 13.sp)
    private val number = TextStyle(Color(kit.text), 14.sp, FontWeight(600), fontFamily = figtree)
    private val small = TextStyle(Color(kit.quiet), 10.sp, FontWeight(400), fontFamily = figtree)

    fun number(t: String) = measure.measure(t, number, density = density)
    fun small(t: String) = measure.measure(t, small, density = density)
    private fun name(t: String, wide: Float, lines: Int) = measure.measure(
        t, name, TextOverflow.Clip, softWrap = lines > 1, maxLines = lines, density = density,
        constraints = if (lines > 1) Constraints(maxWidth = max(1, wide.toInt())) else Constraints(),
    )
    /** How high an event with one line is. */
    private val one = small("0").size.height.coerceAtLeast(name("Ag", 0f, 1).size.height) + 2 * above
    private val two = name("A\nA", 1000f, 2).size.height + 2 * above

    /** Puts everything of one week in its place, a week with names being [full] pixels high and one with bars [thinHigh]. */
    fun week(list: List<Bar>, left: Float, day: Float, full: Float, thinHigh: Float, skies: BooleanArray, outside: (Int, Int) -> Boolean): Week {
        val top = NUMBER.value * dp
        val used = FloatArray(7) { top + if (skies[it]) (SKY.value + 1) * dp else 0f }
        val hidden = IntArray(7)
        val thinLanes = floor((thinHigh - top - dp) / (thin + gap)).toInt().coerceAtLeast(if (thinHigh >= top) 1 else 0)
        val thinTop = min(top, thinHigh - thin)
        val blocks = list.sortedBy { it.lane }.map { b ->
            val days = b.from..b.to
            val y = days.maxOf { used[it] }
            // Everything that still has to come under it, each with one line.
            val rest = days.maxOf { d -> list.count { it.lane > b.lane && d in it.from..it.to } }
            fun fits(high: Float, others: Int) = y + (high + gap) + others * (one + gap) <= full
            val wide = (b.to - b.from + 1) * day - 2 * dp
            val single = b.from == b.to && !b.event.long
            // When not everything fits, the last line says how many more there are.
            val there = days.all { hidden[it] == 0 } && (fits(one, 0) && rest == 0 || fits(one, 1))
            var text = name(b.event.title, wide - 2 * edge, 1)
            var high = one
            if (there && single && text.size.width > wide - 2 * edge && fits(two, rest) && list.none { it.lane > b.lane && it.from != it.to && b.from in it.from..it.to }) {
                text = name(b.event.title, wide - 2 * edge, 2)
                high = two
            }
            if (there) for (d in days) used[d] = y + high + gap else for (d in days) hidden[d]++
            Block(
                left + b.from * day + dp, wide, thinTop + b.lane * (thin + gap), y, high, Color(b.event.colour), if (outside(b.from, b.to)) FAINT else 1f,
                text, !single, b.lane < thinLanes, there,
            )
        }
        val more = (0..6).filter { hidden[it] > 0 }.map { More(left + (it + .5f) * day, min(used[it], full - one), small("+${hidden[it]}")) }
        return Week(blocks, more)
    }
}

/** For TalkBack: the day and what is on it. */
private fun spoken(d: LocalDate, month: YearMonth, today: LocalDate): String {
    val all = CalendarBox.on(d, month)
    val names = all.take(4).joinToString { it.title }
    return d.whole() + (if (d == today) ", today" else "") + when (all.size) {
        0 -> ""
        1 -> ", $names"
        else -> ", ${all.size} events: $names"
    }
}

/** How far under the top of a day its events start. */
private val NUMBER = 27.dp
private val SKY = 14.dp
/** For the days of another month. */
private const val FAINT = .38f
