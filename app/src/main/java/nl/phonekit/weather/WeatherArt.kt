package nl.phonekit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import kotlin.math.cos
import kotlin.math.sqrt

// Everything here is drawn by ourselves.

/** Line drawings on a 24 x 24 grid, see [Drawing]. */
object Marks {
    const val DROP = "M12 3.500c3.500 4.200 6 7.400 6 10.500a6 6 0 0 1-12 0c0-3.100 2.500-6.300 6-10.500z"
    const val UMBRELLA = "M12 3v1.500M3.500 13a8.500 8.500 0 0 1 17 0zM12 13v5.500a2.200 2.200 0 0 0 4.400 0"
    const val SUN = "M8 12a4 4 0 1 0 8 0a4 4 0 1 0-8 0zM12 3v2M12 19v2M3 12h2M19 12h2M5.600 5.600L7 7M17 17l1.400 1.400M5.600 18.400L7 17M17 7l1.400-1.400"
    const val HUMID = "$DROP M10 15.800l4-4.600M10.200 11.400v.01M13.800 15.600v.01"
    const val WIND = "M3 9.500h10a2.700 2.700 0 1 0-2.700-2.700M3 13.500h14.500a2.700 2.700 0 1 1-2.700 2.700M3 17.500h6a2 2 0 1 1-2 2"
    const val WARMTH = "M9.500 5a2.500 2.500 0 0 1 5 0v8.300a4.500 4.500 0 1 1-5 0zM12 9.500v7"
    const val DEW = "M5 5.500a2 2 0 0 1 4 0v8.600a4 4 0 1 1-4 0zM17.500 5c2 2.500 3.200 4.200 3.200 5.800a3.200 3.200 0 0 1-6.400 0c0-1.600 1.200-3.300 3.200-5.800z"
    const val PRESSURE = "M12 2.500V9M9.300 6.300L12 9l2.700-2.700M12 21.500V15M9.300 17.700L12 15l2.700 2.700M5 12h14"
    const val EYE = "M2.500 12C5 7.500 8.500 5.500 12 5.500s7 2 9.500 6.500c-2.500 4.500-6 6.500-9.500 6.500S5 16.500 2.500 12zM9.300 12a2.700 2.700 0 1 0 5.400 0a2.700 2.700 0 1 0-5.400 0z"
    const val POLLEN = "M9.500 21.500V10M9.500 10L5 5.500M9.500 10L14 5.500M9.500 10V3.500M9.500 10H3M9.500 10H16M9.500 10l-4 4M9.500 10l4 4M18.500 3.500v.01M20.500 7.500v.01M20 12.500v.01"
    const val RUNNING = "M14.300 4.500a1.700 1.700 0 1 0 3.400 0a1.700 1.700 0 1 0-3.400 0zM13.500 9L9.800 7.800L6.500 11M13.500 9l-2.300 5l3.600 2.600L14 21M11.200 14l-2 3.500H4.500M13.500 9l2.300 3.200H19.500"
    const val CAR = "M5 11l1.700-4.600A2 2 0 0 1 8.600 5h6.800a2 2 0 0 1 1.900 1.400L19 11M4 18v-5a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v5zM6 18v2M18 18v2M7.700 14.500h.01M16.300 14.500h.01"
    const val ARROW = "M12 20V4M6 10l6-6l6 6"
    const val MENU = "M3 5h18M3 12h18M3 19h18"
    const val BACK = "M20 12H4M11 5l-7 7l7 7"
    const val RENEW = "M19.500 12a7.500 7.500 0 1 1-2.200-5.300M19.800 3.200v4.300h-4.300"
    const val CLOSE = "M6 6l12 12M18 6L6 18"
    const val HANDLE = "M5 9h14M5 15h14"
}

val SUN = Color(0xFFFFCB3D)
val MOON = Color(0xFFB4C4E6)
val MOONLIGHT = Color(0xFFF1EDE2)

/** The weather as on the home screen, in the colours of this screen. */
@Composable
fun Sky.Small(light: Boolean, size: Dp, modifier: Modifier = Modifier) =
    SkyDrawing(this, light, Color.White, size, false, modifier, rain = Color(0xFFA6E6FF)) // The screen itself is blue.

