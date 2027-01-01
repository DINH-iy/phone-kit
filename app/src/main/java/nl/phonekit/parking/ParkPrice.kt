package nl.phonekit

import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.ceil
import kotlin.math.roundToInt

/** What parking costs. [since] is from when the oldest price in it is, as 20270131. */
class ParkCost(
    val cents: Int, val since: Int,
    /** You may not stay longer than this many minutes. 0 is no limit. */
    val longest: Int,
    /** It is a holiday that this place says nothing about. */
    val unsure: Boolean,
    /** What you pay for, in order. */
    val pieces: List<Piece>,
) {
    /** [from] and [to] are minutes from the midnight before you come. [ticket] is a day or evening ticket. */
    class Piece(val from: Int, val to: Int, val cents: Int, val ticket: Boolean)
}

/** What it costs for each started piece of time, added up over the parts of a fare. */
private fun fare(parts: List<ParkPart>, minutes: Int): Double {
    if (minutes <= 0) return 0.0
    val p = parts.lastOrNull { it.start < minutes } ?: return 0.0
    val steps = if (p.step > 0) ceil((minutes - p.start).toDouble() / p.step - 1e-9) else 1.0
    return p.before + steps * p.amount
}

private class PaidTime(val from: Int, val to: Int, val fare: String, val longest: Int, val parts: List<ParkPart>)

val ParkDays = listOf("MAANDAG", "DINSDAG", "WOENSDAG", "DONDERDAG", "VRIJDAG", "ZATERDAG", "ZONDAG")

fun LocalDate.number() = year * 10000 + monthValue * 100 + dayOfMonth

/** The days with other rules in a lot of places. */
fun holiday(d: LocalDate): String? {
    // Easter, as Gauss counted it.
    val a = d.year % 19; val b = d.year / 100; val c = d.year % 100
    val e = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
    val f = (32 + 2 * (b % 4) + 2 * (c / 4) - e - c % 4) % 7
    val g = e + f - 7 * ((a + 11 * e + 22 * f) / 451) + 114
    val easter = LocalDate.of(d.year, g / 31, g % 31 + 1)
    val king = LocalDate.of(d.year, 4, 27).let { if (it.dayOfWeek.value == 7) it.minusDays(1) else it }
    return when (d) {
        LocalDate.of(d.year, 1, 1) -> "New Year's Day"
        easter -> "Easter"
        easter.plusDays(1) -> "Easter Monday"
        king -> "King's Day"
        LocalDate.of(d.year, 5, 5) -> if (d.year % 5 == 0) "Liberation Day" else null
        easter.plusDays(39) -> "Ascension Day"
        easter.plusDays(49) -> "Whit Sunday"
        easter.plusDays(50) -> "Whit Monday"
        LocalDate.of(d.year, 12, 25), LocalDate.of(d.year, 12, 26) -> "Christmas"
        else -> null
    }
}

/** What parking in [z] costs, in the cheapest way: by the minute, with a day ticket, or both. Null when that isn't known. */
fun ParkData.price(z: ParkZone, come: LocalDateTime, minutes: Int): ParkCost? {
    val day0 = come.toLocalDate()
    val start = come.hour * 60 + come.minute
    val end = start + minutes
    val today = day0.number()
    var unsure = false

    fun slots(rule: String): List<PaidTime> = (0..(end - 1) / 1440).flatMap { n ->
        val day = day0.plusDays(n.toLong())
        val date = day.number()
        val all = frames["${z.manager}|$rule"].orEmpty().filter { it.from <= date && it.to > date }
        val names = special["${z.manager}|$date"]
        val own = if (names == null) emptyList() else all.filter { it.day in names }
        if (names == null && holiday(day) != null) unsure = true
        own.ifEmpty { all.filter { it.day == ParkDays[day.dayOfWeek.value - 1] } }.filter { it.fare.isNotEmpty() && it.end > it.start }.map { f ->
            PaidTime(
                n * 1440 + f.start, n * 1440 + f.end, f.fare, f.longest,
                parts["${z.manager}|${f.fare}"].orEmpty().filter { it.from <= date && it.to > date }.sortedBy { it.start },
            )
        }
    }.sortedBy { it.from }

    val now = z.rules.filter { it.from <= today && it.to > today }.distinctBy { it.id }
    // Without any time or price it is not free, but not known.
    if (now.none { r -> frames["${z.manager}|${r.id}"].orEmpty().any { it.from <= today && it.to > today && it.fare.isNotEmpty() && "${z.manager}|${it.fare}" in parts } }) return null
    val products = now.map { it to slots(it.id) }
    if (products.any { (_, s) -> s.any { it.from < end && it.to > start && it.parts.isEmpty() } }) return null
    val paid = products.filter { !it.first.extra }.ifEmpty { products }

    /** What one way of paying costs from [i] to [j], or null when it isn't there all that time. */
    fun span(all: List<PaidTime>, i: Int, j: Int): Double? {
        var t = i
        var sum = 0.0
        var code = ""
        var gone = 0
        for (s in all) {
            if (s.to <= t || s.from >= j) continue
            if (s.from > t) return null
            val e = minOf(j, s.to)
            if (s.fare != code) { code = s.fare; gone = 0 }
            sum += fare(s.parts, gone + e - t) - fare(s.parts, gone)
            gone += e - t
            t = e
            if (t >= j) break
        }
        return if (t >= j) sum else null
    }

    val times = sortedSetOf(start, end)
    for ((_, all) in products) for (s in all) { if (s.from in start + 1..<end) times += s.from; if (s.to in start + 1..<end) times += s.to }
    val t = times.toList()
    val best = DoubleArray(t.size) { if (it == 0) 0.0 else Double.MAX_VALUE }
    val via = arrayOfNulls<Pair<Int, ParkCost.Piece>>(t.size)
    for (i in 0 until t.lastIndex) {
        if (best[i] == Double.MAX_VALUE) continue
        fun take(j: Int, cost: Double, ticket: Boolean) {
            if (best[i] + cost >= best[j] - 1e-9) return
            best[j] = best[i] + cost
            via[j] = i to ParkCost.Piece(t[i], t[j], (cost * 100).roundToInt(), ticket)
        }
        if (paid.none { (_, all) -> all.any { it.from < t[i + 1] && it.to > t[i] } }) take(i + 1, 0.0, false)
        for (j in i + 1..t.lastIndex) for ((r, all) in products) span(all, t[i], t[j])?.let { take(j, it, r.extra) }
    }
    if (best.last() == Double.MAX_VALUE) return null
    val pieces = ArrayList<ParkCost.Piece>()
    var at = t.lastIndex
    while (at > 0) via[at]!!.let { (from, p) -> pieces.add(0, p); at = from }
    val used = products.flatMap { it.second }.filter { it.from < end && it.to > start }
    return ParkCost(
        (best.last() * 100).roundToInt(), used.minOfOrNull { s -> s.parts.maxOf { it.from } } ?: today,
        // With more than one way to pay, the most generous one counts.
        paid.flatMap { it.second }.filter { it.from <= start && it.to > start }.let { l -> if (l.isEmpty() || l.any { it.longest == 0 }) 0 else l.maxOf { it.longest } },
        unsure, pieces,
    )
}
