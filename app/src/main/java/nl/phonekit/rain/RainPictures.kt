package nl.phonekit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.pow
import okhttp3.Cache
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject

/** One picture of the radar, or of what it will be like at that [time]. */
class RainPicture(val time: Long, val picture: Bitmap)

/** What you can see on the map. [type] is the name Buienradar has for it. The wind is not from there, see [WindField]. */
enum class RainKind(val label: String, val type: String) {
    RAIN("Rain", "RadarMapRainWebmercatorNL"), SNOW("Snow", "RadarMapSnowWebmercatorNL"), CLOUDS("Clouds", "RadarMapCloudWebmercatorNL"), WIND("Wind", "")
}

/** The radar of the world gets our own colours on its way in. */
private val worldly = Interceptor { chain ->
    val answer = chain.proceed(chain.request())
    if (!answer.isSuccessful || !answer.request.url.host.endsWith(".rainviewer.com") || "/radar/" !in answer.request.url.encodedPath) answer
    else answer.newBuilder().body(RainPictures.worldly(answer.body!!.bytes()).toResponseBody(answer.body!!.contentType())).build()
}

/**
 * The map of the Netherlands and around it is in the app, in assets/map, so it is there at once and also without internet.
 * Only what is further away or closer by is fetched. tools/map/strip.js makes those files.
 */
private class MapPieces(private val c: Context) : Interceptor {
    /** The address of the newest map. It changes every week. */
    private var newest: String? = null

    override fun intercept(chain: Interceptor.Chain): Response {
        val ask = chain.request()
        if (ask.url.host != HOST) return chain.proceed(ask)
        val path = ask.url.pathSegments
        val file = if (path[0] == "fonts") path.drop(1).joinToString("-").removeSuffix(".pbf") else if (path.getOrNull(1) == "now") path.drop(2).joinToString("-").removeSuffix(".pbf") else null
        if (file != null) try {
            return Response.Builder().request(ask).protocol(Protocol.HTTP_1_1).code(200).message("OK").header("Cache-Control", "max-age=604800")
                .body(c.assets.open("map/$file").use { it.readBytes() }.toResponseBody()).build()
        } catch (_: FileNotFoundException) {
        }
        if (path.getOrNull(1) != "now") return chain.proceed(ask)
        return chain.proceed(ask.newBuilder().url(newest(chain) + path.drop(2).joinToString("/")).build())
    }

    @Synchronized
    private fun newest(chain: Interceptor.Chain) = newest ?: chain.proceed(Request.Builder().url("https://$HOST/planet").header("User-Agent", "Android").build()).use {
        if (!it.isSuccessful) throw IOException("No map")
        JSONObject(it.body!!.string()).getJSONArray("tiles").getString(0).substringBefore("{z}")
    }.also { check(it.startsWith("https://$HOST/")) { "Another address" }; newest = it }

    private companion object { const val HOST = "tiles.openfreemap.org" }
}

/** The pictures that go over the map. Slow things here: call them away from the main thread. */
object RainPictures {
    private var made: OkHttpClient? = null

