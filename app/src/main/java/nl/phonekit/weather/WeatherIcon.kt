package nl.phonekit

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import kotlin.math.PI
import kotlin.math.sin

// The small drawings of the weather. They can move: rain and snow fall, clouds drift, the sun turns and lightning flashes.

enum class SkyInk { PLAIN, SUN, RAIN, ICE }

/** How a part moves. Every one of them fits a whole number of times in [ROUND_TIME], so it ends as it began. */
private enum class Goes { STILL, FALL, FLOAT, DROP, TURN, DRIFT, FLASH }

/**
 * One part of a drawing: filled, or a line of [line] wide. [x] and [y] are its middle, for what turns. [phase] is how
 * far it has fallen when it stands still, from 0 to 1.
 */
class Stroke(path: String, val line: Float = 0f, val tint: SkyInk = SkyInk.PLAIN) {
    val path: Path = PathParser().parsePathString(path).toPath()
    private var goes = Goes.STILL
    private var phase = .5f
    private var x = 0f
    private var y = 0f

    private fun going(how: Goes, phase: Float = .5f, x: Float = 0f, y: Float = 0f) = apply { goes = how; this.phase = phase; this.x = x; this.y = y }

    /** Puts [c] where this part is after [t] seconds. Gives back how well it can be seen. Everything is on the grid of 64. */
    fun place(c: Canvas, t: Float): Float {
        fun fallen(time: Float) = (phase + t / time) % 1f
        fun shown(u: Float) = minOf(1f, u / .25f, (1 - u) / .25f)
        when (goes) {
            Goes.STILL -> {}
            Goes.FALL -> fallen(.75f).let { c.translate(-(it - .5f) * 5.2f, (it - .5f) * 14); return shown(it) }
            Goes.DROP -> fallen(.5f).let { c.translate(0f, (it - .5f) * 16); return shown(it) }
            Goes.FLOAT -> fallen(3f).let {
                c.translate(1.6f * (sin(it * TWO_PI) - sin(phase * TWO_PI)), (it - .5f) * 13)
                c.rotate((it - phase) * 60, x, y)
                return shown(it)
            }
            Goes.TURN -> c.rotate(t / ROUND_TIME * 45, x, y)
            Goes.DRIFT -> c.translate(1.8f * sin(t / ROUND_TIME * TWO_PI), 0f)
            Goes.FLASH -> if (t % 3f in 1f..1.09f || t % 3f in 1.2f..1.32f) return .15f
        }
        return 1f
    }