/** The drop is as full as the [chance] of rain in percent. */
@Composable
fun Drop(chance: Int, tall: Dp) = Canvas(Modifier.size(tall * (12 / 16.5f), tall)) {
    // Only the part of the grid where the drop is.
    scale(size.width / 12, Offset.Zero) {
        translate(-6f, -3.5f) {
            drawPath(DROP, Color.White.copy(alpha = .4f))
            clipRect(0f, 20 - 16.5f * chance / 100, 24f, 24f) { drawPath(DROP, Color.White.copy(alpha = .75f)) }
        }
    }
}

private val DROP: Path = PathParser().parsePathString(Marks.DROP).toPath()

/** One shape in a drawing: filled, or a line of [line] wide. */
class Piece(color: Long, path: String, val line: Float = 0f) {
    val color = Color(color)
    val path: Path = PathParser().parsePathString(path).toPath()
}

/** A drawing that is [wide] on its own grid. */
@Composable
fun Art(pieces: List<Piece>, wide: Float, modifier: Modifier, shift: Offset = Offset.Zero) = Canvas(modifier) {
    scale(size.width / wide, Offset.Zero) {
        translate(shift.x, shift.y) {
            for (p in pieces) if (p.line == 0f) drawPath(p.path, p.color)
            else drawPath(p.path, p.color, style = Stroke(p.line, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

private val HALF_SUN = listOf(Piece(0x55FFCB3D, "M2 15.500a10 10 0 0 1 20 0z"), Piece(0xFFFFCB3D, "M5.500 15.500a6.500 6.500 0 0 1 13 0z"), Piece(0xFFFFFFFF, "M1.500 16h21", 1.6f))
private val RISES = HALF_SUN + Piece(0xFFFFFFFF, "M9.500 21.500l2.500-2.500l2.500 2.500", 1.6f)
private val SETS = HALF_SUN + Piece(0xFFFFFFFF, "M9.500 19l2.500 2.500l2.500-2.500", 1.6f)

/** The sun coming up or going down. */
@Composable
fun SunEdge(up: Boolean, size: Dp) = Art(if (up) RISES else SETS, 24f, Modifier.size(size))

/** The sun by itself, with a glow around it. */
@Composable
fun Sun(modifier: Modifier) = Canvas(modifier) {
    drawCircle(Brush.radialGradient(0f to SUN, .5f to SUN.copy(alpha = .35f), 1f to Color.Transparent))
    drawCircle(SUN, size.minDimension * .3f)
}

/** The moon as it looks at this [phase], see [Moon.phase]. In the [south] of the world it stands the other way around. */
@Composable
fun MoonDrawing(phase: Double, south: Boolean, modifier: Modifier) = Canvas(modifier) { moon(phase, south, center, size.minDimension / 2) }

/** The same with its middle at [at] and a radius of [r]. */
fun DrawScope.moon(phase: Double, south: Boolean, at: Offset, r: Float) {
    val growing = phase < 180
    val inner = cos(Math.toRadians(phase)).toFloat()
    val side = if (growing != south) 1 else -1
    // Down along the edge, and back along the line between light and dark.
    val lit = Path()
    val steps = 48
    fun point(i: Int, wide: Float) {
        val y = r * (2f * i / steps - 1)
        val x = at.x + side * wide * sqrt(r * r - y * y)
        if (lit.isEmpty) lit.moveTo(x, at.y + y) else lit.lineTo(x, at.y + y)
    }
    for (i in 0..steps) point(i, 1f)
    for (i in steps downTo 0) point(i, inner)
    drawCircle(Color(0x40D7E4F5), r, at)
    for ((x, y, s) in SPOTS) drawCircle(Color(0x18243B5C), r * s, at + Offset(x * r, y * r))
    clipPath(lit) {
        drawCircle(MOONLIGHT, r, at)
        for ((x, y, s) in SPOTS) drawCircle(Color(0xFFD5CFC2), r * s, at + Offset(x * r, y * r))
    }
}

/** From the middle, and how big, for a moon with a radius of 1. */
private val SPOTS = listOf(
    Triple(-.35f, -.4f, .26f), Triple(.25f, -.45f, .2f), Triple(.55f, -.1f, .17f), Triple(-.55f, .1f, .16f),
    Triple(.05f, .05f, .12f), Triple(-.15f, .5f, .2f), Triple(.45f, .45f, .11f), Triple(-.72f, -.2f, .08f), Triple(.15f, .8f, .07f),
)
