package nl.phonekit

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** This far down the drawings at the top are gone. */
val FADED = 185.dp

/** Gets fainter from 0 to 1. */
fun Modifier.fades(part: () -> Float) = graphicsLayer {
    compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
    alpha = 1 - part().coerceIn(0f, 1f)
}

/** The days in a row at the top. The light moves along while you swipe to another day. */
@Composable
fun Tabs(days: List<Day>, like: List<Hour>, pager: PagerState, today: LocalDate, pick: (Int) -> Unit) =
    BoxWithConstraints(Modifier.padding(horizontal = 8.dp).fillMaxWidth()) {
        val chosen = pager.currentPage
        // As many as fit, and with big letters you can move them.
        val wide = (maxWidth / days.size).coerceAtMost(64.dp).coerceAtLeast(46.dp * bigger())
        val px = with(LocalDensity.current) { wide.toPx() }
        val scroll = rememberScrollState()
        var first by remember { mutableStateOf(true) }
        val middle = constraints.maxWidth / 2
        LaunchedEffect(chosen, px) {
            val to = (px * (chosen + .5f) - middle).toInt().coerceAtLeast(0)
            if (first) scroll.scrollTo(to) else scroll.animateScrollTo(to)
            first = false
        }
        Row(
            Modifier.horizontalScroll(scroll)
                .drawBehind { drawRoundRect(Color(0x33FFFFFF), Offset((pager.currentPage + pager.currentPageOffsetFraction) * px, 0f), Size(px, size.height), CornerRadius(18.dp.toPx())) }
                .selectableGroup(),
        ) {
            days.forEachIndexed { i, d ->
                val name = if (d.date == today) "Today" else d.date.short()
                val spoken = (if (d.date == today) "Today" else if (d.date < today) "Yesterday" else d.date.long()) + ", ${WeatherTalk.words(like[i])}, high ${d.high}"
                Box(
                    Modifier.width(wide).clip(RoundedCornerShape(18.dp)).selectable(i == chosen, role = Role.Tab) { pick(i) }
                        .semantics { contentDescription = spoken }.padding(vertical = 9.dp),
                ) {
                    Column(Modifier.fillMaxWidth().clearAndSetSemantics { }, Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally) {
                        Say(name, 12.5f, if (i == chosen) 600 else 500, quiet = i != chosen, lines = 1)
                        like[i].sky.Small(like[i].light, 24.dp)
                        Say("${d.high}°", 14f, 600, quiet = i != chosen, lines = 1)
                    }
                }
            }
        }
    }

/** All about one day that isn't today. */
@Composable
fun OneDay(r: Report, d: Day, like: Hour, t: LocalDateTime, clock24: Boolean, scroll: ScrollState, awake: Boolean) =
    Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
        // For a day that has been it doesn't matter any more how likely the rain was.
        val hours = remember(r, d) { r.hoursOf(d.date).let { all -> if (d.date < t.toLocalDate()) all.map { it.copy(chance = null) } else all } }
        val words = WeatherTalk.words(like)
        val date = remember(d) { DATE.format(d.date) }
        val short = remember(hours, d) {
            Short(
                like.feels,
                if (d.date >= t.toLocalDate()) d.rain?.let { "$it%" } else hours.sumOf { it.rain ?: 0.0 }.let { String.format(Locale.ENGLISH, "%.1f mm", it) },
                hours.mapNotNull { it.wind }.maxOrNull(),
            )
        }
        Box(Modifier.fillMaxWidth().heightIn(min = 246.dp).graphicsLayer { alpha = 1 - (scroll.value / FADED.toPx()).coerceIn(0f, 1f) }) {
            Column(
                Modifier.padding(start = 32.dp, end = 128.dp)
                    .clearAndSetSemantics { contentDescription = "$date, $words, high ${d.high}, low ${d.low}${short.spoken()}"; heading() },
            ) {
                Say(date, 16.5f, 500, Modifier.padding(top = 16.dp), quiet = true)
                Row(Modifier.padding(top = 2.dp)) {
                    Say("${d.high}°", 86f, 400, Modifier.alignByBaseline(), lines = 1)
                    Say("${d.low}°", 37f, 400, Modifier.alignByBaseline().padding(start = 10.dp), quiet = true, lines = 1)
                }
                Say(words, 21f, 600)
                if (short.feels != null) Say("Feels like ${short.feels}°", 17f, 500, Modifier.padding(top = 4.dp))
                ShortLine(short, Modifier.padding(top = 9.dp, bottom = 20.dp))
            }
            Box(Modifier.align(Alignment.TopEnd).padding(end = 88.dp).size(56.dp), Alignment.Center) {
                if (like.light && like.sky == Sky.CLEAR) Sun(Modifier.size(56.dp)) else like.sky.Small(like.light, 48.dp)
            }
            Dressed(like, r.lat < 0, awake, 196.dp, Modifier.align(Alignment.TopEnd).padding(top = 34.dp, end = 13.dp))
        }
        DayCards(r, d, hours, t, clock24)
    }

/** The rest of the day in a few numbers. [rain] is how likely it is, or how much there was. [wind] is in km/h. */
class Short(val feels: Int?, val rain: String?, val wind: Int?) {
    fun spoken() = feels?.let { ", feels like $it" }.orEmpty() + rain?.let { ", rain $it" }.orEmpty() + wind?.let { ", wind $it kilometres per hour" }.orEmpty()
}

/** The rain and the wind, next to each other. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShortLine(s: Short, modifier: Modifier) = FlowRow(modifier, Arrangement.spacedBy(16.dp), Arrangement.spacedBy(4.dp)) {
    for ((mark, text) in listOf(Marks.UMBRELLA to s.rain, Marks.WIND to s.wind?.let { "$it km/h" })) if (text != null) Row(verticalAlignment = Alignment.CenterVertically) {
        Drawing(mark, Color.White, 1.9f, Modifier.size(22.dp))
        Say(text, 17f, 600, Modifier.padding(start = 7.dp), lines = 1)
    }
}

private val DATE = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