    /**
     * One connection for all pictures and for the map itself, which is a lot faster than a new one each time. A picture never
     * changes under the same address, so it is kept for a few hours and not fetched again.
     */
    @Synchronized
    fun client(c: Context): OkHttpClient = made ?: OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = 10 })
        .cache(Cache(File(c.cacheDir, "rain"), 60L shl 20))
        // By itself it would say which app and which phone this is.
        .addInterceptor { it.proceed(it.request().newBuilder().header("User-Agent", "Android").build()) }
        .addInterceptor(MapPieces(c.applicationContext)).addInterceptor(worldly)
        .addNetworkInterceptor {
            val answer = it.proceed(it.request())
            if (!it.request().url.host.endsWith("buienradar.nl") || "metadata" in it.request().url.encodedPath || answer.code >= 400) answer
            else answer.newBuilder().removeHeader("Pragma").removeHeader("Expires").removeHeader("Vary").header("Cache-Control", "max-age=10800").build()
        }.build().also { made = it }

    @Synchronized
    fun forget() {
        lists.clear()
        runCatching { made?.cache?.evictAll() }
    }

    private fun get(c: Context, url: String) = client(c).newCall(Request.Builder().url(url).build()).execute().use {
        check(it.isSuccessful)
        it.body!!.bytes()
    }

    private val lists = java.util.concurrent.ConcurrentHashMap<RainKind, Pair<Long, List<Pair<Long, String>>>>()

    /** The last [list] when it is not [older] than this many milliseconds. */
    fun kept(kind: RainKind, older: Long) = lists[kind]?.takeIf { System.currentTimeMillis() - it.first in 0..older }?.second

    /** Fetches what the map shows first, so that it is there already when you open the map. */
    fun warm(c: Context) {
        val now = System.currentTimeMillis()
        runCatching { (kept(RainKind.RAIN, FRESH) ?: list(c, RainKind.RAIN, now)).minByOrNull { abs(it.first - now) }?.let { get(c, it.second) } }
    }

    /** There are new pictures every 5 minutes. */
    const val FRESH = 240_000L

    /** The time and address of each picture, from now until two hours ahead. */
    fun list(c: Context, kind: RainKind, now: Long): List<Pair<Long, String>> {
        val times = JSONObject(String(get(c, "https://image.buienradar.nl/2.0/metadata/sprite/${kind.type}?history=1&forecast=24"))).getJSONArray("times")
        return (0..<times.length()).map { times.getJSONObject(it) }
            .map { LocalDateTime.parse(it.getString("timestamp")).toInstant(ZoneOffset.UTC).toEpochMilli() to it.getString("url") }
            .filter { (t, url) -> t > now - 900_000 && t < now + 7_800_000 && url.startsWith("https://image.buienradar.nl/") }
            .also { if (it.isNotEmpty()) lists[kind] = now to it }
    }

    /** In our own colours. */
    fun picture(c: Context, kind: RainKind, url: String): Bitmap {
        val file = get(c, url)
        val b = BitmapFactory.decodeByteArray(file, 0, file.size, BitmapFactory.Options().apply { inMutable = true })!!
        if (kind == RainKind.CLOUDS) return b
        val p = IntArray(b.width)
        for (y in 0..<b.height) {
            b.getPixels(p, 0, b.width, 0, y, b.width, 1)
            for (x in p.indices) if (p[x] != 0) p[x] = if (kind == RainKind.RAIN) rain(p[x]) else snow(p[x])
            b.setPixels(p, 0, b.width, 0, y, b.width, 1)
        }
        return b
    }

    // ---- The rest of the world ----

    /** The radar of the past two hours, one every 10 minutes, as addresses of pieces of map. There is no free one for the coming hours. */
    fun radar(c: Context): List<Pair<Long, String>> {
        val all = JSONObject(String(get(c, "https://api.rainviewer.com/public/weather-maps.json")))
        val host = all.getString("host")
        check(host.startsWith("https://") && host.endsWith(".rainviewer.com")) { "Another address" }
        val past = all.getJSONObject("radar").getJSONArray("past")
        return (0..<past.length()).map { past.getJSONObject(it) }.map { it.getLong("time") * 1000 to "$host${it.getString("path")}/512/{z}/{x}/{y}/2/1_1.png" }.sortedBy { it.first }
    }

    /** Where no radar looks is dark here. */
    fun unseen(radar: String) = radar.substringBefore("/v2/") + "/v2/coverage/0/512/{z}/{x}/{y}/0/0_0.png"

    /** A piece of that radar in our own colours. */
    fun worldly(file: ByteArray): ByteArray {
        val b = BitmapFactory.decodeByteArray(file, 0, file.size, BitmapFactory.Options().apply { inMutable = true }) ?: return file
        val p = IntArray(b.width * b.height)
        b.getPixels(p, 0, b.width, 0, 0, b.width, b.height)
        // There are not even 200 colours in it.
        val done = HashMap<Int, Int>()
        for (i in p.indices) if (p[i] != 0) p[i] = done.getOrPut(p[i]) { echo(p[i]) }
        b.setPixels(p, 0, b.width, 0, 0, b.width, b.height)
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    /** From its colour to how strong the radar saw it (dBZ, from the table of RainViewer), and from that to millimetres. */
    private fun echo(p: Int): Int {
        val r = Color.red(p)
        val g = Color.green(p)
        val b = Color.blue(p)
        fun on(x: Int, vararg steps: Pair<Int, Double>): Double {
            val i = steps.indexOfLast { it.first <= x }.coerceIn(0, steps.size - 2)
            val (m, n) = steps[i] to steps[i + 1]
            return m.second + (n.second - m.second) * ((x - m.first).toDouble() / (n.first - m.first)).coerceIn(0.0, 1.0)
        }
        if (b == 255 && r < 216) {
            val snow = on(255 - r, 48 to -10.0, 64 to 10.0, 96 to 15.0, 160 to 25.0, 255 to 55.0)
            return if (snow < 3) 0 else mix(Color.argb(130, 215, 236, 255), Color.argb(250, 255, 255, 255), ((snow - 3) / 25).toFloat().coerceIn(0f, 1f))
        }
        val dbz = when {
            Color.alpha(p) < 255 -> on(Color.alpha(p), 0x24 to -7.0, 0x59 to 3.0, 0x82 to 8.0, 0xB4 to 13.0, 0xC4 to 15.0)
            r < 200 && b > g -> on(255 - g, 255 - 0xDD to 15.0, 255 - 0xBA to 18.0, 255 - 0x88 to 23.0, 255 - 0x62 to 28.0, 255 - 0x4A to 33.0)
            r == 255 && b == 0 -> on(255 - g, 255 - 0xEE to 35.0, 255 - 0xC5 to 38.0, 255 - 0x8B to 43.0, 255 - 0x1B to 47.0)
            else -> 50.0
        }
        return if (dbz < 3) 0 else colour((10.0.pow(dbz / 10) / 200).pow(.625))
    }

    private fun rain(c: Int) = if (Color.blue(c) < 205) HARD[Color.red(c)] else SOFT[Color.red(c)]

    /** Snow is yellow and orange in that picture, and the rain around it is as always. Here the snow is white and the rain only faint. */
    private fun snow(c: Int): Int {
        val green = Color.green(c)
        if (Color.red(c) < 180 || Color.blue(c) > 150 || green < 90) return rain(c).let { Color.argb(Color.alpha(it) / 3, Color.red(it), Color.green(it), Color.blue(it)) }
        // The more orange, the more snow.
        val much = ((225 - green) / 90f).coerceIn(0f, 1f)
        return mix(Color.argb(200, 205, 232, 255), Color.argb(250, 255, 255, 255), much)
    }

    // These have to stay above the tables that are made with them.
    val PALE = Color.argb(125, 226, 233, 228)
    val DARK = Color.argb(165, 42, 50, 50)
    val RED = Color.argb(228, 233, 124, 108)
    private val STEPS = listOf(
        0.0 to Color.argb(70, 232, 238, 232), .85 to PALE, 1.1 to Color.argb(150, 62, 72, 68), 2.3 to DARK, 2.6 to RED, 6.0 to Color.argb(235, 228, 92, 80), 13.0 to Color.argb(240, 205, 40, 44),
    )

    /** From light blue to dark blue it goes from nothing to 5 mm an hour. Measured by laying the numbers for many places next to the picture. */
    private val MEASURED = listOf(0 to 5.0, 25 to 4.2, 50 to 3.4, 75 to 2.9, 88 to 2.5, 100 to 2.2, 125 to 1.8, 150 to 1.33, 178 to 1.0, 200 to .8, 225 to .4, 238 to .1, 256 to .05)
    private val SOFT = IntArray(256) { red ->
        val i = MEASURED.indexOfLast { it.first <= red }
        val (a, b) = MEASURED[i] to MEASURED[i + 1]
        colour(a.second + (b.second - a.second) * (red - a.first) / (b.first - a.first))
    }
    /** Above that it goes to red. */
    private val HARD = IntArray(256) { colour(5 + it / 250.0 * 8) }

    /** Light rain is a pale veil, moderate rain is dark and heavy rain is red. The borders are those of [Pour], as in the graph. */
    private fun colour(mm: Double): Int = STEPS.zipWithNext().firstOrNull { (_, b) -> mm <= b.first }
        ?.let { (a, b) -> mix(a.second, b.second, ((mm - a.first) / (b.first - a.first)).toFloat().coerceIn(0f, 1f)) } ?: STEPS.last().second

    private fun mix(a: Int, b: Int, by: Float): Int {
        fun one(x: Int, y: Int) = (x + (y - x) * by).toInt()
        return Color.argb(one(Color.alpha(a), Color.alpha(b)), one(Color.red(a), Color.red(b)), one(Color.green(a), Color.green(b)), one(Color.blue(a), Color.blue(b)))
    }
}
