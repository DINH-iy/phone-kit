@file:OptIn(ExperimentalMaterial3Api::class)

package nl.phonekit

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class DayPrices(val day: LocalDate, val stay: Int, val all: List<ParkMoment>, val hours: List<ParkStretch>, val whole: Int?, /** At the time that is chosen now. */ val here: Int?)

/** What parking costs during a day, and when it is the cheapest: for [one] place, or the cheapest way around where you are going. */
@Composable
fun DayCard(v: ParkView, one: ParkChoice?) {
    val d = ParkBox.data ?: return
    val clock24 = DateFormat.is24HourFormat(LocalContext.current)
    val first = v.come.toLocalDate()
    var day by remember(first) { mutableStateOf(first) }
    var open by remember { mutableStateOf(false) }
    val to = v.to?.at
    // By road it can be further than in a straight line.
    val far = if (one != null) emptySet() else v.choices.filter { it.ride == null && it.zone != null && it.walk > v.car.walk }.mapTo(HashSet()) { it.zone!!.id }
    val group = if (one != null) ParkGroup.ALL else v.group
    val p by produceState<DayPrices?>(null, group, far, d, one?.zone?.id, one?.name, one?.at, to, day, v.stay, v.car, v.come) {
        val stay = v.stay
        val car = v.car
        val come = v.come
        value = withContext(Dispatchers.Default) {
            if (one != null) {
                fun at(t: LocalDateTime) = ParkDay.place(d, one, t, stay, car.people, car.card, to)
                DayPrices(day, stay, ParkDay.day(day, ::at), ParkDay.hours(d, one, day), ParkDay.whole(d, one, day), at(come).cents)
            } else if (to == null) null
            else {
                val ask = ParkAsk(to, come, stay, car.people, car.walk, car.card, null, 0.0, ride = car.ride)
                val all = ParkDay.day(day) { ParkDay.around(d, ask, it, far, group) }
                DayPrices(day, stay, all, ParkDay.stretches(all, 3), null, ParkDay.around(d, ask, come, far, group).cents)
            }
        }
    }
    val now = p ?: return
    if (now.all.all { it.cents == null }) return
    ParkCard {
        val today = v.now.toLocalDate()
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            for (i in 0L..6L) today.plusDays(i).let { on -> FilterChip(on == day, { day = on }, { Txt(day(on), 14f, 500, lines = 1) }) }
        }
        val from = if (now.day == today) v.now else now.day.atStartOfDay()
        val says = remember(now, from, clock24) { best(now, from, clock24) }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Txt(says, 17f, 600, Modifier.semantics { heading() })
            val here = now.here.takeIf { now.day == first }
            val least = ParkDay.cheapest(now.all, from).firstOrNull()?.cents
            if (here != null && least != null && here > least) Txt("Saves ${euro(here - least)}", 14f, 400, quiet = true)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Bars(now, v.come, from, says) { t -> v.later = if (t.isAfter(v.now)) t else null }
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                for (t in if (clock24) listOf("0", "6", "12", "18", "24") else listOf("12 AM", "6 AM", "12 PM", "6 PM", "12 AM")) Txt(t, 12f, 400, quiet = true, lines = 1)
            }
        }
        holiday(now.day)?.let { Txt("$it: prices can differ.", 14f, 500, color = Color(0xFFFFCB3D)) }
        if (open) {
            for (h in now.hours) Row(Modifier.fillMaxWidth()) {
                Txt(if (now.hours.size == 1) "All day" else "${h.from.exact(clock24)} – ${h.to.exact(clock24).let { if (it == "00:00") "24:00" else it }}", 15f, 400, Modifier.width(118.dp), quiet = true)
                Txt(tidy(h.name), 15f, 400, Modifier.weight(1f).padding(end = 8.dp), lines = 1)
                Txt(h.cents?.let { if (it == 0 || one == null) euro(it) else "${euro(it)}/h" } ?: "?", 15f, 600)
            }
            now.whole?.takeIf { it > 0 }?.let { w -> Row(Modifier.fillMaxWidth()) { Txt("24 hours", 15f, 400, Modifier.weight(1f), quiet = true); Txt(euro(w), 15f, 600) } }
        }
        if (now.hours.size > 1 || now.whole != null) ParkButton(if (open) "Less" else "All times", Modifier.fillMaxWidth()) { open = !open }
    }
}

/** "Free if you arrive until 7:00 AM or from 11:00 PM". */
private fun best(p: DayPrices, from: LocalDateTime, clock24: Boolean): String {
    val all = ParkDay.cheapest(p.all, from)
    val cents = all.firstOrNull()?.cents ?: return "No price for this long"
    val end = p.day.plusDays(1).atStartOfDay()
    val times = all.mapIndexed { i, s ->
        val begins = i == 0 && !s.from.isAfter(from)
        val last = s.to.minusMinutes(30)
        when {
            begins && s.to == end -> return (if (cents == 0) "Free" else euro(cents)) + if (from == p.day.atStartOfDay()) " all day" else " the rest of the day"
            begins && !last.isAfter(from) -> "now"
            begins -> "until ${last.exact(clock24)}"
            s.to == end -> "from ${s.from.exact(clock24)}"
            last == s.from -> "at ${s.from.exact(clock24)}"
            else -> "between ${s.from.exact(clock24)} and ${last.exact(clock24)}"
        }
    }
    return (if (cents == 0) "Free" else euro(cents)) + " if you arrive " + if (times.size < 2) times.joinToString() else times.dropLast(1).joinToString(", ") + " or " + times.last()
}

/** A bar for every half hour you can arrive. A tap on one chooses that time. */
@Composable
private fun Bars(p: DayPrices, come: LocalDateTime, from: LocalDateTime, says: String, choose: (LocalDateTime) -> Unit) {
    val most = p.all.maxOf { it.cents ?: 0 }.coerceAtLeast(1)
    val chosen by rememberUpdatedState(choose)
    Canvas(Modifier.fillMaxWidth().height(96.dp).semantics { contentDescription = says }.pointerInput(p) {
        detectTapGestures { at -> chosen(p.all[(at.x / size.width * p.all.size).toInt().coerceIn(p.all.indices)].at) }
    }) {
        val wide = size.width / p.all.size
        val gap = 1.5.dp.toPx()
        val low = 5.dp.toPx()
        val top = 8.dp.toPx()
        p.all.forEachIndexed { i, m ->
            val high = low + (size.height - top - low) * (m.cents ?: 0) / most
            val gone = !m.at.plusMinutes(30).isAfter(from)
            val on = !come.isBefore(m.at) && come.isBefore(m.at.plusMinutes(30))
            drawRoundRect(Color(parkColour(m.cents?.let { it * 60 / p.stay.coerceAtLeast(60) })).copy(alpha = if (gone) .3f else 1f), Offset(i * wide + gap / 2, size.height - high), Size(wide - gap, high), CornerRadius(2.dp.toPx()))
            if (on) drawCircle(Color.White, 3.dp.toPx(), Offset((i + .5f) * wide, size.height - high - 5.dp.toPx()))
        }
    }
}
