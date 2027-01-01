package nl.phonekit

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class RideBy(val word: String, val wait: Int, val speed: Double, val bend: Double) {
    METRO("metro", 11, 30.0, 1.25), TRAM("tram", 11, 19.0, 1.3), BUS("bus", 13, 21.0, 1.3), TRAIN("train", 14, 50.0, 1.15), FOOT("foot", 0, 4.6, 1.25);

    val label get() = say(word)
}

/** Who may go on from a P+R with a ticket or a card of their own, and still get its price. */
enum class RideOn { NOBODY, OV_CARD, ANYBODY }

/**
 * A place at the edge of a town where you go on by public transport. There is no open list with the right prices, so
 * these come from the sites of the towns, the car parks and NS, read on 1 January 2027. All amounts are in cents.
 */
class ParkRide(
    val name: String, val lat: Double, val lon: Double, val by: RideBy, val rule: String, val from: String,
    /** A ticket there and back to the middle of town for 1, 2, 3… people together. It can be in the price, and then it is 0. */
    val deal: List<Int>? = null, val dealName: String = "P+R ticket",
    val on: RideOn = RideOn.ANYBODY,
    /** The middle of the town. The [deal] only goes that far. */
    val town: ParkSpot? = null,
    /** The price for parking is only for people who go to the middle of the town. */
    val only: Boolean = false,
    /** You chose this place yourself, so it isn't a real P+R. The street has its own price there. */ val own: Boolean = false,
    /** What parking costs when you arrive at a time and stay this many minutes. Null when you can't stay that long. */
    val park: (LocalDateTime, Int) -> Int?,
) {
    /** The price of this year was found. */
    val sure get() = "not found" !in from && "no date" !in from
}

/** For [park]ing and for the tickets ([ov]) there and back of everybody. [fare] is the ticket, null when that is in the price. [rough]: a part of it is an estimate. */
data class ParkRideCost(val park: Int, val ov: Int, val fare: ParkFare?, val rough: Boolean)

object ParkRides {
    private const val ADAM = "Only if you go to the centre and back. Check in last in the centre, and pay within an hour after you check out. Not with a bank card."
    private const val RDAM = "Free if you go on by public transport and check in and out."
    private const val UTR = "Pay at the machine with your P+R ticket. Alone you can use your OV card, but not a bank card."
    private const val GRO = "Buy the ticket from the bus driver, with your bank card."
    private const val EHV = "Buy the bus tickets at the machine in the car park."
    private const val HTM = "Order it online before you go: htm.nl. With tram 1 or 15 to the centre and back."
    private const val BOSCH = "The bus to the centre is in the price, for 4 people."
    private const val NS = "Only if you go on by train, with an OV card or a ticket from the NS app. Not with a bank card."

    private val DAM = ParkSpot(52.3731, 4.8926)
    private val DOM = ParkSpot(52.0907, 5.1214)
    private val MARKT = ParkSpot(53.2188, 6.5665)
    private val HAGUE = ParkSpot(52.0786, 4.3130)
    private val BOSCH_MARKT = ParkSpot(51.6892, 5.3040)
    private val EHV_MARKT = ParkSpot(51.4392, 5.4790)
    private val NIJ_MARKT = ParkSpot(51.8475, 5.8640)
    /** As far as the centre goes, in metres. */
    private const val CENTRE = 3000
    /** And the town itself, where its buses and trams go. */
    private const val TOWN = 8000

    private fun days(stay: Int) = max(1, ceil(stay / 1440.0).toInt())
    private fun daily(cents: Int, next: Int = cents): (LocalDateTime, Int) -> Int? = { _, stay -> cents + (days(stay) - 1) * next }

    /** The card for a group is only sold at three of them. Who arrives before ten pays more for the first day. */
    private fun adam(name: String, lat: Double, lon: Double, by: RideBy, card: Boolean = false) = ParkRide(
        "P+R $name", lat, lon, by, ADAM, "amsterdam.nl, prices of 2027", if (card) listOf(600, 600, 700, 850, 950) else null, "P+R card", RideOn.OV_CARD, DAM, true,
    ) { come, stay -> if (stay > 96 * 60) null else (if (come.hour < 10) 1300 else 600) + (days(stay) - 1) * 600 }

