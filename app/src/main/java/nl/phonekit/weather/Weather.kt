package nl.phonekit

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.location.LocationRequest
import android.os.SystemClock
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

enum class Sky(val label: String) {
    CLEAR("clear"), PARTLY("partly cloudy"), CLOUDY("cloudy"), FOG("fog"), RAIN("rain"), SNOW("snow"), THUNDER("thunder"),
    // Two kinds of weather at the same time.
    SLEET("rain and snow"), ICE("freezing rain"), SHOWERS("rain and sun"), SNOW_SHOWERS("snow and sun"), HAIL("thunder and hail"), THUNDER_SNOW("thunder and snow");

    /** What it is most of all, for everything that doesn't need to know exactly. */
    val base get() = when (this) {
        SLEET, ICE, SHOWERS -> RAIN
        SNOW_SHOWERS -> SNOW
        HAIL, THUNDER_SNOW -> THUNDER
        else -> this
    }
    val wet get() = base == RAIN || base == SNOW || base == THUNDER
    /** There is snow on the ground or in the air. */
    val snowy get() = base == SNOW || this == SLEET || this == THUNDER_SNOW

    companion object {
        /**
         * The same with what else is known: millimetres of [rain], centimetres of [snow], [clouds] in percent, and how
         * warm a [wet] thermometer would be. Around one degree on that one, snow melts halfway down.
         */
        fun of(code: Int, rain: Double?, snow: Double?, clouds: Double?, wet: Double?): Sky {
            val sky = of(code)
            if (!sky.wet || sky == ICE || sky == HAIL) return sky
            val white = (snow ?: 0.0) / .7 // In millimetres of water.
            if (sky == THUNDER) return if (white > 0) THUNDER_SNOW else sky
            val blue = rain ?: 0.0
            val both = minOf(white, blue) >= .15 * (white + blue) && white > 0 && blue > 0
            val open = clouds?.let { it <= 75 } ?: (sky == SHOWERS || sky == SNOW_SHOWERS)
            return when {
                both || sky.base == RAIN && wet != null && wet <= 1.5 -> SLEET
                sky.base == SNOW -> if (open) SNOW_SHOWERS else SNOW
                else -> if (open) SHOWERS else RAIN
            }
        }

        /** From the numbers that weather services use. */
        fun of(code: Int) = when (code) {
            0, 1 -> CLEAR
            2 -> PARTLY
            3 -> CLOUDY
            45, 48 -> FOG
            56, 57, 66, 67 -> ICE
            in 71..77 -> SNOW
            in 80..82 -> SHOWERS
            85, 86 -> SNOW_SHOWERS
            95 -> THUNDER
            in 96..99 -> HAIL
            else -> RAIN
        }
    }
}

/** Everything after [code] is only for the weather screen, and null when it isn't known. */
data class Hour(
    val time: LocalDateTime, val degrees: Int, val sky: Sky, val light: Boolean,
    /** The number that weather services use, see [Sky.of]. */
    val code: Int,
    /** Rain or melted snow in the hour that starts now, in millimetres, and the chance of it in percent. */
    val rain: Double?, val chance: Int?,
    val feels: Int?, val dew: Int?, val humidity: Int?,
    /** In millibar, metres, and km/h. [from] is where the wind comes from, in degrees. */
    val pressure: Double?, val visibility: Int?, val wind: Int?, val gusts: Int?, val from: Int?,
    val uv: Double?,
)
/** [sky] is how it mostly is while it is light. [rain] is the chance of rain or snow in percent, if it is known. */
data class Day(
    val date: LocalDate, val high: Int, val low: Int, val sky: Sky, val rain: Int?, val sunrise: LocalDateTime?, val sunset: LocalDateTime?,
)

