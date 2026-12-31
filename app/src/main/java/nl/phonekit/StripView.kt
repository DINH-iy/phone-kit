package nl.phonekit

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Region
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import androidx.core.graphics.ColorUtils
import kotlin.math.min

/** The side of the screen where Google's button bar is. In landscape Android moves it to the left or right. */
enum class Edge { BOTTOM, LEFT, RIGHT }

/** The clear strip with three buttons. */
@SuppressLint("ViewConstructor")
class StripView(
    context: Context, private val overflow: GlowView, private val press: (Key) -> Unit,
    private val swipe: (Boolean) -> Unit, private val touched: (Boolean) -> Unit, private val outside: () -> Unit,
) : ViewGroup(context) {
    private val dp get() = resources.displayMetrics.density // You can change the display size at any time.
    private var painter = KeyPainter(dp)
    private val covers = List(CoverView.LAYERS) { CoverView(context, it) }
    private val inside = GlowView(context)
    private val slots = List(3) { Slot(it) }

    private var look = Look()
    private var kit = Kit(context)
    private var pictures = emptyMap<Key, Bitmap>()
    private var edge = Edge.BOTTOM
    private var googleMargin = 0
    private var keyboards = false

    /** False when Android has blur switched off, like in Battery Saver. Then only a solid strip hides Google's buttons. */
    private var clear = true

    private var finger = -1
    private var startX = 0f
    private var startY = 0f
    private var swiping = false
    private var pushed = false

    // The button being swiped, or still dropping back.
    private var shown = -1
    /** 0 at rest, 1 when it triggers. The button rises, grows and becomes fully visible along with it. */
    private var push = 0f
    /** The same for its colour and the glow, which come up twice as fast. */
    private var heat = 0f
    private var glowAt = 0f
    private var settling: ValueAnimator? = null

    private val upright get() = edge != Edge.BOTTOM
    private val thick get() = if (upright) width else height

    init {
        setWillNotDraw(false)
        clipChildren = false
        // The order matters: the covers wipe whatever is drawn before them.
        covers.forEach { addView(it) }
        addView(inside)
        slots.forEach { addView(it) }
    }

    fun update(look: Look, kit: Kit, pictures: Map<Key, Bitmap>, edge: Edge, clear: Boolean, googleMargin: Int, keyboards: Boolean) {
        release(animate = false)
        this.look = look
        this.kit = kit
        this.pictures = pictures
        this.edge = edge
        this.clear = clear
        this.googleMargin = googleMargin
        this.keyboards = keyboards
        painter = KeyPainter(dp)
        covers.forEach { it.visibility = if (clear) VISIBLE else GONE }
        slots.forEach { it.refresh() }
        requestLayout()
        invalidate()
    }

    /** True when our own home screen shows the wallpaper behind the buttons. They are white there, also in light mode. */
    var onWallpaper = false
        set(value) {
            if (field == value) return
            field = value
            slots.forEach { it.invalidate() }
        }
    private val accent get() = if (onWallpaper) kit.theme else kit.accent
    private val glow get() = if (onWallpaper) Kit.fade(kit.theme, .75f) else kit.glow

    /** Buttons stay at the same physical spot on the phone when it is turned, like Google's. */
    private fun keyAt(slot: Int) = look.order[if (edge == Edge.RIGHT) 2 - slot else slot]

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h))
        val full = MeasureSpec.EXACTLY
        val fullW = MeasureSpec.makeMeasureSpec(measuredWidth, full)
        val fullH = MeasureSpec.makeMeasureSpec(measuredHeight, full)
        covers.forEach { it.measure(fullW, fullH) }
        inside.measure(fullW, fullH)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        covers.forEach { it.layout(0, 0, w, h) }
        placeCovers()
        inside.layout(0, 0, w, h)
        slots.forEachIndexed { i, slot ->
            if (upright) slot.layout(0, h * i / 3, w, h * (i + 1) / 3)
            else slot.layout(w * i / 3, 0, w * (i + 1) / 3, h)
        }
    }

    private var covering = false
    private var sliding = false
    private var fewer = false

    /**
     * Android works out the blur at every frame, even in a window that is fully transparent. So the covers are only
     * [on] while the strip can be seen and there is something to cover. [sliding] is for when Google's buttons can
     * slide in or out. [fewer] leaves a blur for our own home screen.
     */
    fun cover(on: Boolean, sliding: Boolean, fewer: Boolean) {
        if (on == covering && sliding == this.sliding && fewer == this.fewer) return
        covering = on
        this.sliding = sliding
        this.fewer = fewer
        placeCovers()
        if (!clear) invalidate()
    }

    private fun placeCovers() = covers.forEach {
        if (covering) it.place(googleMargin, edge, keyboards, sliding, fewer) else it.setBlurRegions(emptyList())
    }

    override fun onDraw(canvas: Canvas) {
        if (!clear && covering) canvas.drawColor(kit.screen)
    }

    /**
     * Shows the lines or takes them away, [soft]ly when Google's bar does that too. They also have to be away before
     * the window gets invisible: when it comes back, Android first shows what was in it before, without the covers.
     */
    fun lines(on: Boolean, soft: Boolean) = (slots + inside).forEach {
        it.animate().cancel()
        val to = if (on) 1f else 0f
        if (soft) it.animate().alpha(to).setDuration(200) else it.alpha = to
    }

    /** From the screen edge to the middle of the buttons, in pixels. The glow has the same middle. */
    private fun fromEdge() = KeyPainter.fromEdge(look, thick / dp) * dp

    // The strip handles touch itself; the three children are there for drawing and for TalkBack.
    override fun onInterceptTouchEvent(e: MotionEvent) = true

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> outside()
            MotionEvent.ACTION_DOWN -> {
                touched(true)
                release(animate = false)
                finger = e.getPointerId(0)
                startX = e.x
                startY = e.y
                val part = if (upright) e.y / height else e.x / width
                shown = (part * 3).toInt().coerceIn(0, 2)
            }
            MotionEvent.ACTION_MOVE -> follow(e)
            // Only a swipe does something. A tap or a long press is ignored on purpose.
            MotionEvent.ACTION_UP -> {
                follow(e) // When the phone is busy, the last part of a quick swipe can arrive only here.
                release(animate = true)
                touched(false)
            }
            MotionEvent.ACTION_CANCEL -> {
                release(animate = true)
                touched(false)
            }
        }
        return true
    }

    /** The other window lies against the same side of the screen, but is less wide. */
    fun touchFrom(other: View, e: MotionEvent) {
        val dx = if (edge == Edge.RIGHT) width - other.width else 0
        val dy = if (edge == Edge.BOTTOM) height - other.height else 0
        e.offsetLocation(dx.toFloat(), dy.toFloat())
        onTouchEvent(e)
        e.offsetLocation(-dx.toFloat(), -dy.toFloat())
    }

    private fun follow(e: MotionEvent) {
        val i = e.findPointerIndex(finger)
        if (finger < 0 || i < 0) return
        val inward = when (edge) {
            Edge.BOTTOM -> startY - e.getY(i)
            Edge.LEFT -> e.getX(i) - startX
            Edge.RIGHT -> startX - e.getX(i)
        }
        if (!swiping && inward > START * dp) {
            swiping = true
            swipe(true)
        }
        if (!swiping) return
        // The glow moves along with the finger a little, but stays at its own button.
        val middle = KeyPainter.along(shown, look) * if (upright) height else width
        val reach = KeyPainter.long(look) * dp / 6
        glowAt = (if (upright) e.getY(i) else e.getX(i)).coerceIn(middle - reach, middle + reach)
        val fire = !pushed && inward >= SWIPE * dp
        if (fire) pushed = true
        if (ValueAnimator.areAnimatorsEnabled()) {
            val way = ((inward / dp - START) / (SWIPE - START)).coerceIn(0f, 1f)
            show(way, min(1f, way * 2))
        } else {
            show(if (pushed) 1f else 0f, 1f)
        }
        if (fire) fire(keyAt(shown))
    }

    /**
     * With auto-rotate off, Google shows a round rotate button when you hold the phone sideways. It floats
     * partly behind the strip, always at the same corner of the phone. While it is there, taps on it go through.
     */
    fun openForRotateButton(open: Boolean) {
        val from = (20 * dp).toInt()
        val to = (72 * dp).toInt()
        val keep = (10 * dp).toInt()
        val button = when (edge) {
            Edge.BOTTOM -> Rect(from, 0, to, height - keep)
            Edge.LEFT -> Rect(keep, from, width, to)
            Edge.RIGHT -> Rect(0, height - to, width - keep, height - from)
        }
        val rest = Region(0, 0, width, height).apply { op(button, Region.Op.DIFFERENCE) }
        rootSurfaceControl?.setTouchableRegion(if (open) rest else null)
    }

    private fun fire(key: Key) {
        if (look.buzz) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        press(key)
    }

    /** How far the button rises, in pixels. Big shapes have less room, and with animations removed it stays put. */
    private fun rise(): Float {
        if (push == 0f || !ValueAnimator.areAnimatorsEnabled()) return 0f
        val room = thick - fromEdge() - KeyPainter.half(look) * dp
        return push * min(LIFT * dp, room.coerceAtLeast(0f))
    }

    private fun show(push: Float, heat: Float) {
        this.push = push
        this.heat = heat
        slots.getOrNull(shown)?.invalidate()
        if (!look.glow) return
        inside.show(glowAt, heat, glow, edge, -fromEdge())
        overflow.show(glowAt, heat, glow, edge, thick - fromEdge())
    }

    /** Lets go of the button: it drops back while the glow fades out. */
    private fun release(animate: Boolean) {
        finger = -1
        if (swiping) {
            swiping = false
            swipe(false)
        }
        pushed = false
        settling?.cancel()
        settling = null
        if (push == 0f && heat == 0f) return
        if (!animate || !ValueAnimator.areAnimatorsEnabled()) return show(0f, 0f)
        val fromPush = push
        val fromHeat = heat
        settling = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val left = it.animatedValue as Float
                show(fromPush * left, fromHeat * left)
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        release(animate = false)
        super.onDetachedFromWindow()
    }

    private inner class Slot(val index: Int) : View(context) {
        init {
            isClickable = true
            isFocusable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        }

        fun refresh() {
            contentDescription = keyAt(index).label
            invalidate()
        }

        // Only TalkBack and other accessibility tools get here.
        override fun performClick(): Boolean {
            super.performClick()
            fire(keyAt(index))
            return true
        }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.className = Button::class.java.name
        }

        override fun onDraw(canvas: Canvas) {
            val key = keyAt(index)
            val mine = index == shown
            val rest = kit.tint(look.tint, if (onWallpaper) Color.WHITE else kit.button)
            val color = if (mine && look.glow) ColorUtils.blendARGB(rest, accent, heat) else rest
            // Position within the whole strip, moved to this child's own corner.
            val fromEdge = fromEdge() + if (mine) rise() else 0f
            val along = KeyPainter.along(index, look)
            val cx = when (edge) {
                Edge.BOTTOM -> this@StripView.width * along - left
                Edge.LEFT -> fromEdge
                Edge.RIGHT -> thick - fromEdge
            }
            val cy = if (upright) this@StripView.height * along - top else thick - fromEdge
            painter.draw(canvas, cx, cy, key, look, color, pictures[key], if (mine) push else 0f, upright)
        }
    }

    private companion object {
        const val START = 8f
        const val SWIPE = 24f
        const val LIFT = 10f
    }
}

