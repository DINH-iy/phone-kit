package nl.phonekit

import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** A point on the map. */
data class ParkSpot(val lat: Double, val lon: Double) {
    /** In metres, in a straight line. */
    fun far(to: ParkSpot) = hypot((to.lat - lat) * METRE, (to.lon - lon) * METRE * cos(Math.toRadians(lat)))
    fun moved(north: Double, east: Double) = ParkSpot(lat + north / METRE, lon + east / (METRE * cos(Math.toRadians(lat))))

    private companion object { const val METRE = 111_195.0 }
}

/** What you ask: to go [to] a place, [come] there at a time and [stay] that many minutes. */
data class ParkAsk(
    val to: ParkSpot, val come: LocalDateTime, val stay: Int, val people: Int, /** The longest walk in minutes. */ val walk: Int,
    /** With an OV card instead of a bank card. */ val card: Boolean,
    val from: ParkSpot?, /** What driving a kilometre costs, in cents. */ val perKm: Double,
    /** You leave at [come] instead of being there then. */ val leave: Boolean = false,
    /** For parking and tickets, in cents. 0 is no limit. */ val spend: Int = 0,
    /** The longest trip in public transport in minutes. 0 is none at all. */ val ride: Int = Int.MAX_VALUE,
    /** What a minute of your time is worth, in cents. More is more comfort. */ val minute: Int = 15,
    /** A place you thought of yourself, to compare with the rest. */ val own: ParkPlace? = null,
    /** You leave at this moment, also when you come later than [come]. */ val until: LocalDateTime? = null,
    /** A place you saved. It is always in the list, also when it is over your limits now. */ val keep: ParkTrip? = null,
) {
    /** The same, for when you get there at another time. */
    fun at(t: LocalDateTime) = if (until == null) this else copy(stay = ChronoUnit.MINUTES.between(t, until).toInt().coerceAtLeast(1))
}

enum class ParkSort(private val word: String) { FREE("Free street"), STREET("Street"), BLUE("Blue zone"), GARAGE("Garage"), LOT("Car park"), RIDE("P+R"); val label get() = say(word) }

/** What belongs together in the row of buttons above the list. */
enum class ParkGroup(private val word: String, private vararg val sorts: ParkSort) {
    ALL("All", *ParkSort.entries.toTypedArray()), STREET("Street", ParkSort.STREET, ParkSort.FREE, ParkSort.BLUE), GARAGE("Garage", ParkSort.GARAGE, ParkSort.LOT), RIDE("P+R", ParkSort.RIDE);

    val label get() = say(word)
    fun has(c: ParkChoice) = c.sort in sorts
}

/** What the cheapest one costs, if it [fits] in the limits, and if the price is [sure] or from years ago. [about]: it is not the real price for sure. */
data class ParkLeast(val cents: Int, val fits: Boolean, val sure: Boolean, val about: Boolean)

/** One way to park. */
class ParkChoice(
    val sort: ParkSort, val name: String, val at: ParkSpot, val zone: ParkZone?, val ride: ParkRide?, val cost: ParkCost?,
    /** For parking, null when it isn't known. */ val park: Int?, /** For the tickets. */ val ov: Int = 0,
    /** On foot, or in public transport. */ val walk: Int = 0,
    val km: Double? = null, val drive: Int? = null, val fuel: Int = 0,
    /** When the car is there, if that isn't the time that was asked. */ val come: LocalDateTime? = null,
    /** The car goes to another place halfway. This one is then about both of them together. */ val move: ParkMove? = null,
    /** One ticket, when you need one. */ val fare: ParkFare? = null, /** A part of the price is an estimate. */ private val rough: Boolean = false,
) {
    val total get() = park?.let { it + ov + fuel }
    /** Without the driving, which is about the same for all of them. */
    val there get() = park?.let { it + ov }
    val minutes get() = (drive ?: 0) + walk
    /** The price is from years ago, as garages seldom change it. */
    fun old(today: Int) = cost != null && sort != ParkSort.STREET && cost.cents > 0 && cost.since < today - 15_000
    /** Not the real price for sure: it is old, it is an estimate, or there are other rules on a holiday. Or it is only probably free. */
    fun about(today: Int) = rough || old(today) || cost?.unsure == true || sort == ParkSort.FREE
    fun over(stay: Int) = cost != null && cost.longest in 1..<stay

    fun at(come: LocalDateTime) = ParkChoice(sort, name, at, zone, ride, cost, park, ov, walk, km, drive, fuel, come, move, fare, rough)

    fun with(at: ParkSpot = this.at, name: String = this.name, walk: Int = this.walk, km: Double? = this.km, drive: Int? = this.drive, fuel: Int = this.fuel) =
        ParkChoice(sort, name, at, zone, ride, cost, park, ov, walk, km, drive, fuel, come, move, fare, rough)
}

