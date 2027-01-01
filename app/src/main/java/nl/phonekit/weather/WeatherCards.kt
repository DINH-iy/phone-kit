package nl.phonekit

import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** White words. The quiet ones are a bit see-through. */
@Composable
fun Say(
    text: String, size: Float, weight: Int, modifier: Modifier = Modifier, quiet: Boolean = false, align: TextAlign = TextAlign.Start, lines: Int = Int.MAX_VALUE,
) = BasicText(
    text, modifier,
    TextStyle(if (quiet) QUIET else Color.White, size.sp, FontWeight(weight), fontFamily = figtree, lineHeight = (size * 1.3f).sp, textAlign = align),
    overflow = TextOverflow.Ellipsis, maxLines = lines,
)

/** How much bigger the words on the cards are than normal. Android makes big words grow less than small ones. */
@Composable
fun bigger() = with(LocalDensity.current) { 13.sp.toDp() / 13.dp }.coerceAtLeast(1f)

private val QUIET = Color(0xC2FFFFFF)
private val LINE = Color(0x2EFFFFFF)
/** A bit darker than what is behind it. */
private val SHADE = Color(0x1C00102E)

@Composable
private fun Block(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().rises().clip(RoundedCornerShape(26.dp)).background(SHADE), content = content)

/** All cards, from the next hours to when it was last asked. [t] is the time there. A tap on a day goes to [open]. */
@Composable
fun WeatherCards(
    r: Report, t: LocalDateTime, air: Air?, rain: android.graphics.Bitmap?, clock24: Boolean, spot: String?, open: (LocalDate) -> Unit,
) = Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp), Arrangement.spacedBy(10.dp)) {
    RainSoonCard(r, clock24, spot)
    val next = remember(r, t) { r.nextHours(24) }
    if (next.isNotEmpty()) HoursCard(remember(r, t, clock24) { WeatherTalk.soon(r, clock24) }, next, remember(r, t) { r.days.flatMap(::sun).filter { it.time > t } }, clock24)
    if (next.any { it.rain != null }) RainCard(next, clock24)
    val tips = remember(r, t, clock24) { WeatherTalk.tips(r, clock24) }
    if (tips.isNotEmpty()) TipsCard(tips)
    // The rest is below the screen, so it can wait until the screen is there.
    var rest by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(350); rest = true }
    if (!rest) return@Column
    DaysCard(r, t, open)
    air?.quality?.let { AirCard(it) }
    Tiles(r.current())
    SunCard(r, t.toLocalDate(), t, clock24)
    MoonCard(r, t.toLocalDate(), t, clock24)
    if (rain != null) MapCard(r, rain, spot, tips.firstOrNull()?.text.orEmpty())
    OutsideCard(r, t, air?.pollen)
    val c = LocalContext.current
    val asked = remember(r, clock24) {
        val date = DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), "dM"), Date(r.asked))
        "Updated $date, ${DateFormat.getTimeFormat(c).format(Date(r.asked))}"
    }
    Say(asked, 12.5f, 400, Modifier.fillMaxWidth().padding(16.dp, 8.dp, 16.dp, 18.dp), quiet = true, align = TextAlign.End)
}

/** The cards of one day, with its [hours]. Today starts at this hour, and other days in the morning. */
@Composable
fun DayCards(r: Report, d: Day, hours: List<Hour>, t: LocalDateTime, clock24: Boolean) = Column(
    Modifier.fillMaxWidth().padding(horizontal = 10.dp), Arrangement.spacedBy(10.dp),
) {
    val now = t.truncatedTo(ChronoUnit.HOURS).takeIf { it.toLocalDate() == d.date }
    val from = now ?: d.date.atTime(6, 0)
    val words = remember(r, d, t, clock24) { if (now != null) WeatherTalk.soon(r, clock24) else WeatherTalk.day(hours, clock24) }
    HoursCard(words, hours, remember(d) { sun(d) }, clock24, from, now)
    if (hours.any { it.rain != null }) RainCard(hours, clock24, from, now)
    var rest by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(350); rest = true }
    if (!rest) return@Column
    DayTiles(d, hours, clock24)
    SunCard(r, d.date, t, clock24)
    MoonCard(r, d.date, t, clock24)
    Spacer(Modifier.height(8.dp))
}

