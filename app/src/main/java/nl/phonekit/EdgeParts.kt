package nl.phonekit

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.StateListAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.util.TypedValue
import android.view.Gravity
import android.view.RoundedRectBlurRegion
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewOutlineProvider
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.PathParser
import kotlin.math.min
import kotlin.math.roundToInt

// Plain views for the Edge Panel: in a window that opens again and again they are there sooner than Compose.

fun Resources.px(dp: Float) = (dp * displayMetrics.density).roundToInt()
fun View.px(dp: Float) = resources.px(dp)

private val faces = HashMap<Int, Typeface>()

fun figtree(c: Context, weight: Int) = faces.getOrPut(weight) {
    val font = Font.Builder(c.resources, R.font.figtree).setWeight(weight).setFontVariationSettings("'wght' $weight").build()
    Typeface.CustomFallbackBuilder(FontFamily.Builder(font).build()).setSystemFallback("sans-serif").build()
}

/** The same as Words, as a plain view. */
@SuppressLint("ViewConstructor")
class EdgeLabel(c: Context, words: String, size: Float, line: Float, weight: Int, color: Int) : TextView(c) {
    init {
        text = words
        typeface = figtree(c, weight)
        includeFontPadding = false
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setLineHeight(TypedValue.COMPLEX_UNIT_SP, line)
        setTextColor(color)
    }

    /** Stays on one line: with big letters on the phone, words that are wider than [wide] dp get a bit smaller. */
    fun oneLine(wide: Float) = apply {
        maxLines = 1
        val needs = paint.measureText(text.toString())
        if (needs > px(wide)) setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize * px(wide) / needs * .98f)
    }
}

/** Views in the middle, below each other. */
@SuppressLint("ViewConstructor")
open class Stack(c: Context, gap: Float) : LinearLayout(c) {
    private val space = px(gap)

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
    }

    fun put(v: View, width: Int = WRAP_CONTENT, height: Int = WRAP_CONTENT) =
        addView(v, LayoutParams(width, height).apply { if (childCount > 0) topMargin = space })
}

/**
 * Turns a view into a button, also for TalkBack. Without [spoken] it says the words that are on it. When it is [soft] it
 * also gets smaller under a finger.
 */
fun <T : View> T.button(spoken: String? = null, soft: Boolean = false, press: () -> Unit): T {
    if (spoken != null) contentDescription = spoken
    setOnClickListener { press() }
    // These windows never get keys. After using a keyboard Android would still draw a grey focus mark here.
    defaultFocusHighlightEnabled = false
    accessibilityDelegate = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(v: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(v, info)
            info.className = Button::class.java.name
        }
    }
    fun fade(to: Float, time: Long) = ObjectAnimator.ofFloat(null, View.ALPHA, to).setDuration(time)
    stateListAnimator = StateListAnimator().apply {
        addState(intArrayOf(-android.R.attr.state_enabled), fade(.4f, 0))
        addState(intArrayOf(android.R.attr.state_pressed), if (soft) AnimatorSet().apply { playTogether(fade(.6f, 0), smaller()) } else fade(.6f, 0))
        addState(intArrayOf(), if (soft) AnimatorSet().apply { playTogether(fade(1f, 120), back()) } else fade(1f, 120))
    }
    return this
}

/** Makes a part of a button smaller while a finger is on the button. After that it springs back. */
fun <T : View> T.soft(): T {
    isDuplicateParentStateEnabled = true
    stateListAnimator = StateListAnimator().apply {
        addState(intArrayOf(android.R.attr.state_pressed), smaller())
        addState(intArrayOf(), back())
    }
    return this
}

private fun size(to: Float) = AnimatorSet().apply {
    playTogether(ObjectAnimator.ofFloat(null, View.SCALE_X, to), ObjectAnimator.ofFloat(null, View.SCALE_Y, to))
}

private fun smaller() = size(.86f).setDuration(90)
private fun back() = size(1f).setDuration(300).apply { interpolator = OvershootInterpolator(3f) }

/**
 * Comes in from the side, a bit later than the one before it. [open] goes from 0 to 1, [i] is its number and [way] how
 * far it comes, in pixels. Pressing uses alpha, and moving by hand up and down and the size, so this leaves those alone.
 */
