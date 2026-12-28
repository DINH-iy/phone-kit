package nl.phonekit

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.RectF
import android.view.RoundedRectBlurRegion
import android.view.SurfaceView

// TEST VERSION with knobs: settings put global pk "r1 R1 r2 R2" (radius px, size dp; 0 = off)
class CoverView(context: Context, private val top: Boolean) : SurfaceView(context) {
    private var margin = 0
    private var edge = Edge.BOTTOM
    private val watch = object : android.database.ContentObserver(handler ?: android.os.Handler(context.mainLooper)) {
        override fun onChange(self: Boolean) = place(margin, edge)
    }

    init {
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setCompositionOrder(if (top) -2 else -3)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        context.contentResolver.registerContentObserver(android.provider.Settings.Global.getUriFor("pk"), false, watch)
    }

    fun place(margin: Int, edge: Edge) {
        this.margin = margin
        this.edge = edge
        val k = (android.provider.Settings.Global.getString(context.contentResolver, "pk") ?: "300 11.5 0 11.5").split(" ").map { it.toFloat() }
        val blur = if (top) k[2] else k[0]
        val size = if (top) k[3] else k[1]
        if (blur == 0f) return setBlurRegions(null)
        val upright = edge != Edge.BOTTOM
        val length = if (upright) height else width
        val middle = (if (upright) width else height) / 2f
        val free = length - 2 * margin
        fun spot(at: Float, radius: Float): RoundedRectBlurRegion {
            val x = if (upright) middle else at
            val y = if (upright) at else middle
            val r = radius * resources.displayMetrics.density
            return RoundedRectBlurRegion(RectF(x - r, y - r, x + r, y + r), FloatArray(8) { r }, 1f, blur)
        }
        val keyboard = margin + free * .05f
        setBlurRegions(
            listOf(
                spot(margin + free * .2f, size),
                spot(length / 2f, size),
                spot(length - margin - free * .2f, size),
                spot(if (edge == Edge.RIGHT) keyboard else length - keyboard, size - 1.5f),
            )
        )
    }
}
