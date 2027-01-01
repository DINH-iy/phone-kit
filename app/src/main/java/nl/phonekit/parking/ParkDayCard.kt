@file:OptIn(ExperimentalMaterial3Api::class)

package nl.phonekit

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class DayPrices(
    val day: LocalDate, private val stay: Int, /** You leave at this time, no matter when you come. */ val until: LocalDateTime?,
    val all: List<ParkMoment>, /** What an hour costs at each time. Null for a P+R, that has a price for the day. */ val rates: List<ParkMoment>?, val hours: List<ParkStretch>, val whole: Int?, /** At the time that is chosen now. */ val here: Int?,
) {
    fun stay(t: LocalDateTime) = stay(t, stay, until)
}

/** How long you park when you arrive at [t]. With a time to leave that is shorter when you come later, and 0 after it. */
private fun stay(t: LocalDateTime, stay: Int, until: LocalDateTime?) = if (until == null) stay else ChronoUnit.MINUTES.between(t, until).toInt().coerceAtLeast(0)

/** What parking costs during a day, and when it is the cheapest: for the [chosen] place, or the best one where you are going. */
@Composable
fun DayCard(v: ParkView, chosen: ParkChoice?) {
    val d = ParkBox.data ?: return
    val clock24 = DateFormat.is24HourFormat(LocalContext.current)
    val first = v.come.toLocalDate()
    val until = v.until
    var day by remember(first, until?.toLocalDate()) { mutableStateOf(first) }
    var open by remember { mutableStateOf(false) }
    val to = v.to?.at
    // Every half hour another street could be the cheapest, and that says nothing. So in the list it is about one place: the best one without a trip.
    val one = chosen ?: (v.tips.map { it.choice } + v.shown.sortedBy { it.walk }).find { it.ride == null && it.zone != null && it.move == null && it.total != null }
    // By road it can be further than in a straight line.
    val far = if (one != null) emptySet() else v.choices.filter { it.ride == null && it.zone != null && it.walk > v.car.walk }.mapTo(HashSet()) { it.zone!!.id }
    val group = if (one != null) ParkGroup.ALL else v.group
    val p by produceState<DayPrices?>(null, group, far, d, one?.zone?.id, one?.name, one?.at, to, day, until, v.stay, v.car, v.come, v.own) {
        val stay = v.stay
        val own = v.own
        val car = v.car
        val come = v.come
        value = withContext(Dispatchers.Default) {
            if (one != null) {
                fun at(t: LocalDateTime) = stay(t, stay, until).let { if (it == 0) ParkMoment(t, null, "") else ParkDay.place(d, one, t, it, car.people, car.card, to) }
                DayPrices(day, stay, until, ParkDay.day(day, ::at), rates(d, one, day), ParkDay.hours(d, one, day), ParkDay.whole(d, one, day), at(come).cents)
            } else if (to == null) null
            else {
                val ask = ParkAsk(to, come, stay, car.people, car.walk, car.card, null, 0.0, ride = car.ride, own = own)
                val all = ParkDay.day(day) { t -> stay(t, stay, until).let { if (it == 0) ParkMoment(t, null, "") else ParkDay.around(d, ask.copy(stay = it), t, far, group) } }
                DayPrices(day, stay, until, all, null, ParkDay.stretches(all, 3), null, ParkDay.around(d, ask, come, far, group).cents)
            }
        }
    }
    val now = p ?: return
    if (now.all.all { it.cents == null }) return
    ParkCard {
        val today = v.now.toLocalDate()
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            for (on in ((0L..6L).map(today::plusDays) + first).distinct()) if (now.until == null || on.atStartOfDay().isBefore(now.until)) { FilterChip(on == day, { day = on }, { Txt(day(on), 14f, 500, lines = 1) }) }
        }
        val from = if (now.day == today) v.now else now.day.atStartOfDay()
        // Who only looks at prices wants to know when it is paid. With a time to leave, later is always cheaper, so then there is no best time.
        val says = remember(now, from, clock24, v.peek) { if (now.until == null && (!v.peek || now.rates == null)) best(now, from, clock24) else now.rates?.let { paid(it, clock24) } ?: now.until?.let { say("Until {time}", day(it.toLocalDate()) + " " + it.exact(clock24)) }.orEmpty() }
        val name = if (chosen == null && now.rates != null) one?.title() else null
        // The bar under the finger. Its price comes over the other words, so the chart stays where it is.
        var held by remember(now) { mutableStateOf<Int?>(null) }
        Box {
            Column(Modifier.alpha(if (held == null) 1f else 0f), Arrangement.spacedBy(2.dp)) {
                Txt(says, 17f, 600, Modifier.semantics { heading() })
                val here = now.here.takeIf { now.day == first && !v.come.isBefore(from) }
                val least = ParkDay.cheapest(now.all, from).firstOrNull()
                val cents = least?.cents
                if (now.until == null && !v.peek && here != null && cents != null && here > cents) Txt(say("Saves {price}", price(here - cents, least.rough || now.all.any { it.rough && it.cents == here })), 14f, 400, quiet = true)
            }
            held?.let { now.all.getOrNull(it)?.to(it) }?.let { (m, it) ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Txt(m.at.exact(clock24), 17f, 600, lines = 1)
                    val rate = now.rates?.getOrNull(it)
                    Txt(price(m.cents, m.rough), 17f, 600, lines = 1, color = Color(hourColour(m, now.stay(m.at))))
                    if (rate != null) Txt(price(rate.cents, rate.rough) + say("/h"), 17f, 400, quiet = true, lines = 1)
                    else if (one == null) Txt(tidy(m.name), 17f, 400, quiet = true, lines = 1)
                }
            }
        }
        if (now.rates != null) Txt(listOfNotNull(say("Per hour"), name).joinToString(" · "), 14f, 400, quiet = true, lines = 1)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Bars(now, v.come, from, says, held, { held = it }) { t -> v.arrive(t.takeIf { it.isAfter(v.now) || !it.plusMinutes(30).isAfter(v.now) }) }
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                for (t in if (clock24) listOf("0", "6", "12", "18", "24") else listOf("12 AM", "6 AM", "12 PM", "6 PM", "12 AM")) Txt(t, 12f, 400, quiet = true, lines = 1)
            }
        }
        holiday(now.day)?.let { Txt(say("{holiday}: prices can differ.", say(it)), 14f, 500, color = Color(0xFFFFCB3D)) }
        if (open) {
            for (h in now.hours) Row(Modifier.fillMaxWidth()) {
                Txt(if (now.hours.size == 1) say("All day") else "${h.from.exact(clock24)} – ${h.to.exact(clock24).let { if (it == "00:00") "24:00" else it }}", 15f, 400, Modifier.width(118.dp), quiet = true)
                Txt(tidy(h.name), 15f, 400, Modifier.weight(1f).padding(end = 8.dp), lines = 1)
                Txt(price(h.cents, h.rough) + if (one == null || (h.cents ?: 0) == 0) "" else say("/h"), 15f, 600)
            }
            now.whole?.takeIf { it > 0 }?.let { w -> Row(Modifier.fillMaxWidth()) { Txt(say("24 hours"), 15f, 400, Modifier.weight(1f), quiet = true); Txt(euro(w), 15f, 600) } }
        }
        if (now.hours.size > 1 || now.whole != null) ParkButton(if (open) say("Less") else say("All times"), Modifier.fillMaxWidth()) { open = !open }
    }
}

