package nl.phonekit

import kotlin.math.roundToInt

enum class ParkFound { FAVOURITE, BEFORE, TOWN, STREET, PLACE, GARAGE }

/** A place that was found by its name. [more] tells which one it is, like the town of a street. */
class ParkPlace(val name: String, val at: ParkSpot, val more: String = "", val sort: ParkFound = ParkFound.BEFORE) {
    val full get() = if (more.isEmpty() || sort == ParkFound.GARAGE || sort == ParkFound.FAVOURITE) name else "$name, $more"
}

/** A place to go to often. [name] is what you call it, and [full] what it was found as. */
data class ParkFavourite(val name: String, val at: ParkSpot, val full: String) {
    val place get() = ParkPlace(name, at, if (name == full) "" else full, ParkFound.FAVOURITE)
}

/** Puts what was found in the order that is most likely meant. */
object ParkFind {
    /** The largest towns first. Of all streets with the same name you seldom mean the one in a small village far away. */
    private val LARGE = listOf(
        "Amsterdam", "Rotterdam", "Den Haag", "Utrecht", "Eindhoven", "Groningen", "Tilburg", "Almere", "Breda", "Nijmegen", "Apeldoorn", "Arnhem", "Haarlem", "Enschede", "Amersfoort",
        "Zaandam", "Den Bosch", "Zwolle", "Leiden", "Zoetermeer", "Leeuwarden", "Ede", "Maastricht", "Dordrecht", "Alphen aan den Rijn", "Alkmaar", "Delft", "Deventer", "Hilversum", "Roosendaal",
        "Amstelveen", "Gouda", "Hoofddorp", "Venlo", "Hoorn", "Middelburg", "Assen", "Lelystad", "Emmen", "Heerlen",
    )

    fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    /** Each word that was typed is the start of a word in [name]. */
    fun fits(typed: List<String>, name: String) = words(name).let { all -> typed.all { t -> all.any { it.startsWith(t) } } }

    fun order(typed: String, all: List<ParkPlace>, me: ParkSpot?): List<ParkPlace> {
        val asked = words(typed)
        val whole = asked.joinToString(" ")
        fun likely(p: ParkPlace): Int {
            val name = words(p.name).joinToString(" ")
            return when {
                name == whole -> 0
                p.sort == ParkFound.TOWN && name.startsWith(whole) -> 1
                name.startsWith(whole) -> 2
                fits(asked, p.name + " " + p.more) -> 3
                else -> 4
            }
        }
        fun near(p: ParkPlace): Int {
            val km = me?.far(p.at)?.div(1000) ?: Double.MAX_VALUE
            val town = if (p.sort == ParkFound.TOWN) p.name else p.more.substringAfterLast(", ").replace(Regex("^\\d{4} ?[A-Z]{2} "), "")
            val large = LARGE.indexOf(town)
            return if (km < 20) (km / 3).roundToInt() else if (large >= 0) 100 + large else 200 + (if (me == null) 0 else (km / 20).roundToInt())
        }
        return all.sortedWith(compareBy(::likely, ::near)).distinctBy { it.name.lowercase() + "|" + it.more.lowercase().replace(Regex("\\b\\d{4} ?[a-z]{2} "), "") }
    }
}

/** What you call a street where you can park: the one of the nearest meter, as "Tariefzone 7 ma-za 09-19" tells nobody where it is. */
fun streetName(d: ParkData, z: ParkZone, at: ParkSpot): String {
    val near = ParkPlan.meter(d, z, at)?.takeIf { it.at.far(at) < 250 }?.name.orEmpty().removePrefix("Opposite ").substringBefore("/").substringBefore(" hoek").replace(Regex("[ ,]+\\d.*$"), "").trim()
    return if (near.length > 3) near else tidy(z.name).ifEmpty { say("Street") }
}

/** Without the times and the code, which are shown elsewhere. */
fun tidy(name: String): String = name.replace(Regex("\\s*\\([A-Z]*\\d[^)]*\\)"), "").replace(Regex("[ ,]+(ma|di|wo|do|vr|za|zo)(-(ma|di|wo|do|vr|za|zo))?\\s+\\d.*$", RegexOption.IGNORE_CASE), "").trim(' ', ',', '-')
