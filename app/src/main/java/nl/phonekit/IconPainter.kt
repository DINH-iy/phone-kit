package nl.phonekit

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.BlendModeColorFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Makes finished icons of [size] pixels, tile included. Slow: use it away from the main thread.
 * [tiny] is for the icons on a folder: they have a bigger drawing on a slightly squarer tile.
 */
class IconPainter(private val size: Int, tiny: Boolean = false) {
    private val radius = if (tiny) size / 3f else size * 20f / 57
    private val grid = size * if (tiny) .74f else 32f / 57

    /** How much of the tile an app's own drawing may take. */
    private val room = if (tiny) .6f else .48f

    private val smooth = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /** One of Phone Kit's drawings. */
    fun sketch(s: Sketch, tile: Int, ink: Int): Bitmap = tile(tile) {
        translate((size - grid) / 2, (size - grid) / 2)
        scale(grid / 24, grid / 24)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.7f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        fun part(d: String?, color: Int, vararg how: Paint) = d?.let {
            val path = PathParser().parsePathString(it).toPath().asAndroidPath()
            how.forEach { p -> p.color = color; drawPath(path, p) }
        }
        part(s.body, ink, fill, line)
        part(s.lines, ink, line)
        part(s.cut, tile, line)
        part(s.hole, tile, fill)
    }

    /** An icon as on a Galaxy, with the shape of its tile. In the dark it is a little less bright there. */
    fun galaxy(icon: GalaxyIcon, dark: Boolean): Bitmap {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.scale(size / 100f, size / 100f)
        fun path(d: String) = PathParser().parsePathString(d).toPath().asAndroidPath()
        fun paint() = Paint(Paint.ANTI_ALIAS_FLAG)
        val tile = path(GalaxyIcon.TILE)
        c.drawPath(tile, paint().apply { shader = LinearGradient(0f, 0f, 0f, 100f, icon.top.toInt(), icon.bottom.toInt(), Shader.TileMode.CLAMP) })
        for (p in icon.parts) c.drawPath(path(p.d), paint().apply {
            color = p.color.toInt()
            if (p.to != p.color) shader = LinearGradient(p.x1, p.y1, p.x2, p.y2, p.color.toInt(), p.to.toInt(), Shader.TileMode.CLAMP)
            if (p.line > 0f) {
                style = Paint.Style.STROKE
                strokeWidth = p.line
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
        })
        if (dark) c.drawPath(tile, paint().apply { color = 0x1A000000 })
        return b
    }

    /**
     * The app's own icon in the theme colour. Google's clock is nothing but two thin hands, which
     * can't be recognised on a tile: then [stand] is used, when there is one that fits.
     */
    fun theme(app: Drawable, kit: Kit, stand: Sketch? = null): Bitmap {
        val made = (app as? AdaptiveIconDrawable)?.monochrome
        if (made != null) {
            val look = pixels(64, made, spread = true)
            val seen = look.count { Color.alpha(it) > 40 } / look.size.toFloat()
            if (stand != null && seen in .005f..<.035f) return sketch(stand, kit.tile, kit.icon)
            // Some apps put an empty or a completely filled picture there; those are no use.
            if (seen in .005f..<.9f) return tile(kit.tile) {
                val s = fit(look, 64)
                scale(s, s, size / 2f, size / 2f)
                saveLayer(null, Paint().apply { colorFilter = BlendModeColorFilter(kit.icon, BlendMode.SRC_IN) })
                made.place(size, spread = true)
                made.draw(this)
                restore()
            }
        }
        val n = (size * 3 / 2).coerceIn(64, 384)
        val cut = OneColour(n, kit.dark)
        val strength = cut.from(app) ?: return tile(kit.tile) { }
        val shape = IntArray(n * n) { ((strength[it] * 255).roundToInt() shl 24) or (kit.icon and 0xFFFFFF) }
        val s = if (cut.scene) 1f else fit(shape, n)
        val part = shrink(Bitmap.createBitmap(shape, n, n, Bitmap.Config.ARGB_8888), (size * s).roundToInt())
        return tile(kit.tile) {
            scale(s, s, size / 2f, size / 2f)
            drawBitmap(part, null, RectF(0f, 0f, size.toFloat(), size.toFloat()), smooth)
        }
    }

    /** An imported icon in its own colours. [tile] shows where the picture is see-through; an icon pack has its own shapes. */
    fun imported(picture: Bitmap, tile: Int = Color.TRANSPARENT): Bitmap = tile(tile) {
        val p = shrink(picture, size)
        val s = max(size / p.width.toFloat(), size / p.height.toFloat())
        val w = p.width * s
        val h = p.height * s
        drawBitmap(p, null, RectF((size - w) / 2, (size - h) / 2, (size + w) / 2, (size + h) / 2), smooth)
    }

    /** An app's or icon pack's drawing in its own colours, with our corners if it is a full square. */
    fun plain(d: Drawable): Bitmap = tile(Color.TRANSPARENT) {
        if (d is AdaptiveIconDrawable) listOfNotNull(d.background, d.foreground).forEach { it.place(size, spread = true); it.draw(this) }
        else { d.place(size, spread = false); d.draw(this) }
    }

    private fun tile(color: Int, draw: Canvas.() -> Unit): Bitmap {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val all = size.toFloat()
        c.drawColor(color)
        c.save()
        c.draw()
        c.restoreToCount(1)
        // The corners go last, so nothing of the tile shows around a picture.
        val corners = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addRect(0f, 0f, all, all, Path.Direction.CW)
            addRoundRect(0f, 0f, all, all, radius, radius, Path.Direction.CW)
        }
        c.drawPath(corners, Paint(Paint.ANTI_ALIAS_FLAG).apply { blendMode = BlendMode.CLEAR })
        return b
    }