/** First at one place, and [at] that time to the [next] one. [drive] is how many minutes that takes. */
class ParkMove(val at: LocalDateTime, val first: ParkChoice, val next: ParkChoice, val drive: Int)

/** One of the best ways to park, and why. Against the fastest one it [saves] cents, and there and back it is so many minutes [longer]. */
class ParkTip(val why: String, val choice: ParkChoice, val saves: Int = 0, val longer: Int = 0, /** With the fuel, or a price that is an estimate. */ val rough: Boolean = false)

object ParkPlan {
    /** About how far you walk in a minute in a straight line, in metres. Streets are never straight. */
    private const val STRIDE = 62.0

    /** The area for paid parking on the street here, and what it costs. An area that is only about day tickets goes together with the other one. */
    fun here(d: ParkData, at: ParkSpot, come: LocalDateTime, stay: Int): Pair<ParkZone, ParkCost?>? {
        val all = d.zones.filter { it.kind == ParkKind.STREET && it.has(at.lat, at.lon) }.map { it to d.price(it, come, stay) }
        val main = all.filter { !it.first.ticket }.ifEmpty { all }
        // When two say something else, the dear one is the safe one.
        val best = main.maxByOrNull { it.second?.cents ?: Int.MAX_VALUE } ?: return null
        val cost = best.second ?: return best
        val day = all.filter { it.first.ticket }.mapNotNull { it.second }.minByOrNull { it.cents }
        return best.first to if (day != null && day.cents < cost.cents) day else cost
    }

    /** The nearest meter for [z]: what you pay at another one is not for here. Further than a quarter of an hour is no help. */
    fun meter(d: ParkData, z: ParkZone, at: ParkSpot): ParkMeter? {
        val codes = z.codes.toHashSet()
        return d.meters.filter { it.manager == z.manager && it.code in codes }.minByOrNull { it.at.far(at) }?.takeIf { it.at.far(at) < STRIDE * 15 }
    }

    /** What you type in a parking app at [at]. A zone can have a code for each street or meter, and then it is the one on the nearest meter. */
    fun code(d: ParkData, z: ParkZone, at: ParkSpot): String? = z.codes.singleOrNull() ?: meter(d, z, at)?.takeIf { it.at.far(at) < 300 }?.code

    /** Where the edge of [z] is the nearest, and then a bit inside. */
    private fun nearest(z: ParkZone, to: ParkSpot): ParkSpot {
        if (z.has(to.lat, to.lon)) return to
        val wide = 111_195.0 * cos(Math.toRadians(to.lat))
        var least = Double.MAX_VALUE
        var px = 0.0
        var py = 0.0
        fun x(v: Int) = (v / ParkZone.GRID - to.lon) * wide
        fun y(v: Int) = (v / ParkZone.GRID - to.lat) * 111_195.0
        for (r in z.rings) for (i in r.indices step 2) {
            val j = if (i == 0) r.size - 2 else i - 2
            val ax = x(r[j]); val ay = y(r[j + 1])
            val bx = x(r[i]) - ax; val by = y(r[i + 1]) - ay
            val long = bx * bx + by * by
            val t = if (long == 0.0) 0.0 else (-(ax * bx + ay * by) / long).coerceIn(0.0, 1.0)
            val cx = ax + t * bx; val cy = ay + t * by
            val far = hypot(cx, cy)
            if (far < least) { least = far; px = cx; py = cy }
        }
        val more = (least + 20) / max(least, 1.0)
        val inside = to.moved(py * more, px * more)
        return if (z.has(inside.lat, inside.lon)) inside else to.moved(py, px)
    }

    private fun near(z: ParkZone, to: ParkSpot, metres: Double): Boolean {
        val north = (metres / 111_195.0 * ParkZone.GRID).toInt()
        val east = (north / cos(Math.toRadians(to.lat))).toInt()
        val x = (to.lon * ParkZone.GRID).toInt()
        val y = (to.lat * ParkZone.GRID).toInt()
        return x > z.west - east && x < z.east + east && y > z.south - north && y < z.north + north
    }

