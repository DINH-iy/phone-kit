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
private val MOON = Color(0xFFE6EDF8)
val MOONLIGHT = Color(0xFFF1EDE2)

/** The weather as on the home screen, in the colours of this screen. */
@Composable
fun Sky.Small(light: Boolean, size: Dp, modifier: Modifier = Modifier) =
    SkyDrawing(this, light, Color.White, if (light || this == Sky.THUNDER) SUN else MOON, size, false, modifier)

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
private class Piece(color: Long, path: String, val line: Float = 0f) {
    val color = Color(color)
    val path: Path = PathParser().parsePathString(path).toPath()
}

/** A drawing that is [wide] on its own grid. */
@Composable
private fun Art(pieces: List<Piece>, wide: Float, modifier: Modifier, shift: Offset = Offset.Zero) = Canvas(modifier) {
    scale(size.width / wide, Offset.Zero) {
        translate(shift.x, shift.y) {
            for (p in pieces) if (p.line == 0f) drawPath(p.path, p.color)
            else drawPath(p.path, p.color, style = Stroke(p.line, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

private val HALF_SUN = listOf(Piece(0x55FF9A76, "M2 15.500a10 10 0 0 1 20 0z"), Piece(0xFFFF9A76, "M5.500 15.500a6.500 6.500 0 0 1 13 0z"), Piece(0xFFFFFFFF, "M1.500 16h21", 1.6f))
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

// ---- Somebody who is dressed for the weather ----

/** With an umbrella in the rain, warm clothes when it is cold, an ice cream when it is warm, or else out with the dog. */
@Composable
fun Dressed(h: Hour, tall: Dp, modifier: Modifier) = Art(
    when {
        h.sky == Sky.SNOW || (h.feels ?: h.degrees) < 3 && h.sky != Sky.RAIN -> COLD
        h.sky == Sky.RAIN || h.sky == Sky.THUNDER -> RAIN
        h.degrees >= 22 -> WARM
        else -> PLAIN
    }, 100f, modifier.size(tall * (100 / 182f), tall), Offset(-7f, 15f),
)

private val SHADOW = Piece(0x33000000, "M14 163a31 3.500 0 1 0 62 0a31 3.500 0 1 0-62 0z")
private val FACE = listOf(
    Piece(0xFFF3C6A0, "M45.500 58V67", 9f),
    Piece(0xFFF7D3B2, "M33 45a12.500 13 0 1 0 25 0a12.500 13 0 1 0 -25 0z"),
    Piece(0xFF3A2E2A, "M41 45.500v.6M50 45.500v.6", 2.2f),
    Piece(0xFFD98B6A, "M42.500 51.200q3 2.400 6 0", 1.5f),
)
private fun legs(color: Long) = Piece(color, "M39.500 112V152M51.500 112V152", 8.5f)
private fun shoes(color: Long) = Piece(color, "M29 163c-1.500-6 3-8 6.500-9.500h8.500v9.500zM62 163c1.500-6-3-8-6.500-9.500h-8.500v9.500z")
private fun hair(color: Long) = Piece(color, "M32 48c-2.500-12 4-18.500 13.500-18.500S61.500 36 59 48c-1.500-4-3-7-5-9-5 2.500-11 3-15.500 1.500-3 1.500-5 4-6.500 7.500z")
private fun coat(color: Long, line: Long) =
    listOf(Piece(color, "M34 67.500c3-3.500 7-4.500 11.500-4.500s8.500 1 11.500 4.500l7 47c-6 3.500-12 4.500-18.500 4.500s-12.500-1-18.500-4.500z"), Piece(line, "M45.500 66V118.500", 1.6f))

private val RAIN by lazy {
    listOf(
        SHADOW,
        legs(0xFF2F3E63),
        shoes(0xFFE0533D),
        Piece(0xFFDCE6F2, "M57 -13V86", 2.2f),
        *coat(0xFFFFC93C, 0xFFE3A41E).toTypedArray(),
        Piece(0xFFEDB42B, "M33.500 72L27 94L33 104", 8.5f),
        Piece(0xFFF7D3B2, "M33.500 105.500v.1", 7.5f),
        *FACE.toTypedArray(),
        hair(0xFF5B3A29),
        Piece(0xFFFFC93C, "M56.500 73L67 87L58 79", 8.5f),
        Piece(0xFFF7D3B2, "M57.500 77.500v.1", 7.8f),
        Piece(0xFFE0533D, "M14 23C16 2 33-10 57-10s41 12 43 33c-4-4.500-10-4.500-14.300 0c-4-4.500-10-4.500-14.400 0c-4-4.500-24.600-4.500-28.600 0c-4-4.500-10-4.500-14.400 0c-4-4.500-10-4.500-14.300 0z"),
        Piece(0xFFF27A5E, "M57-10C46-3 42.500 9 42.700 23c4-4.500 24.600-4.500 28.600 0C71.500 9 68-3 57-10z"),
    )
}
private val COLD by lazy {
    listOf(
        SHADOW,
        legs(0xFF39435C),
        shoes(0xFF6B4630),
        *coat(0xFF2E8C8A, 0xFF22706E).toTypedArray(),
        Piece(0xFF277B79, "M33.500 72L25 93L36 98", 8.5f),
        Piece(0xFF277B79, "M57.500 72L66 93L55 98", 8.5f),
        Piece(0xFFFFFFFF, "M39 91h13v10.500q0 3-3 3h-7q-3 0-3-3zM52 94h2.500q2.500 0 2.500 3t-2.500 3H52", 2f),
        Piece(0xFFFFFFFF, "M39 91h13v10.500q0 3-3 3h-7q-3 0-3-3z"),
        Piece(0xFFE0533D, "M38.500 99.500v.1M52.500 99.500v.1", 7.5f),
        Piece(0x88FFFFFF, "M43 86c-2-2.500 2-4 0-7M48.500 86c-2-2.500 2-4 0-7", 1.5f),
        *FACE.toTypedArray(),
        hair(0xFF2E211C),
        Piece(0xFFE0533D, "M32 41.500c-1-11 5-17 13.500-17s14.500 6 13.500 17c-8.500-3-18.500-3-27 0z"),
        Piece(0xFFFFFFFF, "M33 40.500c8-3 17-3 25 0", 4.5f),
        Piece(0xFFFFFFFF, "M45.500 22.500v.1", 7.5f),
        Piece(0xFFE0533D, "M36 63.500q9.500 5 19 0", 7.5f),
        Piece(0xFFC7432F, "M53 66L57.500 84", 7f),
    )
}
private val WARM by lazy {
    listOf(
        SHADOW,
        Piece(0xFFF7D3B2, "M39.500 112V152M51.500 112V152", 7.5f),
        shoes(0xFFFFFFFF),
        Piece(0xFF2F5C9E, "M33.500 100h24l3 26H47.500l-2-9-2 9H30.500z"),
        Piece(0xFFFFF4E3, "M34 67.500c3-3.500 7-4.500 11.500-4.500s8.500 1 11.500 4.500l2 38h-27z"),
        Piece(0xFFE0533D, "M33.300 78h24.400M32.700 88h25.600M32.200 98h26.600", 2.6f),
        Piece(0xFFF7D3B2, "M33 74L26.500 92L31 106", 7f),
        Piece(0xFFFFF4E3, "M34.500 71L31 81", 8.5f),
        Piece(0xFFF7D3B2, "M58 74L69 86L66 72", 7f),
        Piece(0xFFFFF4E3, "M56.500 71L62 78.500", 8.5f),
        Piece(0xFFE9B872, "M62.500 63h8l-4 12z"),
        Piece(0xFFFF9FB2, "M61.500 61a5 5.500 0 1 1 10 0z"),
        Piece(0xFFFFFFFF, "M61.500 61.500h10", 2.5f),
        *FACE.toTypedArray(),
        hair(0xFFB5652B),
        Piece(0xFF2B2F3A, "M36 43.500h8v2.500a4 4 0 0 1-8 0zM47 43.500h8v2.500a4 4 0 0 1-8 0zM43 44h5", 1f),
        Piece(0xFF2B2F3A, "M36 43.500h8v2.500a4 4 0 0 1-8 0zM47 43.500h8v2.500a4 4 0 0 1-8 0z"),
        Piece(0xFFF2D08A, "M22 38.500c7-4 14-5 23.500-5s16.500 1 23.500 5c-7 2.500-14 3-23.500 3s-16.500-.500-23.500-3z"),
        Piece(0xFFF2D08A, "M33.500 36c0-9 5-14 12-14s12 5 12 14c-8 2-16 2-24 0z"),
        Piece(0xFFE0533D, "M33.800 34.500c8 2 15.500 2 23.400 0", 3f),
    )
}
private val PLAIN by lazy {
    listOf(
        SHADOW,
        legs(0xFF39435C),
        shoes(0xFFFFFFFF),
        *coat(0xFFE0533D, 0xFFBE3F2B).toTypedArray(),
        Piece(0xFFCB4732, "M33.500 72L27 91L34 104", 8.5f),
        Piece(0xFFCB4732, "M57.500 72L64 91L70 100", 8.5f),
        Piece(0xFFF7D3B2, "M71 101.500v.1", 7.5f),
        Piece(0xFFFFFFFF, "M71 102C78 118 78 130 83 137", 1.3f),
        *FACE.toTypedArray(),
        hair(0xFF5B3A29),
        Piece(0xFFF2E3C9, "M38.500 64q7 5 14 0l1 5q-8 4.500-16 0z"),
        Piece(0xFF9A6238, "M76 140V161M80 141V161M92 141V161M96 140V161", 4f),
        Piece(0xFFB87945, "M77 142h17", 13f),
        Piece(0xFFB87945, "M99 138q6-3 5-10", 4f),
        Piece(0xFFB87945, "M66.500 131a8.500 8 0 1 0 17 0a8.500 8 0 1 0 -17 0z"),
        Piece(0xFF9A6238, "M80 126q6 1 5 11", 5f),
        Piece(0xFF2B211C, "M66.500 131.500v.1", 3.4f),
        Piece(0xFF2B211C, "M73.500 129v.1", 2f),
        Piece(0xFFE0533D, "M80 138.500l-3 4", 3f),
    )
}
