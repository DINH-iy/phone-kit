package nl.phonekit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Locale
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin
import org.json.JSONObject

/**
 * Where it rains around one place. The rain is from RainViewer.com, which puts the weather radars of many countries
 * together: free for personal use without an account, as long as its name and a link are with the picture. The map under
 * it is our own drawing, made with the outlines of Natural Earth. Slow things here: call them away from the main thread.
 */
object WeatherMap {
    const val CREDIT = "https://www.rainviewer.com/"

    /**
     * The rain of a few minutes ago as a see-through picture of [W] x [H], or null where no radar looks. Asks when what is
     * kept is [older] than this. Without it, it never asks, and gives nothing from over an hour ago.
     */
    fun rain(c: Context, r: Report, older: Long?): Bitmap? {
        val name = "${r.lat}_${r.lon}.rain"
        // An empty file is a place without radar. That stays so for a while.
        WeatherKept.get(c, name)?.let { if (it.isEmpty()) return null }
        val kept = WeatherKept.get(c, name, older ?: 3_600_000L)
        val file = kept ?: if (older == null) return null else runCatching { ask(r) }.getOrNull()?.also { WeatherKept.put(c, name, it) } ?: return null
        return if (file.isEmpty()) null else BitmapFactory.decodeByteArray(file, 0, file.size)
    }

    private fun ask(r: Report): ByteArray {
        val maps = JSONObject(String(WeatherBox.get("https://api.rainviewer.com/public/weather-maps.json")))
        val host = maps.getString("host")
        val at = { lon: Double -> String.format(Locale.ROOT, "%.4f/%.4f", r.lat, (lon + 540) % 360 - 180) }
        fun picture(path: String) = WeatherBox.get(host + path).let { BitmapFactory.decodeByteArray(it, 0, it.size)!! }
        // In this picture everything out of sight of a radar is dark.
        val seen = picture("/v2/coverage/0/256/5/${at(r.lon)}/0/0_0.png")
        if (Color.alpha(seen.getPixel(seen.width / 2, seen.height / 2)) > 0) return ByteArray(0)
        val last = maps.getJSONObject("radar").getJSONArray("past").run { getJSONObject(length() - 1) }.getString("path")
        val both = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        for (side in 0..1) {
            // Each is H wide and has the place we ask for in the middle.
            val lon = r.lon + (side - .5) * 360 * H / WORLD
            val part = picture("$last/$H/$ZOOM/${at(lon)}/2/1_0.png")
            val p = IntArray(H * H)
            part.getPixels(p, 0, H, 0, 0, H, H)
            for (i in p.indices) p[i] = colour(p[i])
            both.setPixels(p, 0, H, side * H, 0, H, H)
        }
        return ByteArrayOutputStream().also { both.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    /** RainViewer only has blue rain, and that is hard to see over the sea. Light rain gets green here, the rest stays yellow and red. */
    private fun colour(p: Int): Int {
        val a = Color.alpha(p)
        val g = Color.green(p)
        val b = Color.blue(p)
        return when {
            a == 0 -> 0
            b > Color.red(p) -> {
                val dark = ((0xDD - g) / 150f).coerceIn(0f, 1f)
                Color.argb(a, (0x7E * (1 - dark)).toInt() + (0x0E * dark).toInt(), (0xD6 - 0x5A * dark).toInt(), (0x62 - 0x34 * dark).toInt())
            }
            b in 0x50..0xC0 && Color.red(p) < 0xF0 -> Color.argb(a / 3, 0x7E, 0xD6, 0x62) // So little that it may not reach the ground.
            else -> p
        }
    }

    /** The whole card: land, water, [rain], borders and names. [dp] is the size of one dp. */
    fun paint(c: Context, r: Report, rain: Bitmap, w: Int, h: Int, dp: Float): Bitmap {
        val by = max(w / W.toFloat(), h / H.toFloat())
        val left = x(r.lon) - w / by / 2
        val top = y(r.lat) - h / by / 2
        fun px(lon: Double) = ((x(lon) - left) * by).toFloat()
        fun py(lat: Double) = ((y(lat) - top) * by).toFloat()

        val land = Path().apply { fillType = Path.FillType.EVEN_ODD }
        val lakes = Path().apply { fillType = Path.FillType.EVEN_ODD }
        val borders = Path()
        val all = c.resources.openRawResource(R.raw.map).use { ByteBuffer.wrap(it.readBytes()) }
        // Squares of 5 x 5 degrees. The picture is less than that, so the ones around it are enough.
        val row = floor((r.lat + 90) / 5).toInt()
        val column = floor((r.lon + 180) / 5).toInt()
        for (y in (row - 1).coerceAtLeast(0)..(row + 1).coerceAtMost(35)) for (x in column - 1..column + 1) {
            val i = y * 72 + (x + 72) % 72
            val end = all.getInt((i + 1) * 4)
            if (all.getInt(i * 4) == end) continue
            all.position(all.getInt(i * 4) + (72 * 36 + 1) * 4)
            for (path in listOf(land, lakes, borders)) repeat(all.number()) {
                var lon = x * 5 - 180.0
                var lat = y * 5 - 90.0
                repeat(all.number()) { n ->
                    lon += all.step() / 500.0
                    lat += all.step() / 500.0
                    if (n == 0) path.moveTo(px(lon), py(lat)) else path.lineTo(px(lon), py(lat))
                }
                if (path !== borders) path.close()
            }
        }

        val picture = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val on = Canvas(picture)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
        on.drawColor(WATER)
        on.drawPath(land, fill.apply { color = LAND })
        on.drawPath(lakes, fill.apply { color = WATER })
        line.strokeWidth = .8f * dp
        on.drawPath(land, line.apply { color = 0xFF8FA9C4.toInt() })
        on.drawPath(lakes, line)
        on.drawBitmap(rain, null, RectF(0f, 0f, W * by, H * by).apply { offset((w - W * by) / 2, (h - H * by) / 2) }, Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 215 })
        on.drawPath(borders, line.apply { color = 0xFF6F6F6F.toInt(); strokeWidth = dp })

        // Where it is about.
        val middle = RectF(w / 2f, h / 2f, w / 2f, h / 2f).apply { inset(-5 * dp, -5 * dp) }
        on.drawOval(middle, fill.apply { color = Color.WHITE })
        on.drawCircle(w / 2f, h / 2f, 3.5f * dp, fill.apply { color = 0xFF1F6FE0.toInt() })

        val words = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(c.resources.getFont(R.font.figtree), Typeface.NORMAL)
            fontVariationSettings = "'wght' 500"
            textAlign = Paint.Align.CENTER
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 2.5f * dp
            textSize = 11 * dp
        }
        // The biggest towns, where there is room for the name. The bottom is for the name of the radar.
        val taken = mutableListOf(middle, RectF(0f, h - 24 * dp, w.toFloat(), h.toFloat()))
        for ((name, lat, lon) in towns(c, r)) {
            val x = px(lon)
            val y = py(lat)
            val half = words.measureText(name) / 2 + 3 * dp
            val room = RectF(x - half, y - 9 * dp, x + half, y + 9 * dp)
            if (room.left < 0 || room.right > w || room.top < 0 || taken.any { RectF.intersects(it, room) }) continue
            taken += RectF(room).apply { inset(-12 * dp, -9 * dp) }
            on.drawText(name, x, y + 4 * dp, words.apply { style = Paint.Style.STROKE; color = 0xD9FFFFFF.toInt() })
            on.drawText(name, x, y + 4 * dp, words.apply { style = Paint.Style.FILL; color = 0xFF3A3A3A.toInt() })
        }
        return picture
    }

