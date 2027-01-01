@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package nl.phonekit

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val WARN = Color(0xFFFFCB3D)
/** An easy chair. */
private const val SEAT = "M6 11V7a3 3 0 0 1 3-3h6a3 3 0 0 1 3 3v4M4 11a2 2 0 0 1 2 2v2h12v-2a2 2 0 1 1 3 1.700V18H3v-3.300A2 2 0 0 1 4 11zM6 18v2M18 18v2"

/** The map, with the search over it and a panel from the bottom that you can pull up. */
@Composable
fun ParkScreen(v: ParkView, askPlace: () -> Unit, told: (() -> Unit) -> Unit) {
    val c = LocalContext.current
    val d = ParkBox.data
    LaunchedEffect(d, v.to?.at, v.come, v.stay, v.until, v.car, v.me != null, v.own, v.asks) {
        // Not for every time you slide past.
        if (v.peek) delay(250)
        v.plan()
    }
    val search = v.over == ParkOver.SEARCH || v.over == ParkOver.OWN
    BackHandler(search || v.chosen != null || v.spot != null || v.to != null) {
        when {
            search -> v.over = ParkOver.NOTHING
            v.to != null && (v.chosen != null || v.spot != null) -> v.all()
            v.chosen != null -> v.chosen = null
            v.spot != null -> v.spot = null
            else -> v.go(null)
        }
    }
    if (search) return Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { if (v.over == ParkOver.OWN) ParkSearch(v, say("Park where instead?"), v::compare) else ParkSearch(v, say("Where to?"), v::go) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val high = maxHeight
        val bar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val middle = high * if (v.to == null) .46f else .55f
        val over = bar + if (v.peek) 234.dp else 128.dp
        // Only the bar to pull at stays then, above the buttons of the phone.
        val under = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val low = 48.dp + under
        ParkingMap(v, (if (v.panel == PanelAt.LOW) low else middle).px(), over.px())
        PullPanel(v.panel, under, minOf(low, middle), middle, maxOf(high - over + 8.dp, middle), { v.panel = it }, { Over(v, askPlace) }) { Panel(v, askPlace, told) }
        Top(v, Modifier.align(Alignment.TopCenter))
        Finding(v, Modifier.align(Alignment.TopCenter).padding(top = over))
    }
    v.naming?.let { NameFavourite(v, it) }
    when (v.over) {
        ParkOver.TIME -> ParkSheet(say("When"), v) { TimeSheet(v) }
        ParkOver.LIMITS -> ParkSheet(say("Best for you"), v) { LimitSheet(v) }
        ParkOver.CAR -> ParkSheet(say("Your car"), v) { CarSheet(v) }
        ParkOver.PAY -> ParkTimer.now?.let { p -> ParkSheet(say("Pay"), v) { PaySheet(p) } }
        ParkOver.UNTIL -> ParkTimer.now?.let { p ->
            ParkSheet(say("Leave"), v) { DayAndTime(say("Leave at"), time(p.until), v.now, true) { ParkTimer.start(c, Parked(p.name, p.code, p.zone, p.at, p.from, millis(if (it.isAfter(v.now)) it else v.now.plusHours(1)), p.plate)) } }
        }
        else -> Unit
    }
}

@Composable
private fun androidx.compose.ui.unit.Dp.px() = with(LocalDensity.current) { roundToPx() }