// ---- Hour by hour ----

/** An hour, or the sun that comes up or goes down in between. */
private class Slot(val time: LocalDateTime, val hour: Hour?, val up: Boolean = false)

/** Far to the north or south there are days that the sun doesn't come up, or doesn't go down. */
private fun Day.hasSun() = sunrise != null && sunset != null && Duration.between(sunrise, sunset).toMinutes() in 1..1438

private fun sun(d: Day) = if (d.hasSun()) listOf(Slot(d.sunrise!!, null, true), Slot(d.sunset!!, null)) else emptyList()

/** Columns this [wide] that you can move. It starts at column [first], and before that you see a bit of the one before it. */
@Composable
private fun startAt(first: Int, wide: Dp) = with(LocalDensity.current) { rememberScrollState(((first - .3f) * wide.toPx()).toInt().coerceAtLeast(0)) }

/** You first see the hours [from] this time, or the first ones. [now] is the hour it is now, if that is one of them. */
@Composable
private fun HoursCard(
    words: String, hours: List<Hour>, sun: List<Slot>, clock24: Boolean, from: LocalDateTime? = null, now: LocalDateTime? = null,
) {
    val draws = rememberEntrance(1300)
    Block(Modifier.watch(draws)) {
        val big = bigger()
        val wide = 54.dp * big
        val slots = remember(hours, sun) {
            val end = hours.lastOrNull()?.time
            (hours.map { Slot(it.time, it) } + sun.filter { end != null && it.time < end }).sortedBy { it.time }
        }
        val scroll = startAt(slots.indexOfFirst { from != null && it.time >= from }, wide)
        Say(words, 14.5f, 600, Modifier.padding(29.dp, 18.dp, 24.dp, 12.dp))
        Box(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(1.dp).background(LINE))
        Column(Modifier.padding(horizontal = 20.dp).fillMaxWidth().softEnd().horizontalScroll(scroll).padding(top = 15.dp, bottom = 16.dp)) {
            Row {
                for (s in slots) {
                    val h = s.hour
                    val time = if (h == null) s.time.exact(clock24) else if (s.time == now) "Now" else s.time.clock(clock24)
                    val what = if (s.up) "Sunrise" else "Sunset"
                    val spoken = if (h == null) "$time, $what"
                    else "$time, ${h.degrees} degrees, ${WeatherTalk.words(h)}" + h.chance?.let { ", $it percent chance of rain" }.orEmpty()
                    Column(Modifier.width(wide).clearAndSetSemantics { contentDescription = spoken }, horizontalAlignment = Alignment.CenterHorizontally) {
                        if (h != null && s.time == now) Say(time, 12f, 600, lines = 1) else Say(time, 12f, 400, quiet = true, lines = 1)
                        Spacer(Modifier.height(8.dp))
                        if (h != null) h.sky.Small(h.light, 25.dp) else SunEdge(s.up, 25.dp)
                        Spacer(Modifier.height(8.dp))
                        Box(Modifier.height(22.dp * big), Alignment.Center) { Say(if (h != null) "${h.degrees}°" else what, if (h != null) 15.5f else 12f, 600, lines = 1) }
                    }
                }
            }
            // First the part that you see, and then all of it.
            Degrees(slots, wide) { if (draws.part < 1) scroll.value + draws.part * scroll.viewportSize else Float.MAX_VALUE }
            Row(Modifier.padding(top = 14.dp).clearAndSetSemantics { }) {
                for (s in slots) Row(Modifier.width(wide), Arrangement.Center, Alignment.CenterVertically) {
                    s.hour?.chance?.let { Drop(it, 11.5.dp); Say("$it%", 12f, 400, Modifier.padding(start = 2.dp), quiet = true, lines = 1) }
                }
            }
        }
    }
}