    /** After these [hours] you pay what everybody pays. 0 is always free. */
    private fun rdam(name: String, lat: Double, lon: Double, by: RideBy, hours: Int = 0, from: String = "rotterdam.nl, 1 January 2027") = ParkRide("P+R $name", lat, lon, by, if (hours == 0) "Parking is always free." else RDAM, from) { _, stay ->
        val over = stay - hours * 60
        if (hours == 0 || over <= 0) 0 else over / 1440 * 2300 + min(2300, ceil(over % 1440 / 13.0).toInt() * 50)
    }

    private fun utr(name: String, lat: Double, lon: Double, by: RideBy, from: String = "p1.nl, 1 January 2027") =
        ParkRide("P+R $name", lat, lon, by, UTR, from, List(5) { 550 }, on = RideOn.OV_CARD, town = DOM) { _, stay -> if (stay > 1440) null else 300 }

    private fun gro(name: String, lat: Double, lon: Double) = ParkRide("P+R $name", lat, lon, RideBy.BUS, GRO, "groningenbereikbaar.nl, 1 January 2027", List(5) { 625 }, town = MARKT, park = daily(0))
    private fun ehv(name: String, lat: Double, lon: Double, park: (Int) -> Int) = ParkRide("P+R $name", lat, lon, RideBy.BUS, EHV, "p1.nl, 1 January 2027", List(5) { 50 * it + 50 }, "Bus ticket", town = EHV_MARKT) { _, stay -> park(stay) }
    private fun bosch(name: String, lat: Double, lon: Double) = ParkRide("P+R $name", lat, lon, RideBy.BUS, BOSCH, "s-hertogenbosch.nl, 1 January 2027", List(4) { 0 }, on = RideOn.NOBODY, town = BOSCH_MARKT, park = daily(510))

    /** Free, but it is not said until when, so it is an estimate. */
    private fun free(name: String, lat: Double, lon: Double, by: RideBy, from: String) = ParkRide("P+R $name", lat, lon, by, if (by == RideBy.TRAIN) "Parking is free, you pay for the train." else "Parking is free, you pay for the bus.", "$from, no date on the page", park = daily(0))

    /** At some stations Tuesday and Thursday are [busy], and cost more. You get this price for three days. */
    private fun ns(name: String, lat: Double, lon: Double, cents: Int, busy: Int = cents, from: String = "ns.nl, from 1 December 2026") = ParkRide("P+R $name", lat, lon, RideBy.TRAIN, NS, from) { come, stay ->
        if (days(stay) > 3) null else (0 until days(stay)).sumOf { n -> come.plusDays(n.toLong()).dayOfWeek.let { if (it == DayOfWeek.TUESDAY || it == DayOfWeek.THURSDAY) busy else cents } }
    }