@Composable
private fun ParkingMap(v: ParkView, low: Int, top: Int) {
    val d = ParkBox.data
    fun price(ch: ParkChoice) = whole(v.price(ch))
    val near = v.near
    val labels = remember(v.shown, v.chosen, v.tips, near) {
        v.chosen?.move?.let { listOf(it.first, it.next).map { ch -> ParkLabel(ch.at, price(ch), v.colour(ch), false) } }
            ?: v.shown.filter { it.total != null && it !== near }.map { ch -> ParkLabel(ch.at, listOfNotNull(v.word(ch)?.let { say(it) }, price(ch)).joinToString(" "), v.colour(ch), ch === v.chosen, ch) }
    }
    // Where you want to be never looks like a place that was found.
    val goal = remember(v.to, d, v.come, v.stay, v.chosen, v.tips, near, labels) {
        val to = v.to ?: return@remember null
        if (v.chosen?.move != null && labels.any { it.at.far(to.at) < 120 }) return@remember null
        val best = near?.let(v::word)?.takeIf { it == "Best" }
        ParkLabel(to.at, listOfNotNull(if (best == null) say("Here") else say("Here") + " · " + say(best), (near ?: v.at(to.at))?.takeIf { it.there != null }?.let(::price)).joinToString(" "), HERE, near != null && near === v.chosen, near)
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
    ParkMap(d, v.come, v.me, v.to?.at, v.look, v.back, v.eye, if (v.to == null) emptyList() else labels, goal, zone?.id, meter?.at, v.chosen?.at ?: v.spot, top, low, { p, label ->
        // A tap on a price is for that one.
        val at = label?.at ?: p
        val near = label?.choice ?: v.shown.filter { it.total != null }.minByOrNull { it.at.far(at) }?.takeIf { it.at.far(at) < 45 }
        v.chosen = near
        v.spot = if (near == null) at else null
        if (v.panel == PanelAt.LOW) v.panel = PanelAt.MIDDLE
    }, v::point, Modifier.fillMaxSize())
}

/** What floats on the map. */
@Composable
private fun BoxScope.Over(v: ParkView, askPlace: () -> Unit) {
    val c = LocalContext.current
    FloatingActionButton(
        { if (ParkBox.allowed(c)) v.home() else askPlace() }, Modifier.align(Alignment.BottomEnd).padding(16.dp).semantics { contentDescription = say("Where I am") },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.primary,
    ) { ParkMark(ParkMarks.AIM, 24) }
    Legend(Modifier.align(Alignment.BottomStart).padding(16.dp))
}

/** Where to go, and below it when, and how much money and time it may take. */
@Composable
private fun Top(v: ParkView, modifier: Modifier) = Column(
    modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent))).statusBarsPadding().padding(top = 8.dp, bottom = 12.dp), Arrangement.spacedBy(4.dp),
) {
    val scheme = MaterialTheme.colorScheme
    Surface({ v.over = ParkOver.SEARCH }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = CircleShape, color = scheme.surfaceContainerHigh, shadowElevation = 4.dp) {
        Row(Modifier.height(56.dp).padding(start = 18.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            ParkMark(GLASS, 22, scheme.onSurfaceVariant)
            Txt(v.to?.full ?: say("Where to?"), 16.5f, 400, Modifier.weight(1f).padding(horizontal = 14.dp), quiet = v.to == null, lines = 1)
            v.to?.let { p ->
                val on = v.favourite(p) != null
                IconButton({ v.star(p) }, Modifier.semantics { contentDescription = if (on) say("Change favourite") else say("Add to favourites") }) { ParkMark(ParkMarks.STAR, 22, if (on) scheme.primary else LocalContentColor.current, on) }
            }
            if (v.to != null) MarkButton(Marks.CLOSE, say("Clear")) { v.go(null) }
            FilledTonalIconButton({ v.over = ParkOver.CAR }, Modifier.semantics { contentDescription = say("Your car") }) { ParkMark(Marks.CAR, 22) }
        }
    }
    val clock24 = DateFormat.is24HourFormat(LocalContext.current)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
        val at = v.later
        val until = v.until?.let { (if (it.toLocalDate() == v.come.toLocalDate()) "" else day(it.toLocalDate()) + " ") + it.exact(clock24) }
        if (!v.peek) Chip(ParkMarks.CLOCK, "${if (at == null) say("Now") else (if (at.toLocalDate() == v.now.toLocalDate()) "" else day(at.toLocalDate()) + " ") + at.exact(clock24)}${if (until == null) " · " + lasts(v.stay) else " – $until"}", say("When")) { v.over = ParkOver.TIME }
        Chip(ParkMarks.EURO, say("Only prices"), if (v.peek) say("On") else say("Off"), v.peek) { v.peek(!v.peek) }
        val car = v.car
        Chip(ParkMarks.PEOPLE, "${car.people}", say("People")) { v.over = ParkOver.LIMITS }
        Chip(ParkMarks.EURO, if (car.spend == 0) say("Any") else (car.spend / 100.0).let { if (it % 1 == 0.0) "${it.toInt()}" else "%.2f".format(ParkWords.locale, it) }, say("Money at most")) { v.over = ParkOver.LIMITS }
        Chip(ParkMarks.WALK, say("{n} min", car.walk), say("Walk at most")) { v.over = ParkOver.LIMITS }
        Chip(ParkMarks.TRANSIT, when (car.ride) { 0 -> say("No"); Int.MAX_VALUE -> say("Any"); else -> say("{n} min", car.ride) }, say("Transit at most")) { v.over = ParkOver.LIMITS }
        Chip(SEAT, say(ParkCar.EASE[car.ease].first), say("What counts more")) { v.over = ParkOver.LIMITS }
    }
    if (v.peek) Moment(v, clock24)
}

/** Slides through the day, with what an hour costs then on the map. */
@Composable
private fun Moment(v: ParkView, clock24: Boolean) = Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp), RoundedCornerShape(26.dp), MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 2.dp) {
    val view = LocalView.current
    val come = v.come
    val today = v.now.toLocalDate()
    // What is over already becomes now.
    fun to(t: LocalDateTime) = v.arrive(t.takeIf { it.isAfter(v.now) })
    Column(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ to(come.minusDays(1)) }, Modifier.semantics { contentDescription = say("A day earlier") }, enabled = come.toLocalDate() > today) { ParkMark("M14.500 6l-6 6l6 6", 22) }
            Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = say("choose the day and time")) { v.over = ParkOver.TIME }, Alignment.Center) { Txt(day(come.toLocalDate()), 16f, 500, lines = 1) }
            IconButton({ to(come.plusDays(1)) }, Modifier.semantics { contentDescription = say("A day later") }, enabled = come.toLocalDate() < today.plusDays(31)) { ParkMark("M9.500 6l6 6l-6 6", 22) }
            Txt(come.exact(clock24), 20f, 600, Modifier.padding(horizontal = 10.dp), lines = 1)
            TextButton({ v.arrive(null) }, enabled = v.later != null) { Txt(say("Now"), 15f, 500, lines = 1) }
        }
        Slider(
            come.hour * 2 + come.minute / 30f, {
                val half = (it + .5f).toInt().coerceIn(0, 47)
                val t = come.toLocalDate().atTime(half / 2, half % 2 * 30)
                if (t != v.come && (t.isAfter(v.now) || v.later != null)) {
                    to(t)
                    view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK)
                }
            }, Modifier.padding(horizontal = 12.dp).semantics { contentDescription = say("Time, {time}", come.exact(clock24)) }, valueRange = 0f..47f,
        )
    }
}

@Composable
private fun Chip(mark: String, text: String, says: String, on: Boolean = false, press: () -> Unit) = ElevatedAssistChip(
    press, { Txt(text, 14f, 500, lines = 1) }, Modifier.semantics { contentDescription = "$says: $text" }, leadingIcon = { ParkMark(mark, 18, if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary) },
    colors = AssistChipDefaults.elevatedAssistChipColors(
        containerColor = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh, labelColor = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
    ),
)

/** What the colours are, for an hour. */
@Composable
private fun Legend(modifier: Modifier) = Row(modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .9f)).padding(10.dp, 5.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
    for ((t, p) in listOf("€0" to 0, "2" to 200, "4" to 400, "6" to 600, "6+" to 700)) Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(Color(parkColour(p))))
        Txt(t, 11f, 500, Modifier.padding(start = 3.dp), lines = 1)
    }
    Txt(say("/h"), 11f, 400, quiet = true, lines = 1)
}