/** One answer from the weather service. Times are local times at that place. */
data class Report(
    val place: String, val now: Hour, val hours: List<Hour>, val days: List<Day>, val offset: ZoneOffset,
    val lat: Double, val lon: Double, /** In milliseconds, like the clock of the phone. */ val asked: Long,
) {
    fun localTime(): LocalDateTime = LocalDateTime.now(offset)

    /** The weather at the moment of asking while it is fresh, then the forecast for this hour, so an old report is still about now. */
    fun current(): Hour {
        val t = localTime()
        val hour = if (now.time.plusMinutes(75) > t) now else hours.lastOrNull { it.time <= t } ?: now
        // The sun can have come up or gone down since then. Far to the north or south it doesn't always, then both are the same.
        val (up, down) = today()?.let { it.sunrise to it.sunset } ?: return hour
        return if (up == null || down == null || up == down) hour else hour.copy(light = t >= up && t < down)
    }

    fun nextHours(n: Int) = localTime().let { t -> hours.filter { it.time > t }.take(n) }
    fun today() = localTime().toLocalDate().let { d -> days.find { it.date == d } }
    /** Yesterday, today and the six days after it. */
    fun week(today: LocalDate) = days.filter { it.date >= today.minusDays(1) && it.date < today.plusDays(7) }
    fun hoursOf(date: LocalDate) = hours.filter { it.time.toLocalDate() == date }
    fun nextDays(n: Int) = localTime().toLocalDate().let { d -> days.filter { it.date > d }.take(n) }
}

/**
 * In and around the Netherlands this is the forecast of KNMI, the Dutch weather institute, for the first two and a half
 * days. After that, and for the chance of rain, it is the one of ECMWF, the European weather centre. KNMI itself only
 * gives its forecast as files for the whole country, far too big for a phone. Open-Meteo.com reads those and answers
 * for one place: free, no account.
 *
 * The weather is the only thing in Phone Kit that uses the internet. Only the place leaves the phone, rounded to about a
 * kilometre. It is only asked while you look at the home screen and the last answer is over an hour old, or when you
 * open the weather screen. The name of the place comes from a list inside the app.
 */
object WeatherBox {
    /** After this long the weather screen asks again when you open it. */
    const val QUARTER = 900_000L

    private var answer by mutableStateOf<Report?>(null)

    /** Null when there is nothing about today any more, after days without internet. */
    val report get() = answer?.takeIf { it.today() != null }

    /** The last answer as it was, with the time and place it was asked for. */
    private var last: JSONObject? = null
    private var loaded = false
    private var askedAt = 0L
    private var job: Job? = null
    /** The last time it was asked, there was no answer. */
    var failed by mutableStateOf(false)
        private set

    fun allowed(c: Context) =
        c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun file(c: Context) = AtomicFile(File(c.filesDir, "weather.json"))

    fun load(c: Context) {
        if (loaded) return
        loaded = true
        runCatching { JSONObject(String(file(c).readFully())).let { answer = read(it); last = it } }
        // From before the weather screen, without what that shows.
        last?.takeIf { !it.getJSONObject("hourly").has("uv_index") }?.put("asked", 0)
    }

    /** Call when the home screen comes into view. */
    fun seen(c: Context) {
        if (askedAt == 0L || SystemClock.elapsedRealtime() - askedAt >= RETRY) renew(c, HOUR)
    }

    /** Asks again when the last answer is older than this. The job is there while it is being asked. 0 is for when you ask it yourself. */
    fun renew(c: Context, older: Long): Job? {
        val app = c.applicationContext
        if (!Switches.on(app, Part.WEATHER) || !allowed(app)) return null
        job?.takeIf { it.isActive }?.let { return it }
        val old = last
        if (old != null && System.currentTimeMillis() - old.optLong("asked") in 0..<older) return null
        askedAt = SystemClock.elapsedRealtime()
        return MainScope().launch {
            val new = withContext(Dispatchers.IO) { runCatching { ask(app, old, if (older == 0L) RETRY else HOUR) }.getOrNull() }
            failed = new == null
            if (new == null) return@launch
            last = new
            answer = read(new)
        }.also { job = it }
    }

    /** The weather was switched off: the last answer and the place it was for go away. */
    fun forget(c: Context) {
        job?.cancel()
        answer = null
        last = null
        askedAt = 0
        file(c.applicationContext).delete()
        WeatherKept.forget(c)
        RainBox.forget()
    }

