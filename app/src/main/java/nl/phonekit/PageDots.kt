package nl.phonekit

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.PathParser
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The dots that show which page is on the screen; the main page is a small house. The white one stretches and flows
 * to the next dot while [at] goes from page to page, so it follows the finger. Only then it is drawn again.
 * With [add] there is a plus after the last page.
 */
@Composable
fun PageDots(desk: Desk, modifier: Modifier, add: Boolean = false, at: () -> Float) {
    val scope = rememberCoroutineScope()
    val row = remember { DotRow(desk, add, scope) }
    val where by rememberUpdatedState(at)
    SideEffect { row.show(desk, where()) }
    // Arriving on another page gives the dot a small bounce.
    val here by remember { derivedStateOf { where().let { a -> a.roundToInt().takeIf { abs(a - it) < .05f } } } }
    LaunchedEffect(here) { here?.let(row::arrive) }
    Spacer(modifier.drawBehind { drawIntoCanvas { row.draw(it.nativeCanvas, size.width, size.height, density, where()) } })
}

/** A number that can glide to another one. With "remove animations" on it is there at once. */
private class Glide(start: Float, private val scope: CoroutineScope) {
    var value by mutableFloatStateOf(start)
        private set
    private var job: Job? = null

    fun to(end: Float, from: Float = value, speed: Float = 0f, how: AnimationSpec<Float> = spring(.75f, 420f), then: () -> Unit = {}) {
        job?.cancel()
        value = from
        job = scope.launch {
            animate(from, end, speed, how) { v, _ -> value = v }
            then()
        }
    }
}

private class DotRow(desk: Desk, add: Boolean, private val scope: CoroutineScope) {
    private inner class Dot(val id: String, there: Boolean, home: Boolean) {
        /** Its share of a place in the row: a new page makes room for itself, a deleted one gives it back. */
        val there = Glide(if (there) 1f else 0f, scope)
        /** 1 is a house. */
        val house = Glide(if (home) 1f else 0f, scope)
        /** How far it still is from its own place, after the pages changed order. */
        val away = Glide(0f, scope)
        /** The middle, counted in places from the middle of the row. */
        var x = 0f
        var going = false
        var home = home
    }

    private var pages = desk.pages.map { it.id }
    private val plus = if (add) Dot(PLUS, there = true, home = false) else null
    private var dots by mutableStateOf(desk.pages.map { Dot(it.id, true, it.id == desk.home) } + listOfNotNull(plus))
    private val slip = Glide(0f, scope)
    private val bounce = Glide(0f, scope)
    private var last: Int? = null
    private var whiteX = Float.NaN

    fun arrive(page: Int) {
        if (last != null && page != last) bounce.to(0f, 0f, 8f, spring(.42f, 520f))
        last = page
    }

    /** Pages may have been added, deleted, moved or made the main page. */
    fun show(desk: Desk, at: Float) {
        for (d in dots) if (d.home != (d.id == desk.home)) {
            d.home = !d.home
            d.house.to(if (d.home) 1f else 0f)
        }
        val now = desk.pages.map { it.id }
        if (now == pages) return
        pages = now
        val old = dots
        val new = now.map { id -> old.find { it.id == id } ?: Dot(id, false, id == desk.home) }.toMutableList()
        for (d in new) if (d !in old || d.going) {
            d.going = false
            d.there.to(1f)
        }
        // A deleted page keeps its place until it has shrunk away.
        old.forEachIndexed { i, d ->
            if (d.id in now || d === plus) return@forEachIndexed
            new.add(if (i == 0) 0 else new.indexOf(old[i - 1]) + 1, d)
            if (d.going) return@forEachIndexed
            d.going = true
            d.there.to(0f, how = spring(1f, 420f)) { dots = dots - d }
        }
        dots = new + listOfNotNull(plus)
        // Whatever has another place now, goes there from where it was.
        val was = old.associateWith { it.x }
        lay()
        for ((d, x) in was) if (abs(x - d.x) > .01f) d.away.to(0f, d.away.value + x - d.x)
        if (!whiteX.isNaN()) (whiteX - middle(at)).let { if (abs(it) > .01f) slip.to(0f, it) }
    }

    private fun lay() {
        var x = -dots.map { it.there.value }.sum() / 2
        for (d in dots) {
            d.x = x + d.there.value / 2 + d.away.value
            x += d.there.value
        }
    }