@Composable
private fun Panel(v: ParkView, askPlace: () -> Unit, told: (() -> Unit) -> Unit) {
    val c = LocalContext.current
    val d = ParkBox.data
    val scroll = key(v.chosen, v.spot, v.to) { rememberScrollState() }
    LaunchedEffect(v.panel, scroll) { if (v.panel == PanelAt.LOW) scroll.scrollTo(0) }
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 16.dp).navigationBarsPadding().padding(top = 4.dp, bottom = 16.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        val chosen = v.chosen
        val elsewhere = chosen != null || v.spot != null || v.to != null
        ParkTimer.now?.let { ParkedCard(v, it, elsewhere) }
        if (!elsewhere && ParkTimer.now == null && v.favourites.isNotEmpty()) Favourites(v)
        if (!elsewhere) Trips(v)
        // From one place back to the comparison.
        if (v.to != null && (chosen != null || v.spot != null)) TextButton(v::all, Modifier.heightIn(min = 48.dp)) {
            ParkMark(Marks.BACK, 20)
            Txt(say("All options"), 15f, 500, Modifier.padding(start = 8.dp))
        }
        when {
            d == null -> Fetching(v)
            chosen?.move != null -> MoveDetail(v, chosen, chosen.move, told)
            chosen != null -> { ParkDetail(v, chosen, told); DayCard(v, chosen) }
            v.spot != null -> Here(v, v.spot!!, 0, told)
            v.to != null -> Choices(v)
            // One thing at a time: what it costs where you walk now doesn't matter then.
            ParkTimer.now != null -> Unit
            // Not while the map shows something else.
            v.me?.let { m -> v.look?.let { it.far(m) < 300 } } == true -> Here(v, v.me!!, v.blur, told)
            else -> {
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                    Hint(ParkMarks.TAP, say("Tap the map"), say("for a price"))
                    Hint(ParkMarks.PLACE, say("Hold the map"), say("to compare"))
                }
                if (!ParkBox.allowed(c)) ParkButton(say("Use where I am"), Modifier.fillMaxWidth(), true, askPlace)
            }
        }
        if (d != null && (elsewhere || ParkTimer.now == null)) Txt(if (ParkBox.failed) say("No new prices. These are from {date}.", LocalDate.ofEpochDay(d.asked / 86_400_000)) else say("Prices can be wrong. The sign counts."), 12f, 400, Modifier.fillMaxWidth(), quiet = true, align = TextAlign.Center)
    }
}

/** What you can do with the map. */
@Composable
private fun RowScope.Hint(mark: String, what: String, why: String) = Column(Modifier.weight(1f).semantics(true) { }, horizontalAlignment = Alignment.CenterHorizontally) {
    Surface(Modifier.padding(bottom = 10.dp), CircleShape, MaterialTheme.colorScheme.secondaryContainer) { Box(Modifier.size(56.dp), Alignment.Center) { ParkMark(mark, 26) } }
    Txt(what, 16f, 600, align = TextAlign.Center)
    Txt(why, 14f, 400, quiet = true, align = TextAlign.Center)
}

/** One tap to go there. */
@Composable
private fun Favourites(v: ParkView) = Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
    for (f in v.favourites) AssistChip({ v.go(f.place) }, { Txt(f.name, 15f, 500, Modifier.widthIn(max = 200.dp).padding(vertical = 8.dp), lines = 1) }, leadingIcon = { ParkMark(ParkMarks.STAR, 18, MaterialTheme.colorScheme.primary, true) })
}

@Composable
private fun Fetching(v: ParkView) = Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
    if (ParkBox.failed && !ParkBox.busy) {
        Txt(say("No prices. Is there internet?"), 16f, 500)
        ParkButton(say("Try again"), main = true) { v.again() }
    } else {
        Txt(say("Fetching all prices…"), 16f, 500)
        LinearProgressIndicator({ ParkBox.part.coerceIn(.02f, 1f) }, Modifier.fillMaxWidth())
    }
}

/** What is being worked out, in one line on the map. There it is not in the way of the list. */
@Composable
private fun Finding(v: ParkView, modifier: Modifier) {
    // It keeps its last look while it fades away.
    var last by remember { mutableStateOf(ParkStep.PRICES) }
    v.step?.let { last = it }
    AnimatedVisibility(v.step != null && v.to != null && v.panel != PanelAt.HIGH, modifier, fadeIn() + slideInVertically { -it / 2 }, fadeOut() + slideOutVertically { -it / 2 }) {
        val scheme = MaterialTheme.colorScheme
        Surface(
            Modifier.semantics(true) { liveRegion = LiveRegionMode.Polite; contentDescription = if (last == ParkStep.DONE) say("Found") else say("Finding the best parking: {step}", last.label) },
            CircleShape, scheme.surfaceContainerHigh, scheme.onSurface, shadowElevation = 4.dp,
        ) {
            Row(Modifier.padding(14.dp, 7.dp).clearAndSetSemantics { }, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                for (s in ParkStep.entries - ParkStep.DONE) Row(Modifier.alpha(if (s > last) .5f else 1f), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(16.dp), Alignment.Center) {
                        when {
                            s < last -> ParkMark("M5 12.500l4.500 4.500L19 7.500", 16, scheme.primary)
                            s == last -> CircularProgressIndicator(Modifier.size(13.dp), scheme.primary, 2.dp)
                            else -> Box(Modifier.size(6.dp).clip(CircleShape).background(scheme.onSurface))
                        }
                    }
                    Txt(s.label, 13f, if (s == last) 600 else 400, lines = 1)
                }
            }
        }
    }
}

