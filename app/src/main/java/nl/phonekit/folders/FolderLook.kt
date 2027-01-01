package nl.phonekit

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import kotlin.math.roundToInt

/** What closed folders look like, as set on the Folders page. */
data class FolderLook(
    /** How many small icons there are in a row, and how many rows. */
    val grid: Int = 3,
    /** Null is grey. */
    val shade: Shade? = null,
    /** Any other colour, without opacity. It goes before [shade]. */
    val own: Int? = null,
    /** In percent. Null until you change it, because dark and light don't start with the same. */
    val opacity: Int? = null,
    /** The corners, in percent of the width. */
    val round: Int = 35,
) {
    fun opacity(kit: Kit) = opacity ?: if (kit.dark) 55 else 50

    /** The colour of every folder that has no colour of its own. */
    fun colour(c: Context, kit: Kit) = (own ?: shade?.color(c, kit, light = true) ?: grey(kit)).opacity(opacity(kit))

    /** The small icons in a folder of [size] pixels wide. Slow: call it away from the main thread. */
    fun draw(c: Context, inside: List<App>, size: Int, kit: Kit): Bitmap? {
        if (inside.isEmpty()) return null
        val (icon, gap) = when (grid) {
            2 -> 19f to 5f
            4 -> 8.5f to 3f
            else -> 12f to 3.5f
        }
        val dp = size / HomeState.ICON
        val all = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(all)
        inside.take(grid * grid).forEachIndexed { i, a ->
            val picture = runCatching { AppIcons.draw(c, a, (icon * dp).roundToInt(), kit, small = true) }.getOrNull() ?: return@forEachIndexed
            // On whole pixels, otherwise they are blurry.
            fun at(n: Int) = ((7 + n * (icon + gap)) * dp).roundToInt().toFloat()
            canvas.drawBitmap(picture, at(i % grid), at(i / grid), null)
        }
        return all
    }

    companion object {
        fun grey(kit: Kit) = (if (kit.dark) 0xFF808080 else 0xFFE8E8E8).toInt()
    }
}

/** This colour with another opacity, in percent. */
fun Int.opacity(percent: Int) = ((percent * 2.55f).roundToInt() shl 24) or (this and 0xFFFFFF)

object FolderStore {
    private var now: MutableState<FolderLook>? = null

    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("folders", Context.MODE_PRIVATE)

    /** A folder on the screen that uses this changes along with the settings. */
    fun load(c: Context) = look(c).value

    private fun look(c: Context) = now ?: mutableStateOf(prefs(c).run {
        val d = FolderLook()
        FolderLook(
            grid = getInt("grid", d.grid),
            shade = Shade.entries.find { it != Shade.AUTO && it.name == getString("shade", null) },
            own = if (contains("own")) getInt("own", 0) else null,
            opacity = if (contains("opacity")) getInt("opacity", 0) else null,
            round = getInt("round", d.round),
        )
    }).also { now = it }

    fun save(c: Context, l: FolderLook) {
        val before = load(c)
        look(c).value = l
        prefs(c).edit().putInt("grid", l.grid).putString("shade", l.shade?.name).putInt("round", l.round)
            .apply { if (l.own != null) putInt("own", l.own) else remove("own") }
            .apply { if (l.opacity != null) putInt("opacity", l.opacity) else remove("opacity") }
            .apply()
        if (l.grid != before.grid) HomeState.changed()
    }

    /** The colours that were made last in the colour picker, without opacity. The newest is the first. */
    var Context.madeColours: List<Int>
        get() = prefs(this).getString("made", null).orEmpty().split(' ').mapNotNull { it.toIntOrNull() }
        set(v) = prefs(this).edit().putString("made", v.joinToString(" ")).apply()
}
