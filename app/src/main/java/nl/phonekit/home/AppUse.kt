package nl.phonekit

import android.app.usage.UsageEvents.Event
import android.app.usage.UsageEventsQuery
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.SharedPreferences
import kotlin.math.max
import kotlin.math.pow

/**
 * The two rows above the list of all apps: what you started last, and your favourites. Phone Kit only counts what you
 * start here: on the home screen, in the list or in the side panel. Until you choose your favourites, they are the apps
 * you start most. One you no longer use goes down by itself then, because everything counts half as much a week later.
 */
object AppUse {
    private const val WEEK = 7 * 24 * 3_600_000L

    /** When it was started [last], and how often. Older times already count less in [count]. */
    private class Use(val last: Long, val count: Float) {
        fun at(now: Long) = count * .5f.pow(max(0, now - last) / WEEK.toFloat())
        fun again(now: Long) = Use(now, at(now) + 1)
    }

    fun started(c: Context, app: App) {
        val now = System.currentTimeMillis()
        val saved = prefs(c)
        saved.edit().put(app.key, saved.use(app.key).again(now)).apply()
    }

    /** The keys of the apps in both rows. An app is only in one of them. */
    data class Rows(val recent: List<String> = emptyList(), val favourites: List<String> = emptyList())

    /** A row has room for this many. Can be slow the first time. */
    fun rows(c: Context, apps: List<App>, room: Int): Rows {
        val saved = prefs(c)
        if (saved.all.isEmpty()) fill(c, apps, saved)
        val used = apps.map { it.key to saved.use(it.key) }.filter { it.second.count > 0 }.sortedByDescending { it.second.last }
        val chosen = chosen(c, apps)
        if (chosen != null) return Rows(used.map { it.first }.filter { it !in chosen }.take(room), chosen)
        val now = System.currentTimeMillis()
        val most = used.drop(room).sortedByDescending { it.second.at(now) }.take(room)
        return Rows(used.take(room).map { it.first }, most.map { it.first })
    }

    /** Your own favourites, or null when you never chose them. Not the ones that are gone from the phone. */
    private fun chosen(c: Context, apps: List<App>): List<String>? {
        val keys = choice(c).getString(CHOSEN, null)?.split('\n')?.filter { it.isNotEmpty() } ?: return null
        val here = apps.associateBy { it.key }
        // An update can give an app another start screen. Then it is still the same app.
        return keys.mapNotNull { key -> here[key] ?: apps.find { it.component.packageName == key.substringBefore('/') } }.map { it.key }.distinct()
    }

    fun choose(c: Context, keys: List<String>) = choice(c).edit().putString(CHOSEN, keys.joinToString("\n")).apply()

    private const val CHOSEN = "favourites"
    private fun choice(c: Context) = c.getSharedPreferences("app_favourites", Context.MODE_PRIVATE)

    /** At first there is nothing to go by. Then Android tells what you used this week, if you allowed that before. */
    private fun fill(c: Context, apps: List<App>, saved: SharedPreferences) {
        if (!OpenApps.allowed(c)) return
        val now = System.currentTimeMillis()
        val events = c.getSystemService(UsageStatsManager::class.java)
            .queryEvents(UsageEventsQuery.Builder(now - WEEK, now).setEventTypes(Event.ACTIVITY_RESUMED).build()) ?: return
        val uses = HashMap<String, Use>()
        val e = Event()
        var before = c.packageName
        while (events.getNextEvent(e)) {
            val name = e.packageName
            if (name == before) continue // Just another screen of the same app.
            before = name
            val app = apps.find { it.component.packageName == name && name != c.packageName } ?: continue
            uses[app.key] = (uses[app.key] ?: NEVER).again(e.timeStamp)
        }
        saved.edit().apply { uses.forEach { (key, use) -> put(key, use) } }.apply()
    }

    private val NEVER = Use(0, 0f)

    private fun prefs(c: Context) = c.getSharedPreferences("app_use", Context.MODE_PRIVATE)
    private fun SharedPreferences.use(key: String) =
        getString(key, null)?.split(' ')?.let { (last, count) -> Use(last.toLong(), count.toFloat()) } ?: NEVER
    private fun SharedPreferences.Editor.put(key: String, use: Use) = putString(key, "${use.last} ${use.count}")
}