/** What goes on at the right fades away there. */
private fun Modifier.softEnd() = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val from = 1 - 20.dp.toPx() / size.width
    drawRect(Brush.horizontalGradient(from to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
}

/** A line through all degrees, yellow as long as it is light. It is drawn up to [end]. */
@Composable
private fun Degrees(slots: List<Slot>, wide: Dp, end: () -> Float) = Canvas(Modifier.width(wide * slots.size).padding(top = 5.dp).height(38.dp)) {
    val all = slots.mapNotNull { it.hour?.degrees }
    val high = all.maxOrNull() ?: return@Canvas
    // Small changes stay small.
    val step = (size.height - 8.dp.toPx()) / (high - all.min()).coerceAtLeast(4)
    val points = slots.mapIndexedNotNull { i, s ->
        s.hour?.let { Offset((i + .5f) * wide.toPx(), 4.dp.toPx() + (high - it.degrees) * step) to it.light }
    }
    clipRect(-size.height, -size.height, end().coerceAtMost(size.width), 2 * size.height) {
        points.zipWithNext { (a, light), (b, _) ->
            val middle = (a.x + b.x) / 2
            val path = Path().apply { moveTo(a.x, a.y); cubicTo(middle, a.y, middle, b.y, b.x, b.y) }
            drawPath(path, if (light) SUN else Color(0xCCF3EBC8), style = Stroke(1.6f * density))
        }
        for ((p, _) in points) drawCircle(Color.White, 3.2f * density, p)
    }
}

/** See [HoursCard]. */
@Composable
private fun RainCard(hours: List<Hour>, clock24: Boolean, from: LocalDateTime? = null, now: LocalDateTime? = null) {
    val grows = rememberEntrance(1000)
    Block(Modifier.watch(grows)) {
        val big = bigger()
        val high = 80.dp
        val first = hours.indexOfFirst { from != null && it.time >= from }.coerceAtLeast(0)
        Row(Modifier.padding(top = 21.dp, bottom = 20.dp)) {
            Column(Modifier.width(34.dp * big.coerceAtMost(1.4f)).clearAndSetSemantics { }, horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(16.dp * big + 8.dp))
                Column(Modifier.height(high), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(6.dp))
                    Row { Drop(80, 9.dp); Drop(80, 11.dp) }
                    Spacer(Modifier.weight(1f))
                    Drop(80, 9.dp)
                    Spacer(Modifier.height(8.dp))
                }
                Say("mm", 11.5f, 600, Modifier.padding(top = 2.dp), lines = 1)
            }
            Row(Modifier.weight(1f).padding(end = 12.dp).horizontalScroll(startAt(first, 57.dp * big))) {
                hours.forEachIndexed { i, h ->
                    val rain = h.rain ?: 0.0
                    val time = if (h.time == now) "Now" else h.time.clock(clock24)
                    // One after the other, from the left of what you see.
                    val turn = (i - first).coerceIn(0, 6) * .08f
                    Column(
                        Modifier.width(57.dp * big).clearAndSetSemantics { contentDescription = "$time, ${WeatherTalk.millimetres(rain)} millimetres of rain" },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(Modifier.height(16.dp * big + 8.dp)) { if (h.time == now) Say(time, 11.5f, 600, lines = 1) else Say(time, 11.5f, 400, quiet = true, lines = 1) }
                        Canvas(Modifier.fillMaxWidth().height(high)) {
                            for (i in 0..3) drawRect(LINE, Offset(0f, (size.height - density) * i / 3), Size(size.width, density * .7f))
                            val grown = ((grows.part - turn) / .52f).coerceIn(0f, 1f)
                            if (rain > 0 && grown > 0) bar(rain, grown)
                        }
                        Say(WeatherTalk.millimetres(rain), 11.5f, 600, Modifier.padding(top = 2.dp), lines = 1)
                    }
                }
            }
        }
    }
}

