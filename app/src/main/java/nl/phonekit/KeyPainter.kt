package nl.phonekit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.PathParser
import kotlin.math.min

/** Draws one button. Used by the real strip and by the preview in settings, so they always match. */
class KeyPainter(private val dp: Float) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val box = RectF()
    private val shapes = mapOf(
        Key.RECENTS to "M8.5 5H15.5A3.5 3.5 0 0 1 19 8.5V15.5A3.5 3.5 0 0 1 15.5 19H8.5A3.5 3.5 0 0 1 5 15.5V8.5A3.5 3.5 0 0 1 8.5 5Z",
        Key.HOME to "M4.5 12a7.5 7.5 0 1 0 15.0 0a7.5 7.5 0 1 0 -15.0 0Z",
        Key.BACK to "M17.5 5V19L5.5 12Z",
    ).mapValues { PathParser.createPathFromPathData(it.value) }

    companion object {
        /** Middle of a button along the strip, as a part of its length. Lines are spaced like on the Galaxy S22. */
        fun along(slot: Int, look: Look) = if (look.style == Style.LINES) .5f + (slot - 1) * .28f else (slot + .5f) / 3

        /** Distance in dp from the screen edge to the middle of a button. Lines sit close to the edge, like on the S22. */
        fun fromEdge(look: Look, strip: Float) = if (look.style == Style.LINES) 5.3f + look.thickness / 2f else strip / 2
    }

    /** [pushed] is the state after swiping far enough: slightly bigger and fully visible. */
    fun draw(
        canvas: Canvas, cx: Float, cy: Float, key: Key, look: Look, color: Int,
        picture: Bitmap?, pushed: Boolean, upright: Boolean,
    ) {
        val alpha = if (pushed) 255 else look.opacity * 255 / 100
        paint.color = color
        paint.alpha = alpha
        paint.style = Paint.Style.FILL
        if (look.style == Style.LINES) {
            val along = (look.length + if (pushed) 16 else 0) * dp / 2
            val across = (look.thickness + if (pushed) 2 else 0) * dp / 2
            if (upright) box.set(cx - across, cy - along, cx + across, cy + along)
            else box.set(cx - along, cy - across, cx + along, cy + across)
            canvas.drawRoundRect(box, 4 * dp, 4 * dp, paint)
            return
        }
        val size = (look.size + if (pushed) 4 else 0) * dp
        if (look.style == Style.OWN && picture != null) {
            val s = size / maxOf(picture.width, picture.height)
            val w = picture.width * s / 2
            val h = picture.height * s / 2
            box.set(cx - w, cy - h, cx + w, cy + h)
            canvas.drawBitmap(picture, null, box, paint)
            return
        }
        canvas.save()
        canvas.translate(cx - size / 2, cy - size / 2)
        canvas.scale(size / 24, size / 24)
        paint.style = if (look.style == Style.SOLID) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.strokeJoin = Paint.Join.ROUND
        canvas.drawPath(shapes.getValue(key), paint)
        canvas.restore()
    }
}

/** The soft light under the finger: an oval of 180 x 132 dp. */
class GlowPainter(private val dp: Float) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var color = 0

    fun draw(canvas: Canvas, cx: Float, cy: Float, glow: Int, strength: Float, upright: Boolean) {
        if (paint.shader == null || color != glow) {
            color = glow
            paint.shader = RadialGradient(0f, 0f, 1f, glow, Kit.fade(glow, 0f), Shader.TileMode.CLAMP)
        }
        paint.alpha = (255 * min(1f, strength)).toInt()
        canvas.save()
        canvas.translate(cx, cy)
        if (upright) canvas.scale(ACROSS * dp, ALONG * dp) else canvas.scale(ALONG * dp, ACROSS * dp)
        canvas.drawCircle(0f, 0f, 1f, paint)
        canvas.restore()
    }

    companion object {
        const val ALONG = 90f
        const val ACROSS = 66f
    }
}
