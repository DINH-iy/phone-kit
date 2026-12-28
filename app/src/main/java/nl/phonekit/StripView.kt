package nl.phonekit

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button

/** The side of the screen where Google's button bar is. In landscape Android moves it to the left or right. */
enum class Edge { BOTTOM, LEFT, RIGHT }

/** The solid strip with three buttons. */
@SuppressLint("ViewConstructor")
class StripView(context: Context, private val overflow: GlowView, private val press: (Key) -> Unit) : ViewGroup(context) {
    private val dp = resources.displayMetrics.density
    private val painter = KeyPainter(dp)
    private val glowPainter = GlowPainter(dp)
    private var look = Look()
    private var kit = Kit(context)
    private var pictures = emptyMap<Key, Bitmap>()
    private var edge = Edge.BOTTOM

    private var finger = -1
    private var active = -1
    private var startX = 0f
    private var startY = 0f
    private var swiping = false
    private var pushed = false
    private var glowAt = 0f
    private var glowStrength = 0f
    private var fading: ValueAnimator? = null

    private val upright get() = edge != Edge.BOTTOM

    init {
        setWillNotDraw(false)
        clipChildren = false
        repeat(3) { addView(Slot(it)) }
    }

    fun update(look: Look, kit: Kit, pictures: Map<Key, Bitmap>, edge: Edge) {
        this.look = look
        this.kit = kit
        this.pictures = pictures
        this.edge = edge
        release(fade = false)
        for (i in 0..2) (getChildAt(i) as Slot).refresh()
        invalidate()
    }

    /** Buttons stay at the same physical spot on the phone when it is turned, like Google's. */
    private fun keyAt(slot: Int) = look.order[if (edge == Edge.RIGHT) 2 - slot else slot]

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        for (i in 0..2) {
            if (upright) getChildAt(i).layout(0, h * i / 3, w, h * (i + 1) / 3)
            else getChildAt(i).layout(w * i / 3, 0, w * (i + 1) / 3, h)
        }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(kit.screen)
        if (glowStrength > 0f) {
            val cx = when (edge) {
                Edge.BOTTOM -> glowAt
                Edge.LEFT -> fromEdge()
                Edge.RIGHT -> width - fromEdge()
            }
            glowPainter.draw(canvas, cx, if (upright) glowAt else height - fromEdge(), kit.glow, glowStrength, upright)
        }
    }

    /** From the screen edge to the middle of the buttons, in pixels. The glow has the same middle. */
    private fun fromEdge() = KeyPainter.fromEdge(look, (if (upright) width else height) / dp) * dp

    // The strip handles touch itself; the three children are there for drawing and for TalkBack.
    override fun onInterceptTouchEvent(e: MotionEvent) = true

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                finger = e.getPointerId(0)
                startX = e.x
                startY = e.y
                pushed = false
                val part = if (upright) e.y / height else e.x / width
                active = (part * 3).toInt().coerceIn(0, 2)
                swiping = false
            }
            MotionEvent.ACTION_MOVE -> {
                val i = e.findPointerIndex(finger)
                if (active < 0 || i < 0) return true
                val inward = when (edge) {
                    Edge.BOTTOM -> startY - e.getY(i)
                    Edge.LEFT -> e.getX(i) - startX
                    Edge.RIGHT -> startX - e.getX(i)
                }
                if (!swiping && inward > START * dp) {
                    swiping = true
                    getChildAt(active).invalidate()
                }
                if (swiping) showGlow(e.getX(i), e.getY(i))
                if (!pushed && inward > SWIPE * dp) {
                    pushed = true
                    getChildAt(active).invalidate()
                    fire(keyAt(active))
                }
            }
            // Only a swipe does something. A tap or a long press is ignored on purpose.
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release(fade = true)
        }
        return true
    }

    private fun fire(key: Key) {
        if (look.buzz) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        press(key)
    }

    private fun showGlow(x: Float, y: Float) {
        if (!look.glow) return
        fading?.cancel()
        fading = null
        glowAt = if (upright) y else x
        setGlow(1f)
    }

    private fun setGlow(strength: Float) {
        glowStrength = strength
        invalidate()
        overflow.show(glowAt, strength, kit.glow, edge, (if (upright) width else height) - fromEdge())
    }

    private fun release(fade: Boolean) {
        if (active >= 0) getChildAt(active).invalidate()
        active = -1
        finger = -1
        swiping = false
        pushed = false
        fading?.cancel()
        fading = null
        if (glowStrength == 0f) return
        if (fade && ValueAnimator.areAnimatorsEnabled()) {
            fading = ValueAnimator.ofFloat(glowStrength, 0f).apply {
                duration = 160
                addUpdateListener { setGlow(it.animatedValue as Float) }
                start()
            }
        } else setGlow(0f)
    }

    override fun onDetachedFromWindow() {
        release(fade = false)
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
            val touched = index == active && swiping
            val color = if (touched && look.glow) kit.accent else kit.tint(look.tint, kit.button)
            // Position within the whole strip, moved to this child's own corner.
            val thick = (if (upright) this@StripView.width else this@StripView.height).toFloat()
            val fromEdge = fromEdge()
            val along = KeyPainter.along(index, look)
            val cx = when (edge) {
                Edge.BOTTOM -> this@StripView.width * along - left
                Edge.LEFT -> fromEdge
                Edge.RIGHT -> thick - fromEdge
            }
            val cy = if (upright) this@StripView.height * along - top else thick - fromEdge
            painter.draw(canvas, cx, cy, key, look, color, pictures[key], touched && pushed, upright)
        }
    }

    private companion object {
        const val START = 8f
        const val SWIPE = 24f
    }
}

/** The part of the glow that sticks out above the strip. It never receives touch and is gone when not glowing. */
class GlowView(context: Context) : View(context) {
    private val painter = GlowPainter(resources.displayMetrics.density)
    private var at = 0f
    private var strength = 0f
    private var color = 0
    private var edge = Edge.BOTTOM
    private var beyond = 0f

    init { visibility = GONE }

    /** [beyond] is how far the middle of the glow lies outside this window, inside the strip. */
    fun show(at: Float, strength: Float, color: Int, edge: Edge, beyond: Float) {
        this.at = at
        this.strength = strength
        this.color = color
        this.edge = edge
        this.beyond = beyond
        visibility = if (strength > 0f) VISIBLE else GONE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (strength <= 0f) return
        when (edge) {
            Edge.BOTTOM -> painter.draw(canvas, at, height + beyond, color, strength, false)
            Edge.LEFT -> painter.draw(canvas, -beyond, at, color, strength, true)
            Edge.RIGHT -> painter.draw(canvas, width + beyond, at, color, strength, true)
        }
    }

    companion object {
        /** How far the glow sticks out of a 48 dp strip. */
        const val OUT = 42f
    }
}