/** Up to 2.5 mm fills half of the height: that is already a lot. All of it is for a downpour of 10 mm. [grown] is from 0 to 1. */
private fun DrawScope.bar(rain: Double, grown: Float) {
    val part = (.2 + .3 * (rain / 2.5).coerceAtMost(1.0) + .5 * ((rain - 2.5) / 7.5).coerceIn(0.0, 1.0)).toFloat()
    val top = size.height * (1 - part * grown)
    val wide = 41.dp.toPx()
    val left = (size.width - wide) / 2
    // The top is like water that moves a little.
    val water = Path().apply {
        moveTo(left, top + 1.5f * density)
        quadraticTo(left + wide * .25f, top - density, left + wide * .5f, top + .8f * density)
        quadraticTo(left + wide * .75f, top + 2 * density, left + wide, top)
    }
    val all = Path().apply { addPath(water); lineTo(left + wide, size.height); lineTo(left, size.height); close() }
    drawPath(all, Brush.verticalGradient(listOf(Color(0xE67FD4EA), Color(0x4D8CC4EC)), top, size.height))
    drawPath(water, Color(0xFF9DEBF5), style = Stroke(1.6f * density))
}

// ---- Tips ----

@Composable
private fun TipsCard(tips: List<Tip>) = Block {
    val pages = rememberPagerState { tips.size }
    HorizontalPager(pages, Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) { i ->
        val tip = tips[i]
        Row(
            Modifier.fillMaxWidth().heightIn(min = 98.dp).padding(29.dp, 16.dp, 27.dp, 8.dp)
                .clearAndSetSemantics { contentDescription = "${tip.title}, ${tip.text}, ${tip.value}. Tip ${i + 1} of ${tips.size}" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Labelled(tip.mark, tip.title)
                Say(tip.text, 14.5f, 600, Modifier.padding(top = 18.dp, end = 8.dp))
            }
            Say(tip.value, 21f, 600, lines = 1)
        }
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp).clearAndSetSemantics { }, Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally)) {
        repeat(tips.size) { Box(Modifier.size(7.dp).clip(CircleShape).background(Color.White.copy(alpha = if (it == pages.currentPage) 1f else .4f))) }
    }
}

/** A small drawing with quiet words after it. */
@Composable
private fun Labelled(mark: String, text: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Drawing(mark, Color(0xE6FFFFFF), 1.8f, Modifier.size(18.dp))
    Say(text, 12.5f, 400, Modifier.padding(start = 5.dp), quiet = true)
}

// ---- The coming days ----

@Composable
private fun DaysCard(r: Report, t: LocalDateTime, open: (LocalDate) -> Unit) = Block {
    val big = bigger()
    BoxWithConstraints(Modifier.padding(horizontal = if (big > 1.3f) 16.dp else 25.dp, vertical = 12.dp)) {
        val long = maxWidth / big >= 285.dp
        Column {
            val today = t.toLocalDate()
            for (d in r.week(today)) {
                val night = remember(r, d) { r.hours.filter { !it.light && it.time > d.date.atTime(12, 0) && it.time < d.date.plusDays(1).atTime(12, 0) } }
                val all = remember(r, d) { r.hoursOf(d.date) }
                val day = remember(all) { all.filter { it.light } }
                val name = when (d.date) {
                    today -> "Today"
                    today.minusDays(1) -> "Yesterday"
                    else -> if (long) d.date.long() else d.date.short()
                }
                DayLine(d, name, WeatherTalk.mostly(day) ?: d.sky, WeatherTalk.mostly(night) ?: d.sky, d.date < today, big, if (all.isEmpty()) null else ({ open(d.date) }))
            }
        }
    }
}