    /** The place may be [ago] milliseconds old. */
    private suspend fun ask(c: Context, old: JSONObject?, ago: Long): JSONObject {
        val here = where(c, ago)
        val lat = here?.latitude?.let(::rounded) ?: old!!.getDouble("lat")
        val lon = here?.longitude?.let(::rounded) ?: old!!.getDouble("lon")
        val same = old != null && old.optDouble("lat") == lat && old.optDouble("lon") == lon
        val answer = of(if (same) old.getString("place") else nameOf(c, lat, lon), lat, lon)
        currentCoroutineContext().ensureActive() // Not when it was switched off in the meantime.
        val f = file(c)
        f.startWrite().let { out -> out.write(answer.toString().toByteArray()); f.finishWrite(out) }
        return answer
    }

    /** Asks the weather for one place. Slow: call it away from the main thread. */
    fun of(place: String, lat: Double, lon: Double): JSONObject {
        // Without KNMI there is still weather: then Open-Meteo chooses the forecast itself, as it does for the rest of the world.
        val knmi = lat in KNMI_LAT && lon in KNMI_LON
        return (if (knmi) runCatching { forecast(place, lat, lon, "&models=knmi_seamless") }.getOrNull() else null)
            ?: forecast(place, lat, lon, "")
    }

    private fun forecast(place: String, lat: Double, lon: Double, model: String): JSONObject {
        val answer = JSONObject(String(get(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=$HOURLY&hourly=$HOURLY" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset" +
                "&timezone=auto&past_days=1&forecast_days=8$model"
        ))).put("place", place).put("lat", lat).put("lon", lon).put("asked", System.currentTimeMillis())
        checkNotNull(read(answer).today()) // An answer that can't be read is not kept.
        return answer
    }

    fun rounded(v: Double) = String.format(Locale.ROOT, "%.2f", v).toDouble()

    fun get(url: String): ByteArray {
        val con = URL(url).openConnection() as HttpURLConnection
        try {
            con.connectTimeout = 10_000
            con.readTimeout = 10_000
            con.setRequestProperty("User-Agent", "Android") // The standard text would tell which phone this is.
            return con.inputStream.use { it.readBytes() }
        } finally {
            con.disconnect()
        }
    }