/** The best ones, and the rest behind a button. */
@Composable
private fun Choices(v: ParkView) {
    val today = v.come.toLocalDate().number()
    if (v.choices.isEmpty()) {
        if (!v.busy) Txt(say("No paid parking known here. Probably free."), 16f, 500, Modifier.padding(8.dp))
        return
    }
    val ask = v.asked ?: return
    if (v.lost) Warning(say("Your saved place isn't possible now."))
    v.to?.let { to ->
        Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(say("All options"), 17f, 600, Modifier.weight(1f).semantics { heading() })
            SaveTrip(v, v.trip(to, ask))
        }
    }
    Groups(v, ask)
    val (old, sure) = v.shown.filter { it.total != null }.partition { it.old(today) || it.over(v.stay) }
    val (fit, not) = sure.partition { ParkPlan.over(it, ask) == null }
    if (v.tips.isEmpty()) {
        if (not.isNotEmpty()) Txt(say("Nothing fits. Closest:"), 17f, 600, Modifier.padding(horizontal = 8.dp).semantics { heading() })
        not.sortedBy { it.total!! + 30 * it.minutes }.take(3).takeIf { it.isNotEmpty() }?.let { l -> Block(l.size) { i, shape -> ChoiceRow(v, l[i], shape, not = ParkPlan.over(l[i], ask)) } }
    } else Block(v.tips.size) { i, shape -> ChoiceRow(v, v.tips[i].choice, shape, v.tips[i].why, tip = v.tips[i]) }
    val first = if (v.tips.isEmpty()) not.sortedBy { it.total!! + 30 * it.minutes }.take(3) else v.tips.map { it.choice }
    val more = fit.filter { it !in first }.map { it to null } + not.filter { it !in first }.map { it to ParkPlan.over(it, ask) } +
        old.map { it to if (it.over(v.stay)) say("Shorter stay only") else say("Old price") } + v.shown.filter { it.total == null }.map { it to say("No price known") }
    if (v.shown.isEmpty()) Txt(say("None here."), 16f, 500, Modifier.padding(8.dp))
    var open by remember(v.to, v.group) { mutableStateOf(v.group != ParkGroup.ALL) }
    if (more.isNotEmpty() && !open) ParkButton(say("{n} more", more.size), Modifier.fillMaxWidth()) { open = true }
    if (open) Block(more.size) { i, shape -> ChoiceRow(v, more[i].first, shape, not = more[i].second) }
    Txt(listOfNotNull(say("Prices are for 1 hour.").takeIf { v.peek }, say("Minutes are one way. Prices include the way back."), say("~ is an estimate.").takeIf { v.shown.any(v::about) }).joinToString(" "), 12.5f, 400, Modifier.padding(horizontal = 8.dp), quiet = true)
    val own = v.own
    TextButton({ if (own == null) v.over = ParkOver.OWN else v.compare(null) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Txt(if (own == null) say("+ Compare another place") else say("Remove {name}", own.name), 15f, 500, lines = 1) }
    if (ParkBox.guessed && !v.busy) Txt(say("No roads found, so times are a guess."), 12f, 400, Modifier.padding(horizontal = 8.dp), quiet = true)
    DayCard(v, null)
}

/** All of them, or only one kind. With what the cheapest one costs. */
@Composable
private fun Groups(v: ParkView, ask: ParkAsk) {
    val all = ParkGroup.entries.map { g -> g to v.choices.filter(g::has) }.filter { (g, l) -> l.isNotEmpty() || g == v.group }
    if (all.size < 3) return
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(3.dp)) {
        all.forEachIndexed { i, (g, l) ->
            val on = g == v.group
            val least = ParkPlan.least(l, ask)
            val left = if (on || i == 0) 24.dp else 8.dp
            val right = if (on || i == all.lastIndex) 24.dp else 8.dp
            Surface(
                selected = on, onClick = { v.group = g }, modifier = Modifier.weight(1f).fillMaxHeight().semantics { role = Role.RadioButton },
                shape = RoundedCornerShape(left, right, right, left), color = if (on) scheme.primary else scheme.surfaceContainerHighest, contentColor = if (on) scheme.onPrimary else scheme.onSurface,
            ) {
                Column(Modifier.padding(4.dp, 8.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                    Txt(g.label, 13f, 500, quiet = !on, lines = 1)
                    Txt(least?.let { price(it.cents, it.about) } ?: "?", 16f, 600, lines = 1, color = if (least?.fits == false && !on) WARN else Color.Unspecified)
                }
            }
        }
    }
}

/** Rows that belong together. */
@Composable
private fun Block(all: Int, one: @Composable (Int, androidx.compose.ui.graphics.Shape) -> Unit) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp)) { for (i in 0 until all) one(i, piece(i, all)) }

fun ParkChoice.title(): String = when (sort) {
    ParkSort.FREE -> name.ifEmpty { say("Outside the paid zones") }
    ParkSort.STREET -> ParkBox.data?.let { d -> zone?.let { streetName(d, it, at) } } ?: name
    else -> tidy(name).ifEmpty { sort.label }
}

@Composable
private fun title(ch: ParkChoice) = remember(ch) { ch.title() }

/** When you are where you want to be. */
private fun there(v: ParkView, ch: ParkChoice) = (ch.come ?: v.come).plusMinutes((ch.move?.first ?: ch).walk.toLong())

/** How you get there, in drawings. */
@Composable
private fun Ways(ch: ParkChoice, size: Float = 14f) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    ch.drive?.let { Small(Marks.CAR, long(it), say("{time} driving", long(it)), size) }
    val move = ch.move
    if (move != null) {
        Onward(move.first, size)
        Txt("→", size, 400, Modifier.clearAndSetSemantics { }, quiet = true)
        Onward(move.next, size)
    } else Onward(ch, size)
}

/** From the car to where you want to be. */
@Composable
private fun Onward(ch: ParkChoice, size: Float) {
    if (ch.ride != null && ch.ride.by != RideBy.FOOT) Small(ParkMarks.TRANSIT, long(ch.walk), say("about {time} by {transport}", long(ch.walk), ch.ride.by.label), size) else Small(ParkMarks.WALK, long(ch.walk), say("{time} walking", long(ch.walk)), size)
}