    val all = listOf(
        adam("Bos en Lommer", 52.3793, 4.8453, RideBy.TRAM, true), adam("Olympisch Stadion", 52.3446, 4.8550, RideBy.TRAM),
        adam("RAI", 52.3393, 4.8901, RideBy.METRO, true), adam("Sloterdijk", 52.3900, 4.8379, RideBy.METRO),
        adam("Zeeburg", 52.3708, 4.9617, RideBy.TRAM), adam("Johan Cruijff ArenA", 52.3137, 4.9405, RideBy.METRO, true), adam("Noord", 52.4030, 4.9348, RideBy.METRO),
        utr("Science Park", 52.0917, 5.1779, RideBy.TRAM), utr("Westraven", 52.0577, 5.1050, RideBy.TRAM), utr("Papendorp", 52.0729, 5.0789, RideBy.BUS),
        // The page of this one still has another price than the city gives.
        utr("Berlijnplein", 52.0977, 5.0690, RideBy.BUS, "p1.nl, price of 2027 not found"),
        rdam("Slinge", 51.8726, 4.4770, RideBy.METRO, 24), rdam("Kralingse Zoom", 51.9207, 4.5325, RideBy.METRO, 24), rdam("Alexander", 51.9524, 4.5499, RideBy.METRO, 72),
        rdam("Noorderhelling", 51.8950, 4.5331, RideBy.TRAM, 72), rdam("Meijersplein", 51.9563, 4.4591, RideBy.METRO, 72), rdam("Beverwaard", 51.8841, 4.5664, RideBy.TRAM),
        rdam("Capelsebrug", 51.9203, 4.5585, RideBy.METRO), rdam("Schenkel", 51.9315, 4.5642, RideBy.METRO), rdam("Melanchtonweg", 51.9494, 4.4644, RideBy.METRO),
        rdam("Hoogvliet", 51.8598, 4.3658, RideBy.METRO), rdam("Hoogvliet Tussenwater", 51.8629, 4.3771, RideBy.METRO), rdam("Hoogvliet Zalmplaat", 51.8547, 4.3631, RideBy.METRO),
        rdam("Pernis", 51.8849, 4.3824, RideBy.METRO), rdam("Nesselande", 51.9799, 4.5863, RideBy.METRO, from = "rotterdam.nl, not found in the list"),
        gro("Haren", 53.1716, 6.5921), gro("Hoogkerk", 53.1965, 6.5147), gro("Kardinge", 53.2399, 6.5973), gro("Meerstad", 53.2255, 6.6146), gro("Reitdiep", 53.2370, 6.5188),
        ehv("Meerhoven", 51.4353, 5.4236) { stay -> if (stay <= 60) 150 else 400 + (days(stay) - 1) * 500 },
        ehv("Genneper Parken", 51.4081, 5.4804) { stay -> (days(stay) - 1) * 400 + min(400, ceil((stay - (days(stay) - 1) * 1440) / 60.0).toInt() * 150) },
        // The ticket for the first one is in the price.
        ParkRide("P+R Victory Boogie Woogie", 52.0495, 4.3494, RideBy.TRAM, HTM, "htm.nl, 1 January 2027", List(5) { 100 * it }, "Tram ticket", RideOn.NOBODY, HAGUE) { _, stay -> if (stay > 1440) null else 650 },
        bosch("De Vliert", 51.7005, 5.3240), bosch("Pettelaarpark", 51.6789, 5.3358), bosch("Deutersestraat", 51.6854, 5.2701),
        ParkRide("P+R Nijmegen-Noord", 51.8820, 5.8624, RideBy.BUS, "The parking ticket is also a bus ticket for 4 people.", "Gemeente Nijmegen, tariffs of 2027", List(4) { 0 }, town = NIJ_MARKT, park = daily(350)),
        ParkRide("P+R Nijmegen-West", 51.8365, 5.8010, RideBy.BUS, "Parking is free, you pay for the bus.", "anwb.nl, 1 January 2027", park = daily(0)),
        free("Arnhem GelreDome", 51.9644, 5.8903, RideBy.BUS, "price not found at the city"), free("Breda Prinsenbeek", 51.5791, 4.7233, RideBy.BUS, "price not found at the city"), free("Maastricht Noord", 50.8718, 5.7180, RideBy.TRAIN, "price not found at the city"),
        free("Den Haag Mariahoeve", 52.0907, 4.3704, RideBy.TRAIN, "openstreetmap.org"), free("Haarlem Spaarnwoude", 52.3836, 4.6715, RideBy.TRAIN, "anwb.nl"), free("Overveen", 52.3914, 4.6057, RideBy.TRAIN, "anwb.nl"),
        // The list of NS, in its own order. Only the price for people who travel on.
        ns("Alkmaar", 52.6390, 4.7416, 550), ns("Alphen aan den Rijn", 52.1266, 4.6561, 250), ns("Amersfoort", 52.1552, 5.3709, 700),
        ns("Amersfoort Barchman Wuytierslaan", 52.1530, 5.3688, 700), ns("Amsterdam Lelylaan", 52.3589, 4.8340, 700), ns("Apeldoorn", 52.2087, 5.9711, 650),
        ns("Assen", 52.9900, 6.5697, 300, 500), ns("Beverwijk", 52.4795, 4.6578, 0), ns("Boxtel", 51.5827, 5.3194, 200),
        ns("Breda", 51.5958, 4.7809, 650), ns("Breda Stationsweg", 51.5951, 4.7827, 650), ns("Den Bosch", 51.6872, 5.2931, 700),
        ns("Den Bosch Magistratenlaan", 51.6852, 5.2918, 700), ns("Den Haag Ypenburg", 52.0552, 4.3902, 400), ns("Den Haag Laan van NOI", 52.0788, 4.3440, 750),
        ns("Deventer", 52.2551, 6.1668, 400), ns("Diemen", 52.3452, 4.9670, 250), ns("Dordrecht", 51.8065, 4.6707, 300, 500),
        ns("Driebergen-Zeist", 52.0643, 5.2580, 450), ns("Duivendrecht", 52.3225, 4.9359, 700), ns("Eindhoven Fuutlaan", 51.4429, 5.4876, 450),
        ns("Enschede", 52.2217, 6.8851, 450), ns("Gorinchem", 51.8339, 4.9688, 200), ns("Groningen Hoofdstation", 53.2110, 6.5620, 450),
        ns("Halfweg-Zwanenburg", 52.3865, 4.7464, 250), ns("Heemstede", 52.3589, 4.6057, 450), ns("Heerenveen", 52.9619, 5.9145, 300, 500),
        ns("Heerlen", 50.8916, 5.9691, 400), ns("Helmond", 51.4762, 5.6645, 400), ns("Hengelo", 52.2605, 6.7956, 400),
        ns("Leeuwarden", 53.1955, 5.7909, 400), ns("Maastricht", 50.8525, 5.7036, 650), ns("Maastricht Meerssenerweg", 50.8515, 5.7061, 650),
        ns("Middelburg", 51.4944, 3.6170, 0), ns("Naarden-Bussum", 52.2815, 5.1565, 250), ns("Nijmegen Centraal", 51.8451, 5.8517, 400),
        ns("Oisterwijk", 51.5825, 5.1965, 0), ns("Oss", 51.7652, 5.5321, 400), ns("Roermond Godsweerdersingel", 51.1942, 5.9946, 500),
        ns("Roermond Veeladingstraat", 51.1905, 5.9928, 500), ns("Roosendaal", 51.5405, 4.4600, 300, 500), ns("Roosendaal Stationsstraat", 51.5389, 4.4567, 300, 500),
        ns("Rotterdam Centraal", 51.9263, 4.4712, 900), ns("Schiedam Centrum", 51.9212, 4.4102, 550), ns("Sittard", 51.0017, 5.8572, 450),
        ns("Sneek", 53.0316, 5.6503, 0), ns("Valkenburg", 50.8702, 5.8302, 200), ns("Venlo", 51.3642, 6.1730, 450),
        ns("Weert", 51.2493, 5.6987, 450), ns("Woerden", 52.0859, 4.8937, 0), ns("Zaandam", 52.4408, 4.8130, 650),
        ns("Zutphen", 52.1450, 6.1930, 450), ns("Zwijndrecht", 51.8150, 4.6408, 0), ns("Zwolle", 52.5042, 6.0888, 650),
        ns("Bergen op Zoom", 51.4956, 4.2967, 300, 500, "ns.nl, the days that cost €5.00 are not found"),
    )

