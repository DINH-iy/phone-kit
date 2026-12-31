package nl.phonekit

import android.app.usage.UsageEvents.Event
import android.app.usage.UsageEventsQuery
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.SharedPreferences
import kotlin.math.max
import kotlin.math.pow

/**
 * Which apps you use, for the two rows above the list of all apps. Phone Kit only counts what you start here: on the
 * home screen, in the list or in the side panel. An app you no longer use goes down by itself, because everything
 * counts half as much a week later.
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

    /** The keys of one [row] of apps you started last, and then a row of the others that you start most. Can be slow the first time. */
    fun top(c: Context, apps: List<App>, row: Int): List<String> {
        val saved = prefs(c)
        if (saved.all.isEmpty()) fill(c, apps, saved)
        val now = System.currentTimeMillis()
        val used = apps.map { it.key to saved.use(it.key) }.filter { it.second.count > 0 }.sortedByDescending { it.second.last }
        val most = used.drop(row).sortedByDescending { it.second.at(now) }.take(row)
        return (used.take(row) + most).map { it.first }
    }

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