    /** The big towns around it, the biggest first. */
    private fun towns(c: Context, r: Report) = c.resources.openRawResource(R.raw.places).bufferedReader().useLines { lines ->
        lines.map { it.split('\t') }.map { (name, lat, lon, size) -> Triple(name, lat.toInt() / 100.0, lon.toInt() / 100.0) to size.toInt() }
            .filter { (town, _) -> town.second in r.lat - 4..r.lat + 4 && town.third in r.lon - 4..r.lon + 4 }
            .sortedByDescending { it.second }.take(60).map { it.first }.toList()
    }

    private fun ByteBuffer.number(): Int {
        var v = 0
        var shift = 0
        while (true) {
            val b = get().toInt()
            v = v or ((b and 127) shl shift)
            if (b >= 0) return v
            shift += 7
        }
    }

    /** Can be below zero. */
    private fun ByteBuffer.step() = number().let { (it ushr 1) xor -(it and 1) }

    /** Where it is on a flat map of the whole world that is [WORLD] wide. */
    private fun x(lon: Double) = (lon + 180) / 360 * WORLD
    private fun y(lat: Double) = sin(Math.toRadians(lat)).let { .5 - ln((1 + it) / (1 - it)) / 4 / PI } * WORLD

    private const val H = 512
    private const val W = 2 * H
    /** The furthest in that RainViewer has. */
    private const val ZOOM = 7
    private const val WORLD = H.toDouble() * (1 shl ZOOM)
    private const val WATER = 0xFFA9CBEF.toInt()
    private const val LAND = 0xFFEFEDE6.toInt()
}
