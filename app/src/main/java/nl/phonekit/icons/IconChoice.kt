package nl.phonekit

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.runtime.mutableIntStateOf
import java.io.File

/** The colours a Phone Kit drawing can have, in the order of the design. The names are what gets saved. */
enum class Hue(val label: String, val color: Int) {
    AUTO("Theme colour", 0), RED("Red", 0xFFB2304F.toInt()), ORANGE("Orange", 0xFFB9550F.toInt()),
    YELLOW("Yellow", 0xFF80610A.toInt()), GREEN("Green", 0xFF1F7A4C.toInt()), BLUE("Blue", 0xFF2F62AE.toInt()),
    PURPLE("Purple", 0xFF6A4BA0.toInt());

    fun tile(kit: Kit) = if (this == AUTO) kit.tile else color
    fun ink(kit: Kit) = if (this == AUTO) kit.icon else Color.WHITE
}

/** What the user picked for one app. An app without a choice has its own icon, just as its maker drew it. */
sealed interface IconChoice {
    /** The app's own icon in the theme colour. */
    data object Theme : IconChoice

    data class Drawn(val sketch: Sketch, val hue: Hue) : IconChoice

    /** As on a Galaxy phone, in its own colours. */
    data class Galaxy(val icon: GalaxyIcon) : IconChoice

    /** A picture in its own colours. From an icon pack it also says which one; a cut out picture has no [pack]. */
    data class Picture(val file: String, val pack: String? = null, val name: String? = null) : IconChoice
}

/** Remembers the choices. Imported icons are small files of our own, so a pack or picture may disappear later. */
object IconChoices {
    private const val VERSION = "version"
    private val count = mutableIntStateOf(0)
    private var loaded = false

    private fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("icons", Context.MODE_PRIVATE)
    private fun folder(c: Context) = File(c.filesDir, "icons").apply { mkdirs() }

    /** Compose screens that read this are drawn again by themselves when it changes. */
    @Synchronized
    fun version(c: Context): Int {
        if (!loaded) count.intValue = prefs(c).getInt(VERSION, 0)
        loaded = true
        return count.intValue
    }

    @Synchronized
    fun changed(c: Context) {
        val next = version(c) + 1
        prefs(c).edit().putInt(VERSION, next).apply()
        count.intValue = next
    }

    /** The choice as it is saved; also tells two choices apart. */
    fun saved(c: Context, app: App): String? = prefs(c).getString(app.key, null)

    fun of(c: Context, app: App): IconChoice? {
        val saved = saved(c, app)?.split('|') ?: return null
        return when (saved[0]) {
            "theme" -> IconChoice.Theme
            "kit" -> IconChoice.Drawn(
                Sketches.named(saved.getOrElse(1) { "" }) ?: return null,
                Hue.entries.find { it.name == saved.getOrNull(2) } ?: Hue.AUTO,
            )
            "galaxy" -> IconChoice.Galaxy(GalaxyIcon.entries.find { it.name == saved.getOrNull(1) } ?: return null)
            "file" -> IconChoice.Picture(saved.getOrNull(1) ?: return null, saved.getOrNull(2), saved.getOrNull(3))
            else -> null
        }
    }

    fun picture(c: Context, p: IconChoice.Picture) = File(folder(c), p.file)

    fun original(c: Context, vararg apps: App) = save(c, apps.associateWith { null })
    fun theme(c: Context, app: App) = save(c, app, "theme")
    fun draw(c: Context, app: App, sketch: Sketch, hue: Hue) = save(c, app, "kit|${sketch.name}|${hue.name}")
    fun galaxy(c: Context, icons: Map<App, GalaxyIcon>) = save(c, icons.mapValues { "galaxy|${it.value.name}" })

    /** Slow: writes the picture first, so a choice never points at half a file. */
    fun import(c: Context, app: App, picture: Bitmap, pack: String? = null, name: String? = null) {
        val file = File.createTempFile("icon", ".png", folder(c))
        file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        save(c, app, listOfNotNull("file", file.name, pack, name).joinToString("|"))
    }

    private fun save(c: Context, app: App, choice: String?) = save(c, mapOf(app to choice))

    /** All at once, so the screens are drawn again only once. */
    @Synchronized
    private fun save(c: Context, choices: Map<App, String?>) {
        val old = choices.keys.map { of(c, it) }
        prefs(c).edit().apply { choices.forEach { (app, choice) -> putString(app.key, choice) } }.apply()
        changed(c)
        for (o in old) if (o is IconChoice.Picture) picture(c, o).delete()
    }
}
