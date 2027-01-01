package nl.phonekit

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

enum class RideBy(val label: String, val wait: Int, val speed: Double, val bend: Double) {
    METRO("metro", 11, 30.0, 1.25), TRAM("tram", 11, 19.0, 1.3), BUS("bus", 13, 21.0, 1.3), TRAIN("train", 14, 50.0, 1.15), FOOT("foot", 0, 4.6, 1.25)
}

/**
 * A place at the edge of a town where you go on by public transport. There is no open list with the right prices, so
 * these were looked up by hand on 1 January 2027. The amounts are in cents, for each 24 hours.
 */
class ParkRide(
    val name: String, val lat: Double, val lon: Double, val by: RideBy, val cents: Int,
    /** On weekdays before ten. */
    val early: Int = cents,
    /** For this many people the ticket to town and back is in the price. */
    val included: Int = 0,
    /** A ticket there and back for each person, when that has a price of its own. */
    val each: Int? = null,
    /** Without an OV card it costs this much. Null when a bank card is fine too. */
    val bank: Int? = null,
    val rule: String, val from: String,
    /** You chose this place yourself, so it isn't a real P+R. The street has its own price there. */ val own: Boolean = false,
) {
    /** The price of this year was found. */
    val sure get() = "not found" !in from && "no date" !in from
}

/** For [park]ing and for the tickets ([ov]) there and back of everybody. [fare] is one ticket, null when that is in the price. [rough]: a part of it is an estimate. */
data class ParkRideCost(val park: Int, val ov: Int, val fare: ParkFare?, val rough: Boolean)

object ParkRides {
    private const val ADAM = "Travel with an OV card, not a bank card. Check in last in the centre on the way back, and pay within an hour after you check out."
    private const val ADAM_FROM = "iamsterdam.com, 1 January 2027"
    private const val RDAM = "Free when you go on by public transport and check in and out. Otherwise €0.50 for 10 minutes, up to €30 a day."
    private const val RDAM_FROM = "Gemeente Rotterdam, tariffs of 2027"
    private const val UTR = "One ticket for parking and public transport there and back, for up to 5 people."
    private const val UTR_FROM = "price of 2026 for Science Park, 2027 not found"
    private const val GRO = "Parking is free, the bus there and back is €6.25 for up to 5 people."
    private const val GRO_FROM = "visitgroningen.nl, no date on the page"
    private const val EHV = "You buy the bus tickets at the same machine, for up to 5 people."
    private const val EHV_FROM = "bravo.info, no date on the page"
    private const val NS = "This price is for people who travel on by train with an OV card. With a bank card you pay the full price."
    private const val NS_FROM = "ns.nl, from 1 December 2026"

    private fun adam(name: String, lat: Double, lon: Double, by: RideBy) = ParkRide("P+R $name", lat, lon, by, 600, 1300, bank = UNKNOWN, rule = ADAM, from = ADAM_FROM)
    private fun rdam(name: String, lat: Double, lon: Double, by: RideBy) = ParkRide("P+R $name", lat, lon, by, 0, rule = RDAM, from = RDAM_FROM)
    private fun utr(name: String, lat: Double, lon: Double, by: RideBy) = ParkRide("P+R $name", lat, lon, by, 850, included = 5, rule = UTR, from = UTR_FROM)
    private fun gro(name: String, lat: Double, lon: Double) = ParkRide("P+R $name", lat, lon, RideBy.BUS, 625, included = 5, rule = GRO, from = GRO_FROM)
    private fun ns(name: String, lat: Double, lon: Double, cents: Int, bank: Int) = ParkRide("P+R $name", lat, lon, RideBy.TRAIN, cents, bank = bank, rule = NS, from = NS_FROM)