@Composable
private fun DayLine(d: Day, name: String, day: Sky, night: Sky, past: Boolean, big: Float, press: (() -> Unit)?) {
    val spoken = "$name, " + (if (past) "" else "${day.label}, at night ${night.label}, ") + "high ${d.high}, low ${d.low}" +
        d.rain?.takeIf { !past }?.let { ", $it percent chance of rain" }.orEmpty()
    val tap = if (press == null) Modifier else Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClickLabel = "Open this day", role = Role.Button, onClick = press)
    Box(Modifier.fillMaxWidth().then(tap).semantics { contentDescription = spoken }) {
        Row(Modifier.fillMaxWidth().heightIn(min = if (past) 38.dp else 48.dp).clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically) {
            Say(name, 15.5f, 600, Modifier.weight(1f), quiet = past, lines = 1)
            if (!past) {
                Row(Modifier.width(47.dp * big), verticalAlignment = Alignment.CenterVertically) {
                    d.rain?.let { Drop(it, 11.5.dp); Say("$it%", 12f, 400, Modifier.padding(start = 2.dp), quiet = true, lines = 1) }
                }
                day.Small(true, 26.dp, Modifier.padding(start = if (big > 1.3f) 0.dp else 9.dp))
                night.Small(false, 26.dp, Modifier.padding(start = if (big > 1.3f) 6.dp else 14.dp, end = 4.dp))
            }
            Say("${d.high}°", 15.5f, 600, Modifier.widthIn(min = 34.dp * big), past, TextAlign.End, 1)
            Say("${d.low}°", 15.5f, 600, Modifier.widthIn(min = 25.dp * big).padding(start = 5.dp), past, TextAlign.End, 1)
        }
    }
}

// ---- Air, and the things of now ----

@Composable
private fun AirCard(quality: Int) {
    val grows = rememberEntrance()
    Block(Modifier.watch(grows)) {
        val words = WeatherTalk.air(quality)
        Column(
            Modifier.fillMaxWidth().padding(vertical = 17.dp).clearAndSetSemantics { contentDescription = "Air quality, $words, $quality" },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Say("Air quality", 12.5f, 400, quiet = true)
            Say("$words ($quality)", 18.5f, 600, Modifier.padding(top = 1.dp, bottom = 6.dp))
            Canvas(Modifier.size(205.dp, 11.dp)) {
                val round = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
                drawRoundRect(Color(0x4DFFFFFF), cornerRadius = round)
                val colour = when {
                    quality <= 50 -> Color(0xFF1FDB2B)
                    quality <= 100 -> Color(0xFFFFD93B)
                    quality <= 150 -> Color(0xFFFF9A3C)
                    quality <= 200 -> Color(0xFFF0483E)
                    else -> Color(0xFFA04BC8)
                }
                drawRoundRect(colour, size = Size(size.width * ((quality / 200f).coerceAtMost(1f) * grows.part).coerceAtLeast(.08f), size.height), cornerRadius = round)
            }
        }
    }
}

@Composable
private fun Tiles(h: Hour) = Board(
    listOfNotNull<@Composable (Modifier) -> Unit>(
        h.uv?.let { uv -> { Tile(Marks.SUN, "UV index", WeatherTalk.uv(uv), it) } },
        h.humidity?.let { v -> { Tile(Marks.HUMID, "Humidity", "$v%", it) } },
        h.wind?.let { v ->
            { Tile(Marks.WIND, "Wind", "$v km/h", it, more = h.side()) { WindArrow(h) } }
        },
        h.dew?.let { v -> { Tile(Marks.DEW, "Dew point", "$v°", it) } },
        h.pressure?.let { v -> { Tile(Marks.PRESSURE, "Pressure", String.format(Locale.ENGLISH, "%.1f mb", v), it) } },
        h.visibility?.let { v -> { Tile(Marks.EYE, "Visibility", WeatherTalk.distance(v), it) } },
    ),
)

