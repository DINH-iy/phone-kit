package nl.phonekit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.runtime.mutableStateMapOf
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.math.pow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** How hard it rains, [from] this many millimetres in an hour. */
enum class Pour(val label: String, val from: Double) {
    LIGHT("Light", .1), MODERATE("Moderate", 1.0), HEAVY("Heavy", 2.5);

    companion object {
        /** Null is dry. */
        fun of(mm: Double) = entries.lastOrNull { mm >= it.from }
    }
}

/** Rain in millimetres an hour, from [start] with the same [step] in between. Times are in milliseconds, like the clock of the phone. */
class RainLine(val start: Long, val step: Long, val mm: List<Double>) {
    val end get() = start + step * (mm.size - 1)
    fun time(i: Int) = start + step * i

    /** Also in between. Before the first and after the last it stays the same. */
    fun at(time: Long): Double {
        val x = ((time - start).toDouble() / step).coerceIn(0.0, (mm.size - 1).toDouble())
        val i = x.toInt().coerceAtMost(mm.size - 2)
        return mm[i] + (mm[i + 1] - mm[i]) * (x - i)
    }
}

/** What is known about the rain at one place, and when it was [asked]. */
class RainSoon(val line: RainLine, val asked: Long) {
    /** There is still at least half an hour to come. */
    fun fresh(now: Long) = line.end - now > 1_800_000
}

/** One picture of the radar, or of what it will be like at that [time]. */
class RainPicture(val time: Long, val picture: Bitmap)

/**
 * The rain of the next two hours. In and around the Netherlands and Belgium it is the one of Buienradar.nl, which works it
 * out from the weather radars: free for personal use, as long as its name is with it. In the rest of the world Open-Meteo
 * gives a forecast per quarter of an hour. Only the place leaves the phone, rounded to about a kilometre.
 *
 * It is asked while you look at it, and by [RainWatch] when you want to be told.
 */
object RainBox {
    const val CREDIT = "https://www.buienradar.nl/"
    const val FIVE = 300_000L

    private val known = mutableStateMapOf<String, RainSoon>()

    private fun id(lat: Double, lon: Double) = "${lat}_$lon"
    fun of(r: Report): RainSoon? = known[id(r.lat, r.lon)]

