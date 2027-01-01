package nl.phonekit

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import java.time.ZoneOffset

val RAIN = Color(0xFF2F66D6)
private val MARK = Color(0xFF1F5FC4)

/** The colours of the water: at the top, at the bottom, and its edge. */
class Water(val top: Color, val bottom: Color, val edge: Color) {
    companion object {
        /** On a dark or light background. */
        val DEEP = Water(Color(0xF25C93FF), Color(0xCC2F66D6), Color(0xFF5C93FF))
        /** On the blue of the weather screen: a lot deeper than that blue, without a line along the top. */
        val CLEAR = Water(Color(0xFF1440C4), Color(0xE62C6BEE), Color.Transparent)
        /** Snow is white. */
        val SNOW = Water(Color(0xFAFFFFFF), Color(0xCCD3E8FF), Color.Transparent)
    }
}

/** What a graph of the rain shows: from [now] to [to], the line to draw, and when it is [snow]. When it is about the [past], now is at the right. */
class RainGraphic(val line: RainLine, val now: Long, val to: Long, val offset: ZoneOffset, val clock24: Boolean, val past: Boolean = false, val snow: (Long) -> Boolean = { false })

/** The letters in a graph. */
class GraphInk(c: Context, val words: Color, val lines: Color) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(c.resources.getFont(R.font.figtree), Typeface.NORMAL)
        fontVariationSettings = "'wght' 500"
        color = words.toArgb()
    }
}

/** How high this much rain is, from 0 to 1. Most of the height is for normal rain, and a downpour always still fits. */
private fun height(mm: Double): Float = (if (mm <= 2.5) .72 * mm / 2.5 else .72 + .26 * (1 - 2.5 / mm)).toFloat()

/** The whole drawing, also for the picture in a notification. [grown] goes from 0 to 1 when it appears. [text] is the size of the letters. */
fun DrawScope.rainGraph(g: RainGraphic, ink: GraphInk, text: Float, grown: Float, at: Long?, levels: Boolean, colours: Water = Water.DEEP) {
    val top = text * 2.3f
    val high = size.height - top
    val wide = size.width
    val span = (g.to - g.now).toFloat()
    fun x(t: Long) = (t - g.now) / span * wide
    fun y(mm: Double) = size.height - height(mm) * high * grown
    val on = drawContext.canvas.nativeCanvas
    val p = ink.paint.apply { textSize = text }

    if (levels) for (l in Pour.entries) {
        val line = size.height - height(l.from) * high
        drawLine(ink.lines, Offset(0f, line), Offset(wide, line), density)
    }

    // The water, as a soft line through all the points.
    val shape = Path()
    val points = buildList {
        add(Offset(0f, y(g.line.at(g.now))))
        for (i in g.line.mm.indices) g.line.time(i).let { if (it > g.now && it < g.to) add(Offset(x(it), y(g.line.mm[i]))) }
        add(Offset(wide, y(g.line.at(g.to))))
    }
    if (points.any { it.y < size.height - .5f }) {
        shape.moveTo(points[0].x, points[0].y)
        for (i in 1..points.lastIndex) {
            val a = points[i - 1]
            val b = points[i]
            val mid = (a.x + b.x) / 2
            shape.cubicTo(mid, a.y, mid, b.y, b.x, b.y)
        }
        val water = Path().apply { addPath(shape); lineTo(wide, size.height); lineTo(0f, size.height); close() }
        // Rain and snow each have their own piece. It can change with every hour.
        var from = g.now
        while (from < g.to) {
            val snow = g.snow(from)
            var end = from
            while (end < g.to && g.snow(end) == snow) end += 300_000
            end = end.coerceAtMost(g.to)
            val look = if (snow) Water.SNOW else colours
            clipRect(x(from) - if (from == g.now) 2 * density else 0f, 0f, x(end) + if (end == g.to) 2 * density else 0f, size.height) {
                drawPath(water, Brush.verticalGradient(listOf(look.top, look.bottom), size.height - high * .72f, size.height))
                drawPath(shape, look.edge, style = Stroke(2.2f * density, cap = StrokeCap.Round))
            }
            from = end
        }
    }
    drawLine(ink.lines, Offset(0f, size.height - density / 2), Offset(wide, size.height - density / 2), density)
    if (levels) {
        // White words, also over white snow.
        if (colours === Water.CLEAR) p.setShadowLayer(3 * density, 0f, 0f, 0xB3103060.toInt())
        p.textAlign = Paint.Align.RIGHT
        for (l in Pour.entries) on.drawText(l.label, wide - 2 * density, size.height - height(l.from) * high - 4 * density, p)
        p.clearShadowLayer()
    }

    // The times at the top: every half hour, or every four hours for a whole day.
    val day = span > 6 * 3_600_000f
    val every = if (day) 4 * 3_600_000L else 1_800_000L
    val shift = g.offset.totalSeconds * 1000L
    var t = Math.floorDiv(g.now + shift, every) * every + every - shift
    val edge = if (g.past) wide - density else density
    drawLine(ink.words, Offset(edge, text * 1.35f), Offset(edge, size.height), 1.5f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4 * density, 4 * density)))
    p.textAlign = if (g.past) Paint.Align.RIGHT else Paint.Align.LEFT
    on.drawText("Now", if (g.past) wide else 0f, text, p)
    val now = p.measureText("Now") + text * .6f
    val free = if (g.past) 0f else now
    val last = if (g.past) wide - now else wide
    p.textAlign = Paint.Align.CENTER
    while (t < g.to) {
        val word = clockOf(t, g.offset, g.clock24)
        val half = p.measureText(word) / 2
        if (x(t) - half > free && x(t) + half < last) {
            on.drawText(word, x(t), text, p)
            drawLine(ink.lines, Offset(x(t), text * 1.35f), Offset(x(t), text * 2.1f), density)
        }
        t += every
    }

    if (at != null) {
        val here = x(at).coerceIn(density, wide - density)
        drawLine(MARK.copy(alpha = .55f), Offset(here, text * 1.35f), Offset(here, size.height), 4.2f * density)
        drawLine(Color.White, Offset(here, text * 1.35f), Offset(here, size.height), 2.2f * density)
        val dot = Offset(here, y(g.line.at(at)))
        drawCircle(Color.White, 5.5f * density, dot)
        drawCircle(MARK, 3.8f * density, dot)
    }
}

