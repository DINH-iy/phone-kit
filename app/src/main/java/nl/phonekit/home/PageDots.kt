package nl.phonekit

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Matrix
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
 * The dots that show which page is on the screen. The white one stretches and flows to the next dot while [at] goes
 * from page to page, so it follows the finger. Only then it is drawn again.
 * The main page is a little house. With [add] there is a plus after the last page, with [lead] two stripes before the
 * first one for Google Discover, which is at -1.
 */
@Composable
fun PageDots(desk: Desk, modifier: Modifier, add: Boolean = false, lead: Boolean = false, at: () -> Float) {
    val scope = rememberCoroutineScope()
    val row = remember { DotRow(desk, add, lead, scope) }
    val where by rememberUpdatedState(at)
    SideEffect { row.show(desk, lead, where()) }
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

private class DotRow(desk: Desk, add: Boolean, lead: Boolean, private val scope: CoroutineScope) {
    private inner class Dot(val id: String, there: Boolean) {
        /** Its share of a place in the row: a new page makes room for itself, a deleted one gives it back. */
        val there = Glide(if (there) 1f else 0f, scope)
        /** How far it still is from its own place, after the pages changed order. */
        val away = Glide(0f, scope)
        /** 1 is a house, 0 is a dot. */
        val house = Glide(if (id == home) 1f else 0f, scope)
        /** The middle, counted in places from the middle of the row. */
        var x = 0f
        var going = false
    }

    private var home = desk.home
    /** How many there are before the first page. */
    private var before = if (lead) 1 else 0
    private fun ids(desk: Desk, lead: Boolean) = (if (lead) listOf(LEAD) else emptyList()) + desk.pages.map { it.id }
    private var pages = ids(desk, lead)
    private val plus = if (add) Dot(PLUS, there = true) else null
    private var dots by mutableStateOf(pages.map { Dot(it, true) } + listOfNotNull(plus))
    private val slip = Glide(0f, scope)
    private val bounce = Glide(0f, scope)
    private var last: Int? = null
    private var whiteX = Float.NaN

    fun arrive(page: Int) {
        if (last != null && page != last) bounce.to(0f, 0f, 8f, spring(.42f, 520f))
        last = page
    }

    /** Pages may have been added, deleted or moved. */
    fun show(desk: Desk, lead: Boolean, at: Float) {
        if (desk.home != home) {
            home = desk.home
            for (d in dots) d.house.to(if (d.id == home) 1f else 0f)
        }
        val now = ids(desk, lead)
        if (now == pages) return
        pages = now
        before = if (lead) 1 else 0
        val old = dots
        val new = now.map { id -> old.find { it.id == id } ?: Dot(id, false) }.toMutableList()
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
        lay()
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
        val a = (at + before).coerceIn(0f, real.lastIndex.toFloat())
        val i = a.toInt()
        val next = real[(i + 1).coerceAtMost(real.lastIndex)]
        return real[i].x + (next.x - real[i].x) * (a - i)
    }

    private val white = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(2f, BlurMaskFilter.Blur.NORMAL) }

    fun draw(c: Canvas, width: Float, height: Float, density: Float, at: Float) {
        lay()
        val real = dots.filter { !it.going }
        val a = (at + before).coerceIn(0f, real.lastIndex.toFloat())
        val i = a.toInt().coerceAtMost((real.lastIndex - 1).coerceAtLeast(0))
        val f = a - i
        val from = real[i]
        val to = real[(i + 1).coerceAtMost(real.lastIndex)]
        // The front leaves first and the back follows, so in between it is long and thin.
        val front = ease(f / .68f)
        val back = ease((f - .32f) / .68f)
        val long = front - back
        // The white dot is as big as its page is there, and turns into the plus, the house or the stripes.
        fun full(d: Dot) = if (d === plus || d.id == LEAD) 0f else d.there.value * (1 - d.house.value.coerceIn(0f, 1f))
        val size = (full(from) + (full(to) - full(from)) * ease(f)).coerceAtLeast(0f)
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
                val house = d.house.value.coerceIn(0f, 1f)
                if (d === plus) c.drawShape(cross, x, (3f + .7f * near) * big, p)
                else if (d.id == LEAD) c.drawShape(stripes, x, (3.1f + .4f * near) * big, p)
                else {
                    if (house < 1) c.drawCircle(x, 0f, (2.9f + .3f * near) * big * (1 - house), p)
                    if (house > 0) c.drawShape(roof, x, (3.1f + .5f * near) * big * house, p)
                }
            }
            p.color = if (p === dark) SHADOW else light(1f)
            if (half > .1f) c.drawRoundRect(x1 * STEP - ends, -half, x2 * STEP + ends, half, half, half, p)
            c.restore()
        }
        c.restore()
    }

    /** Not by making the canvas bigger: the shadow would grow along and become too thin to see. */
    private fun Canvas.drawShape(shape: Path, x: Float, size: Float, p: Paint) {
        val at = Matrix().apply { setScale(size, size); postTranslate(x, 0f) }
        drawPath(Path(shape).apply { transform(at) }, p)
    }

    private fun ease(v: Float) = v.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
    private fun light(a: Float) = ((a * 255).roundToInt() shl 24) or 0xFFFFFF

    private companion object {
        const val PLUS = "+"
        const val LEAD = "="
        const val STEP = 17f
        const val WHITE = 3.4f
        const val SHADOW = 0x80000000.toInt()
        fun shape(path: String) = PathParser().parsePathString(path).toPath().asAndroidPath()
        val stripes = shape("M-.85-1.02H.85a.28.28 0 0 1 0 .56H-.85a.28.28 0 0 1 0-.56zM-.85.46H.85a.28.28 0 0 1 0 .56H-.85a.28.28 0 0 1 0-.56z")
        val roof = shape("M-.17-1.08a.28.28 0 0 1 .34 0L.9-.48a.3.3 0 0 1 .1.23V.7a.3.3 0 0 1-.3.3H-.7a.3.3 0 0 1-.3-.3V-.25a.3.3 0 0 1 .1-.23z")
        val cross = PathParser().parsePathString("M-.25-.25V-.75a.25.25 0 0 1 .5 0V-.25H.75a.25.25 0 0 1 0 .5H.25V.75a.25.25 0 0 1-.5 0V.25H-.75a.25.25 0 0 1 0-.5z").toPath().asAndroidPath()
    }
}
