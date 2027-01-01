package nl.phonekit

import android.animation.ValueAnimator
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.delay

// Everything that moves on the weather screen. With animations removed in Android's settings it all stands still.

/** Fast at first, and then it settles. */
val SETTLE = CubicBezierEasing(.2f, .7f, .2f, 1f)

/**
 * Goes from 0 to 1 once, when it first comes on the screen. When the page opens it starts later the lower it is on the
 * screen. What you scroll to starts at once.
 */
class Entrance(private val time: Int) {
    private val born = SystemClock.uptimeMillis()
    private val go = Animatable(0f)
    val part get() = go.value
    var seen by mutableStateOf(false)
        private set
    private var wait = 0L

    fun look(at: LayoutCoordinates) {
        if (seen || at.size.height == 0) return
        val top = at.positionInWindow().y
        val high = at.findRootCoordinates().size.height
        if (top > high || top + at.size.height < 0) return
        if (SystemClock.uptimeMillis() - born < 300) wait = (top / high * 160).toLong().coerceAtLeast(0)
        seen = true
    }

    suspend fun run() {
        if (!seen) return
        if (ValueAnimator.areAnimatorsEnabled()) delay(wait)
        go.animateTo(1f, tween(time, easing = SETTLE))
    }
}

@Composable
fun rememberEntrance(time: Int = 900): Entrance {
    val e = remember { Entrance(time) }
    LaunchedEffect(e.seen) { e.run() }
    return e
}

fun Modifier.watch(e: Entrance) = if (e.seen) this else onGloballyPositioned(e::look)

/** Comes up a little while it appears. */
@Composable
fun Modifier.rises(): Modifier {
    val e = rememberEntrance(420)
    return watch(e).graphicsLayer {
        alpha = e.part
        translationY = (1 - e.part) * 28.dp.toPx()
    }
}

