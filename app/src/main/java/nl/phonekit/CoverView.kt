package nl.phonekit

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.RectF
import android.view.RoundedRectBlurRegion
import android.view.SurfaceView

/**
 * Hides Google's buttons behind the clear strip. Android does not let an app switch them off, so each one gets
 * a small round blur that mixes it into the background around it. The rest of the strip stays sharp.
 * The blurring is done by Android itself: this app never sees what is on the screen.
 *
 * Android draws at most 10 blurs for all normal apps on the screen together, so this uses only one per button.
 */
class CoverView(context: Context) : SurfaceView(context) {
    init {
        holder.setFormat(PixelFormat.TRANSLUCENT)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** [margin] is the space Google keeps free at both ends of its bar, in pixels. */
    fun place(margin: Int, edge: Edge) {
        val upright = edge != Edge.BOTTOM
        val length = if (upright) height else width
        val middle = (if (upright) width else height) / 2f
        val free = length - 2 * margin
        fun spot(at: Float, radius: Float): RoundedRectBlurRegion {
            val x = if (upright) middle else at
            val y = if (upright) at else middle
            val r = radius * resources.displayMetrics.density
            return RoundedRectBlurRegion(RectF(x - r, y - r, x + r, y + r), FloatArray(8) { r }, 1f, BLUR)
        }
        // While you type there can be a small extra button at the end next to Back, to switch keyboards.
        // Android doesn't tell an overlay when you type, so that spot is always covered.
        val keyboard = margin + free * .05f
        setBlurRegions(
            listOf(
                spot(margin + free * .2f, BUTTON),
                spot(length / 2f, BUTTON),
                spot(length - margin - free * .2f, BUTTON),
                spot(if (edge == Edge.RIGHT) keyboard else length - keyboard, KEYBOARD),
            )
        )
    }

    private companion object {
        /** Just big enough for Google's icons, in dp from their middle. */
        const val BUTTON = 11.5f
        const val KEYBOARD = 10f

        /** In pixels. Above 50 a stronger blur costs the same: Android stops at three steps. */
        const val BLUR = 300f
    }
}
