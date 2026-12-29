package nl.phonekit

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.PathParser
import kotlin.math.min

/** Draws one button. Used by the real strip and by the preview in settings, so they always match. */
class KeyPainter(private val dp: Float) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { strokeJoin = Paint.Join.ROUND }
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

        /** Size of a button along the strip, in dp. */
        fun long(look: Look) = if (look.style == Style.LINES) look.length else look.size

        /** Half the height of a button in dp at its biggest, so it can move without leaving the strip. */
        fun half(look: Look) = (if (look.style == Style.LINES) look.thickness + 2 else look.size + 4) / 2f
    }

    /** [push] goes from 0 to 1 while you swipe: the button gets slightly bigger and fully visible. */
    fun draw(
        canvas: Canvas, cx: Float, cy: Float, key: Key, look: Look, color: Int,
        picture: Bitmap?, push: Float, upright: Boolean,
    ) {
        val alpha = look.opacity / 100f + (1 - look.opacity / 100f) * push
        if (look.style == Style.OWN && picture != null) {
            val s = (look.size + 4 * push) * dp / maxOf(picture.width, picture.height) / 2
            box.set(cx - picture.width * s, cy - picture.height * s, cx + picture.width * s, cy + picture.height * s)
            paint.alpha = (255 * alpha).toInt()
            canvas.drawBitmap(picture, null, box, paint)
            return
        }
        // The strip is clear, so anything can be behind a button. A thin edge in the opposite shade
        // keeps it visible everywhere: it is what you see of a white line on a white page.
        val main = Kit.fade(color, alpha)
        val edge = Kit.fade(if (Color.luminance(color) > .4f) Color.BLACK else Color.WHITE, min(.25f, alpha * .8f))
        val along = (look.length + 16 * push) * dp / 2
        val across = (look.thickness + 2 * push) * dp / 2
        val half = (look.size + 4 * push) * dp / 2
        when {
            look.style != Style.LINES -> box.set(-half, -half, half, half)
            upright -> box.set(-across, -along, across, along)
            else -> box.set(-along, -across, along, across)
        }
        val saved = canvas.save()
        canvas.translate(cx, cy)
        canvas.saveLayer(box.left - 2 * dp, box.top - 2 * dp, box.right + 2 * dp, box.bottom + 2 * dp, null)
        if (look.style == Style.LINES) {
            paint.style = Paint.Style.FILL
            box.inset(-dp, -dp)
            paint.color = edge
            canvas.drawRoundRect(box, 5 * dp, 5 * dp, paint)
            box.inset(dp, dp)
            paint.color = main
            paint.blendMode = BlendMode.SRC
            canvas.drawRoundRect(box, 4 * dp, 4 * dp, paint)
        } else {
            val scale = half / 12
            canvas.scale(scale, scale)
            canvas.translate(-12f, -12f)
            paint.style = if (look.style == Style.SOLID) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
            paint.strokeWidth = 2 + 2 * dp / scale
            paint.color = edge
            canvas.drawPath(shapes.getValue(key), paint)
            paint.strokeWidth = 2f
            paint.color = main
            paint.blendMode = BlendMode.SRC
            canvas.drawPath(shapes.getValue(key), paint)
        }
        paint.blendMode = null
        canvas.restoreToCount(saved)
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