/** What an hour costs there on that day. */
private fun rates(d: ParkData, c: ParkChoice, day: LocalDate) =
    if (c.ride != null && !c.ride.own) null else ParkDay.rates(ParkDay.day(day) { ParkDay.hour(d, c, it) }).takeIf { l -> l.any { it.cents != null } }

/** "Paid 18:00 – 24:00 · €1.33/h". */
private fun paid(rates: List<ParkMoment>, clock24: Boolean): String {
    val all = ParkDay.stretches(rates.map { ParkMoment(it.at, it.cents, "", it.rough) })
    fun what(s: ParkStretch) = price(s.cents, s.rough) + if (s.cents == 0) "" else say("/h")
    if (all.size == 1) return say("{price} all day", what(all[0]))
    val cost = all.filter { it.cents != 0 }
    val times = ArrayList<Pair<LocalDateTime, LocalDateTime>>()
    for (s in cost) if (times.lastOrNull()?.second == s.from) times[times.lastIndex] = times.last().first to s.to else times += s.from to s.to
    fun end(t: LocalDateTime) = t.exact(clock24).let { if (it == "00:00") "24:00" else it }
    return say("Paid {times}", times.take(3).joinToString(", ") { (a, b) -> "${a.exact(clock24)} – ${end(b)}" }) + if (cost.map { it.cents }.distinct().size == 1) " · " + what(cost[0]) else ""
}