    val all = listOf(
        adam("Bos en Lommer", 52.3793, 4.8453, RideBy.TRAM), adam("Olympisch Stadion", 52.3446, 4.8550, RideBy.TRAM),
        adam("RAI", 52.3393, 4.8901, RideBy.METRO), adam("Sloterdijk", 52.3900, 4.8379, RideBy.METRO),
        adam("Zeeburg", 52.3708, 4.9617, RideBy.TRAM), adam("Johan Cruijff ArenA", 52.3137, 4.9405, RideBy.METRO), adam("Noord", 52.4030, 4.9348, RideBy.METRO),
        utr("Science Park", 52.0917, 5.1779, RideBy.TRAM), utr("Westraven", 52.0577, 5.1050, RideBy.TRAM),
        utr("Papendorp", 52.0703, 5.0832, RideBy.BUS), utr("Berlijnplein", 52.0977, 5.0690, RideBy.BUS),
        rdam("Slinge", 51.8736, 4.4769, RideBy.METRO), rdam("Kralingse Zoom", 51.9200, 4.5318, RideBy.METRO), rdam("Alexander", 51.9530, 4.5505, RideBy.METRO),
        rdam("Noorderhelling", 51.8950, 4.5331, RideBy.TRAM), rdam("Meijersplein", 51.9556, 4.4574, RideBy.METRO), rdam("Beverwaard", 51.8856, 4.5695, RideBy.TRAM),
        rdam("Melanchtonweg", 51.9494, 4.4644, RideBy.METRO), rdam("Nesselande", 51.9796, 4.5861, RideBy.METRO), rdam("Hoogvliet Tussenwater", 51.8674, 4.3786, RideBy.METRO),
        gro("Haren", 53.1716, 6.5921), gro("Hoogkerk", 53.1965, 6.5147), gro("Kardinge", 53.2384, 6.5935), gro("Meerstad", 53.2255, 6.6146), gro("Reitdiep", 53.2370, 6.5188),
        ParkRide("P+R Meerhoven", 51.4359, 5.4246, RideBy.BUS, 400, each = 50, rule = EHV, from = EHV_FROM),
        ParkRide("P+R Genneper Parken", 51.4081, 5.4804, RideBy.BUS, 400, each = 50, rule = EHV, from = EHV_FROM),
        ParkRide("P+R Nijmegen-Noord", 51.8820, 5.8624, RideBy.BUS, 350, included = 4, rule = "The parking ticket is also a bus ticket for 4 people.", from = "Gemeente Nijmegen, tariffs of 2027"),
        ParkRide("P+R Nijmegen-West", 51.8365, 5.8010, RideBy.BUS, 0, rule = "Parking is free, you pay for the bus.", from = "anwb.nl, 1 January 2027"),
        ParkRide("P+R Haarlem Spaarnwoude", 52.3836, 4.6715, RideBy.TRAIN, 0, rule = "Parking is free, you pay for the train.", from = "anwb.nl, no date on the page"),
        ParkRide("P+R Overveen", 52.3914, 4.6057, RideBy.TRAIN, 0, rule = "Parking is free, you pay for the train.", from = "anwb.nl, no date on the page"),
        ns("Amsterdam Lelylaan", 52.3592, 4.8337, 700, 1400), ns("Duivendrecht", 52.3227, 4.9358, 700, 1900), ns("Diemen", 52.3452, 4.9670, 250, 850),
        ns("Driebergen-Zeist", 52.0645, 5.2582, 450, 800), ns("Den Haag Laan van NOI", 52.0785, 4.3440, 750, 2150), ns("Den Haag Ypenburg", 52.0549, 4.3910, 400, 1000),
        ns("Schiedam Centrum", 51.9216, 4.4090, 550, 1000), ns("Amersfoort", 52.1550, 5.3722, 700, 1500), ns("Zwolle", 52.5042, 6.0888, 650, 1400), ns("Woerden", 52.0853, 4.8924, 0, 1150),
    )

    private const val START = 121
    private const val UNKNOWN = -1

    /** A place you chose yourself. How you go on from there is a guess by how far it is. */
    fun own(p: ParkPlace, to: ParkSpot): ParkRide {
        val by = p.at.far(to).let { if (it < 1500) RideBy.FOOT else if (it < 7000) RideBy.BUS else RideBy.TRAIN }
        return ParkRide(p.name, p.at.lat, p.at.lon, by, 0, rule = if (by == RideBy.FOOT) "" else "The trip is a guess. Transit route shows the real one.", from = "", own = true)
    }

    /** The prices of the P+Rs are for this year. */
    private val UNTIL = LocalDate.of(2027, 12, 31)

    /** About what one person pays for one way, for a distance in a straight line. [ParkFares] has the real prices. */
    fun ticket(by: RideBy, km: Double): Int = (km * by.bend).let { far ->
        if (by == RideBy.FOOT) return 0
        if (by != RideBy.TRAIN) return START + (far * 22).roundToInt()
        // The train goes by steps. Up to eight kilometres it is always the same.
        val steps = listOf(8 to 300, 9 to 330, 10 to 350, 20 to 580, 30 to 800, 40 to 1020, 50 to 1240, 75 to 1800, 100 to 2270, 150 to 2880, 200 to 3330)
        if (far <= 8) return 300
        val after = steps.indexOfFirst { it.first >= far }.takeIf { it > 0 } ?: return 3330
        val (a, x) = steps[after - 1]
        val (b, y) = steps[after]
        (x + (far - a) / (b - a) * (y - x)).roundToInt()
    }

    fun minutes(by: RideBy, km: Double) = by.wait + (km * by.bend / by.speed * 60).roundToInt()

    /** Parking, and the tickets there and back for everybody. Null when the price without an OV card isn't known. */
    fun cost(r: ParkRide, come: LocalDateTime, stay: Int, people: Int, card: Boolean, to: ParkSpot): ParkRideCost? {
        if (!card && r.bank == UNKNOWN) return null
        val days = max(1, ceil(stay / 1440.0).toInt())
        val weekday = come.dayOfWeek != DayOfWeek.SATURDAY && come.dayOfWeek != DayOfWeek.SUNDAY
        val day = if (!card && r.bank != null) r.bank else if (weekday && come.hour < 10) r.early else r.cents
        val pay = max(0, people - r.included)
        val fare = if (pay == 0) null else r.each?.let { ParkFare(it, r.sure, r.by.label.replaceFirstChar { c -> c.uppercase() }) } ?: ParkFares.of(r, to, come.toLocalDate())
        return ParkRideCost(day * days, pay * (r.each ?: (2 * (fare?.cents ?: 0))), fare, !r.sure || come.toLocalDate().isAfter(UNTIL) || fare?.sure == false)
    }
}