    private fun middle(at: Float): Float {
        val real = dots.filter { !it.going }
        val a = at.coerceIn(0f, real.lastIndex.toFloat())
        val i = a.toInt()
        val next = real[(i + 1).coerceAtMost(real.lastIndex)]
        return real[i].x + (next.x - real[i].x) * (a - i)
    }

    private val white = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dark = Paint(Paint.ANTI_ALIAS_FLAG)
    private var soft = 0f

    fun draw(c: Canvas, width: Float, height: Float, density: Float, at: Float) {
        if (soft != density) dark.maskFilter = BlurMaskFilter(2 * density, BlurMaskFilter.Blur.NORMAL)
        soft = density
        lay()
        val real = dots.filter { !it.going }
        val a = at.coerceIn(0f, real.lastIndex.toFloat())
        val i = a.toInt().coerceAtMost((real.lastIndex - 1).coerceAtLeast(0))
        val f = a - i
        val from = real[i]
        val to = real[(i + 1).coerceAtMost(real.lastIndex)]
        // The front leaves first and the back follows, so in between it is long and thin.
        val front = ease(f / .68f)
        val back = ease((f - .32f) / .68f)
        val long = front - back
        val size = part(from, f).coerceAtLeast(0f)
        val half = WHITE * (1 - .34f * long) * (1 + bounce.value) * size
        val ends = WHITE * (1 + bounce.value) * size
        val shift = slip.value
        val x1 = from.x + (to.x - from.x) * back + shift
        val x2 = from.x + (to.x - from.x) * front + shift
        whiteX = middle(at) + shift

        c.save()
        c.translate(width / 2, height / 2)
        c.scale(density, density)
        // All shadows go first, so none of them falls on a dot.
        for (p in listOf(dark, white)) {
            c.save()
            if (p === dark) c.translate(0f, 1f)
            for (d in dots) {
                val near = if (d.going) 0f else ease(1 - abs(real.indexOf(d) - a))
                p.color = if (p === dark) SHADOW else light(.45f + .55f * near)
                val big = d.there.value * (1 + bounce.value * near)
                val x = d.x * STEP
                if (d === plus) {
                    c.drawShape(cross, x, (3f + .7f * near) * big, p)
                    continue
                }
                // The house grows out of the dot. Together they are one shape, also when they are half see-through.
                val house = d.house.value
                val color = p.color
                val both = house > 0f && house < 1f
                if (both) {
                    c.saveLayerAlpha(x - STEP / 2, -STEP / 2, x + STEP / 2, STEP / 2, color ushr 24)
                    p.color = color or 0xFF000000.toInt()
                }
                if (house < 1f) c.drawCircle(x, 0f, (2.9f + .3f * near) * big, p)
                if (house > 0f) c.drawShape(home, x, (3.4f + .3f * near) * (.5f + .5f * house) * big, p)
                if (both) c.restore()
            }
            p.color = if (p === dark) SHADOW else light(1f)
            if (half > .1f) c.drawRoundRect(x1 * STEP - ends, -half, x2 * STEP + ends, half, half, half, p)
            c.restore()
        }
        c.restore()
    }

    /** The white dot is as big as the page it is on is there, and turns into the plus. */
    private fun part(from: Dot, f: Float): Float {
        val real = dots.filter { !it.going }
        val to = real[(real.indexOf(from) + 1).coerceAtMost(real.lastIndex)]
        fun full(d: Dot) = if (d === plus) 0f else d.there.value
        return full(from) + (full(to) - full(from)) * ease(f)
    }

    private fun Canvas.drawShape(shape: Path, x: Float, size: Float, p: Paint) {
        save()
        translate(x, 0f)
        scale(size, size)
        drawPath(shape, p)
        restore()
    }

    private fun ease(v: Float) = v.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
    private fun light(a: Float) = ((a * 255).roundToInt() shl 24) or 0xFFFFFF

    private companion object {
        const val PLUS = "+"
        const val STEP = 17f
        const val WHITE = 3.4f
        const val SHADOW = 0x80000000.toInt()
        val home = shape("M-.25-1.020Q0-1.220 .25-1.020L.85-.5Q1-.36 1-.15V.7Q1 1 .7 1H-.7Q-1 1-1 .7V-.15Q-1-.36-.85-.5z")
        val cross = shape("M-.25-.25V-.75a.25.25 0 0 1 .5 0V-.25H.75a.25.25 0 0 1 0 .5H.25V.75a.25.25 0 0 1-.5 0V.25H-.75a.25.25 0 0 1 0-.5z")
        fun shape(d: String) = PathParser().parsePathString(d).toPath().asAndroidPath()
    }
}