    /** Apps draw their logo in very different sizes; this brings them close to the size of our own drawings. */
    private fun fit(shape: IntArray, n: Int): Float {
        var reach = 1
        for (i in shape.indices) if (Color.alpha(shape[i]) > 40)
            reach = max(reach, max(abs(2 * (i % n) + 1 - n), abs(2 * (i / n) + 1 - n)))
        return min(room * n / reach, 1.4f)
    }
}

/** The outer quarter of the layers of an adaptive icon falls outside the icon ([spread]). */
private fun Drawable.place(size: Int, spread: Boolean) {
    val extra = if (spread) (size * AdaptiveIconDrawable.getExtraInsetFraction()).roundToInt() else 0
    setBounds(-extra, -extra, size + extra, size + extra)
}

private fun pixels(n: Int, vararg layers: Drawable, spread: Boolean): IntArray {
    val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    layers.forEach { it.place(n, spread); it.draw(c) }
    return IntArray(n * n).also { b.getPixels(it, 0, n, 0, 0, n, n) }
}

/** Makes a big picture smaller in halves, which keeps thin lines that one big step would skip. */
fun shrink(b: Bitmap, size: Int): Bitmap {
    var p = b
    while (min(p.width, p.height) >= max(size, 1) * 2) p = Bitmap.createScaledBitmap(p, p.width / 2, p.height / 2, true)
    return p
}

/**
 * Turns a coloured icon into a drawing in one colour, for apps that don't bring one. Google's home
 * screen does this too, but Android has no function for it that other apps can use.
 * The result says for each of the [n] x [n] points how strong the colour is, from 0 to 1.
 */
private class OneColour(private val n: Int, private val dark: Boolean) {
    /** True when the icon is more like a photo: it has no logo on a plain background. */
    var scene = false
        private set