/** The numbers of a whole day. What isn't known is left out. */
@Composable
private fun DayTiles(d: Day, hours: List<Hour>, clock24: Boolean) {
    val feels = hours.mapNotNull { it.feels }
    val gusts = hours.mapNotNull { it.gusts }.maxOrNull()
    val wet = if (hours.any { it.sky == Sky.SNOW }) "Rain and snow" else "Rain"
    val chance = d.rain?.takeIf { hours.any { h -> h.chance != null } }
    Board(
        listOfNotNull<@Composable (Modifier) -> Unit>(
            hours.mapNotNull { it.rain }.takeIf { it.isNotEmpty() }?.sum()?.let { all ->
                { Tile(Marks.UMBRELLA, wet, if (all < .05) "0 mm" else "${WeatherTalk.millimetres(all)} mm", it, chance?.let { "$it% chance" }) }
            },
            hours.filter { it.uv != null }.maxByOrNull { it.uv!! }?.let { h ->
                { Tile(Marks.SUN, "UV index", WeatherTalk.uv(h.uv!!), it, if (h.uv >= 1) "Highest at ${h.time.clock(clock24)}" else null) }
            },
            hours.filter { it.wind != null }.maxByOrNull { it.wind!! }?.let { h ->
                { Tile(Marks.WIND, "Strongest wind", "${h.wind} km/h", it, gusts?.let { "Gusts $it\u00A0km/\u2060h" }, h.side()) { WindArrow(h) } }
            },
            feels.minOrNull()?.let { low -> { Tile(Marks.WARMTH, "Feels like", if (feels.max() == low) "$low°" else "$low° to ${feels.max()}°", it) } },
            hours.mapNotNull { it.humidity }.takeIf { it.isNotEmpty() }?.average()?.let { v -> { Tile(Marks.HUMID, "Humidity", "${v.roundToInt()}%", it) } },
            hours.mapNotNull { it.pressure }.takeIf { it.isNotEmpty() }?.average()?.let { v -> { Tile(Marks.PRESSURE, "Pressure", "${v.roundToInt()} mb", it) } },
            hours.filter { it.visibility != null }.minByOrNull { it.visibility!! }?.let { h ->
                { Tile(Marks.EYE, "Lowest visibility", WeatherTalk.distance(h.visibility!!), it, if (h.visibility < 20_000) "Around ${h.time.clock(clock24)}" else null) }
            },
        ),
    )
}

private fun Hour.side() = from?.let { ", from the ${SIDES[(it / 45f).roundToInt() % 8]}" }.orEmpty()

/** It points to where the wind goes. */
@Composable
private fun WindArrow(h: Hour) {
    h.from?.let { Drawing(Marks.ARROW, Color.White, 2.2f, Modifier.padding(start = 3.dp, end = 5.dp).size(23.dp).rotate(it + 180f)) }
}

/** Two next to each other. */
@Composable
private fun Board(tiles: List<@Composable (Modifier) -> Unit>) {
    for (two in tiles.chunked(2)) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
        for (tile in two) tile(Modifier.weight(1f).fillMaxHeight())
    }
}

private val SIDES = listOf("north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest")

/** [under] is a quiet line below it. [more] is only spoken. */
@Composable
private fun Tile(
    mark: String, label: String, value: String, modifier: Modifier, under: String? = null, more: String = "", before: @Composable () -> Unit = {},
) =
    Block(modifier.heightIn(min = 95.dp).clearAndSetSemantics { contentDescription = "$label, $value$more" + under?.let { ", $it" }.orEmpty() }) {
        Column(Modifier.padding(23.dp, 16.dp, 14.dp, 14.dp)) {
            Labelled(mark, label)
            Row(Modifier.padding(top = 13.dp), verticalAlignment = Alignment.CenterVertically) { before(); Say(value, 18.5f, 600) }
            under?.let { Say(it, 12.5f, 400, Modifier.padding(top = 2.dp), quiet = true) }
        }
    }

// ---- Sun and moon ----

/** The way of the sun, or in the [night] that of the moon, from one time to the other. */
private class SunWay(val from: LocalDateTime, val to: LocalDateTime, val night: Boolean) {
    /** How far it is at [t]. Less than 0 or more than 1 is not on the way. */
    fun part(t: LocalDateTime) = Duration.between(from, t).seconds / Duration.between(from, to).seconds.toFloat()
}