/** Seconds that go on while it is [on] and the screen can be seen. Stays 0 with animations removed. */
@Composable
private fun seconds(on: Boolean): State<Float> {
    val t = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(on) {
        if (!on || !ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        val start = withFrameNanos { it } - (t.floatValue * 1e9).toLong()
        // Sixty times per second is enough, also on a screen that can do more.
        while (true) withFrameNanos { ((it - start) / 1e9f).let { now -> if (now - t.floatValue > .012f) t.floatValue = now } }
    }
    return t
}

/** How somebody moves. */
enum class Moves { SWAY, HOP, DANCE, SHIVER, GLIDE }

/** Moves like that while it is [on]. Nobody is ever wild about it: it stands next to words that you are reading. */
@Composable
fun Modifier.moves(how: Moves, on: Boolean): Modifier {
    val t by seconds(on)
    return graphicsLayer {
        // Drawn once, and only that picture is moved.
        compositingStrategy = CompositingStrategy.Offscreen
        transformOrigin = TransformOrigin(.45f, .95f)
        when (how) {
            Moves.SWAY -> rotationZ = 1.4f * sin(t * 1.5f)
            // Two jumps, and then a rest.
            Moves.HOP -> (t % 3.6f).let { if (it < 1.1f) translationY = -7 * density * abs(sin(it / 1.1f * TURN)) }
            Moves.DANCE -> {
                rotationZ = 2.4f * sin(t * 3.2f)
                scaleY = 1 - .016f * abs(sin(t * 3.2f))
            }
            Moves.SHIVER -> (t % 3f).let { if (it < 1.2f) translationX = .9f * density * sin(t * 40) * sin(it / 1.2f * TURN / 2) }
            Moves.GLIDE -> {
                translationX = 5 * density * sin(t * 1.1f)
                rotationZ = 1.6f * sin(t * 1.1f)
            }
        }
    }
}

/** One drop, flake, star or cloud. All from 0 to 1. */
private class Speck(r: Random) {
    val x = r.nextFloat()
    val y = r.nextFloat()
    val size = r.nextFloat()
    val pace = r.nextFloat()
}

/**
 * The weather itself, behind the words: rain and snow fall, clouds drift by, stars twinkle and the sun glows. It fades
 * away towards the bottom, where the cards are. The sun is at [sun] from the top. Not [on] it stands still.
 */
@Composable
fun MovingSky(sky: Sky, light: Boolean, sun: Dp, on: Boolean, modifier: Modifier = Modifier) {
    val specks = remember { Random(7).let { r -> List(90) { Speck(r) } } }
    val t by seconds(on)
    Canvas(modifier) {
        when (sky) {
            Sky.RAIN -> rain(specks, t, 80)
            Sky.THUNDER -> { flash(t); rain(specks, t, 90) }
            Sky.SNOW -> snow(specks, t)
            Sky.SLEET -> { rain(specks, t, 45); snow(specks.drop(45), t) }
            Sky.ICE -> { rain(specks, t, 60); stars(specks.drop(60), t) } // It glitters.
            Sky.SHOWERS -> { if (light) glow(t, sun.toPx()) else stars(specks, t); clouds(specks, t, 3); rain(specks, t, 50) }
            Sky.SNOW_SHOWERS -> { if (light) glow(t, sun.toPx()) else stars(specks, t); clouds(specks, t, 3); snow(specks.drop(40), t) }
            Sky.HAIL -> { flash(t); rain(specks, t, 40); hail(specks.drop(40), t) }
            Sky.THUNDER_SNOW -> { flash(t); snow(specks, t) }
            Sky.CLOUDY, Sky.FOG -> clouds(specks, t, 5)
            Sky.PARTLY -> { if (light) glow(t, sun.toPx()) else stars(specks, t); clouds(specks, t, 3) }
            Sky.CLEAR -> if (light) glow(t, sun.toPx()) else stars(specks, t)
        }
    }
}

private const val TURN = 2 * PI.toFloat()

private fun DrawScope.rain(all: List<Speck>, t: Float, many: Int) {
    val deep = size.height * .75f
    for (d in all.take(many)) {
        val long = (13 + 12 * d.size) * density
        val y = ((d.y + t * (.75f + .5f * d.pace)) % 1f) * (deep + long) - long
        val x = d.x * size.width * 1.1f - y * .09f
        val strength = (.24f + .36f * d.size) * (1 - y / deep).coerceIn(0f, 1f)
        drawLine(Color.White.copy(alpha = strength), Offset(x, y), Offset(x - long * .09f, y + long), (1.3f + .8f * d.size) * density, StrokeCap.Round)
    }
}

private fun DrawScope.snow(all: List<Speck>, t: Float) {
    val deep = size.height * .85f
    for (f in all.take(60)) {
        val y = ((f.y + t * (.05f + .06f * f.pace)) % 1f) * deep
        val x = f.x * size.width + 14 * density * sin(t * (.5f + f.pace) + f.x * TURN)
        drawCircle(Color.White.copy(alpha = (.5f + .45f * f.size) * (1 - y / deep)), (1.5f + 2.4f * f.size) * density, Offset(x, y))
    }
}

/** Small balls that fall fast and straight. */
private fun DrawScope.hail(all: List<Speck>, t: Float) {
    val deep = size.height * .75f
    for (h in all) {
        val y = ((h.y + t * (1f + .5f * h.pace)) % 1f) * deep
        drawCircle(Color.White.copy(alpha = (.5f + .4f * h.size) * (1 - y / deep)), (1.6f + 1.6f * h.size) * density, Offset(h.x * size.width, y))
    }
}

private fun DrawScope.stars(all: List<Speck>, t: Float) {
    val deep = size.height * .55f
    for (s in all.take(55)) {
        val twinkle = .55f + .45f * sin(t * (.6f + 1.4f * s.pace) + s.x * 40)
        val y = s.y * deep
        drawCircle(Color.White.copy(alpha = (.35f + .6f * s.size) * twinkle * (1 - y / deep)), (.7f + .9f * s.size) * density, Offset(s.x * size.width, y))
    }
}

/** Big and soft, so it is only a change of light behind the words. */
private fun DrawScope.clouds(all: List<Speck>, t: Float, many: Int) {
    for ((i, c) in all.take(many).withIndex()) {
        val wide = (150 + 110 * c.size) * density
        val whole = size.width + 2 * wide
        val x = ((i.toFloat() / many + c.x * .15f + t * (.006f + .006f * c.pace)) % 1f) * whole - wide
        val at = Offset(x, (.02f + .3f * c.y) * size.height)
        drawCircle(Brush.radialGradient(0f to Color.White.copy(alpha = .15f), .55f to Color.White.copy(alpha = .06f), 1f to Color.Transparent, center = at, radius = wide), wide, at)
    }
}

/** Around the sun, which is at the right, [y] from the top. */
private fun DrawScope.glow(t: Float, y: Float) {
    val at = Offset(center.x + (center.x).coerceAtMost(300.dp.toPx()) - 116.dp.toPx(), y)
    val wide = (240 + 20 * sin(t * .8f)) * density
    drawCircle(Brush.radialGradient(0f to Color(0x4DFFE9A8), .4f to Color(0x21FFE9A8), 1f to Color.Transparent, center = at, radius = wide), wide, at)
}

/** Every nine seconds one soft flash, never more. */
private fun DrawScope.flash(t: Float) {
    val since = t % 9f - 4f
    if (since in 0f..<.45f) drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = .22f * (1 - since / .45f)), Color.Transparent)))
}
