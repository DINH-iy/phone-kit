package nl.phonekit

import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.roundToInt

/** Something useful to know now. [mark] is its small drawing. */
class Tip(val mark: String, val title: String, val text: String, val value: String)

/** How the weather screen puts the weather into words. The advice is our own simple rules on the forecast. */
object WeatherTalk {
    fun words(h: Hour) = when (h.sky) {
        Sky.SLEET -> "Rain and snow"
        Sky.THUNDER_SNOW -> "Thunder and snow"
        Sky.SHOWERS -> if (h.light) "Rain and sun" else "Showers"
        Sky.SNOW_SHOWERS -> if (h.light) "Snow and sun" else "Snow showers"
        else -> plain(h)
    }

    private fun plain(h: Hour) = when (h.code) {
        0 -> if (h.light) "Sunny" else "Clear"
        1 -> if (h.light) "Mostly sunny" else "Mostly clear"
        2 -> "Partly cloudy"
        3 -> "Cloudy"
        48 -> "Freezing fog"
        51 -> "Light drizzle"
        53 -> "Drizzle"
        55 -> "Heavy drizzle"
        56, 57 -> "Freezing drizzle"
        61 -> "Light rain"
        65 -> "Heavy rain"
        66, 67 -> "Freezing rain"
        71 -> "Light snow"
        75 -> "Heavy snow"
        80 -> "Light showers"
        81 -> "Showers"
        82 -> "Heavy showers"
        85, 86 -> "Snow showers"
        95 -> "Thunderstorm"
        in 96..99 -> "Thunderstorm with hail"
        else -> h.sky.label.replaceFirstChar { it.uppercase() }
    }

    /** One kind of weather for a part of a day. Rain counts when it is there for at least a quarter of the time. */
    fun mostly(hours: List<Hour>): Sky? {
        fun most(l: List<Hour>, of: (Hour) -> Sky) = l.groupingBy(of).eachCount().maxByOrNull { it.value }?.key
        val (wet, dry) = hours.partition { it.sky.wet }
        if (wet.isEmpty() || wet.size * 4 < hours.size) return most(dry) { it.sky }
        val base = most(wet) { it.sky.base }
        // Some hours of rain and some of snow make a day with both.
        val mixed = wet.count { it.sky == Sky.SLEET }
        val snow = wet.count { it.sky.base == Sky.SNOW } + mixed
        val rain = wet.count { it.sky.base == Sky.RAIN }
        if (base != Sky.THUNDER && snow * 4 >= wet.size && rain * 4 >= wet.size) return Sky.SLEET
        return most(wet.filter { it.sky.base == base }) { it.sky }
    }

    /** The rest of the day, or the night when it is evening, in one line. */
    fun soon(r: Report, clock24: Boolean): String {
        val t = r.localTime()
        val evening = t.hour >= 18
        val end = if (evening) t.toLocalDate().plusDays(1).atTime(7, 0) else t.toLocalDate().plusDays(1).atStartOfDay()
        val rest = r.hours.filter { it.time > t.minusHours(1) && it.time < end }
        if (rest.isEmpty()) return ""
        // The warmest or the coldest, whichever is still to come.
        val edge = if (t.hour < 14) r.today()?.let { "High ${it.high}°." }
        else r.hours.filter { it.time > t && it.time < t.toLocalDate().plusDays(1).atTime(9, 0) }.minOfOrNull { it.degrees }?.let { "Low $it°." }
        return line(rest, if (evening) "night" else if (t.hour >= 15) "evening" else "day", clock24) + " " + edge.orEmpty()
    }

    /** A whole day in one line, from the morning on. */
    fun day(hours: List<Hour>, clock24: Boolean) = line(hours.filter { it.time.hour >= 6 }.ifEmpty { hours }, "day", clock24)

    /** One hour that stands for a whole day: the weather there mostly is while it is light. It is only dark when the sun doesn't come up. */
    fun typical(d: Day, hours: List<Hour>): Hour {
        val sun = hours.filter { it.light }
        val light = sun.ifEmpty { hours }
        val sky = mostly(sun) ?: d.sky
        val like = light.filter { it.sky == sky }.ifEmpty { light }
        val code = like.groupingBy { it.code }.eachCount().maxBy { it.value }.key
        return like.first { it.code == code }.copy(sky = sky, degrees = d.high, light = sun.isNotEmpty(), feels = light.mapNotNull { it.feels }.maxOrNull())
    }