    /** Asks when the last answer is [older] than this. Null when there is no answer, and then the last one stays. */
    suspend fun ask(lat: Double, lon: Double, older: Long): RainSoon? {
        val id = id(lat, lon)
        known[id]?.takeIf { System.currentTimeMillis() - it.asked in 0..<older }?.let { return it }
        val line = withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            (if (onMap(lat, lon)) runCatching { near(lat, lon, now) }.getOrNull() else null) ?: runCatching { far(lat, lon) }.getOrNull()
        } ?: return null
        return RainSoon(line, System.currentTimeMillis()).also { known[id] = it }
    }

    fun forget() = known.clear()

    private fun near(lat: Double, lon: Double, now: Long) =
        read(String(WeatherBox.get("https://gpsgadget.buienradar.nl/data/raintext?lat=$lat&lon=$lon")), now)

    /** Lines like 087|13:40: how hard it rains then, and the Dutch time. */
    fun read(text: String, now: Long): RainLine {
        val lines = text.lines().map { it.trim().split('|') }.filter { it.size == 2 && it[0].isNotEmpty() }
        check(lines.size > 2)
        val t = java.time.Instant.ofEpochMilli(now).atZone(DUTCH)
        // There is no date with it. It is always about now, so around midnight it can be the day before or after.
        val first = t.with(LocalTime.parse(lines[0][1])).truncatedTo(ChronoUnit.MINUTES)
        val start = listOf(first.minusDays(1), first, first.plusDays(1)).map { it.toInstant().toEpochMilli() }.minBy { kotlin.math.abs(it - now) }
        check(now - start < 3_600_000) { "Too old" }
        return RainLine(start, FIVE, lines.map { (n, _) -> n.toInt().let { if (it <= 0) 0.0 else 10.0.pow((it - 109) / 32.0) } })
    }

    private fun far(lat: Double, lon: Double): RainLine {
        val j = JSONObject(String(WeatherBox.get(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&minutely_15=precipitation&forecast_minutely_15=10&timeformat=unixtime"
        ))).getJSONObject("minutely_15")
        val times = j.getJSONArray("time")
        val rain = j.getJSONArray("precipitation")
        // It is what falls in the quarter before that time, so the middle of it is earlier.
        return RainLine(times.getLong(0) * 1000 - 450_000, 900_000, (0..<times.length()).map { rain.optDouble(it, 0.0) * 4 })
    }

    /** The next day, hour by hour, from the weather that is there already. */
    fun day(r: Report): RainLine? {
        val t = r.localTime().truncatedTo(ChronoUnit.HOURS)
        val hours = r.hours.filter { it.time >= t }.take(25)
        if (hours.size < 3 || hours.all { it.rain == null }) return null
        return RainLine(hours[0].time.plusMinutes(30).millis(r.offset), 3_600_000, hours.map { it.rain ?: 0.0 })
    }

    // ---- The pictures for the map ----

    /** Where the pictures reach to. */
    const val NORTH = 54.8
    const val SOUTH = 49.5
    const val WEST = 0.0
    const val EAST = 10.0
    fun onMap(lat: Double, lon: Double) = lat in SOUTH..NORTH && lon in WEST..EAST

    /** The time and address of each picture, from now until two hours ahead. Slow: call it away from the main thread. */
    fun pictures(now: Long): List<Pair<Long, String>> {
        val times = JSONObject(String(WeatherBox.get(
            "https://image.buienradar.nl/2.0/metadata/sprite/RadarMapRainWebmercatorNL?history=1&forecast=24"
        ))).getJSONArray("times")
        return (0..<times.length()).map { times.getJSONObject(it) }
            .map { LocalDateTime.parse(it.getString("timestamp")).toInstant(ZoneOffset.UTC).toEpochMilli() to it.getString("url") }
            .filter { (t, url) -> t > now - 600_000 && t < now + 7_800_000 && url.startsWith("https://image.buienradar.nl/") }
    }

    /** Light rain is nearly white on it, and would hide the map. That becomes more see-through here. */
    fun picture(url: String): Bitmap {
        val file = WeatherBox.get(url)
        val b = BitmapFactory.decodeByteArray(file, 0, file.size, BitmapFactory.Options().apply { inMutable = true })!!
        val p = IntArray(b.width)
        for (y in 0..<b.height) {
            b.getPixels(p, 0, b.width, 0, y, b.width, 1)
            for (x in p.indices) {
                val c = p[x]
                if (c == 0) continue
                val red = Color.red(c)
                val blue = Color.blue(c)
                // From 0 for the lightest rain to 1 for real rain. Above that it goes to purple and red.
                val much = if (blue < 205) 1f else ((238 - red) / 180f).coerceIn(0f, 1f)
                p[x] = Color.argb((90 + 150 * much).toInt(), red, Color.green(c), blue)
            }
            b.setPixels(p, 0, b.width, 0, y, b.width, 1)
        }
        return b
    }

    private val DUTCH = ZoneId.of("Europe/Amsterdam")
}

fun LocalDateTime.millis(offset: ZoneOffset) = toInstant(offset).toEpochMilli()
fun clockOf(time: Long, offset: ZoneOffset, clock24: Boolean) = LocalDateTime.ofEpochSecond(time / 1000, 0, offset).exact(clock24)

/** The rain in words. */
object RainTalk {
    /** A stretch of rain, from the first to the last time that it rains. [until] is null when it goes on past the end. */
    class Shower(val from: Long, val until: Long?, val most: Double)

    /** The first rain of at least [least] from [now] on. A short dry moment in it doesn't end it. */
    fun next(line: RainLine, now: Long, least: Double = Pour.LIGHT.from): Shower? {
        // Between two points it is raining when it would be there.
        val already = line.at(now) >= least
        val i = line.mm.indices.firstOrNull { line.time(it) > now - (if (already) line.step else 0) && line.mm[it] >= least } ?: return null
        val gap = maxOf(1, (600_000 / line.step).toInt())
        var last = i
        for (n in i..line.mm.lastIndex) if (line.mm[n] >= Pour.LIGHT.from) { if (n - last > gap) break; last = n }
        val until = if (line.mm.lastIndex - last < gap) null else line.time(last + 1)
        return Shower(if (already) now else line.time(i), until, line.mm.subList(i, last + 1).max())
    }

    fun words(line: RainLine, now: Long, snow: Boolean, clock: (Long) -> String): String {
        val what = if (snow) "snow" else "rain"
        val s = next(line, now)
        val hours = ((line.end - now) / 3_600_000.0).let { if (it > 12) "24 hours" else "2 hours" }
        return when {
            s == null -> "No $what for the next $hours"
            s.from > now -> "${Pour.of(s.most)!!.label} $what starting at ${clock(s.from)}"
            s.until == null -> "${what.replaceFirstChar { it.uppercase() }} for the next $hours"
            else -> "Dry from ${clock(s.until)}"
        }
    }

    /** It is the weather at that time that says if it is snow. */
    fun snow(r: Report, time: Long) = hour(r, time)?.sky == Sky.SNOW
    fun hour(r: Report, time: Long): Hour? = r.hours.lastOrNull { it.time.millis(r.offset) <= time }
}
