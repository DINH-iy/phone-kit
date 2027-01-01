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