/** With [pick] you choose a time by touching it or dragging over it. */
@Composable
fun RainGraph(
    g: RainGraphic, modifier: Modifier, words: Color, lines: Color, text: Float = 12f, levels: Boolean = true, spoken: String, colours: Water = Water.DEEP,
    at: (() -> Long)? = null, pick: ((Long) -> Unit)? = null,
) {
    val c = LocalContext.current
    val view = LocalView.current
    val ink = remember(c, words, lines) { GraphInk(c, words, lines) }
    val grows = rememberEntrance(900)
    val now by rememberUpdatedState(g)
    val send by rememberUpdatedState(pick)
    val touch = if (pick == null) Modifier else Modifier.pointerInput(Unit) {
        awaitEachGesture {
            var last = 0L
            fun go(x: Float) {
                // Per five minutes, as the radar does.
                val t = now.now + ((now.to - now.now) * (x / size.width).coerceIn(0f, 1f)).toLong()
                val whole = if (x <= 0) now.now else (Math.round(t / 300_000.0) * 300_000).coerceIn(now.now, now.to)
                if (whole != last && last != 0L) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                last = whole
                send?.invoke(whole)
            }
            val down = awaitFirstDown()
            go(down.position.x)
            while (true) {
                val change = awaitPointerEvent().changes.find { it.id == down.id } ?: break
                if (!change.pressed) break
                go(change.position.x)
                change.consume()
            }
        }
    }
    Canvas(modifier.watch(grows).then(touch).semantics {
        contentDescription = spoken
        if (at != null && pick != null) {
            progressBarRangeInfo = ProgressBarRangeInfo((at() - g.now) / 60_000f, 0f..(g.to - g.now) / 60_000f)
            setProgress { send?.invoke((g.now + (it * 60_000).toLong()).coerceIn(g.now, g.to)); true }
        }
    }) { rainGraph(g, ink, text * density * fontScale.coerceAtMost(1.3f), grows.part, at?.invoke(), levels, colours) }
}