    private const val START = 121

    /** A place you chose yourself. How you go on from there is a guess by how far it is. */
    fun own(p: ParkPlace, to: ParkSpot): ParkRide {
        val by = p.at.far(to).let { if (it < 1500) RideBy.FOOT else if (it < 7000) RideBy.BUS else RideBy.TRAIN }
        return ParkRide(p.name, p.at.lat, p.at.lon, by, if (by == RideBy.FOOT) "" else "The trip is a guess. Transit route shows the real one.", "", own = true, park = daily(0))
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

    /** Parking, and the cheapest tickets there and back for everybody. Null when you can't use this P+R for that trip. */
    fun cost(r: ParkRide, come: LocalDateTime, stay: Int, people: Int, card: Boolean, to: ParkSpot): ParkRideCost? {
        val centre = r.town == null || r.town.far(to) <= CENTRE
        if (r.only && !centre) return null
        if (!ParkFares.near(r, to) || r.by != RideBy.TRAIN && r.town != null && r.town.far(to) > TOWN) return null
        // The train back to where you are already doesn't bring you anywhere.
        if (r.by == RideBy.TRAIN && ParkFares.same(ParkSpot(r.lat, r.lon), to)) return null
        val park = r.park(come, stay) ?: return null
        val late = come.toLocalDate().isAfter(UNTIL)
        fun cost(ov: Int, fare: ParkFare?, rough: Boolean) = ParkRideCost(park, ov, fare, rough || !r.sure || late || fare?.sure == false)
        // A bigger group needs a second ticket.
        val deal = r.deal?.takeIf { centre }?.let { d -> people / d.size * d.last() + (if (people % d.size == 0) 0 else d[people % d.size - 1]) }
            ?.let { cost(it, if (it == 0) null else ParkFare(it, r.sure && !late, r.dealName, deal = true), people > r.deal.size) }
        if (r.on == RideOn.NOBODY || r.on == RideOn.OV_CARD && !card || deal?.ov == 0) return deal
        val fare = ParkFares.of(r, to, come.toLocalDate())
        val own = cost(2 * people * fare.cents, fare, false)
        return if (deal != null && deal.ov <= own.ov) deal else own
    }
}
