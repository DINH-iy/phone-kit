package nl.phonekit

import android.content.Context
import java.util.Locale
import org.json.JSONObject

/**
 * The words of Parking in Dutch. The English ones are in the code and in assets/parking/en.json. In nl.json the same names
 * have the Dutch words. What isn't in there stays English.
 */
object ParkWords {
    const val ENGLISH = "en"
    const val DUTCH = "nl"
    private var words = emptyMap<String, String>()
    private var ready: String? = null
    /** There is a translation to choose. */
    var some = false
        private set
    /** For days, months and amounts. */
    var locale: Locale = Locale.ENGLISH
        private set

    /** Empty is what the phone has. */
    fun chosen(c: Context) = ParkBox.prefs(c).getString("language", "")!!
    fun choose(c: Context, language: String) { ParkBox.prefs(c).edit().putString("language", language).apply(); load(c) }

    fun load(c: Context) {
        val language = chosen(c).ifEmpty { c.resources.configuration.locales[0].language }
        if (language == ready) return
        ready = language
        some = runCatching { DUTCH + ".json" in c.assets.list("parking").orEmpty() }.getOrDefault(false)
        val dutch = if (some && language == DUTCH) read(c, DUTCH) else emptyMap()
        words = if (dutch.isEmpty()) emptyMap() else read(c, ENGLISH).mapNotNull { (name, text) -> dutch[name]?.takeIf { it.isNotBlank() }?.let { text to it } }.toMap()
        locale = if (words.isEmpty()) Locale.ENGLISH else Locale.forLanguageTag("nl-NL")
    }

    private fun read(c: Context, language: String): Map<String, String> = runCatching {
        val all = JSONObject(c.assets.open("parking/$language.json").use { String(it.readBytes()) })
        buildMap { for (group in all.keys()) all.optJSONObject(group)?.let { g -> for (name in g.keys()) put("$group.$name", g.getString(name)) } }
    }.getOrDefault(emptyMap())

    private val NAME = Regex("\\{\\w+\\}")

    fun fill(text: String, with: Array<out Any>): String {
        val now = words[text] ?: text
        if (with.isEmpty()) return now
        // A translation can have them in another order.
        val names = NAME.findAll(text).map { it.value }.distinct().toList()
        return NAME.replace(now) { with.getOrNull(names.indexOf(it.value))?.toString() ?: it.value }
    }
}

/** [text] in the language of the app, with its names in braces filled in, in the order of the English words. */
fun say(text: String, vararg with: Any): String = ParkWords.fill(text, with)
