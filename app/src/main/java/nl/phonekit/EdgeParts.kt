package nl.phonekit

import android.animation.ObjectAnimator
import android.animation.StateListAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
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
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.PathParser
import kotlin.math.roundToInt

// Plain views for the Edge Panel: in a window that opens again and again they are there sooner than Compose.

fun View.px(dp: Float) = (dp * resources.displayMetrics.density).roundToInt()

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
        if (needs > px(wide)) setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize * px(wide) / needs)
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

/** The inside of a narrow panel: what is in the [list] stands in the middle, and scrolls when there is no room for it. */
open class ListPane(c: Context, gap: Float) : ScrollView(c) {
    protected val list = Stack(c, gap).apply { setPadding(0, px(12f), 0, px(12f)) }

    init {
        isVerticalScrollBarEnabled = false
        isFillViewport = true
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(px(24f))
        addView(list)
    }
}

/** Turns a view into a button, also for TalkBack. Without [spoken] it says the words that are on it. */
fun <T : View> T.button(spoken: String? = null, press: () -> Unit): T {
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
        addState(intArrayOf(android.R.attr.state_pressed), fade(.6f, 0))
        addState(intArrayOf(), fade(1f, 120))
    }
    return this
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
class DrawingView(
    c: Context, drawing: String, private val size: Float, line: Float, color: Int, filled: Boolean = false,
) : View(c) {
    private val path = PathParser.createPathFromPathData(drawing)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = if (filled) Paint.Style.FILL else Paint.Style.STROKE
        strokeWidth = line
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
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

/** The blur behind the panel. Android does the blurring: this app never sees what is on the screen. */
@SuppressLint("ViewConstructor")
class Glass(c: Context, private val corner: Float, private val out: Float) : SurfaceView(c) {
    init {
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setCompositionOrder(-1)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onMeasure(w: Int, h: Int) {
        // Takes the size of the panel, and never makes the panel bigger.
        fun exact(spec: Int) = if (MeasureSpec.getMode(spec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(spec) else 0
        setMeasuredDimension(exact(w), exact(h))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val c = px(corner).toFloat()
        val right = out > 0
        // Top left, top right, bottom left, bottom right.
        val corners = if (right) floatArrayOf(c, c, 0f, 0f, c, c, 0f, 0f) else floatArrayOf(0f, 0f, c, c, 0f, 0f, c, c)
        val all = RectF(0f, 0f, (r - l).toFloat(), (b - t).toFloat())
        setBlurRegions(listOf(RoundedRectBlurRegion(all, corners, 1f, px(BLUR).toFloat())))
    }

    private companion object {
        const val BLUR = 24f
    }
}