fun View.comeIn(open: Float, i: Int, way: Float) {
    val left = 1 - ((open - min(i, 7) * .06f) / .58f).coerceIn(0f, 1f)
    translationX = left * left * way
    transitionAlpha = 1 - left * left
}

/** A touch next to a button stays here, instead of reaching the big close button behind it. */
@SuppressLint("ClickableViewAccessibility")
fun View.keepTouches() = setOnTouchListener { _, _ -> true }

/** Gives a view a colour and round corners. [out] is how far, in dp, it reaches past its right side, or left below 0. */
fun <T : View> T.shape(color: Int, corner: Float, out: Float = 0f): T {
    val r = px(corner).toFloat()
    val extra = px(out)
    setBackgroundColor(color)
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(v: View, o: Outline) =
            o.setRoundRect(minOf(0, extra), 0, v.width + maxOf(0, extra), v.height, minOf(r, v.width / 2f, v.height / 2f))
    }
    clipToOutline = true
    return this
}

/** A line drawing from the design in the middle of a view, on a 24 x 24 grid. [size] and [line] are as in the design. */
@SuppressLint("ViewConstructor")
open class DrawingView(
    c: Context, drawing: String, private val size: Float, line: Float, color: Int, filled: Boolean = false,
) : View(c) {
    private var path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        strokeWidth = line
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    init {
        draw(drawing, filled)
    }

    fun draw(drawing: String, filled: Boolean = false) {
        path = PathParser.createPathFromPathData(drawing)
        paint.style = if (filled) Paint.Style.FILL else Paint.Style.STROKE
        invalidate()
    }

    fun color(color: Int) {
        paint.color = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val scale = px(size) / 24f
        canvas.translate(width / 2f - 12 * scale, height / 2f - 12 * scale)
        canvas.scale(scale, scale)
        canvas.drawPath(path, paint)
    }
}

/** Words written from top to bottom. */
@SuppressLint("ViewConstructor")
class TurnedWords(c: Context, private val words: String, size: Float, weight: Int, color: Int) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        typeface = figtree(c, weight)
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, resources.displayMetrics)
    }

    fun color(color: Int) {
        paint.color = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) = canvas.turned(words, width / 2f, height / 2f, paint)
}

/** Writes from top to bottom, with the middle of the words at x, y. */
fun Canvas.turned(words: String, x: Float, y: Float, paint: Paint) {
    save()
    rotate(90f, x, y)
    drawText(words, x, y - (paint.ascent() + paint.descent()) / 2, paint)
    restore()
}

/**
 * The blur behind the panel. Android does the blurring: this app never sees what is on the screen. Android can't turn
 * this view like all others, so it isn't part of the panel but lies behind it, and goes along with it. [right] is the
 * side of the [upright] phone that it lies against.
 */
@SuppressLint("ViewConstructor")
class Glass(c: Context, private val corner: Float, private val upright: Upright, private val right: Boolean) : SurfaceView(c) {
    init {
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setCompositionOrder(-1)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** [panel] is where the panel is on the upright phone. */
    fun follow(panel: RectF) {
        val at = upright.toScreen(panel)
        val w = at.width().roundToInt()
        val h = at.height().roundToInt()
        if (layoutParams?.width != w || layoutParams?.height != h) layoutParams = FrameLayout.LayoutParams(w, h, Gravity.TOP or Gravity.LEFT)
        translationX = at.left
        translationY = at.top
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        // Counted clockwise from the top left. Those of the upright phone move on by one at every quarter turn.
        fun round(i: Int) = if (((i + upright.turn) % 4 in 1..2) == right) 0f else px(corner).toFloat()
        // Android wants top left, top right, bottom left, bottom right.
        val corners = listOf(0, 1, 3, 2).flatMap { listOf(round(it), round(it)) }.toFloatArray()
        val all = RectF(0f, 0f, (r - l).toFloat(), (b - t).toFloat())
        setBlurRegions(listOf(RoundedRectBlurRegion(all, corners, 1f, px(BLUR).toFloat())))
    }

    private companion object {
        const val BLUR = 24f
    }
}
