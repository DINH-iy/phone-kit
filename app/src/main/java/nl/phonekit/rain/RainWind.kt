package nl.phonekit

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color.rgb
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotateRad
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan
import kotlin.random.Random
import org.json.JSONArray
import org.maplibre.android.maps.MapLibreMap

/** Where it is on a flat map of the world that is 1 wide. */
private fun worldX(lon: Double) = (lon + 180) / 360
private fun worldY(lat: Double) = .5 - ln(tan(PI / 4 + Math.toRadians(lat) / 2)) / (2 * PI)
private fun lonAt(x: Double) = x * 360 - 180
private fun latAt(y: Double) = Math.toDegrees(2 * atan(exp((.5 - y) * 2 * PI)) - PI / 2)

/** The piece of the map around a place, a bit more than you see at first. */
fun areaAround(lat: Double, lon: Double): MapArea {
    val y = worldY(lat)
    return MapArea(latAt((y - .034).coerceAtLeast(.02)), latAt((y + .034).coerceAtMost(.98)), lon - 10, lon + 10)
}

/** The wind on a grid over the whole [area], per hour, in km/h: [east] to the right and [south] down. Each row goes from west to east, from the south up. */
class WindField(val area: MapArea, private val times: LongArray, private val east: Array<FloatArray>, private val south: Array<FloatArray>) {
    /** In between it is worked out. Gives how fast it goes to the right and down. */
    fun at(time: Long, lat: Double, lon: Double): Offset {
        val h = ((time - times[0]) / 3_600_000f).coerceIn(0f, times.size - 1f)
        val hour = h.toInt().coerceAtMost(times.size - 2)
        val x = ((lon - area.west) / (area.east - area.west) * (COLUMNS - 1)).coerceIn(0.0, COLUMNS - 1.0)
        val y = ((lat - area.south) / (area.north - area.south) * (ROWS - 1)).coerceIn(0.0, ROWS - 1.0)
        val i = x.toInt().coerceAtMost(COLUMNS - 2)
        val j = y.toInt().coerceAtMost(ROWS - 2)
        val fx = (x - i).toFloat()
        val fy = (y - j).toFloat()
        fun one(a: FloatArray): Float {
            val k = j * COLUMNS + i
            return (a[k] * (1 - fx) + a[k + 1] * fx) * (1 - fy) + (a[k + COLUMNS] * (1 - fx) + a[k + COLUMNS + 1] * fx) * fy
        }
        fun both(a: Array<FloatArray>) = one(a[hour]) * (1 - (h - hour)) + one(a[hour + 1]) * (h - hour)
        return Offset(both(east), both(south))
    }

    /** The colours for under the arrows, one picture per hour. They go through the same way as those of the rain. */
    fun pictures(): List<RainPicture> = times.map { time ->
        val top = worldY(area.north)
        val bottom = worldY(area.south)
        val p = IntArray(WIDE * HIGH)
        for (y in 0..<HIGH) {
            val lat = latAt(top + (bottom - top) * (y + .5) / HIGH)
            for (x in 0..<WIDE) p[y * WIDE + x] = colour(at(time, lat, area.west + (area.east - area.west) * (x + .5) / WIDE).getDistance())
        }
        RainPicture(time, Bitmap.createBitmap(p, WIDE, HIGH, Bitmap.Config.ARGB_8888))
    }

