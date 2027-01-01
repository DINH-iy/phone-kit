package nl.phonekit

import java.io.InputStream
import java.time.LocalDate
import java.util.Base64
import kotlin.math.roundToInt

/** What a ticket costs for one person, one way, in cents. Only when it is [sure] it is the real price. [by] is what you take, and [to] is where you get out. A [deal] is one price for everybody, there and back. */
class ParkFare(val cents: Int, val sure: Boolean, val by: String, val to: String = "", val deal: Boolean = false)

/** An amount, with a "~" when it is [rough]: then it is an estimate. */
fun price(cents: Int?, rough: Boolean): String = if (cents == null) "?" else if (!rough) euro(cents) else if (cents == 0) say("Free?") else "~" + euro(cents)

/**
 * The prices of public transport that the companies publish themselves: NS between all its stations, and GVB and RET from
 * each P+R to every stop where you get without changing. It is a file in the app, made with tools/fares/make.cjs.
 */
object ParkFares {
    private class Stop(val at: ParkSpot, val name: String, val by: String, val cents: Int)
    private class City(val until: LocalDate, val stops: List<Stop>)
    private class Trains(val until: LocalDate, /** What each number of units costs. */ val cents: IntArray, val stations: List<Stop>, /** For each station the units to the ones before it. */ val units: ByteArray)

    @Volatile private var trains: Trains? = null
    @Volatile private var cities = emptyMap<String, City>()

    /** As far as you walk from a stop. In metres in a straight line. */
    private const val NEAR = 900
    private const val NEAR_TRAIN = 1200
    /** Further than this from all stops, another bus doesn't help either. */
    private const val REACH = 2500

    fun read(from: InputStream) {
        val all = from.bufferedReader().readLines().iterator()
        val ns = all.next().split(' ')
        val count = all.next().substringAfter(' ').toInt()
        val stations = List(count) { all.next().split(' ', limit = 3).let { (lat, lon, name) -> Stop(ParkSpot(lat.toDouble(), lon.toDouble()), name, "", 0) } }
        val units = Base64.getDecoder().decode(all.next())
        val rides = HashMap<String, City>()
        while (all.hasNext()) {
            val (_, until, stops, name) = all.next().split(' ', limit = 4)
            rides[name] = City(LocalDate.parse(until), List(stops.toInt()) {
                val (by, cents, lat, lon, stop) = all.next().split(' ', limit = 5)
                Stop(ParkSpot(lat.toDouble(), lon.toDouble()), stop, by.lowercase().replaceFirstChar { it.uppercase() }.replace('/', ' '), cents.toInt())
            })
        }
        cities = rides
        trains = Trains(LocalDate.parse(ns[1]), ns.drop(2).map { it.toInt() }.toIntArray(), stations, units)
    }

    /** From the P+R [r] to [to] on that [day]. Without a published price for the whole trip it is an estimate. */
    fun of(r: ParkRide, to: ParkSpot, day: LocalDate): ParkFare {
        val at = ParkSpot(r.lat, r.lon)
        if (r.by == RideBy.FOOT) return ParkFare(0, true, "")
        cities[r.name]?.let { city ->
            val near = city.stops.map { it to it.at.far(to) }
            val least = near.minOfOrNull { it.second } ?: return@let
            // Of the stops that are about as near, the one with the lowest price.
            if (least <= NEAR) return near.filter { it.second <= least + 150 }.minBy { it.first.cents }.first.let { ParkFare(it.cents, !day.isAfter(city.until), it.by, it.name) }
        }
        if (r.by == RideBy.TRAIN) train(at, to, day)?.let { return it }
        return ParkFare(ParkRides.ticket(r.by, at.far(to) / 1000), false, r.by.word.replaceFirstChar { it.uppercase() })
    }

    /** Its metro, tram or bus gets near [to]. True when we don't have its stops. */
    fun near(r: ParkRide, to: ParkSpot) = cities[r.name]?.stops?.any { it.at.far(to) < REACH } ?: true

    /** Both are at the same station. */
    fun same(a: ParkSpot, b: ParkSpot) = trains?.stations.orEmpty().let { all -> all.isNotEmpty() && all.minBy { it.at.far(a) } === all.minBy { it.at.far(b) } }

    private fun train(from: ParkSpot, to: ParkSpot, day: LocalDate): ParkFare? {
        val t = trains ?: return null
        val a = t.stations.indices.minBy { t.stations[it].at.far(from) }
        val b = t.stations.indices.minBy { t.stations[it].at.far(to) }
        if (a == b || t.stations[a].at.far(from) > NEAR) return null
        val (low, high) = if (a < b) a to b else b to a
        val units = t.units[high * (high - 1) / 2 + low].toInt() and 255
        if (units >= t.cents.size) return null
        val rest = t.stations[b].at.far(to)
        val name = t.stations[b].name
        if (rest <= NEAR_TRAIN) return ParkFare(t.cents[units], !day.isAfter(t.until), "Train", name)
        // From the station you still need a tram or a bus.
        return ParkFare(t.cents[units] + ParkRides.ticket(RideBy.BUS, rest / 1000), false, "Train and bus")
    }
}