    /** What could do, before it is known how far it really is. The best ones come later, see [finish]. */
    fun start(d: ParkData, ask: ParkAsk): List<ParkChoice> {
        val reach = ask.walk * STRIDE * 1.15
        val close = d.zones.filter { it.rings.isNotEmpty() && near(it, ask.to, reach) }
        val made = ArrayList<ParkChoice>()

        // Streets: each time you walk further it has to be cheaper.
        var least = Int.MAX_VALUE
        close.filter { it.kind == ParkKind.STREET && !it.ticket }.map { it to nearest(it, ask.to) }.filter { it.second.far(ask.to) < reach }.sortedBy { it.second.far(ask.to) }.forEach { (_, at) ->
            val (zone, cost) = here(d, at, ask.come, ask.stay) ?: return@forEach
            if (cost == null || cost.cents >= least) return@forEach
            if (cost.longest == 0 || cost.longest >= ask.stay) least = cost.cents
            made += ParkChoice(ParkSort.STREET, zone.name, at, zone, null, cost, cost.cents, walk = walk(at, ask.to))
        }
        close.filter { it.kind == ParkKind.BLUE }.forEach { z ->
            val longest = disc(d, z, ask.come, ask.stay) ?: return@forEach
            val at = nearest(z, ask.to)
            if (at.far(ask.to) < reach && longest >= ask.stay && here(d, at, ask.come, ask.stay) == null)
                made += ParkChoice(ParkSort.BLUE, z.name, at, z, null, null, 0, walk = walk(at, ask.to))
        }

        // Streets where nothing is known about paying. Two in each direction, so there is a choice when one is a canal.
        if (least > 0 && close.any { it.kind == ParkKind.STREET }) {
            val walls = close.filter { it.kind == ParkKind.STREET || it.kind == ParkKind.BLUE || it.kind == ParkKind.PERMIT }
            for (way in 0 until 12) {
                var found = 0
                var far = 100.0
                while (far < reach && found < 2) {
                    val at = ask.to.moved(far * cos(way * PI / 6), far * sin(way * PI / 6))
                    if (walls.none { it.has(at.lat, at.lon) } && open(at, walls)) {
                        made += ParkChoice(ParkSort.FREE, "", at, null, null, null, 0, walk = walk(at, ask.to))
                        found++
                        far += 120
                    }
                    far += 60
                }
            }
        }

        d.zones.filter { (it.kind == ParkKind.GARAGE || it.kind == ParkKind.LOT) && near(ParkSpot(it.lat, it.lon), ask.to, reach) }.forEach { z ->
            val at = ParkSpot(z.lat, z.lon)
            val cost = inside(d, z, ask.come, ask.stay)
            made += ParkChoice(if (z.kind == ParkKind.LOT) ParkSort.LOT else ParkSort.GARAGE, z.name, at, z, null, cost, cost?.cents, walk = walk(at, ask.to))
        }

        ParkRides.all.map { it to ParkSpot(it.lat, it.lon).far(ask.to) / 1000 }.filter { it.second in 1.2..12.0 }.sortedBy { it.second }.asSequence()
            .mapNotNull { (r, km) -> ParkRides.cost(r, ask.come, ask.stay, ask.people, ask.card, ask.to)?.let { Triple(r, km, it) } }.take(6).forEach { (r, km, cost) ->
            val (park, ov, fare, rough) = cost
            made += ParkChoice(ParkSort.RIDE, r.name, ParkSpot(r.lat, r.lon), null, r, null, park, ov, ParkRides.minutes(r.by, km), fare = fare, rough = rough)
        }
        ask.keep?.let { k -> kept(d, k, ask)?.let { new ->
            // A street without a zone is found again by its place, and there it can be any of these.
            if (k.sort == ParkSort.FREE) made.removeAll(k::fits)
            if (made.none(k::fits)) made += new
        } }
        ask.own?.let { made += own(d, ParkRides.own(it, ask.to), ask, ask.come) }
        return made
    }