@Composable
private fun ChoiceRow(v: ParkView, ch: ParkChoice, shape: androidx.compose.ui.graphics.Shape, reason: String? = null, not: String? = null, tip: ParkTip? = null) {
    val scheme = MaterialTheme.colorScheme
    val why = listOfNotNull(say("Here").takeIf { ch === v.near }, reason?.split(" · ")?.joinToString(" · ") { say(it) }).joinToString(" · ").ifEmpty { null }
    val best = reason?.contains("Best") == true
    Surface({ v.chosen = ch }, Modifier.fillMaxWidth(), shape = shape, color = if (best) scheme.primaryContainer else scheme.surfaceContainerHigh) {
        Row(Modifier.padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp), Arrangement.spacedBy(4.dp)) {
                if (why != null) Txt(why, 12.5f, 600, color = if (best) scheme.onPrimaryContainer else scheme.primary)
                Txt(ch.move?.let { say("Move at {time}", it.at.exact(DateFormat.is24HourFormat(LocalContext.current))) } ?: title(ch), 16.5f, 600, lines = 1)
                ch.move?.let { Txt(title(it.first) + " → " + title(it.next), 14f, 400, quiet = true, lines = 1) }
                Ways(ch)
                if (tip != null && tip.saves >= 50 && tip.longer > 0) Txt(say("Saves {price} · {time} longer", price(tip.saves, tip.rough), long(tip.longer)), 13f, 500, quiet = true)
                if (not != null) Txt(not.replaceFirstChar { it.uppercase() }, 13f, 500, color = WARN)
            }
            Column(horizontalAlignment = Alignment.End) {
                Txt(v.price(ch), 20f, 600, color = Color(v.colour(ch)))
                if (ch.drive != null) Txt(there(v, ch).exact(DateFormat.is24HourFormat(LocalContext.current)), 13.5f, 500, Modifier.semantics { contentDescription = say("There at {time}", there(v, ch).exact(true)) }, quiet = true)
            }
        }
    }
}

/** What parking costs at one place. [blur] is how far off that place can be. */
@Composable
private fun Here(v: ParkView, at: ParkSpot, blur: Int, told: (() -> Unit) -> Unit) {
    val d = ParkBox.data ?: return
    val ch = remember(d, at, v.come, v.stay) { v.at(at) }
    if (ch != null) {
        val other = remember(d, at, blur) {
            val far = (blur + 15.0).coerceAtMost(80.0)
            (0 until 8).firstNotNullOfOrNull { i -> at.moved(far * cos(i * Math.PI / 4), far * sin(i * Math.PI / 4)).let { p -> ParkPlan.here(d, p, v.come, v.stay)?.first }?.takeIf { it.id != ch.zone!!.id } }
        }
        ParkDetail(v, ch, told, other)
        return DayCard(v, ch)
    }
    val zone = remember(d, at) { d.zones.filter { it.has(at.lat, at.lon) }.minByOrNull { if (it.kind == ParkKind.BLUE) 0 else 1 } }
    ParkCard {
        Txt(when (zone?.kind) { ParkKind.BLUE -> say("Blue zone"); ParkKind.PERMIT -> say("Permits only"); else -> say("Probably free") }, 20f, 600)
        Txt(
            when (zone?.kind) {
                ParkKind.BLUE -> ParkPlan.disc(d, zone, v.come, v.stay)?.let { if (it == Int.MAX_VALUE) say("No parking disc needed now.") else say("Free with a parking disc, {time} at most.", long(it)) } ?: say("Free with a parking disc.")
                ParkKind.PERMIT -> say("Visitors probably can't park here.")
                else -> say("No paid parking known here.")
            }, 15f, 400, quiet = true,
        )
    }
}