    companion object {
        private const val COLUMNS = 14
        private const val ROWS = 12
        private const val WIDE = 200
        private const val HIGH = 173

        /** From calm to storm, in km/h. */
        val COLOURS = listOf(
            0f to rgb(86, 110, 190), 10f to rgb(60, 140, 205), 20f to rgb(55, 170, 150), 30f to rgb(90, 175, 80), 40f to rgb(190, 190, 60),
            50f to rgb(225, 150, 50), 65f to rgb(215, 75, 60), 80f to rgb(175, 50, 130), 110f to rgb(110, 50, 160),
        )

        private fun colour(speed: Float): Int {
            val i = COLOURS.indexOfLast { it.first <= speed }.coerceIn(0, COLOURS.size - 2)
            val (a, b) = COLOURS[i] to COLOURS[i + 1]
            val part = ((speed - a.first) / (b.first - a.first)).coerceIn(0f, 1f)
            fun one(shift: Int) = (a.second shr shift and 255).let { x -> (x + ((b.second shr shift and 255) - x) * part).toInt() }
            return android.graphics.Color.argb(178, one(16), one(8), one(0))
        }

        /** One question for all points of the grid. It is the forecast of KNMI, as for the weather itself, and in the rest of the world the best one there. Kept for half an hour. Slow: call it away from the main thread. */
        fun ask(c: Context, area: MapArea): WindField {
            val home = area === RainBox.HOME
            val name = if (home) "all.wind" else "${number(area.north)}_${number(area.west)}.wind"
            val kept = WeatherKept.get(c, name, 1_800_000)
            val answer = kept ?: run {
                val lats = (0..<ROWS).flatMap { j -> List(COLUMNS) { number(area.south + (area.north - area.south) * j / (ROWS - 1)) } }
                val lons = (0..<ROWS).flatMap { List(COLUMNS) { i -> number((area.west + (area.east - area.west) * i / (COLUMNS - 1) + 540) % 360 - 180) } }
                val ask = "https://api.open-meteo.com/v1/forecast?latitude=${lats.joinToString(",")}&longitude=${lons.joinToString(",")}" +
                    "&hourly=wind_speed_10m,wind_direction_10m&forecast_hours=5&timeformat=unixtime"
                if (!home) WeatherBox.get(ask) else runCatching { WeatherBox.get("$ask&models=knmi_seamless").also { read(it, area) } }.getOrElse { WeatherBox.get(ask) }
            }
            return read(answer, area).also { if (kept == null) WeatherKept.put(c, name, answer) }
        }

        private fun number(v: Double) = String.format(Locale.ROOT, "%.2f", v)

        private fun read(answer: ByteArray, area: MapArea): WindField {
            val all = JSONArray(String(answer))
            check(all.length() == ROWS * COLUMNS)
            val hours = (0..<all.length()).map { all.getJSONObject(it).getJSONObject("hourly") }
            val t = hours[0].getJSONArray("time")
            val east = Array(t.length()) { FloatArray(hours.size) }
            val south = Array(t.length()) { FloatArray(hours.size) }
            hours.forEachIndexed { k, h ->
                val speed = h.getJSONArray("wind_speed_10m")
                val from = h.getJSONArray("wind_direction_10m")
                for (i in 0..<t.length()) {
                    // It says where the wind comes from, and it goes the other way.
                    val way = Math.toRadians(from.getDouble(i))
                    east[i][k] = (-sin(way) * speed.getDouble(i)).toFloat()
                    south[i][k] = (cos(way) * speed.getDouble(i)).toFloat()
                }
            }
            return WindField(area, LongArray(t.length()) { t.getLong(it) * 1000 }, east, south)
        }
    }
}

/** A streak that goes along with the wind, somewhere on the map. */
private class Streak { var x = 0.0; var y = 0.0; var age = 1f; var life = 0f; var way = Offset.Zero }

