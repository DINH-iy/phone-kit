package nl.phonekit

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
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

/** One of the days on the screen. Each time you choose one it starts at the top. */
private class Chosen(val date: LocalDate, val scroll: ScrollState = ScrollState(0))

/** All about one day, over the weather screen. The other days are in a row at the top. */
@Composable
fun DayPage(view: WeatherView, r: Report, date: LocalDate) {
    val t = remember(r, view.time) { r.localTime() }
    val today = t.toLocalDate()
    val days = remember(r, today) { r.week(today).filter { r.hoursOf(it.date).isNotEmpty() } }
    val like = remember(days) { days.map { WeatherTalk.typical(it, r.hoursOf(it.date)) } }
    val at = days.indexOfFirst { it.date == date }
    if (at < 0) return
    val chosen = remember(date) { Chosen(date) }
    val away = with(LocalDensity.current) { FADED.toPx() }
    val awake by remember(chosen, away) { derivedStateOf { chosen.scroll.value < away } }
    // What is under it can't be touched.
    Box(Modifier.fillMaxSize().pointerInput(Unit) { }.backdrop(like[at]), Alignment.TopCenter) {
        val sun = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 202.dp
        Crossfade(like[at].let { it.sky to it.light }, animationSpec = tween(500)) { (sky, light) ->
            MovingSky(sky, light, sun, awake, Modifier.fillMaxWidth().height(520.dp).fades { chosen.scroll.value / away })
        }
        Column(Modifier.widthIn(max = 600.dp).fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))) {
            Row(Modifier.fillMaxWidth().padding(13.dp, 22.dp, 18.dp, 8.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Press(Marks.BACK, "Back") { view.day = null }
                Say(r.place, 22f, 600, Modifier.weight(1f).padding(start = 12.dp, end = 8.dp), lines = 1)
            }
            Tabs(days, like, at, today) { view.day = it }
            AnimatedContent(
                chosen, Modifier.weight(1f).fillMaxWidth().clipToBounds(),
                transitionSpec = {
                    val side = if (targetState.date > initialState.date) 1 else -1
                    (slideInHorizontally(tween(320, easing = SETTLE)) { side * it / 5 } + fadeIn(tween(240))) togetherWith fadeOut(tween(110))
                },
            ) { c ->
                val i = days.indexOfFirst { it.date == c.date }
                if (i >= 0) OneDay(r, days[i], like[i], t, view.clock24, c.scroll, awake && c === chosen)
            }
        }
    }
}

/** This far down the drawings at the top are gone. */
val FADED = 185.dp

/** Gets fainter from 0 to 1. */
fun Modifier.fades(part: () -> Float) = graphicsLayer {
    compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
    alpha = 1 - part().coerceIn(0f, 1f)
}

@Composable
private fun Tabs(days: List<Day>, like: List<Hour>, chosen: Int, today: LocalDate, pick: (LocalDate) -> Unit) =
    BoxWithConstraints(Modifier.padding(horizontal = 8.dp).fillMaxWidth()) {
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
        val light by animateFloatAsState(chosen.toFloat(), tween(320, easing = SETTLE))
        Row(
            Modifier.horizontalScroll(scroll)
                .drawBehind { drawRoundRect(Color(0x33FFFFFF), Offset(light * px, 0f), Size(px, size.height), CornerRadius(18.dp.toPx())) }
                .selectableGroup(),
        ) {
            days.forEachIndexed { i, d ->
                val name = if (d.date == today) "Today" else d.date.short()
                val spoken = (if (d.date == today) "Today" else if (d.date < today) "Yesterday" else d.date.long()) + ", ${WeatherTalk.words(like[i])}, high ${d.high}"
                Box(
                    Modifier.width(wide).clip(RoundedCornerShape(18.dp)).selectable(i == chosen, role = Role.Tab) { pick(d.date) }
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

@Composable
private fun OneDay(r: Report, d: Day, like: Hour, t: LocalDateTime, clock24: Boolean, scroll: ScrollState, awake: Boolean) =
    Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
        // For a day that has been it doesn't matter any more how likely the rain was.
        val hours = remember(r, d) { r.hoursOf(d.date).let { all -> if (d.date < t.toLocalDate()) all.map { it.copy(chance = null) } else all } }
        val words = WeatherTalk.words(like)
        val date = remember(d) { DATE.format(d.date) }
        Box(Modifier.fillMaxWidth().heightIn(min = 232.dp).graphicsLayer { alpha = 1 - (scroll.value / FADED.toPx()).coerceIn(0f, 1f) }) {
            Column(
                Modifier.padding(start = 32.dp, end = 128.dp)
                    .clearAndSetSemantics { contentDescription = "$date, $words, high ${d.high}, low ${d.low}"; heading() },
            ) {
                Say(date, 15f, 500, Modifier.padding(top = 18.dp), quiet = true)
                Row(Modifier.padding(top = 6.dp)) {
                    Say("${d.high}°", 76f, 400, Modifier.alignByBaseline(), lines = 1)
                    Say("${d.low}°", 32f, 400, Modifier.alignByBaseline().padding(start = 8.dp), quiet = true, lines = 1)
                }
                Say(words, 18.5f, 600, Modifier.padding(bottom = 26.dp))
            }
            Box(Modifier.align(Alignment.TopEnd).padding(end = 88.dp).size(56.dp), Alignment.Center) {
                if (like.light && like.sky == Sky.CLEAR) Sun(Modifier.size(54.dp)) else like.sky.Small(like.light, 44.dp)
            }
            Dressed(like, 178.dp, Modifier.align(Alignment.TopEnd).padding(top = 34.dp, end = 13.dp).sways(awake))
        }
        DayCards(r, d, hours, t, clock24)
    }

private val DATE = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