    fun from(app: Drawable): FloatArray? {
        if (app !is AdaptiveIconDrawable) return shape(pixels(n, app, spread = false))
        val behind = app.background
        val front = app.foreground
        val all = pixels(n, *listOfNotNull(behind, front).toTypedArray(), spread = true)
        if (behind != null && front != null) {
            // The easy case: whatever differs from the background layer is the logo.
            val back = pixels(n, behind, spread = true)
            val diff = FloatArray(n * n) { far(all[it], back[it]) * Color.alpha(all[it]) / 255 }
            val rim = rim(all).map { diff[it] }.average()
            if (rim < .1) clear(diff)?.let { return it }
        }
        return shape(all)
    }

    /** An icon in one piece: find the background by looking at its rim. */
    private fun shape(all: IntArray): FloatArray? {
        val solid = Rect()
        var count = 0
        for (i in all.indices) if (Color.alpha(all[i]) > 128) {
            solid.union(i % n, i / n)
            count++
        }
        if (count == 0) return null
        // A circle fills 78% of its square. Much less means a loose logo without a background.
        if (count < .7f * (solid.width() + 1) * (solid.height() + 1)) {
            val main = middle(all)
            return FloatArray(n * n) { Color.alpha(all[it]) / 255f * (1 - .7f * step(far(all[it], main))) }
        }
        val rim = rim(all).map { all[it] }
        val back = middle(rim.toIntArray())
        if (rim.map { far(it, back) }.average() < .12)
            return clear(FloatArray(n * n) { far(all[it], back) * Color.alpha(all[it]) / 255 })
                ?: FloatArray(n * n) { Color.alpha(all[it]) / 255f } // One plain shape.
        scene = true
        return FloatArray(n * n) {
            val light = (.3f * Color.red(all[it]) + .6f * Color.green(all[it]) + .1f * Color.blue(all[it])) / 255
            Color.alpha(all[it]) / 255f * (if (dark) light else 1 - light)
        }
    }

    /** Points just inside the visible edge, on all four sides. */
    private fun rim(all: IntArray): List<Int> {
        val skip = max(1, n / 20)
        val found = ArrayList<Int>()
        fun solid(i: Int) = Color.alpha(all[i]) > 128
        for (k in 0 until n) for ((start, step) in listOf(k * n to 1, k to n)) {
            val first = (0 until n).firstOrNull { solid(start + it * step) } ?: continue
            val last = (0 until n).last { solid(start + it * step) }
            if (last - first > skip * 4) { found += start + (first + skip) * step; found += start + (last - skip) * step }
        }
        return found
    }

    /** Full strength for the logo, nothing for the background and its soft shadows. Null when there is no logo. */
    private fun clear(diff: FloatArray): FloatArray? {
        val seen = IntArray(256)
        for (d in diff) if (d > .06f) seen[(d * 255).toInt()]++
        if (seen.sum() < diff.size * .004f) return null
        val most = at(seen, .9f) / 255f
        return FloatArray(diff.size) { step((diff[it] / most - .15f) / .45f) }
    }

    private fun step(v: Float) = v.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    /** The colour in the middle of all solid colours, so a few odd ones don't matter. */
    private fun middle(colors: IntArray): Int {
        val parts = List(3) { IntArray(256) }
        for (c in colors) if (Color.alpha(c) > 128) {
            parts[0][Color.red(c)]++
            parts[1][Color.green(c)]++
            parts[2][Color.blue(c)]++
        }
        return Color.rgb(at(parts[0], .5f), at(parts[1], .5f), at(parts[2], .5f))
    }

    /** The value that [part] of everything counted in [seen] stays under. */
    private fun at(seen: IntArray, part: Float): Int {
        var left = seen.sum() * part
        return seen.indices.first { left -= seen[it]; left <= 0 }
    }

    /** How different two colours look, from 0 to 1. */
    private fun far(a: Int, b: Int): Float {
        val r = Color.red(a) - Color.red(b)
        val g = Color.green(a) - Color.green(b)
        val u = Color.blue(a) - Color.blue(b)
        return sqrt((3f * r * r + 4f * g * g + 2f * u * u) / 9) / 255
    }
}