/** Arrows with the speed, and streaks that move with the wind. It follows the map under it, and lets all touches through. */
@Composable
fun WindOver(map: MapLibreMap, field: WindField, at: () -> Long) {
    val c = LocalContext.current
    val moves = remember { ValueAnimator.areAnimatorsEnabled() }
    val streaks = remember { List(if (moves) 220 else 0) { Streak() } }
    var frame by remember { mutableLongStateOf(0L) }
    val last = remember { longArrayOf(0) }
    LaunchedEffect(Unit) { while (true) withFrameNanos { frame = it } }
    val ink = remember(c) { GraphInk(c, Color(0xCCFFFFFF), Color.White).paint.apply { textAlign = Paint.Align.CENTER; setShadowLayer(5f, 0f, 1f, 0x60000000) } }
    Canvas(Modifier.fillMaxSize().clipToBounds()) {
        val seconds = ((frame - last[0]) / 1e9f).coerceIn(0f, .05f)
        last[0] = frame
        val camera = map.cameraPosition
        val middle = camera.target ?: return@Canvas
        val zoom = camera.zoom
        val world = 512 * 2.0.pow(zoom) * density
        val left = worldX(middle.longitude) - size.width / 2 / world
        val top = worldY(middle.latitude) - size.height / 2 / world
        val time = at()

        for (s in streaks) {
            val x = ((s.x - left) * world).toFloat()
            val y = ((s.y - top) * world).toFloat()
            if (s.age >= s.life || x < -40 || y < -40 || x > size.width + 40 || y > size.height + 40) {
                s.x = left + Random.nextDouble() * size.width / world
                s.y = top + Random.nextDouble() * size.height / world
                // Not all at the same moment.
                s.age = if (s.life == 0f) Random.nextFloat() * 2 else 0f
                s.life = 1.6f + Random.nextFloat() * 1.8f
                s.way = field.at(time, latAt(s.y), lonAt(s.x)) * (1.5f * density)
                continue
            }
            if (field.area !== RainBox.HOME && !field.area.has(latAt(s.y), lonAt(s.x))) { s.age = s.life; continue }
            s.age += seconds
            s.x += s.way.x * seconds / world
            s.y += s.way.y * seconds / world
            val part = s.age / s.life
            val seen = (if (part < .25f) part * 4 else (1 - part) / .75f).coerceIn(0f, 1f)
            val head = Offset(x, y)
            drawLine(Color.White.copy(alpha = .55f * seen), head - s.way * (.45f * (s.age / .45f).coerceAtMost(1f)), head, 1.5f * density, StrokeCap.Round)
        }

        // The arrows stay at their place on the map. Further in there are more of them.
        val gap = 2.0.pow(-floor(zoom + .4)) * ARROWS
        for (j in ceil(top / gap).toInt()..floor((top + size.height / world) / gap).toInt()) for (i in ceil(left / gap).toInt()..floor((left + size.width / world) / gap).toInt()) {
            val wx = i * gap + if (j % 2 == 0) 0.0 else gap / 2
            val wy = j * gap
            // In the rest of the world the wind is only known around the place.
            if (field.area !== RainBox.HOME && !field.area.has(latAt(wy), lonAt(wx))) continue
            val wind = field.at(time, latAt(wy), lonAt(wx))
            arrow(Offset(((wx - left) * world).toFloat(), ((wy - top) * world).toFloat()), wind)
            drawContext.canvas.nativeCanvas.drawText(
                "${hypot(wind.x, wind.y).roundToInt()}", ((wx - left) * world).toFloat(), ((wy - top) * world).toFloat() + 21 * density, ink.apply { textSize = 11f * density },
            )
        }
    }
}

/** How far the arrows are apart. */
private const val ARROWS = 72 / 512.0

private val HEAD = Path().apply { moveTo(0f, -7f); lineTo(4.3f, 5.5f); lineTo(0f, 3.2f); lineTo(-4.3f, 5.5f); close() }
private val SOFT = androidx.compose.ui.graphics.Paint().apply { alpha = .62f }

private fun DrawScope.arrow(at: Offset, wind: Offset) = translate(at.x, at.y) {
    rotateRad(atan2(wind.y, wind.x) + PI.toFloat() / 2, Offset.Zero) {
        drawContext.transform.scale(density, density, Offset.Zero)
        // One see-through colour with round corners, so it lies softly on the map.
        drawContext.canvas.saveLayer(Rect(-12f, -12f, 12f, 12f), SOFT)
        drawPath(HEAD, Color.White, style = Stroke(2.6f, join = StrokeJoin.Round))
        drawPath(HEAD, Color.White)
        drawContext.canvas.restore()
    }
}
