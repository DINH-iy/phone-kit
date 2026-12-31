package nl.phonekit

import android.content.Context
import android.content.SharedPreferences
import kotlin.math.roundToInt

/** The panels behind the handle, with their drawings for the menu that changes between them. */
enum class Pane(val label: String, val drawing: String) {
    APPS(
        "Apps", "M6 4H8.5A2 2 0 0 1 10.5 6V8.5A2 2 0 0 1 8.5 10.5H6A2 2 0 0 1 4 8.5V6A2 2 0 0 1 6 4Z" +
            "M15.5 4H18A2 2 0 0 1 20 6V8.5A2 2 0 0 1 18 10.5H15.5A2 2 0 0 1 13.5 8.5V6A2 2 0 0 1 15.5 4Z" +
            "M6 13.5H8.5A2 2 0 0 1 10.5 15.5V18A2 2 0 0 1 8.5 20H6A2 2 0 0 1 4 18V15.5A2 2 0 0 1 6 13.5Z" +
            "M15.5 13.5H18A2 2 0 0 1 20 15.5V18A2 2 0 0 1 18 20H15.5A2 2 0 0 1 13.5 18V15.5A2 2 0 0 1 15.5 13.5Z",
    ),
    PEOPLE("Contacts", "M8.2 8.2a3.8 3.8 0 1 0 7.6 0a3.8 3.8 0 1 0 -7.6 0ZM4.8 20a7.2 7.2 0 0 1 14.4 0"),
    QUICK("Quick buttons", "M13 3.5L5.5 13.5H11.5L11 20.5L18.5 10.5H12.5Z"),
    TOOLS(
        "Tools", "M4.5 8H19.5A2 2 0 0 1 21.5 10V14A2 2 0 0 1 19.5 16H4.5A2 2 0 0 1 2.5 14V10A2 2 0 0 1 4.5 8Z" +
            "M6 8v3.5M9 8v2.3M12 8v3.5M15 8v2.3M18 8v3.5",
    ),
}

enum class Tool(val label: String) {
    COMPASS("Compass"), COUNTER("Tally counter"), TORCH("Torch"), LEVEL("Spirit level"), RULER("Ruler")
}

/** Colours for the handle. */
enum class Shade(val label: String) {
    AUTO("Automatic"), THEME("Theme colour"), DARK("Theme shade 1"), DEEP("Theme shade 2"), MEDIUM("Theme shade 3"),
    WHITE("White");

    /** Automatic is [light] on something dark and dark on something light. */
    fun color(c: Context, kit: Kit, light: Boolean) = when (this) {
        AUTO -> if (light) android.graphics.Color.WHITE else BLACK
        THEME -> kit.theme
        DARK -> c.getColor(android.R.color.system_accent1_700)
        DEEP -> kit.tint(Tint.DEEP, 0)
        MEDIUM -> kit.tint(Tint.MEDIUM, 0)
        WHITE -> android.graphics.Color.WHITE
    }

    companion object {
        const val BLACK = 0xFF1F1F1F.toInt()
    }
}

/** Everything that can be set on the Edge Panel screen. */
data class EdgeLook(
    val right: Boolean = true,
    /** Off means that the handle can't be seen. It still works. */
    val shown: Boolean = true,
    /** 0 is high, 100 is low. */
    val height: Int = 59,
    /** Of the visible bar, in dp. */
    val length: Int = 140,
    val opacity: Int = 60,
    val shade: Shade = Shade.AUTO,
    /** A short tick when a swipe takes hold of the panel. */
    val buzz: Boolean = true,
    val tools: Set<Tool> = Tool.entries.toSet(),
) {
    /** The touch area sticks out 12 dp above and below the bar. */
    val touch get() = length + 24

    /** Top of the touch area as a part of the screen above the strip, as in the design: 108 to 668 of 867 dp. */
    val top get() = (108 + height * 5.6f) / 867

    companion object {
        /** The other way around, for when the handle was moved by hand. */
        fun heightAt(top: Float) = ((top * 867 - 108) / 5.6f).roundToInt()
    }
}

object EdgeStore {
    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("edge_panel", Context.MODE_PRIVATE)