/** One way to park, with what you can do there. */
@Composable
private fun ParkDetail(v: ParkView, ch: ParkChoice, told: (() -> Unit) -> Unit, other: ParkZone? = null) {
    val c = LocalContext.current
    val clock24 = DateFormat.is24HourFormat(c)
    val cost = ch.cost
    val name = title(ch)
    var room by remember(ch.zone) { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(ch.zone) { if (ch.sort == ParkSort.GARAGE || ch.sort == ParkSort.LOT) room = ch.zone?.let { ParkBox.room(it) } }
    ParkCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp), Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Txt(name, 20f, 600, Modifier.weight(1f, false).semantics { heading() }, lines = 2)
                    CopyPlace(ch.at)
                }
                if (v.chosen != null) Ways(ch, 15f) else Txt(listOfNotNull(ch.sort.label, ch.zone?.manager?.let { ParkBox.data?.managers?.get(it) }?.takeIf { ch.sort == ParkSort.STREET }).joinToString(" · "), 14f, 400, quiet = true)
            }
            Column(horizontalAlignment = Alignment.End) {
                Txt(v.price(ch), 26f, 600, color = Color(v.colour(ch)))
                if (v.peek && (ch.there ?: 0) > 0) Txt(say("1 hour"), 13f, 400, quiet = true)
                if (ch.total != null && ch.fuel > 0) Txt(say("+ ~{price} driving", euro(ch.fuel)), 12.5f, 400, quiet = true)
            }
            SaveTrip(v, v.trip(ch, name))
        }
        if (v.chosen != null) ch.drive?.let { drive ->
            val come = ch.come ?: v.come
            Times(say("Leave") to come.minusMinutes(drive.toLong()), say("Park") to come, say("There") to there(v, ch))
        }
        if (v.chosen != null && !v.peek) {
            // The car has to go at the end, so you have to be on your way before that.
            val end = v.until ?: (ch.come ?: v.come).plusMinutes(v.stay.toLong())
            val back = end.minusMinutes(ch.walk.toLong())
            if (back.isAfter(there(v, ch))) {
                Times(*listOfNotNull(say("Go back") to back, say("At the car") to end, ch.drive?.let { say("Back here") to end.plusMinutes(it.toLong()) }).toTypedArray())
                if (ch.ride != null && ch.ride.by != RideBy.FOOT && (back.hour < 5 || back.hour == 5 && back.minute < 45)) Warning(say("Check if the {transport} still goes at {time}.", ch.ride.by.label, back.exact(clock24)))
            } else Warning(say("Too short to go there and back."))
        }
        val zero = (ch.come ?: v.come).toLocalDate().atStartOfDay()
        // One price for all of it is already on top.
        cost?.pieces?.takeIf { it.size > 1 }?.forEach { p -> Line("${zero.plusMinutes(p.from.toLong()).exact(clock24)} – ${zero.plusMinutes(p.to.toLong()).exact(clock24)}", euro(p.cents)) }
        if (ch.ride != null && ch.ride.by != RideBy.FOOT) {
            Line(say("Parking"), price(ch.park, if (ch.ride.own) ch.zone == null || cost?.unsure == true else !ch.ride.sure))
            val fare = ch.fare
            if (fare == null) Line(say("{transport} there and back", ch.ride.by.label.replaceFirstChar { it.uppercase() }), say("Included"))
            else Line((if (fare.deal) say(fare.by) else if (fare.to.isEmpty()) say("{ticket} and back", say(fare.by)) else say("{ticket} to {place} and back", say(fare.by), fare.to)) + if (v.car.people > 1) ", " + say("{n} people", v.car.people) else "", price(ch.ov, !fare.sure))
            if (fare?.sure == false) Warning(say("~ is an estimate. Transit route shows the trip."))
        }
        room?.let { Line(say("Free places"), say("{free} of {all}", it.first, it.second)) }
        ch.zone?.height?.takeIf { it > 0 && ch.sort == ParkSort.GARAGE }?.let { h -> if (v.car.height > 0 && v.car.height + 5 > h) Warning(say("Your car may be too high: {height} cm at most.", h)) }
        val codes = ch.zone?.codes.orEmpty()
        val code = remember(ch) { code(ch) }
        if (ch.sort == ParkSort.STREET) {
            if (code.isNotEmpty()) CodeLine(code, codes.size == 1)
            ch.zone?.let { MeterRow(it, ch.at) }
        }
        if (cost != null && cost.longest in 1..<v.stay) Warning(say("{time} at most.", long(cost.longest)))
        if (cost?.unsure == true) Warning(say("{holiday}: prices can differ.", holidayAt(v)))
        if (ch.old(v.come.toLocalDate().number())) Warning(say("Price from {year}, probably higher now.", cost!!.since / 10_000))
        if (other != null) Warning(say("Close to zone {zone}. Check the sign.", other.codes.singleOrNull() ?: tidy(other.name)))
        if (ch.sort == ParkSort.FREE) Warning(say("Probably free. Check the signs."))
        if (ch.sort == ParkSort.BLUE) Warning(say("Parking disc needed."))
        if (ch.ride?.own == true && ch.zone == null) Warning(say("Probably free. Check the signs."))
        ch.ride?.rule?.takeIf { it.isNotEmpty() }?.let { Txt(say(it), 13f, 400, quiet = true) }
        if (v.chosen != null) Routes(v, ch)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            val away = v.chosen != null || v.spot != null
            if (away) ParkButton(say("Drive there"), Modifier.weight(1f), true) { open(c, "google.navigation:q=${ch.at.lat},${ch.at.lon}", "geo:0,0?q=${ch.at.lat},${ch.at.lon}") }
            ParkButton(say("Park here"), Modifier.weight(1f), !away) {
                told {
                    val now = System.currentTimeMillis()
                    ParkTimer.start(c, Parked(name, code, ch.zone?.id.orEmpty(), v.me?.takeIf { it.far(ch.at) < 300 } ?: ch.at, now, v.until?.let(::millis)?.takeIf { it > now } ?: (now + (if (v.peek) v.length else v.stay) * 60_000L), v.car.plate))
                    v.go(null)
                }
            }
        }
        // A tap only tells the price of that place. This compares it with the rest, within what you set.
        if (v.to == null && ch.there != 0) ParkButton(say("Cheaper nearby"), Modifier.fillMaxWidth()) { v.point(ch.at) }
    }
}

/** From the car to where you want to be, in Google Maps. */
@Composable
private fun Routes(v: ParkView, ch: ParkChoice) {
    val c = LocalContext.current
    val to = v.to?.at ?: return
    if (ch.ride == null && ch.walk < 2) return
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        for ((mark, name, way) in listOf(Triple(ParkMarks.WALK, say("Walk route"), "walking"), Triple(ParkMarks.TRANSIT, say("Transit route"), "transit")))
            AssistChip({ open(c, route(ch.at, to, way)) }, { Txt(name, 14f, 500, lines = 1) }, Modifier.semantics { contentDescription = say("{route} in Google Maps", name) }, leadingIcon = { ParkMark(mark, 18, MaterialTheme.colorScheme.primary) })
    }
}

/** Without [from] it goes from where you are. */
private fun route(from: ParkSpot?, to: ParkSpot, way: String) =
    "https://www.google.com/maps/dir/?api=1" + (from?.let { "&origin=${it.lat},${it.lon}" } ?: "") + "&destination=${to.lat},${to.lon}&travelmode=$way"

/** Moments next to each other, in three columns. */
@Composable
private fun Times(vararg all: Pair<String, LocalDateTime>) {
    val clock24 = DateFormat.is24HourFormat(LocalContext.current)
    Row(Modifier.fillMaxWidth()) {
        for ((what, t) in all) Column(Modifier.weight(1f).semantics(true) { }) { Txt(what, 12.5f, 400, quiet = true); Txt(t.exact(clock24), 17f, 600) }
        repeat(3 - all.size) { Spacer(Modifier.weight(1f)) }
    }
}