/**
 * In a full screen app the lines are invisible, and Android sends no touches to something invisible. This is an
 * empty window at the very edge of the screen that passes them on. It is as wide as the part where Android itself
 * waits for a swipe to bring back Google's bar. Everything else on the screen belongs to the app.
 */
@SuppressLint("ViewConstructor")
class EdgeView(context: Context, private val strip: StripView) : View(context) {
    init {
        visibility = GONE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        strip.touchFrom(this, e)
        return true
    }

    companion object {
        const val SIZE = 24f
    }
}

/**
 * Draws the glow, or the part of it that falls inside this view. One of these fills the strip and one sits
 * above it, for the part that sticks out. It never receives touch and is gone when there is no glow.
 */
class GlowView(context: Context) : View(context) {
    private val painter = GlowPainter()
    private var at = 0f
    private var strength = 0f
    private var color = 0
    private var edge = Edge.BOTTOM
    private var beyond = 0f

    init {
        visibility = INVISIBLE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** [beyond] is how far the middle of the glow lies past the outer side of this view. Negative means inside it. */
    fun show(at: Float, strength: Float, color: Int, edge: Edge, beyond: Float) {
        this.at = at
        this.strength = strength
        this.color = color
        this.edge = edge
        this.beyond = beyond
        // Not GONE: that would lay out the whole strip again at the start and end of every swipe.
        visibility = if (strength > 0f) VISIBLE else INVISIBLE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (strength <= 0f) return
        val dp = resources.displayMetrics.density
        when (edge) {
            Edge.BOTTOM -> painter.draw(canvas, dp, at, height + beyond, color, strength, false)
            Edge.LEFT -> painter.draw(canvas, dp, -beyond, at, color, strength, true)
            Edge.RIGHT -> painter.draw(canvas, dp, width + beyond, at, color, strength, true)
        }
    }

    companion object {
        /** How far the glow sticks out of a 48 dp strip. */
        const val OUT = 42f
    }
}