    /** A place you saved, as it is now. Null when it doesn't exist any more. */
    private fun kept(d: ParkData, k: ParkTrip, ask: ParkAsk): ParkChoice? {
        val walk = walk(k.at, ask.to)
        val zone = k.zone?.let { id -> d.zones.find { it.id == id } }
        return when (k.sort) {
            ParkSort.FREE -> ParkChoice(k.sort, k.name, k.at, null, null, null, 0, walk = walk)
            ParkSort.STREET -> here(d, k.at, ask.come, ask.stay)?.let { (z, cost) -> ParkChoice(k.sort, z.name, k.at, z, null, cost, cost?.cents, walk = walk) }
            ParkSort.BLUE -> zone?.let { ParkChoice(k.sort, it.name, k.at, it, null, null, 0, walk = walk) }
            ParkSort.GARAGE, ParkSort.LOT -> zone?.let { z -> inside(d, z, ask.come, ask.stay).let { ParkChoice(k.sort, z.name, k.at, z, null, it, it?.cents, walk = walk) } }
            ParkSort.RIDE -> ParkRides.all.find { it.name == k.name }?.let { r ->
                val km = k.at.far(ask.to) / 1000
                ParkRides.cost(r, ask.come, ask.stay, ask.people, ask.card, ask.to)?.let { (park, ov, fare, rough) -> ParkChoice(k.sort, r.name, k.at, null, r, null, park, ov, ParkRides.minutes(r.by, km), fare = fare, rough = rough) }
            }
        }
    }

    /** At a place of your own you pay what the street costs there, and then the tickets. */
    private fun own(d: ParkData, r: ParkRide, ask: ParkAsk, come: LocalDateTime): ParkChoice {
        val at = ParkSpot(r.lat, r.lon)
        val km = at.far(ask.to) / 1000
        val street = here(d, at, come, ask.stay)
        val fare = ParkFares.of(r, ask.to, come.toLocalDate())
        return ParkChoice(ParkSort.RIDE, r.name, at, street?.first, r, street?.second, if (street == null) 0 else street.second?.cents, ask.people * 2 * fare.cents, ParkRides.minutes(r.by, km), fare = fare, rough = !fare.sure || street == null)
    }

    /** Not a small hole between the zones. That is a mistake on the map, or a square without cars. */
    private fun open(at: ParkSpot, walls: List<ParkZone>) =
        (0 until 8).count { i -> at.moved(170 * cos(i * PI / 4), 170 * sin(i * PI / 4)).let { p -> walls.none { it.has(p.lat, p.lon) } } } >= 5

    private fun near(at: ParkSpot, to: ParkSpot, metres: Double) = at.far(to) < metres
    fun walk(at: ParkSpot, to: ParkSpot) = (at.far(to) / STRIDE).roundToInt()

    /** How long you may stay in a blue zone with a parking disc. Null when that isn't known. */
    fun disc(d: ParkData, z: ParkZone, come: LocalDateTime, stay: Int): Int? {
        val date = come.toLocalDate().number()
        val day = ParkDays[come.dayOfWeek.value - 1]
        val from = come.hour * 60 + come.minute
        val all = z.rules.filter { it.from <= date && it.to > date }.flatMap { r -> d.frames["${z.manager}|${r.id}"].orEmpty().filter { it.from <= date && it.to > date } }
        if (all.isEmpty()) return null
        val now = all.filter { it.day == day && it.start < from + stay && it.end > from }
        if (now.isEmpty()) return Int.MAX_VALUE
        return now.minOf { it.longest }.takeIf { it > 0 }
    }

    /** The same place with the price for when you get there. */
    fun later(d: ParkData, c: ParkChoice, asked: ParkAsk, come: LocalDateTime): ParkChoice {
        val ask = asked.at(come)
        fun new(zone: ParkZone?, cost: ParkCost?, park: Int?, ov: Int, fare: ParkFare? = c.fare, rough: Boolean = false) = ParkChoice(c.sort, zone?.name ?: c.name, c.at, zone, c.ride, cost, park, ov, c.walk, c.km, c.drive, c.fuel, come, fare = fare, rough = rough)
        return when (c.sort) {
            ParkSort.STREET -> here(d, c.at, come, ask.stay)?.let { (z, cost) -> new(z, cost, cost?.cents, 0) } ?: new(c.zone, c.cost, c.park, 0)
            ParkSort.GARAGE, ParkSort.LOT -> inside(d, c.zone!!, come, ask.stay).let { new(c.zone, it, it?.cents, 0) }
            ParkSort.RIDE -> if (c.ride!!.own) own(d, c.ride, ask, come).let { it.with(walk = c.walk, km = c.km, drive = c.drive, fuel = c.fuel).at(come) } else ParkRides.cost(c.ride, come, ask.stay, ask.people, ask.card, ask.to)?.let { new(null, null, it.park, it.ov, it.fare, it.rough) } ?: new(null, null, c.park, c.ov, rough = true)
            else -> new(c.zone, c.cost, c.park, c.ov)
        }
    }