    fun load(c: Context): EdgeLook = prefs(c).run {
        val d = EdgeLook()
        val off = getStringSet("tools_off", null).orEmpty()
        // The handle first was a wide bar. Whoever never changed that gets the thin line.
        val first = !contains("shown")
        EdgeLook(
            right = getBoolean("right", d.right),
            shown = getBoolean("shown", d.shown),
            height = getInt("height", d.height),
            length = getInt("length", d.length).let { if (first && it == 88) d.length else it },
            opacity = getInt("opacity", d.opacity).let { if (first && it == 85) d.opacity else it },
            shade = when (val s = getString("shade", null)) {
                "THEME" -> if (first) d.shade else Shade.THEME
                "LIGHT" -> Shade.THEME // It was the same colour.
                else -> Shade.entries.find { it.name == s } ?: d.shade
            },
            buzz = getBoolean("buzz", d.buzz),
            tools = Tool.entries.filter { it.name !in off }.toSet(),
        )
    }

    fun save(c: Context, l: EdgeLook) = prefs(c).edit()
        .putBoolean("right", l.right).putBoolean("shown", l.shown)
        .putInt("height", l.height).putInt("length", l.length).putInt("opacity", l.opacity)
        .putString("shade", l.shade.name).putBoolean("buzz", l.buzz)
        .putStringSet("tools_off", Tool.entries.filter { it !in l.tools }.map { it.name }.toSet())
        .apply()

    // ---- What the panel remembers by itself ----

    var Context.pane: Pane
        get() = Pane.entries.find { it.name == prefs(this).getString("pane", null) } ?: Pane.TOOLS
        set(v) = prefs(this).edit().putString("pane", v.name).apply()

    var Context.tool: Tool
        get() = Tool.entries.find { it.name == prefs(this).getString("tool", null) } ?: Tool.RULER
        set(v) = prefs(this).edit().putString("tool", v.name).apply()

    var Context.tally: Int
        get() = prefs(this).getInt("tally", 0)
        set(v) = prefs(this).edit().putInt("tally", v).apply()

    /** How bright the torch is, from 1 to [Torch.LEVELS]. */
    var Context.torchLevel: Int
        get() = prefs(this).getInt("torch", Torch.LEVELS).coerceIn(1, Torch.LEVELS)
        set(v) = prefs(this).edit().putInt("torch", v).apply()

    var Context.inches: Boolean
        get() = prefs(this).getBoolean("inches", false)
        set(v) = prefs(this).edit().putBoolean("inches", v).apply()

    /** The apps in the panel, as [App.key]. Null until they were filled in for the first time. */
    var Context.panelApps: List<String>?
        get() = prefs(this).getString("apps", null)?.split(' ')?.filter { it.isNotEmpty() }
        set(v) = prefs(this).edit().putString("apps", v?.joinToString(" ")).apply()

    /** The people in the panel, as [Person.key]. Null until contacts were allowed. */
    var Context.panelPeople: List<String>?
        get() = prefs(this).getString("people", null)?.split('\n')?.filter { it.isNotEmpty() }
        set(v) = prefs(this).edit().putString("people", v?.joinToString("\n")).apply()

    /** The quick buttons, as the names of [Quick]. */
    var Context.quickButtons: List<String>
        get() {
            val saved = prefs(this).getString("quick", null)?.split(' ')?.filter { it.isNotEmpty() }
                ?: listOf(Quick.FLASHLIGHT, Quick.SOUND, Quick.SCREENSHOT, Quick.LOCK).map { it.name }
            // These came later. They are also there for whoever chose their buttons before that, until they take them out.
            val new = listOf("quick_clear" to Quick.CLEAR, "quick_apart" to Quick.APART).filterNot { prefs(this).getBoolean(it.first, false) }
            return (saved + new.map { it.second.name }).distinct()
        }
        set(v) = prefs(this).edit().putString("quick", v.joinToString(" ")).putBoolean("quick_clear", true).putBoolean("quick_apart", true).apply()

    /**
     * How many pixels are in one centimetre. 63 dp until the ruler is calibrated. It is kept as a part of the screen
     * width, so it stays right when the display size or the resolution is changed in Android's settings.
     */
    var Context.pixelsPerCm: Float
        get() = prefs(this).getFloat("cm", 0f).let { if (it > 0) it * narrow(this) else plainCm(this) }
        set(v) = prefs(this).edit().putFloat("cm", v / narrow(this)).apply()

    fun plainCm(c: Context) = 63 * c.resources.displayMetrics.density

    private fun narrow(c: Context) = c.getSystemService(android.view.WindowManager::class.java)
        .maximumWindowMetrics.bounds.run { minOf(width(), height()) }.toFloat()
}
