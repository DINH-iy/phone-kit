package nl.phonekit

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.UserManager
import java.io.File
import kotlin.math.max

enum class Key(val label: String) { RECENTS("Recents"), HOME("Home"), BACK("Back") }
enum class Style(val label: String) { LINES("Lines"), SOLID("Solid"), OUTLINE("Outline"), OWN("Yours") }
enum class Tint(val label: String) {
    AUTO("Automatic"), WHITE("White"), BLACK("Black"), THEME("Theme"), MEDIUM("Theme, medium"), DEEP("Theme, deep")
}

/** Everything that can be set on the Bottom buttons screen. Sizes are in dp. */
data class Look(
    val style: Style = Style.LINES,
    val tint: Tint = Tint.AUTO,
    val length: Int = 91,
    val thickness: Int = 4,
    val size: Int = 24,
    val opacity: Int = 20,
    val swap: Boolean = false,
    val glow: Boolean = true,
    val buzz: Boolean = true,
) {
    /** Left to right when the phone is upright. */
    val order get() = if (swap) listOf(Key.BACK, Key.HOME, Key.RECENTS) else listOf(Key.RECENTS, Key.HOME, Key.BACK)
}

/**
 * Kept in the part of the storage that can also be read before the first unlock after a restart, because the
 * strip starts that early. There is nothing private in it.
 */
object Store {
    private const val NAME = "bottom_buttons"
    private var moved = false

    private fun early(c: Context): Context {
        val e = c.createDeviceProtectedStorageContext()
        // The first versions kept it in the normal part.
        if (!moved && c.getSystemService(UserManager::class.java).isUserUnlocked) {
            moved = true
            e.moveSharedPreferencesFrom(c, NAME)
            for (k in Key.entries) File(c.filesDir, name(k)).takeIf { it.exists() }?.let {
                it.copyTo(File(e.filesDir, name(k)), overwrite = true)
                it.delete()
            }
        }
        return e
    }

    fun prefs(c: Context): SharedPreferences = early(c).getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun load(c: Context): Look = prefs(c).run {
        val d = Look()
        Look(
            style = Style.entries.find { it.name == getString("style", null) } ?: d.style,
            tint = Tint.entries.find { it.name == getString("tint", null) } ?: d.tint,
            length = getInt("length", d.length),
            thickness = getInt("thickness", d.thickness),
            size = getInt("size", d.size),
            opacity = getInt("opacity_percent", d.opacity),
            swap = getBoolean("swap", d.swap),
            glow = getBoolean("glow", d.glow),
            buzz = getBoolean("buzz", d.buzz),
        )
    }

    fun save(c: Context, l: Look) = prefs(c).edit()
        .putString("style", l.style.name).putString("tint", l.tint.name)
        .putInt("length", l.length).putInt("thickness", l.thickness)
        .putInt("size", l.size).putInt("opacity_percent", l.opacity)
        .putBoolean("swap", l.swap).putBoolean("glow", l.glow).putBoolean("buzz", l.buzz)
        .apply()

    private fun name(k: Key) = "button_${k.name.lowercase()}.png"
    private fun file(c: Context, k: Key) = File(early(c).filesDir, name(k))

    fun pictures(c: Context): Map<Key, Bitmap> =
        Key.entries.mapNotNull { k -> BitmapFactory.decodeFile(file(c, k).path)?.let { k to it } }.toMap()

    /** Stores a small copy, so the original picture is never needed again. */
    fun savePicture(c: Context, k: Key, uri: Uri) {
        val small = ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val big = max(info.size.width, info.size.height)
            if (big > MAX) d.setTargetSize(max(1, info.size.width * MAX / big), max(1, info.size.height * MAX / big))
        }
        file(c, k).outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
        prefs(c).edit().putLong("picture_changed", System.currentTimeMillis()).apply()
    }

    private const val MAX = 160
}
