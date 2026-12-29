package nl.phonekit

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.RectF
import android.view.BlurRegion
import android.view.RoundedRectBlurRegion
import android.view.SurfaceView
import kotlin.math.roundToInt

/**
 * Hides Google's buttons behind the clear strip. Android does not let an app switch them off, so each one gets
 * a small blur, just big enough for that button, that mixes it into the background around it. The rest of the
 * strip stays sharp. The blurring is done by Android itself: this app never sees what is on the screen.
 *
 * One blur leaves a faint mark, because it also mixes in some of the button's own colour. A very wide blur
 * leaves less, but brings in colours from far away. So there are three small ones on top of each other, from
 * [layer] 0 at the bottom to 2 on top: two wipe out the button and the last one softens the edge.
 *
 * Android draws at most 10 blurs for all normal apps on the screen together. These use 9, or 10 when there is
 * more than one keyboard.
 */
class CoverView(context: Context, private val layer: Int) : SurfaceView(context) {
    /** False on our own home screen, where Google's bar is hidden and there is nothing to cover. */
    var on = true
        set(value) {
            if (field == value) return
            field = value
            place(margin, edge, keyboards)
        }
    private var margin = 0
    private var edge = Edge.BOTTOM
    private var keyboards = false

    init {
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setCompositionOrder(layer - LAYERS)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** [margin] is the space Google keeps free at both ends of its bar, in pixels. */
    fun place(margin: Int, edge: Edge, keyboards: Boolean) {
        this.margin = margin
        this.edge = edge
        this.keyboards = keyboards
        if (!on) return setBlurRegions(emptyList())
        val dp = resources.displayMetrics.density
        val upright = edge != Edge.BOTTOM
        val length = if (upright) height else width
        val middle = (if (upright) width else height) / 2f
        val half = HALF * dp
        fun spot(at: Float, corner: Float, blur: Float = BLUR[layer]): RoundedRectBlurRegion {
            val x = if (upright) middle else at
            val y = if (upright) at else middle
            return RoundedRectBlurRegion(RectF(x - half, y - half, x + half, y + half), FloatArray(8) { corner }, 1f, blur)
        }
        // The same sums as in Google's bar, rounded down in the same places, so a spot is never a pixel off.
        val free = length - 2 * margin
        val home = (80 * dp).roundToInt()
        val side = (free * .2f).toInt()
        val gap = ((free * .4f - home) / 4).toInt()
        val start = (margin + free * .1f).toInt() + ((free * .8f).toInt() - home - 2 * side - 4 * gap) / 2
        val first = start + side / 2f
        val step = side / 2f + 2 * gap + home / 2f
        val spots = mutableListOf<BlurRegion>(spot(first, CORNER * dp), spot(first + step, half), spot(first + 2 * step, CORNER * dp))
        // With more than one keyboard there is an extra button next to Back while you type, to switch between
        // them. Android doesn't tell an overlay when you type, so then that spot is always covered.
        if (keyboards && layer == LAYERS - 1) {
            val end = margin + free * .05f
            spots += spot(if (edge == Edge.RIGHT) end else length - end, half, KEYBOARD)
        }
        setBlurRegions(spots)
    }

    companion object {
        const val LAYERS = 3

        /** From the middle of a button to the side of its spot, in dp. Google's buttons are 8.6 at most. */
        private const val HALF = 9.2f

        /** For the triangle and the square, in dp. Home is round. */
        private const val CORNER = 2.3f

        /** In pixels, from the bottom layer to the top one. Above 50 a stronger blur costs the same. */
        private val BLUR = floatArrayOf(150f, 100f, 30f)
        private const val KEYBOARD = 200f
    }
}
