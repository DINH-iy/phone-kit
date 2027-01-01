package nl.phonekit

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** A place you added on the weather screen, with the weather there when that was last asked. */
data class WeatherSpot(
    val name: String, val lat: Double, val lon: Double, val degrees: Int? = null, val sky: Sky = Sky.CLEAR, val light: Boolean = true,
) {
    val id get() = "${lat}_$lon"
}

/** A place that was found, with the area and country it is in. */
class Found(val spot: WeatherSpot, val area: String)

/**
 * The air at one place. [quality] goes from 0 to 500, and up to 50 is good. [pollen] is the most of one kind today, in
 * grains per cubic metre. It is only counted in Europe.
 */
class Air(val quality: Int?, val pollen: Double?)

/** What the weather screen keeps next to the last weather in [WeatherBox]. Slow things here: call them away from the main thread. */
object WeatherKept {
    private fun list(c: Context) = AtomicFile(File(c.filesDir, "weather_places.json"))
    private fun folder(c: Context) = File(c.cacheDir, "weather")

    fun spots(c: Context): List<WeatherSpot> = runCatching {
        val all = JSONArray(String(list(c).readFully()))
        (0..<all.length()).map { all.getJSONObject(it) }.map { j ->
            WeatherSpot(
                j.getString("name"), j.getDouble("lat"), j.getDouble("lon"), if (j.has("degrees")) j.getInt("degrees") else null,
                Sky.entries.find { it.name == j.optString("sky") } ?: Sky.CLEAR, j.optBoolean("light", true),
            )
        }
    }.getOrDefault(emptyList())

    fun save(c: Context, spots: List<WeatherSpot>) {
        val all = JSONArray(spots.map {
            JSONObject().put("name", it.name).put("lat", it.lat).put("lon", it.lon)
                .putOpt("degrees", it.degrees).put("sky", it.sky.name).put("light", it.light)
        })
        val f = list(c)
        f.startWrite().let { out -> out.write(all.toString().toByteArray()); f.finishWrite(out) }
    }

    /** Forgets all weather. The places you added stay. */
    fun forget(c: Context) {
        folder(c).deleteRecursively()
    }

    /** The last answer under this name, if it isn't [older] than this many milliseconds. */
    fun get(c: Context, name: String, older: Long = Long.MAX_VALUE): ByteArray? = File(folder(c), name)
        .takeIf { it.exists() && System.currentTimeMillis() - it.lastModified() in 0..<older }?.readBytes()

    fun put(c: Context, name: String, what: ByteArray) {
        val all = folder(c).also { it.mkdirs() }
        // A forecast goes no further than a week.
        all.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 7 * 24 * 3_600_000L }?.forEach { it.delete() }
        File(all, name).writeBytes(what)
    }

    /** Asks when what is kept is [older] than this. Without it, it never asks. */
    fun air(c: Context, r: Report, older: Long?): Air? {
        val name = "${r.lat}_${r.lon}.air"
        val answer = get(c, name, older ?: Long.MAX_VALUE) ?: if (older == null) return null else runCatching {
            WeatherBox.get(
                "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=${r.lat}&longitude=${r.lon}&current=us_aqi" +
                    "&hourly=${POLLEN.joinToString(",")}&timezone=auto&forecast_days=1"
            ).also { put(c, name, it) }
        }.getOrNull() ?: get(c, name) ?: return null
        return runCatching {
            val j = JSONObject(String(answer))
            val hourly = j.getJSONObject("hourly")
            val pollen = POLLEN.mapNotNull(hourly::optJSONArray)
                .flatMap { a -> (0..<a.length()).map(a::optDouble) }.filter { !it.isNaN() }.maxOrNull()
            Air(j.getJSONObject("current").optDouble("us_aqi").takeIf { !it.isNaN() }?.toInt(), pollen)
        }.getOrNull()
    }

    /** The same places with the weather of now. One question for all of them. */
    fun now(spots: List<WeatherSpot>): List<WeatherSpot> {
        val answer = String(WeatherBox.get(
            "https://api.open-meteo.com/v1/forecast?latitude=${spots.joinToString(",") { "${it.lat}" }}" +
                "&longitude=${spots.joinToString(",") { "${it.lon}" }}&current=temperature_2m,weather_code,is_day"
        ))
        // For one place it is not a list.
        val all = JSONTokener(answer).nextValue().let { it as? JSONArray ?: JSONArray().put(it) }
        return spots.mapIndexed { i, s ->
            val now = all.getJSONObject(i).getJSONObject("current")
            s.copy(degrees = Math.round(now.getDouble("temperature_2m")).toInt(), sky = Sky.of(now.getInt("weather_code")), light = now.getInt("is_day") == 1)
        }
    }

    /** All over the world, by the English and the Dutch name: Paris and Parijs. */
    fun find(name: String): List<Found> {
        return listOf("en", "nl").flatMap { language ->
            val all = JSONObject(String(WeatherBox.get(
                "https://geocoding-api.open-meteo.com/v1/search?name=${URLEncoder.encode(name, "UTF-8")}&count=12&language=$language"
            ))).optJSONArray("results") ?: JSONArray()
            (0..<all.length()).map { all.getJSONObject(it) }
        }
            // The biggest first, so it is the capital and not a village with the same name.
            .distinctBy { it.getLong("id") }.sortedByDescending { it.optInt("population") }
            // Only towns and villages, not mountains or airports.
            .filter { it.optString("feature_code").startsWith("PPL") }
            .map { j ->
                Found(
                    WeatherSpot(j.getString("name"), WeatherBox.rounded(j.getDouble("latitude")), WeatherBox.rounded(j.getDouble("longitude"))),
                    listOf(j.optString("admin1"), j.optString("country")).filter { it.isNotEmpty() }.joinToString(", "),
                )
            }.distinctBy { it.spot.id }
    }

    private val POLLEN = listOf("alder", "birch", "grass", "mugwort", "olive", "ragweed").map { "${it}_pollen" }
}