    /** What happens in these hours, which are the [rest] of this [part] of the day. */
    private fun line(rest: List<Hour>, part: String, clock24: Boolean): String {
        val wet = rest.filter(::isWet)
        // By day only what it is like while it is light, so it says the same as the drawing next to it.
        val calmer = rest - wet.toSet()
        val dry = mostly(calmer.filter { part == "day" && it.light }.ifEmpty { calmer })?.takeIf { !it.wet } ?: Sky.CLOUDY
        val calm = if (dry == Sky.CLEAR && part == "day" && rest.any { it.light }) "sunny" else dry.label
        val what = kind(wet)
        val from = rest.indexOfFirst(::isWet)
        val until = rest.indexOfLast(::isWet) + 1
        val text = when {
            wet.isEmpty() -> if (rest.maxOf { it.chance ?: 0 } >= MAYBE) "$calm with a chance of rain" else calm
            wet.size * 4 >= rest.size * 3 -> "$what most of the $part"
            wet.size * 2 <= until - from || from == 0 && until == rest.size -> "$calm with $what now and then"
            from == 0 -> "$what until about ${rest[until].time.clock(clock24)}, then $calm"
            else -> "$calm, $what from about ${rest[from].time.clock(clock24)}"
        }
        return text.replaceFirstChar { it.uppercase() } + "."
    }

    /** About the next twelve hours, the most important first. */
    fun tips(r: Report, clock24: Boolean): List<Tip> {
        val t = r.localTime()
        val now = r.current()
        val soon = r.hours.filter { it.time > t.minusHours(1) && it.time <= t.plusHours(12) }
        if (soon.isEmpty()) return emptyList()
        fun at(h: Hour) = if (h.time <= t) "right now" else "around ${h.time.clock(clock24)}"
        fun most(of: (Hour) -> Double?) = soon.filter { of(it) != null }.maxByOrNull { of(it)!! }
        return listOfNotNull(
            umbrella(soon, ::at, clock24),
            most { it.gusts?.toDouble() }?.takeIf { it.gusts!! >= 50 }?.let { Tip(Marks.WIND, "Strong wind", "Strongest gusts ${at(it)}", "${it.gusts} km/h") },
            soon.minBy { it.degrees }.takeIf { it.degrees <= 0 }?.let { Tip(Marks.WARMTH, "Frost", "Coldest ${at(it)}", "${it.degrees}°") },
            soon.maxBy { it.degrees }.takeIf { it.degrees >= 27 }?.let { Tip(Marks.WARMTH, "Drink enough water", "Warmest ${at(it)}", "${it.degrees}°") },
            most { it.uv }?.takeIf { it.uv!! >= 3 }?.let { Tip(Marks.SUN, "Put on sunscreen", "Sun is strongest ${at(it)}", "UV ${it.uv!!.roundToInt()}") },
            now.feels?.takeIf { it <= now.degrees - 4 && it < 10 }?.let { Tip(Marks.WIND, "Dress warmly", "The wind makes it feel colder", "$it°") },
            tomorrow(r),
        )
    }

    private fun umbrella(soon: List<Hour>, at: (Hour) -> String, clock24: Boolean): Tip {
        val wet = soon.filter(::isWet)
        if (wet.isEmpty()) {
            val maybe = soon.maxBy { it.chance ?: 0 }
            return if ((maybe.chance ?: 0) >= MAYBE) Tip(Marks.UMBRELLA, "Umbrella, just in case", "Chance of rain ${at(maybe)}", "${maybe.chance}%")
            else Tip(Marks.UMBRELLA, "No umbrella needed", "Dry for the next 12 hours", "0 mm")
        }
        val what = kind(wet).replaceFirstChar { it.uppercase() }
        val snow = what == "Snow"
        val dry = soon.indexOfFirst { !isWet(it) }
        val all = wet.sumOf { it.rain ?: 0.0 }
        return Tip(
            Marks.UMBRELLA, if (all < .5) "Just a little ${what.lowercase()}" else if (snow) "Snow is coming" else "Take an umbrella",
            when (dry) {
                -1 -> "$what for the next 12 hours"
                0 -> "$what likely ${at(wet[0])}"
                else -> "$what until about ${soon[dry].time.clock(clock24)}"
            },
            if (all < 1) "${millimetres(all)} mm" else "${all.roundToInt()} mm",
        )
    }

