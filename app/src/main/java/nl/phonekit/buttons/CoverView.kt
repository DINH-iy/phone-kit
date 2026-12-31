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
 * more than one keyboard. While our own home screen blurs the wallpaper too, they use 7 or 8.
 */
class CoverView(context: Context, private val layer: Int) : SurfaceView(context) {
    init {
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setCompositionOrder(layer - LAYERS)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /**
     * [margin] is the space Google keeps free at both ends of its bar, in pixels. [sliding] makes the spots reach the
     * edge of the screen, because in a full screen app Google's buttons slide in from there. With [fewer] the top layer
     * is one long spot over all buttons. That can only be seen on a background with a pattern, and there is none: on our
     * own home screen Google's buttons are only there below a keyboard.
     */
    fun place(margin: Int, edge: Edge, keyboards: Boolean, sliding: Boolean, fewer: Boolean) {
        val dp = resources.displayMetrics.density
        val upright = edge != Edge.BOTTOM
        val length = if (upright) height else width
        val middle = (if (upright) width else height) / 2f
        val half = HALF * dp
        fun spot(at: Float, corner: Float, blur: Float = BLUR[layer], to: Float = at): RoundedRectBlurRegion {
            val area = if (upright) RectF(middle - half, at - half, middle + half, to + half) else RectF(at - half, middle - half, to + half, middle + half)
            // The rounded corners fall just off the screen.
            if (sliding) when (edge) {
                Edge.BOTTOM -> area.bottom = height + corner
                Edge.LEFT -> area.left = -corner
                Edge.RIGHT -> area.right = width + corner
            }
            return RoundedRectBlurRegion(area, FloatArray(8) { corner }, 1f, blur)
        }
        // The same sums as in Google's bar, rounded down in the same places, so a spot is never a pixel off.
        val free = length - 2 * margin
        val home = (80 * dp).roundToInt()
        val side = (free * .2f).toInt()
        val gap = ((free * .4f - home) / 4).toInt()
        val start = (margin + free * .1f).toInt() + ((free * .8f).toInt() - home - 2 * side - 4 * gap) / 2
        val first = start + side / 2f
        val step = side / 2f + 2 * gap + home / 2f
        val last = first + 2 * step
        val spots = if (fewer && layer == LAYERS - 1) mutableListOf<BlurRegion>(spot(first, CORNER * dp, to = last))
        else mutableListOf<BlurRegion>(spot(first, CORNER * dp), spot(first + step, half), spot(last, CORNER * dp))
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