    /** What is over the limits of [ask], in words, or null when it fits. */
    fun over(c: ParkChoice, ask: ParkAsk): String? {
        val all = ArrayList<String>()
        val there = c.there
        if (ask.spend > 0 && there != null && there > ask.spend) all += say("{price} over", euro(there - ask.spend))
        if (c.move != null) Unit // Both places were looked at already.
        else if (c.sort == ParkSort.RIDE && c.ride?.by != RideBy.FOOT) { if (ask.ride == 0) all += say("uses transit") else if (c.walk > ask.ride) all += say("{n} min longer", c.walk - ask.ride) }
        else if (c.walk > ask.walk) all += say("{n} min more walking", c.walk - ask.walk)
        return all.joinToString(", ").ifEmpty { null }
    }

    /** Money and time together, there and back. To get up and drive the car somewhere else is a bother of its own. */
    private fun worth(c: ParkChoice, ask: ParkAsk) = c.total!! + (2 * c.minutes + if (c.move != null) 10 else 0) * ask.minute

    private fun sure(c: ParkChoice, ask: ParkAsk) = c.total != null && !c.over(ask.stay) && !c.old(ask.come.toLocalDate().number()) && over(c, ask) == null

    /**
     * The best way to park at one place first and at another one later, for when it only costs money for a part of the time.
     * Null when that saves nothing, or when one place for all of the time is cheaper and faster.
     */
    fun move(d: ParkData, all: List<ParkChoice>, ask: ParkAsk): ParkChoice? {
        if (ask.stay !in 90..1440) return null
        val good = all.filter { sure(it, ask) }
        val fast = good.minWithOrNull(compareBy({ it.minutes }, { it.total })) ?: return null
        val free = ask.copy(spend = 0, until = null)
        val able = all.filter { it.sort != ParkSort.BLUE && it.there != null && !it.old(ask.come.toLocalDate().number()) && over(it, free) == null }
        val firsts = able.filter { it.sort != ParkSort.RIDE && it.sort != ParkSort.FREE }
        val come = able.minOfOrNull { it.come ?: ask.come } ?: return null
        val end = ask.until ?: come.plusMinutes(ask.stay.toLong())
        var best: ParkChoice? = null
        var least = Int.MAX_VALUE
        // On the quarters of the clock. The latest one that is as good wins: why get up before you have to.
        var t = come.withMinute(0).plusHours(1)
        while (!t.plusMinutes(45).isAfter(end)) {
            val one = free.copy(stay = ChronoUnit.MINUTES.between(come, t).toInt())
            val two = free.copy(stay = ChronoUnit.MINUTES.between(t, end).toInt())
            // Nobody gets out of bed for this.
            if (one.stay >= 30 && t.hour in 7..21) {
                val a = firsts.map { later(d, it, one, come) }.filter { sure(it, one) }
                val b = able.map { later(d, it, two, t) }.filter { sure(it, two) }
                for (f in a) for (n in b) {
                    if (f.at.far(n.at) < 100 || (f.zone != null && f.zone.id == n.zone?.id)) continue
                    val km = f.at.far(n.at) / 1000 * 1.4
                    val between = 4 + (km * 60 / 25).roundToInt()
                    val out = f.drive ?: 0
                    val c = ParkChoice(
                        f.sort, f.name, f.at, f.zone, null, null, f.park!! + n.park!!, n.ov, f.walk + n.walk + ((between + (n.drive ?: out) - out) / 2.0).roundToInt(),
                        f.km, f.drive, (f.fuel + n.fuel) / 2 + (km * ask.perKm).roundToInt(), f.come, ParkMove(t, f, n, between),
                        rough = f.about(come.toLocalDate().number()) || n.about(t.toLocalDate().number()),
                    )
                    val w = worth(c, ask)
                    if (w > least || c.total!! > fast.total!! - 100 || over(c, ask) != null) continue
                    if (good.any { it.total!! <= c.total!! && it.minutes <= c.minutes }) continue
                    least = w
                    best = c
                }
            }
            t = t.plusMinutes(15)
        }
        return best
    }