    private fun tomorrow(r: Report): Tip? {
        val today = r.today() ?: return null
        val next = r.nextDays(1).firstOrNull() ?: return null
        val text = when (next.high - today.high) {
            in 5..99 -> "Much warmer than today"
            in 2..4 -> "A bit warmer than today"
            in -1..1 -> "About the same as today"
            in -4..-2 -> "A bit colder than today"
            else -> "Much colder than today"
        }
        return Tip(Marks.WARMTH, "Tomorrow", text, "${next.high}°")
    }

    /** How it is to go running in the next hours. */
    fun running(r: Report): String {
        val h = hours(r, 0, 3)
        val rain = h.sumOf { it.rain ?: 0.0 }
        fun any(what: (Hour) -> Boolean) = h.any(what)
        return when {
            any { it.sky.base == Sky.THUNDER || it.code in ICE || (it.gusts ?: 0) >= 70 || (it.feels ?: 15) !in -9..31 } || rain >= 3 -> "Poor"
            any { it.sky.snowy || it.degrees <= 0 || (it.gusts ?: 0) >= 45 || (it.feels ?: 15) !in 1..26 } || rain >= .3 -> "Fair"
            else -> "Good"
        }
    }

    /** What to look out for on the road. Rain of the last hours still counts, as the road doesn't dry at once. */
    fun driving(r: Report): String {
        val h = hours(r, 0, 2)
        val before = hours(r, 3, 2)
        return when {
            h.any { it.code in ICE || it.sky.snowy } || h.any { it.degrees <= 1 } && before.any(::isWet) -> "Slippery"
            h.any { (it.visibility ?: 9999) < 1000 } -> "Foggy"
            h.any { (it.gusts ?: 0) >= 75 } -> "Windy"
            h.any { (it.rain ?: 0.0) >= 4 } -> "Heavy rain"
            hours(r, 1, 1).any(::isWet) -> "Wet"
            else -> "Easy"
        }
    }

    fun pollen(grains: Double) = when {
        grains < 1 -> "None"
        grains <= 10 -> "Low"
        grains <= 50 -> "Moderate"
        else -> "High"
    }

    fun air(quality: Int) = when {
        quality <= 50 -> "Good"
        quality <= 100 -> "Moderate"
        quality <= 150 -> "Poor"
        quality <= 200 -> "Unhealthy"
        quality <= 300 -> "Very unhealthy"
        else -> "Dangerous"
    }

    fun uv(index: Double) = when (index.roundToInt()) {
        in 0..2 -> "Low"
        in 3..5 -> "Moderate"
        in 6..7 -> "High"
        in 8..10 -> "Very high"
        else -> "Extreme"
    }

    fun distance(metres: Int) = when {
        metres < 1000 -> "${metres / 100 * 100} m"
        metres < 10_000 -> String.format(Locale.ENGLISH, "%.1f km", metres / 1000.0)
        metres < 20_000 -> "${metres / 1000} km"
        else -> "Over 20 km"
    }

    fun millimetres(rain: Double): String = String.format(Locale.ENGLISH, if (rain > 0 && rain < .1) "%.2f" else "%.1f", rain)

    private fun isWet(h: Hour) = if (h.rain != null) h.rain >= .1 else (h.chance ?: 0) >= 50
    /** Rain that freezes is still rain. */
    private fun kind(wet: List<Hour>) = when {
        mostly(wet) == Sky.SLEET -> "rain and snow"
        isSnow(wet) -> "snow"
        else -> "rain"
    }
    private fun isSnow(wet: List<Hour>) = wet.count { it.sky.base == Sky.SNOW || it.degrees < 0 && it.code !in ICE } * 2 > wet.size

    /** From this many hours [ago] until this many [ahead]. */
    private fun hours(r: Report, ago: Long, ahead: Long): List<Hour> {
        val t: LocalDateTime = r.localTime()
        return r.hours.filter { it.time > t.minusHours(ago + 1) && it.time < t.plusHours(ahead) }
    }

    /** Rain that freezes on the ground. */
    private val ICE = setOf(56, 57, 66, 67)
    /** From this chance in percent we say it can rain, also when the forecast itself is dry. */
    private const val MAYBE = 40
}