/** "Free if you arrive until 7:00 AM or from 11:00 PM". */
private fun best(p: DayPrices, from: LocalDateTime, clock24: Boolean): String {
    val all = ParkDay.cheapest(p.all, from)
    val cents = all.firstOrNull()?.cents ?: return say("No price for this long")
    val what = price(cents, all.any { it.rough })
    val end = p.day.plusDays(1).atStartOfDay()
    val times = all.mapIndexed { i, s ->
        val begins = i == 0 && !s.from.isAfter(from)
        val last = s.to.minusMinutes(30)
        when {
            begins && s.to == end -> return say(if (from == p.day.atStartOfDay()) "{price} all day" else "{price} the rest of the day", what)
            begins && !last.isAfter(from) -> say("now")
            begins -> say("until {time}", last.exact(clock24))
            s.to == end -> say("from {time}", s.from.exact(clock24))
            last == s.from -> say("at {time}", s.from.exact(clock24))
            else -> say("between {start} and {end}", s.from.exact(clock24), last.exact(clock24))
        }
    }
    return say("{price} if you arrive {when}", what, if (times.size < 2) times.joinToString() else say("{first} or {last}", times.dropLast(1).joinToString(", "), times.last()))
}

private fun hourColour(m: ParkMoment, stay: Int) = parkColour(m.cents?.let { it * 60 / stay.coerceAtLeast(60) })

/** A bar for every half hour: what an hour costs then, and brighter while you are there. A tap on one chooses to arrive at that time. Or hold and slide: [hold] gets each one you pass, and letting go chooses. */
@Composable
private fun Bars(p: DayPrices, come: LocalDateTime, from: LocalDateTime, says: String, held: Int?, hold: (Int?) -> Unit, choose: (LocalDateTime) -> Unit) {
    val bars = p.rates ?: p.all
    val most = bars.maxOf { it.cents ?: 0 }.coerceAtLeast(1)
    val leave = p.until ?: come.plusMinutes(p.stay(come).toLong())
    val chosen by rememberUpdatedState(choose)
    val holding by rememberUpdatedState(hold)
    val touch = LocalHapticFeedback.current
    Canvas(Modifier.fillMaxWidth().height(96.dp).semantics { contentDescription = says }.pointerInput(p) {
        fun bar(x: Float) = (x / size.width * p.all.size).toInt().coerceIn(p.all.indices)
        awaitEachGesture {
            val down = awaitFirstDown()
            // Sideways or a short wait is for the chart. Up and down is for the list.
            val start = try {
                withTimeout(viewConfiguration.longPressTimeoutMillis / 2) { awaitHorizontalTouchSlopOrCancellation(down.id) { c, _ -> c.consume() } }
            } catch (_: PointerEventTimeoutCancellationException) { down }
            if (start == null) {
                val end = currentEvent.changes.find { it.id == down.id }
                if (end != null && !end.pressed && !end.isConsumed) chosen(p.all[bar(end.position.x)].at)
                return@awaitEachGesture
            }
            var last = -1
            fun pass(x: Float) {
                val i = bar(x)
                if (i == last) return
                last = i
                holding(i)
                touch.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            }
            pass(start.position.x)
            val done = try { drag(start.id) { it.consume(); pass(it.position.x) } } finally { holding(null) }
            if (done) chosen(p.all[last].at)
        }
    }) {
        val wide = size.width / p.all.size
        val gap = 1.5.dp.toPx()
        val low = 5.dp.toPx()
        val top = 8.dp.toPx()
        bars.forEachIndexed { i, m ->
            val high = low + (size.height - top - low) * (m.cents ?: 0) / most
            val gone = !m.at.plusMinutes(30).isAfter(from)
            val on = if (held != null) i == held else !come.isBefore(m.at) && come.isBefore(m.at.plusMinutes(30))
            val there = m.at.isBefore(leave) && m.at.plusMinutes(30).isAfter(come)
            val colour = if (p.rates != null) parkColour(m.cents) else hourColour(m, p.stay(m.at))
            drawRoundRect(Color(colour).copy(alpha = if (on) 1f else if (gone) .25f else if (held != null || !there) .5f else 1f), Offset(i * wide + gap / 2, size.height - high), Size(wide - gap, high), CornerRadius(2.dp.toPx()))
            if (on) drawCircle(Color.White, 3.dp.toPx(), Offset((i + .5f) * wide, size.height - high - 5.dp.toPx()))
        }
    }
}