    /** From [all] what fits in the limits: the best mix of money and time, the cheapest and the fastest. A [move] and a place of your own are always there too. */
    fun tips(all: List<ParkChoice>, ask: ParkAsk, move: ParkChoice? = null): List<ParkTip> {
        val good = (all + listOfNotNull(move)).filter { sure(it, ask) }
        if (good.isEmpty()) return emptyList()
        val today = ask.come.toLocalDate().number()
        val best = good.minBy { worth(it, ask) }
        val cheap = good.minWith(compareBy({ it.total }, { it.minutes }))
        val fast = good.minWith(compareBy({ it.minutes }, { it.total }))
        val made = LinkedHashMap<ParkChoice, MutableList<String>>()
        made.getOrPut(best) { ArrayList() } += "Best pick"
        made.getOrPut(cheap) { ArrayList() } += "Cheapest"
        made.getOrPut(fast) { ArrayList() } += "Fastest"
        // When one is the best in everything there is room for another good one.
        for (c in good.sortedBy { worth(it, ask) }) if (made.size < 3 && c !in made) made[c] = arrayListOf("Also good")
        // You asked for this one yourself.
        good.find { it.ride?.own == true }?.let { made.getOrPut(it) { ArrayList() }.add(0, "Yours") }
        if (move != null && move in good && move !in made) made[move] = arrayListOf("Or")
        return made.map { (c, why) -> ParkTip(if (why.containsAll(listOf("Best pick", "Cheapest", "Fastest"))) "Best pick" else why.joinToString(" · "), c, fast.total!! - c.total!!, 2 * (c.minutes - fast.minutes), c.fuel != fast.fuel || c.about(today) || fast.about(today)) }
    }

    /** The cheapest of [all] without the driving. Rather one that fits in the limits, and rather one with a price of now. */
    fun least(all: List<ParkChoice>, ask: ParkAsk): ParkLeast? {
        val date = ask.come.toLocalDate().number()
        return all.filter { it.there != null && !it.over(ask.stay) }.map { ParkLeast(it.there!!, over(it, ask) == null, !it.old(date), it.about(date)) }
            .minWithOrNull(compareBy({ !it.sure }, { !it.fits }, { it.cents }))
    }

    /** What a garage or a car park costs. When only this time is free, its price is missing or it is closed: then it isn't known. */
    private fun inside(d: ParkData, z: ParkZone, come: LocalDateTime, stay: Int): ParkCost? = d.price(z, come, stay)?.takeUnless { c ->
        c.cents == 0 && (0L..6L).any { d.price(z, come.toLocalDate().plusDays(it).atStartOfDay(), 1440)?.cents != 0 }
    }

    /** With the real distances, the cheapest first. What is not known for sure comes last. */
    fun finish(d: ParkData, all: List<ParkChoice>, ask: ParkAsk): List<ParkChoice> {
        val today = ask.come.toLocalDate().number()
        val walls = d.zones.filter { it.kind == ParkKind.STREET || it.kind == ParkKind.BLUE || it.kind == ParkKind.PERMIT }
        val good = all.filter { it.sort == ParkSort.RIDE || it.walk <= ask.walk + 2 }.filter { c ->
            // The nearest street may be over the line.
            c.sort != ParkSort.FREE || (c.name.isNotEmpty() && walls.none { it.has(c.at.lat, c.at.lon) })
        }
        val free = good.filter { it.sort == ParkSort.FREE }.sortedBy { it.walk }.distinctBy { it.name }.take(2)
        val rides = good.filter { it.sort == ParkSort.RIDE }.sortedBy { it.total }
        val rest = good.filter { it.sort != ParkSort.FREE && it.sort != ParkSort.RIDE }.sortedWith(compareBy({ it.total ?: Int.MAX_VALUE }, { it.walk }))
        // Garages are often dearer than all streets, but they have to stay in the list.
        val (inside, street) = rest.filter { it.total != null }.partition { ParkGroup.GARAGE.has(it) }
        val list = free + rides + street.take(8) + inside.take(8) + rest.filter { it.total == null }.sortedBy { it.walk }.take(5)
        val kept = ask.keep?.let { k -> if (list.any(k::fits)) null else all.find(k::fits) }
        return (list + listOfNotNull(kept))
            .sortedWith(compareBy({ it.total == null }, { it.over(ask.stay) }, { it.old(today) }, { it.total ?: 0 }, { it.minutes }))
    }
}
