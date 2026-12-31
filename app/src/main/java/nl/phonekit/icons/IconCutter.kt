package nl.phonekit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import java.io.File
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The picture that icons are cut from. It stays, with its zoom and place, until another one is chosen:
 * so one screenshot can be used for one icon after another.
 * Sizes are in dp. The frame is [FRAME] wide and always in the middle; the picture moves behind it.
 */
object IconCutter {
    const val FRAME = 160f
    private const val DAY = 24 * 60 * 60 * 1000L
    private const val MOST_POINTS = 6_000_000f
    private const val LONGEST = 4096

    var picture by mutableStateOf<Bitmap?>(null)
        private set

    /** 0 to 100. At 0 the whole width or height fits in the frame, at 100 it is 14 times as big. */
    var zoom by mutableFloatStateOf(0f)

    /** The point of the picture that is in the middle of the frame, both from 0 to 1. */
    var x by mutableFloatStateOf(.5f)
        private set
    var y by mutableFloatStateOf(.5f)
        private set

    private fun copy(c: Context) = File(c.cacheDir, "cut")

    /** Yesterday's picture is not kept. */
    fun has(c: Context) = copy(c).run { exists() && (System.currentTimeMillis() - lastModified() < DAY || !delete()) }

    /** Slow. Keeps a copy, because the chosen picture itself may only be read now. False when it is not a picture. */
    fun take(c: Context, from: Uri): Boolean {
        val new = File(c.cacheDir, "cut_new")
        val read = runCatching {
            c.contentResolver.openInputStream(from)!!.use { i -> new.outputStream().use { i.copyTo(it) } }
            decode(new)
        }.getOrNull()
        if (read == null || !new.renameTo(copy(c))) {
            new.delete()
            return false
        }
        Snapshot.withMutableSnapshot {
            zoom = 0f
            x = .5f
            y = .5f
            picture = read
        }
        return true
    }

    /** Slow. Opens the last picture again. */
    fun again(c: Context) {
        if (picture == null && has(c)) picture = runCatching { decode(copy(c)) }.getOrElse { copy(c).delete(); null }
    }

    /** The screen is closed: give the memory back. */
    fun rest() {
        picture = null
    }

    /** Android turns photos upright by itself. A screenshot stays sharp; only very big pictures are made smaller. */
    private fun decode(f: File): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val w = info.size.width
        val h = info.size.height
        val s = min(min(1f, LONGEST / max(w, h).toFloat()), sqrt(MOST_POINTS / w / h))
        if (s < 1) d.setTargetSize(max(1, (w * s).toInt()), max(1, (h * s).toInt()))
    }

    /** How many dp one point of the picture takes. */
    fun scale(p: Bitmap) = FRAME / min(p.width, p.height) * exp(zoom / 100 * ln(14f))

    /** Moves by this many dp, never so far that the frame would be partly empty. */
    fun move(dx: Float, dy: Float) {
        val p = picture ?: return
        val s = scale(p)
        x = inside(x, p.width * s, dx)
        y = inside(y, p.height * s, dy)
    }

    fun pinch(by: Float) {
        zoom = (zoom + ln(by) / ln(14f) * 100).coerceIn(0f, 100f)
    }

    private fun inside(at: Float, wide: Float, by: Float): Float {
        val half = min(FRAME / 2 / wide, .5f)
        return (at.coerceIn(half, 1 - half) - by / wide).coerceIn(half, 1 - half)
    }

    /** Where the picture's middle point really is, now that zooming out may have reached an edge. */
    fun middle(p: Bitmap) = scale(p).let { inside(x, p.width * it, 0f) to inside(y, p.height * it, 0f) }

    /** Slow. What is in the frame, at most twice as big as an icon needs ([size]). */
    fun cut(size: Int): Bitmap? {
        val p = picture ?: return null
        val side = FRAME / scale(p)
        val (mx, my) = middle(p)
        val whole = side.roundToInt().coerceIn(1, min(p.width, p.height))
        val left = (mx * p.width - side / 2).roundToInt().coerceIn(0, p.width - whole)
        val top = (my * p.height - side / 2).roundToInt().coerceIn(0, p.height - whole)
        return shrink(Bitmap.createBitmap(p, left, top, whole, whole), size)
    }
}