/** First here, and then there. */
@Composable
private fun MoveDetail(v: ParkView, ch: ParkChoice, m: ParkMove, told: (() -> Unit) -> Unit) {
    val c = LocalContext.current
    val at = m.at.exact(DateFormat.is24HourFormat(c))
    val name = title(m.first)
    ParkCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp), Arrangement.spacedBy(4.dp)) {
                Txt(say("Move at {time}", at), 20f, 600, Modifier.semantics { heading() })
                v.tips.find { it.choice === ch }?.takeIf { it.saves >= 50 && it.longer > 0 }?.let { Txt(say("Saves {price} · {time} longer", price(it.saves, it.rough), long(it.longer)), 14f, 400, quiet = true) }
            }
            Column(horizontalAlignment = Alignment.End) {
                Txt(v.price(ch), 26f, 600, color = Color(v.colour(ch)))
                if (ch.fuel > 0) Txt(say("+ ~{price} driving", euro(ch.fuel)), 12.5f, 400, quiet = true)
            }
            SaveTrip(v, v.trip(ch, "$name → ${title(m.next)}"))
        }
        Part(say("Until {time}", at), name, m.first)
        Routes(v, m.first)
        Part(say("After that · {time} driving", long(m.drive)), title(m.next), m.next)
        Routes(v, m.next)
        if (m.next.sort == ParkSort.FREE || (m.next.ride?.own == true && m.next.zone == null)) Warning(say("The second one is probably free. Check the signs."))
        m.next.ride?.rule?.takeIf { it.isNotEmpty() }?.let { Txt(it, 13f, 400, quiet = true) }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            ParkButton(say("Drive there"), Modifier.weight(1f), true) { open(c, "google.navigation:q=${m.first.at.lat},${m.first.at.lon}", "geo:0,0?q=${m.first.at.lat},${m.first.at.lon}") }
            // The reminder comes when it is time to move.
            ParkButton(say("Park here"), Modifier.weight(1f)) {
                told {
                    val until = millis(m.at)
                    val now = System.currentTimeMillis()
                    if (until > now) ParkTimer.start(c, Parked(name, code(m.first), m.first.zone?.id.orEmpty(), v.me?.takeIf { it.far(m.first.at) < 300 } ?: m.first.at, now, until, v.car.plate))
                    v.go(null)
                }
            }
        }
    }
}

@Composable
private fun Part(whenever: String, name: String, ch: ParkChoice) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 8.dp), Arrangement.spacedBy(3.dp)) {
        Txt(whenever, 12.5f, 500, color = MaterialTheme.colorScheme.primary)
        Txt(name, 16f, 600, lines = 1)
        Onward(ch, 14f)
    }
    CopyPlace(ch.at)
    Txt(ch.there?.let(::euro) ?: "?", 18f, 600)
}

private fun holidayAt(v: ParkView) = (0..(v.stay / 1440 + 1)).firstNotNullOfOrNull { holiday(v.come.toLocalDate().plusDays(it.toLong()))?.let { name -> say(name) } } ?: say("Holiday")

@Composable
private fun Line(what: String, amount: String) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Txt(what, 15f, 400, Modifier.weight(1f).padding(end = 8.dp), quiet = true)
    Txt(amount, 15f, 600)
}

@Composable
private fun Warning(text: String) = Txt(text, 14f, 500, color = WARN)

@Composable
private fun CodeLine(code: String, sure: Boolean) {
    val c = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Txt(if (sure) say("Zone") else say("Zone on the meter"), 15f, 400, Modifier.weight(1f), quiet = true)
        Txt(code, 21f, 600)
        MarkButton(ParkMarks.COPY, say("Copy the zone code")) { copy(c, say("Zone code"), code) }
    }
}

private fun code(ch: ParkChoice) = ParkBox.data?.let { d -> ch.zone?.let { ParkPlan.code(d, it, ch.at) } }.orEmpty()

/** Where the nearest meter is, and the way to it. */
@Composable
private fun MeterRow(z: ParkZone, at: ParkSpot, main: Boolean = false) {
    val c = LocalContext.current
    val d = ParkBox.data ?: return
    val m = remember(d, z, at) { ParkPlan.meter(d, z, at) } ?: return
    val minutes = ParkPlan.walk(at, m.at).coerceAtLeast(1)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp), Arrangement.spacedBy(2.dp)) {
            Txt(m.name.ifEmpty { say("Nearest meter") }, 16f, 600, lines = 1)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { if (m.name.isNotEmpty()) Txt(say("Meter"), 14f, 400, quiet = true); Small(ParkMarks.WALK, say("{n} min", minutes), say("{time} walking", long(minutes))) }
        }
        CopyPlace(m.at, m.name)
        ParkButton(say("Walk"), main = main) { open(c, "google.navigation:q=${m.at.lat},${m.at.lon}&mode=w", "geo:0,0?q=${m.at.lat},${m.at.lon}") }
    }
}