    companion object {
        const val ROUND_TIME = 6f
        private const val TWO_PI = 2 * PI.toFloat()

        private const val CLOUD = "M18 50a11 11 0 0 1 .6-22A15 15 0 0 1 47 31.5a9.4 9.4 0 0 1-1 18.5z"
        private const val HIGH = "M18 38a11 11 0 0 1 .6-22A15 15 0 0 1 47 19.5a9.4 9.4 0 0 1-1 18.5z"

        private fun cloud(path: String) = Stroke(path).going(Goes.DRIFT)
        private fun disc(x: Float, y: Float, r: Float) = "M${x - r} ${y}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 -${2 * r} 0z"
        private fun drop(x: Float, phase: Float) = Stroke("M${x + 1.75f} 45.500l-3.500 9.500", 5.5f, SkyInk.RAIN).going(Goes.FALL, phase)
        /** A star with six points. */
        private fun flake(x: Float, phase: Float, big: Float = 7.5f) =
            Stroke("M$x ${51 - big}v${2 * big}M${x - big * .867f} ${51 - big / 2}l${big * 1.733f} ${big}M${x + big * .867f} ${51 - big / 2}l-${big * 1.733f} $big", 2.8f).going(Goes.FLOAT, phase, x, 51f)
        private fun stone(x: Float, phase: Float) = Stroke(disc(x, 51f, 3.4f)).going(Goes.DROP, phase)
        private val bolt = Stroke("M34 41l-7 9.500h9l-5 9.500", 4f, SkyInk.SUN).going(Goes.FLASH)

        private val moon = listOf(Stroke("M36 9a23 23 0 1 0 21.500 31A20 20 0 0 1 36 9z", tint = SkyInk.SUN))
        private val sun = listOf(
            Stroke(disc(32f, 32f, 12f), tint = SkyInk.SUN),
            Stroke(
                "M32 7v6M32 51v6M7 32h6M51 32h6M14.300 14.300l4.300 4.300M45.400 45.400l4.300 4.300M14.300 49.700l4.300-4.300M45.400 18.600l4.300-4.300", 4f, SkyInk.SUN,
            ).going(Goes.TURN, x = 32f, y = 32f),
        )
        private val moonCloud = listOf(Stroke("M40 4a17 17 0 1 0 16 23A15 15 0 0 1 40 4z", tint = SkyInk.SUN), cloud(CLOUD))
        private val sunCloud = listOf(
            Stroke(disc(42f, 20f, 11f), tint = SkyInk.SUN),
            Stroke("M42 1.500v2.500M23.500 20h2.500M58 20h2.500M28.900 6.900l1.800 1.800M55.100 6.900l-1.800 1.800M55.100 33.100l-1.800-1.800M28.900 33.100l1.800-1.800M42 36v2.500", 3.5f, SkyInk.SUN)
                .going(Goes.TURN, x = 42f, y = 20f),
            cloud(CLOUD),
        )
        /** A bit of sun or moon behind the cloud that something falls from. */
        private val sunBehind = listOf(
            Stroke(disc(46f, 14f, 8.5f), tint = SkyInk.SUN),
            Stroke("M46 -.500v1.500M46 27v1.500M31.500 14h1.500M59 14h1.500M35.750 3.750l1.060 1.060M55.190 23.190l1.060 1.060M35.750 24.250l1.060-1.060M55.190 4.810l1.060-1.060", 2.8f, SkyInk.SUN)
                .going(Goes.TURN, x = 46f, y = 14f),
        )
        private val moonBehind = listOf(Stroke("M47 1a12 12 0 1 0 11 16.500A10.500 10.500 0 0 1 47 1z", tint = SkyInk.SUN))
        private val grey = listOf(cloud("M18 44a11 11 0 0 1 .6-22A15 15 0 0 1 47 25.500a9.4 9.4 0 0 1-1 18.5z"))
        private val fog = listOf(Stroke(HIGH), Stroke("M14 46h36", 4f).going(Goes.DRIFT), Stroke("M20 55h24", 4f))

        private val high = listOf(Stroke(HIGH))
        private val threeDrops = listOf(drop(18.5f, .4f), drop(30.5f, .6f), drop(42.5f, .5f))
        private val twoFlakes = listOf(flake(21f, .42f), flake(42f, .58f))
        private val rain = high + threeDrops
        private val snow = high + twoFlakes
        private val sleet = high + listOf(drop(17f, .4f), flake(31f, .5f, 7f), drop(46f, .6f))
        // The stripe under it is the ice on the ground.
        private val ice = high + threeDrops + Stroke("M13 61.500h36", 3.2f, SkyInk.ICE)
        private val sunRain = sunBehind + rain
        private val moonRain = moonBehind + rain
        private val sunSnow = sunBehind + snow
        private val moonSnow = moonBehind + snow
        private val thunder = high + listOf(drop(16f, .4f), drop(47f, .6f), bolt)
        private val hail = high + listOf(stone(16f, .4f), stone(47f, .6f), bolt)
        private val thunderSnow = high + listOf(flake(15.5f, .42f, 6f), flake(48.5f, .58f, 6f), bolt)

        fun of(sky: Sky, light: Boolean) = when (sky) {
            Sky.CLEAR -> if (light) sun else moon
            Sky.PARTLY -> if (light) sunCloud else moonCloud
            Sky.CLOUDY -> grey
            Sky.FOG -> fog
            Sky.RAIN -> rain
            Sky.SNOW -> snow
            Sky.THUNDER -> thunder
            Sky.SLEET -> sleet
            Sky.ICE -> ice
            Sky.SHOWERS -> if (light) sunRain else moonRain
            Sky.SNOW_SHOWERS -> if (light) sunSnow else moonSnow
            Sky.HAIL -> hail
            Sky.THUNDER_SNOW -> thunderSnow
        }
    }
}

