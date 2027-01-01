package nl.phonekit

import java.time.LocalDate
import java.time.LocalDateTime

/** What parking costs when you arrive at [at]. Null when that isn't known, or you can't stay that long. */
class ParkMoment(val at: LocalDateTime, val cents: Int?, val name: String, /** It is an estimate. */ val rough: Boolean = false)

/** From [from] until [to] it stays the same. */
class ParkStretch(val from: LocalDateTime, val to: LocalDateTime, val cents: Int?, val name: String, val rough: Boolean = false)

object ParkDay {
    private const val STEP = 15L

    /** What [stay] minutes cost in one place when you arrive at [t]. */
    fun place(d: ParkData, c: ParkChoice, t: LocalDateTime, stay: Int, people: Int, card: Boolean, to: ParkSpot?): ParkMoment {
        val cost = cost(d, c, t, stay)
        val date = t.toLocalDate().number()
        if (c.ride != null && !c.ride.own && to != null) return ParkRides.cost(c.ride, t, stay, people, card, to).let { ParkMoment(t, it?.let { p -> p.park + p.ov }, c.name, it?.rough == true) }
        return ParkMoment(t, if (c.ride != null && c.ride.own) cost?.cents.let { p -> (if (c.zone == null) 0 else p)?.plus(c.ov) } else cost?.takeIf { it.longest == 0 || it.longest >= stay }?.cents, c.name, if (cost == null) c.about(date) else cost.unsure || c.old(date) || c.fare?.sure == false)
    }

    /** The cheapest way near a place when you arrive at [t], from what is sure. Streets where nothing is known are left out. */
    fun around(d: ParkData, ask: ParkAsk, t: LocalDateTime, /** Zones that are too far on foot after all. */ far: Set<String> = emptySet(), group: ParkGroup = ParkGroup.ALL): ParkMoment {
        val a = ask.copy(come = t)
        val best = ParkPlan.start(d, a).filter { c ->
            group.has(c) && c.sort != ParkSort.FREE && c.there != null && (c.ride != null || c.zone?.id !in far) && !c.over(a.stay) && !c.old(t.toLocalDate().number()) && ParkPlan.over(c, a.copy(spend = 0)) == null
        }.minWithOrNull(compareBy({ it.there }, { it.walk }))
        return ParkMoment(t, best?.there, best?.let { b -> b.name.ifEmpty { b.sort.label } }.orEmpty(), best?.about(t.toLocalDate().number()) == true)
    }

    /** What one hour costs when you arrive at [t]. */
    fun hour(d: ParkData, c: ParkChoice, t: LocalDateTime) = cost(d, c, t, 60).let { ParkMoment(t, it?.cents, c.name, it?.unsure == true || c.old(t.toLocalDate().number())) }

    /** What one hour costs, from midnight to midnight. */
    fun hours(d: ParkData, c: ParkChoice, day: LocalDate): List<ParkStretch> = stretches(times(day, STEP) { t -> ParkMoment(t, cost(d, c, t, 60)?.cents, "") }, 4)

    /** A whole day, from midnight to midnight. */
    fun whole(d: ParkData, c: ParkChoice, day: LocalDate): Int? = cost(d, c, day.atStartOfDay(), 1440)?.takeIf { it.longest == 0 || it.longest >= 1440 }?.cents

    private fun cost(d: ParkData, c: ParkChoice, t: LocalDateTime, stay: Int): ParkCost? = when {
        c.zone == null -> null
        c.sort == ParkSort.STREET || c.ride?.own == true -> ParkPlan.here(d, c.at, t, stay)?.second
        else -> d.price(c.zone, t, stay)
    }

    /**
     * What an hour costs at each half hour of a day, from what one hour costs when you arrive then. The half hour before a
     * change has a bit of both prices, so it gets the one from before.
     */
    fun rates(all: List<ParkMoment>): List<ParkMoment> {
        val made = ArrayList<ParkMoment>()
        all.forEachIndexed { i, m ->
            val before = made.lastOrNull()
            val next = all.getOrNull(i + 1)
            made += if (before != null && next != null && m.cents != before.cents && m.cents != next.cents) ParkMoment(m.at, before.cents, before.name, before.rough) else m
        }
        // The last one runs into the next day.
        if (made.size > 2 && made.last().cents != made[made.size - 2].cents) made[made.lastIndex] = made[made.size - 2].let { ParkMoment(made.last().at, it.cents, it.name, it.rough) }
        return made
    }

    /** One day with a moment for every half hour. */
    fun day(day: LocalDate, one: (LocalDateTime) -> ParkMoment) = times(day, 30, one)

    private fun times(day: LocalDate, step: Long, one: (LocalDateTime) -> ParkMoment) = (0 until 1440 / step).map { one(day.atStartOfDay().plusMinutes(it * step)) }

    /** Puts what is the same together. Shorter than [least] moments is only the change from one price to the next. */
    fun stretches(all: List<ParkMoment>, least: Int = 1): List<ParkStretch> {
        val runs = ArrayList<MutableList<ParkMoment>>()
        for (m in all) if (runs.lastOrNull()?.last()?.let { it.cents == m.cents && it.name == m.name } == true) runs.last() += m else runs += mutableListOf(m)
        val long = runs.filter { it.size >= least }
        val kept = ArrayList<MutableList<ParkMoment>>()
        for (r in long) if (kept.lastOrNull()?.last()?.let { it.cents == r[0].cents && it.name == r[0].name } == true) kept.last() += r else kept += r
        val end = all.last().at.toLocalDate().plusDays(1).atStartOfDay()
        return kept.mapIndexed { i, r -> ParkStretch(if (i == 0) all[0].at else r[0].at, kept.getOrNull(i + 1)?.get(0)?.at ?: end, r[0].cents, r[0].name, r.any { it.rough }) }
    }

    /** When it is the cheapest to arrive, after [now]. */
    fun cheapest(all: List<ParkMoment>, now: LocalDateTime): List<ParkStretch> {
        val rest = all.filter { it.at.plusMinutes(30).isAfter(now) }
        val least = rest.mapNotNull { it.cents }.minOrNull() ?: return emptyList()
        return stretches(rest.map { ParkMoment(it.at, if (it.cents == least) least else null, "", it.rough) }).filter { it.cents != null }
    }
}