/** Where the car is and until when. With [small] only one line, when you look at another place. */
@Composable
private fun ParkedCard(v: ParkView, p: Parked, small: Boolean) {
    val c = LocalContext.current
    val t = clock(p)
    val until = time(p.until)
    val over = t > p.until
    val ends = if (over) say("Time is over") else say("until {time}", (if (until.toLocalDate() == time(t).toLocalDate()) "" else day(until.toLocalDate()).lowercase() + " ") + until.exact(DateFormat.is24HourFormat(c)))
    val back = MaterialTheme.colorScheme.surfaceContainerHighest
    if (small) return Surface({ v.go(null) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = back) {
        Row(Modifier.padding(16.dp, 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            ParkMark(Marks.CAR, 20)
            Txt(tidy(p.name), 15f, 500, Modifier.weight(1f), lines = 1)
            Txt(ends, 14f, 500, quiet = !over, lines = 1, color = if (over) WARN else Color.Unspecified)
        }
    }
    val d = ParkBox.data
    val gone = ((t - p.from) / 60_000).toInt().coerceAtLeast(0)
    val zone = remember(d, p) { d?.zones?.find { it.id == p.zone } }
    val cost = remember(d, zone, gone) { if (d == null || zone == null || gone == 0) null else d.price(zone, time(p.from), gone) }
    ParkCard(color = back) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Txt(if (v.cars.size > 1 && p.plate.isNotEmpty()) say("Parked") + " · " + p.plate else say("Parked"), 13f, 500, quiet = true)
            Txt(tidy(p.name), 20f, 600, Modifier.semantics { heading() }, lines = 1)
        }
        LinearProgressIndicator({ ((t - p.from).toFloat() / (p.until - p.from).coerceAtLeast(1)).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().clearAndSetSemantics { }, color = if (over) WARN else MaterialTheme.colorScheme.primary, drawStopIndicator = {})
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp).clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = say("change"), role = Role.Button) { v.over = ParkOver.UNTIL }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Txt(ends, 17f, 600, Modifier.weight(1f, false), color = if (over) WARN else Color.Unspecified)
                    ParkMark("M7 10l5 5 5-5", 20)
                }
                Txt(long(gone) + (cost?.let { " · ${euro(it.cents)}" } ?: ""), 14f, 400, quiet = true)
            }
            ParkButton(say("+30 min")) { ParkTimer.start(c, Parked(p.name, p.code, p.zone, p.at, p.from, maxOf(p.until, System.currentTimeMillis()) + 1_800_000, p.plate)) }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            ParkButton(say("To the car"), Modifier.weight(1f), true) {
                // Too far to walk, as with a P+R.
                if ((v.me?.far(p.at) ?: 0.0) > 1500) open(c, route(null, p.at, "transit")) else open(c, "google.navigation:q=${p.at.lat},${p.at.lon}&mode=w", "geo:0,0?q=${p.at.lat},${p.at.lon}")
            }
            if (zone != null || p.code.isNotEmpty()) ParkButton(say("Pay"), Modifier.weight(1f)) { v.over = ParkOver.PAY }
        }
        TextButton({ ParkTimer.stop(c); Toast.makeText(c, say("Stop it in the app you paid with too"), Toast.LENGTH_LONG).show() }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Txt(say("I'm leaving"), 15f, 500) }
    }
}

private fun millis(t: LocalDateTime) = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

private fun time(t: Long) = LocalDateTime.ofInstant(Instant.ofEpochMilli(t), ZoneId.systemDefault())

/** The time of now, while something shows it. */
@Composable
private fun clock(p: Parked): Long {
    var t by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(p) { while (true) { t = System.currentTimeMillis(); delay(20_000) } }
    return t
}

/** Paying for the parked car is done at a meter or in another app, without a fee. */
@Composable
private fun PaySheet(p: Parked) {
    val c = LocalContext.current
    val t = clock(p)
    val d = ParkBox.data
    val zone = remember(d, p) { d?.zones?.find { it.id == p.zone } }
    if (d != null && zone?.kind == ParkKind.STREET) {
        ParkCard {
            MeterRow(zone, p.at, true)
            // At a meter you pay ahead.
            val left = ((p.until - maxOf(t, p.from) + 59_999) / 60_000).toInt()
            val ahead = remember(d, zone, left) { if (left <= 0) null else d.price(zone, time(p.until).minusMinutes(left.toLong()), left) }
            if (ahead != null) Line(say("Until {time}", time(p.until).exact(DateFormat.is24HourFormat(c))), if (ahead.cents == 0) say("Free") else say("about {price}", euro(ahead.cents)))
            if (p.plate.isNotEmpty()) Line(say("Number plate"), p.plate)
        }
    }
    ParkCard {
        Txt(say("With an app"), 16f, 600)
        // Who parked before an update may not have one yet.
        val code = p.code.ifEmpty { remember(d, zone, p) { if (d == null || zone == null) null else ParkPlan.code(d, zone, p.at) }.orEmpty() }
        if (code.isNotEmpty()) CodeLine(code, zone == null || zone.codes.size == 1)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            ParkButton("ParkBee", Modifier.weight(1f)) { pay(c, "ParkBee", "market://details?id=com.parkbee.mobile", code) }
            ParkButton("Q-Park", Modifier.weight(1f)) { pay(c, "Q-Park", "market://details?id=com.qpark.mobilepark.android", code) }
        }
    }
    Txt(say("This app can't see if you paid."), 12.5f, 400, quiet = true)
}

private fun copy(c: Context, what: String, text: String) = c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(what, text))

/**
 * Copies the address of a place, to paste in another app. A meter has a [name] that says better where it is, and then only
 * the town is added. Without internet or an address close by it is the point on the map, that maps apps understand too.
 */
@Composable
private fun CopyPlace(at: ParkSpot, name: String = "") {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    IconButton({
        scope.launch {
            val found = ParkBox.address(at)
            val point = String.format(Locale.ROOT, "%.5f, %.5f", at.lat, at.lon)
            val text = if (name.isEmpty()) found?.full ?: point else if (found != null) "$name, ${found.more}" else "$name ($point)"
            copy(c, say("Address"), text)
            // Newer phones show by themselves what was copied.
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(c, text, Toast.LENGTH_SHORT).show()
        }
    }, Modifier.size(40.dp).semantics { contentDescription = if (name.isEmpty()) say("Copy the address") else say("Copy the address of the meter") }) { ParkMark(ParkMarks.COPY, 19) }
}

private fun open(c: Context, vararg ways: String) {
    for (w in ways) if (runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(w)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    Toast.makeText(c, say("There is no app for that"), Toast.LENGTH_SHORT).show()
}

/**
 * Opens that app with the zone code ready to paste, or the Play Store when it isn't there. Neither app has a link that opens
 * a zone (looked up on 1 January 2027: Q-Park 2.23.5 only has links for logging in), so it says what to do.
 */
private fun pay(c: Context, name: String, shop: String, code: String) {
    if (code.isNotEmpty()) {
        copy(c, say("Zone code"), code)
        Toast.makeText(c, say("Zone {code} copied. Paste it in {app}.", code, name), Toast.LENGTH_LONG).show()
    }
    val apps = c.packageManager
    val it = apps.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).find { it.loadLabel(apps).toString().startsWith(name, true) }?.activityInfo?.packageName
    val start = it?.let(apps::getLaunchIntentForPackage)
    if (start != null) c.startActivity(start) else open(c, shop, shop.replace("market://", "https://play.google.com/store/"))
}