/**
 * The sun is yellow and not in the theme colour, and [rain] is blue, so it can't be taken for snow. On a [pale]
 * background they are a bit darker, and so is the moon. When it starts to be [alive] it moves for a little while.
 */
@Composable
fun SkyDrawing(
    sky: Sky, light: Boolean, cloud: Color, size: Dp, shadow: Boolean, modifier: Modifier = Modifier, pale: Boolean = false,
    rain: Color = if (pale) Color(0xFF1F6FE0) else Color(0xFF55A5FF), alive: Boolean = false,
) {
    val colours = { t: SkyInk ->
        when (t) {
            SkyInk.PLAIN -> cloud
            SkyInk.RAIN -> rain
            SkyInk.ICE -> if (pale) Color(0xFF3FA9C9) else Color(0xFFBDEBFF)
            SkyInk.SUN -> if (light || sky.base == Sky.THUNDER) (if (pale) DARK_SUN else SUN) else if (pale) DARK_MOON else MOON
        }
    }
    Shapes(Stroke.of(sky, light), 64f, colours, shadow, modifier.size(size), playing(alive))
}

/** Two rounds and then it stands still, so it doesn't use the battery for as long as you look. */
@Composable
private fun playing(alive: Boolean): FloatState {
    val t = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(alive) {
        t.floatValue = 0f
        if (!alive || !ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        val start = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { (it - start) / 1e9f }
            if (now >= 2 * Stroke.ROUND_TIME) break
            // Thirty times per second is enough for something this small.
            if (now - t.floatValue > .028f) t.floatValue = now
        }
        t.floatValue = 0f
    }
    return t
}

private val DARK_SUN = Color(0xFFF0A500)
private val DARK_MOON = Color(0xFF7C8AA5)
private val STILL = mutableFloatStateOf(0f)
private const val UNDER = 0x80

@Composable
fun Shapes(parts: List<Stroke>, grid: Float, colour: (SkyInk) -> Color, shadow: Boolean, modifier: Modifier, time: FloatState = STILL) =
    Box(modifier.drawWithCache {
        val by = size.width / grid
        val ready = parts.map { p ->
            val path = android.graphics.Path(p.path.asAndroidPath())
            path.transform(Matrix().apply { setScale(by, by) })
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = colour(p.tint).toArgb()
                if (p.line > 0f) {
                    style = Paint.Style.STROKE
                    strokeWidth = p.line * by
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
            }
            Triple(p, path, paint) to paint.alpha
        }
        // The place of a part is counted on the grid, but its path is as big as on the screen: then the shadow is right.
        val toGrid = Matrix().apply { setScale(1 / by, 1 / by) }
        onDrawBehind {
            val t = time.floatValue
            drawIntoCanvas { canvas ->
                val c = canvas.nativeCanvas
                for ((part, full) in ready) {
                    val (p, path, paint) = part
                    c.save()
                    c.scale(by, by)
                    val seen = p.place(c, t).coerceIn(0f, 1f)
                    c.concat(toGrid)
                    paint.alpha = (full * seen).toInt()
                    if (shadow) paint.setShadowLayer(2 * density, 0f, density, (UNDER * seen).toInt() shl 24)
                    if (seen > 0f) c.drawPath(path, paint)
                    c.restore()
                }
            }
        }
    })