/** Today it is the night when the sun isn't there. Null on a day without sunrise or sunset. */
private fun way(r: Report, date: LocalDate, t: LocalDateTime): SunWay? {
    val day = r.days.find { it.date == date }?.takeIf { it.hasSun() }
    val up = day?.sunrise ?: return null
    val down = day.sunset ?: return null
    if (t.toLocalDate() != date || t >= up && t < down) return SunWay(up, down, false)
    fun near(days: Long) = r.days.find { it.date == date.plusDays(days) }
    return if (t >= down) SunWay(down, near(1)?.sunrise?.takeIf { it > down } ?: up.plusDays(1), true)
    else SunWay(near(-1)?.sunset?.takeIf { it < up } ?: down.minusDays(1), up, true)
}

@Composable
private fun SunCard(r: Report, date: LocalDate, t: LocalDateTime, clock24: Boolean) {
    val travels = rememberEntrance(1400)
    Block(Modifier.watch(travels)) {
        val today = date == t.toLocalDate()
        val way = remember(r, date, t) { way(r, date, t) }
        if (way == null) {
            val still = if (today) r.current().light else r.hoursOf(date).any { it.light }
            return@Block Say(
                "The sun ${if (still) "doesn't go down" else "doesn't come up"} ${if (today) "today" else "on this day"}", 14.5f, 600,
                Modifier.fillMaxWidth().padding(24.dp, 34.dp), align = TextAlign.Center,
            )
        }
        val done = way.part(t)
        val phase = remember(r, t) { Moon.phase(t, r.offset) }
        Canvas(Modifier.fillMaxWidth().padding(top = 28.dp).height(86.dp).clearAndSetSemantics { }) {
            val wide = 114.dp.toPx()
            val high = size.height - density
            val at = Offset(center.x - wide, 0f)
            val all = Size(2 * wide, 2 * high)
            drawLine(Color(0x8CFFFFFF), Offset(center.x - 143.dp.toPx(), high), Offset(center.x + 143.dp.toPx(), high), density)
            // It comes from the start of its way.
            val here = done.coerceIn(0f, 1f) * travels.part
            val part = if (today) here * 180 else 0f
            drawArc(Color(0x80FFFFFF), 180 + part, 180 - part, false, at, all, style = Stroke(1.2f * density))
            drawArc(if (way.night) MOONLIGHT else SUN, 180f, part, false, at, all, style = Stroke(1.6f * density))
            if (!today) return@Canvas
            val place = Offset(center.x - wide * cos(PI * here).toFloat(), high - high * sin(PI * here).toFloat())
            if (way.night) {
                drawCircle(MOONLIGHT.copy(alpha = .16f), 15.dp.toPx(), place)
                drawCircle(Color(0xFF37476B), 11.dp.toPx(), place) // So the line doesn't show through the dark side.
                moon(phase, r.lat < 0, place, 11.dp.toPx())
            } else {
                drawCircle(SUN.copy(alpha = .45f), 12.dp.toPx(), place)
                drawCircle(SUN, 9.5f.dp.toPx(), place)
            }
        }
        Row(Modifier.align(Alignment.CenterHorizontally).padding(4.dp, 7.dp, 4.dp, 18.dp).widthIn(max = SPREAD).fillMaxWidth(), Arrangement.SpaceBetween) {
            Moment(if (way.night) "Sunset" else "Sunrise", way.from.exact(clock24))
            Moment(if (way.night) "Sunrise" else "Sunset", way.to.exact(clock24))
        }
    }
}

/** From the left of the sunrise to the right of the sunset. */
private val SPREAD = 333.dp

@Composable
private fun Moment(label: String, time: String) =
    Column(Modifier.widthIn(min = 100.dp).clearAndSetSemantics { contentDescription = "$label, $time" }, horizontalAlignment = Alignment.CenterHorizontally) {
        Say(label, 12.5f, 400, quiet = true, align = TextAlign.Center)
        Say(time, 19f, 600, Modifier.padding(top = 2.dp), lines = 1)
    }