    /** About where the phone is. First what Android already knows; it only looks again when that is more than [ago] milliseconds old. */
    @SuppressLint("MissingPermission")
    private suspend fun where(c: Context, ago: Long): Location? {
        val places = c.getSystemService(LocationManager::class.java)
        if (!places.isLocationEnabled) return null
        val by = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER).find { places.hasProvider(it) } ?: return null
        val last = places.getLastKnownLocation(by)
        if (last != null && SystemClock.elapsedRealtimeNanos() - last.elapsedRealtimeNanos < ago * 1_000_000) return last
        // Somebody who asks for new weather is waiting for it.
        val wait = if (last != null && ago < HOUR) 6_000L else 15_000L
        val ask = LocationRequest.Builder(0).setQuality(LocationRequest.QUALITY_LOW_POWER).setDurationMillis(wait).build()
        return suspendCancellableCoroutine { answer ->
            places.getCurrentLocation(by, ask, null, c.mainExecutor) { if (answer.isActive) answer.resume(it) }
        } ?: last
    }

    /** The nearest place in the list. A big town reaches further than a village. */
    fun nameOf(c: Context, lat: Double, lon: Double): String {
        var best = ""
        var least = Double.MAX_VALUE
        val narrow = cos(Math.toRadians(lat))
        c.resources.openRawResource(R.raw.places).bufferedReader().useLines { lines ->
            for (l in lines) {
                val (name, y, x, size) = l.split('\t')
                val far = hypot(y.toInt() / 100.0 - lat, (x.toInt() / 100.0 - lon) * narrow) * 111.2 - size.toInt() / 10.0
                if (far < least) { least = far; best = name }
            }
        }
        return best
    }

    fun read(j: JSONObject): Report {
        val now = j.getJSONObject("current")
        val h = j.getJSONObject("hourly")
        val d = j.getJSONObject("daily")
        val times = h.getJSONArray("time")
        val dates = d.getJSONArray("time")
        fun JSONArray.degrees(i: Int) = getDouble(i).roundToInt()
        fun JSONObject.at(name: String, i: Int) = optJSONArray(name)?.optDouble(i)?.takeIf { !it.isNaN() }
        fun JSONObject.moment(name: String, i: Int) = optJSONArray(name)?.optString(i)?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
        /** [value] gives what is known under that name. Rain is counted afterwards, so for that you need the [next] hour. */
        fun hour(time: String, value: (String) -> Double?, next: (String) -> Double?): Hour {
            val code = value("weather_code")!!.toInt()
            fun whole(name: String) = value(name)?.roundToInt()
            val rain = next("rain")?.plus(next("showers") ?: 0.0)
            val warm = value("temperature_2m")!!
            // Near enough for weather around freezing.
            val wet = value("dew_point_2m")?.let { warm - (warm - it) / 3 }
            return Hour(
                LocalDateTime.parse(time), warm.roundToInt(), Sky.of(code, rain, next("snowfall"), value("cloud_cover"), wet), value("is_day") == 1.0, code,
                next("precipitation"), next("precipitation_probability")?.roundToInt(),
                whole("apparent_temperature"), whole("dew_point_2m"), whole("relative_humidity_2m"),
                value("pressure_msl"), whole("visibility"), whole("wind_speed_10m"), whole("wind_gusts_10m"), whole("wind_direction_10m"),
                value("uv_index"),
            )
        }
        /** An hour or day with a hole in it is left out. */
        fun <T : Any> JSONArray.each(make: (Int) -> T) = (0..<length()).mapNotNull { runCatching { make(it) }.getOrNull() }
        val hours = times.each { i -> hour(times.getString(i), { h.at(it, i) }, { h.at(it, i + 1) }) }
        return Report(
            place = j.getString("place"),
            now = { name: String -> now.optDouble(name).takeIf { !it.isNaN() } }.let { hour(now.getString("time"), it, it) },
            hours = hours,
            days = dates.each {
                val date = LocalDate.parse(dates.getString(it))
                // The service itself gives the worst of the whole day and night. That would be rain for a sunny day with a shower at night.
                val sky = WeatherTalk.mostly(hours.filter { h -> h.light && h.time.toLocalDate() == date }) ?: Sky.of(d.getJSONArray("weather_code").getInt(it))
                Day(
                    date, d.getJSONArray("temperature_2m_max").degrees(it), d.getJSONArray("temperature_2m_min").degrees(it), sky,
                    d.at("precipitation_probability_max", it)?.roundToInt(), d.moment("sunrise", it), d.moment("sunset", it),
                )
            },
            offset = ZoneOffset.ofTotalSeconds(j.getInt("utc_offset_seconds")),
            lat = j.getDouble("lat"), lon = j.getDouble("lon"), asked = j.getLong("asked"),
        )
    }

    private const val HOURLY = "temperature_2m,weather_code,is_day,precipitation,rain,showers,snowfall,cloud_cover,precipitation_probability,apparent_temperature," +
        "dew_point_2m,relative_humidity_2m,pressure_msl,visibility,wind_speed_10m,wind_gusts_10m,wind_direction_10m,uv_index"

    private const val HOUR = 3_600_000L
    private const val RETRY = 300_000L

    /** Where KNMI's detailed forecast is made for: the Netherlands, Belgium and a bit around them. */
    private val KNMI_LAT = 49.0..56.0
    private val KNMI_LON = 0.0..11.2
}

private val DAY = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)
private val CLOCK_24 = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
private val CLOCK_12 = DateTimeFormatter.ofPattern("h a", Locale.ENGLISH)
private val EXACT_12 = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

fun LocalDate.short(): String = DAY.format(this)
fun LocalDate.long(): String = dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH)
/** For whole hours. */
fun LocalDateTime.clock(clock24: Boolean): String = (if (clock24) CLOCK_24 else CLOCK_12).format(this)
fun LocalDateTime.exact(clock24: Boolean): String = (if (clock24) CLOCK_24 else EXACT_12).format(this)
