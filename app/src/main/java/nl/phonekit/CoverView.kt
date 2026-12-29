package nl.phonekit

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.RectF
import android.view.RoundedRectBlurRegion
import android.view.SurfaceView
import kotlin.math.roundToInt

/**
 * Hides Google's buttons behind the clear strip. Android does not let an app switch them off, so each one gets
 * a small round blur that mixes it into the background around it. The rest of the strip stays sharp.
 * The blurring is done by Android itself: this app never sees what is on the screen.
 *
 * One blur leaves a faint dot, because it also mixes in some of the button's own colour. So there are two of
 * these on top of each other: the [lower] one wipes out the button, the other one wipes out that dot.
 *
 * Android draws at most 10 blurs for all normal apps on the screen together. These two use 8.
 */
class CoverView(context: Context, private val lower: Boolean) : SurfaceView(context) {
    /** False on our own home screen, where Google's bar is hidden and there is nothing to cover. */
    var on = true
        set(value) {
            if (field == value) return
            field = value
            place(margin, edge)
        }
    private var margin = 0
    private var edge = Edge.BOTTOM

    init {
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setCompositionOrder(if (lower) -2 else -1)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** [margin] is the space Google keeps free at both ends of its bar, in pixels. */
    fun place(margin: Int, edge: Edge) {
        this.margin = margin
        this.edge = edge
        if (!on) return setBlurRegions(emptyList())
        val dp = resources.displayMetrics.density
        val upright = edge != Edge.BOTTOM
        val length = if (upright) height else width
        val middle = (if (upright) width else height) / 2f
        fun spot(at: Float, radius: Float): RoundedRectBlurRegion {
            val x = if (upright) middle else at
            val y = if (upright) at else middle
            val r = radius * dp
            val blur = if (lower) STRONG else GENTLE
            return RoundedRectBlurRegion(RectF(x - r, y - r, x + r, y + r), FloatArray(8) { r }, 1f, blur)
        }
        // The same sums as in Google's bar, rounded down in the same places, so a spot is never a pixel off.
        val free = length - 2 * margin
        val home = (80 * dp).roundToInt()
        val side = (free * .2f).toInt()
        val gap = ((free * .4f - home) / 4).toInt()
        val start = (margin + free * .1f).toInt() + ((free * .8f).toInt() - home - 2 * side - 4 * gap) / 2
        val first = start + side / 2f
        val step = side / 2f + 2 * gap + home / 2f
        // While you type there can be a small extra button at the end next to Back, to switch keyboards.
        // Android doesn't tell an overlay when you type, so that spot is always covered.
        val keyboard = margin + free * .05f
        setBlurRegions(
            listOf(
                spot(first, SIDE),
                spot(first + step, ROUND),
                spot(first + 2 * step, SIDE),
                spot(if (edge == Edge.RIGHT) keyboard else length - keyboard, ROUND),
            )
        )
    }

    private companion object {
        /** Just big enough, in dp from the middle: for the triangle and the square, and for the two round icons. */
        const val SIDE = 11.5f
        const val ROUND = 10f

        /** In pixels. Above 50 a stronger blur costs the same: Android stops at three steps. */
        const val STRONG = 300f
        const val GENTLE = 200f
    }
}