@Composable
private fun MoonCard(r: Report, date: LocalDate, t: LocalDateTime, clock24: Boolean) = Block {
    val today = date == t.toLocalDate()
    val (rise, set, phase) = remember(r, date, t) {
        Triple(
            Moon.next(date, r.offset, r.lat, r.lon, true), Moon.next(date, r.offset, r.lat, r.lon, false),
            Moon.phase(if (today) t else date.atTime(12, 0), r.offset),
        )
    }
    val after = if (today) "tomorrow" else "next day"
    @Composable
    fun one(label: String, at: LocalDateTime?) = Moment(if (at != null && at.toLocalDate() > date) "$label\n$after" else label, at?.exact(clock24) ?: "None")
    Row(
        Modifier.align(Alignment.CenterHorizontally).padding(4.dp, 32.dp, 4.dp, 0.dp).widthIn(max = SPREAD).fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        one("Moonrise", rise)
        MoonDrawing(phase, r.lat < 0, Modifier.size(70.dp))
        one("Moonset", set)
    }
    Say(Moon.name(phase), 12.5f, 500, Modifier.fillMaxWidth().padding(16.dp, 10.dp, 16.dp, 17.dp), align = TextAlign.Center)
}

// ---- The map, and going outside ----

@Composable
private fun MapCard(r: Report, rain: android.graphics.Bitmap, spot: String?, text: String) = Block {
    val from = LocalView.current
    val here = remember { arrayOf(Rect.Zero) }
    val c = LocalContext.current
    val dp = LocalDensity.current.density
    Say("Radar and maps", 14.5f, 500, Modifier.padding(25.dp, 14.dp, 25.dp, 10.dp), quiet = true)
    BoxWithConstraints(Modifier.padding(horizontal = 24.dp).fillMaxWidth().aspectRatio(342f / 192).clip(RoundedCornerShape(14.dp)).background(Color(0xFFA9CBEF))
        .onGloballyPositioned { here[0] = it.boundsInWindow() }.clickable(role = Role.Button, onClickLabel = "Open the map") { RainActivity.open(from, here[0], true, spot) }) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val map by produceState<ImageBitmap?>(null, r, rain, w) {
            value = withContext(Dispatchers.Default) { WeatherMap.paint(c, r, rain, w, h, dp).asImageBitmap() }
        }
        map?.let { Image(it, "Map with the rain around ${r.place}", Modifier.fillMaxSize()) }
        Box(
            // Only the words themselves: a tap anywhere else opens the map.
            Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp)
                .clickable(null, null, role = Role.Button) { runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(WeatherMap.CREDIT))) } },
            Alignment.BottomCenter,
        ) {
            BasicText(
                "Weather data by RainViewer", Modifier.clip(CircleShape).background(Color(0xB3FFFFFF)).padding(8.dp, 1.dp),
                TextStyle(Color(0xFF2E2E2E), 10.sp, FontWeight(500), fontFamily = figtree), maxLines = 1,
            )
        }
    }
    Say(text, 13.5f, 500, Modifier.padding(29.dp, 9.dp, 25.dp, 15.dp))
}

@Composable
private fun OutsideCard(r: Report, t: LocalDateTime, pollen: Double?) = Block {
    Column(Modifier.padding(27.dp, 17.dp, 29.dp, 17.dp)) {
        if (pollen != null) Outside(Marks.POLLEN, "Pollen", WeatherTalk.pollen(pollen))
        Outside(Marks.RUNNING, "Running", remember(r, t) { WeatherTalk.running(r) })
        Outside(Marks.CAR, "Driving difficulty", remember(r, t) { WeatherTalk.driving(r) })
    }
}

@Composable
private fun Outside(mark: String, label: String, value: String) = Row(
    Modifier.fillMaxWidth().heightIn(min = 34.dp).clearAndSetSemantics { contentDescription = "$label, $value" }, verticalAlignment = Alignment.CenterVertically,
) {
    Drawing(mark, Color.White, 1.9f, Modifier.size(23.dp))
    Say(label, 14.5f, 500, Modifier.weight(1f).padding(horizontal = 12.dp))
    Say(value, 14.5f, 600)
}
