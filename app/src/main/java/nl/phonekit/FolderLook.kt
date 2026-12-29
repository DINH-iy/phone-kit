package nl.phonekit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import kotlin.math.roundToInt

/** What a closed folder looks like. */
object FolderLook {
    const val GRID = 3
    private const val MINI = 12f
    private const val GAP = 3.5f

    /** The small icons in a closed folder. Slow: call it away from the main thread. */
    fun draw(c: Context, inside: List<App>, size: Int, kit: Kit): Bitmap? {
        if (inside.isEmpty()) return null
        val dp = c.resources.displayMetrics.density
        val mini = (MINI * dp).roundToInt()
        val step = (MINI + GAP) * dp
        val all = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(all)
        inside.forEachIndexed { i, a ->
            val picture = runCatching { AppIcons.draw(c, a, mini, kit) }.getOrNull() ?: return@forEachIndexed
            canvas.drawBitmap(picture, 7 * dp + i % GRID * step, 7 * dp + i / GRID * step, null)
        }
        return all
    }
}
