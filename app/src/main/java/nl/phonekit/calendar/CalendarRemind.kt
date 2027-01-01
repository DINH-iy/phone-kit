package nl.phonekit

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract.CalendarAlerts
import android.provider.CalendarContract.Calendars
import android.text.format.DateFormat
import java.time.ZoneId
import kotlin.concurrent.thread

/**
 * Gives the reminders of events, when you chose that. Android itself knows when it is time and then wakes this up, so
 * nothing has to wait for it. While it is off, Android doesn't know this exists.
 */
class CalendarRemind : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != "android.intent.action.EVENT_REMINDER") return
        CalendarBox.load(c)
        if (!CalendarBox.choices.remind || !CalendarBox.allowed) return
        val shows = CalendarBox.choices
        val done = goAsync()
        thread {
            runCatching { tell(c.applicationContext) { id, account, visible -> shows.shows(id, account, visible) } }
            done.finish()
        }
    }

    /** Every reminder that is due and wasn't given yet. Other calendar apps use the same list, so nothing is changed in it. */
    private fun tell(c: Context, shows: (Long, String, Boolean) -> Boolean) {
        val prefs = c.getSharedPreferences("calendar", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val since = maxOf(prefs.getLong("reminded", 0), now - 3_600_000)
        val manager = c.getSystemService(NotificationManager::class.java)
        channel(c)
        c.contentResolver.query(
            CalendarAlerts.CONTENT_URI,
            arrayOf(
                CalendarAlerts.EVENT_ID, CalendarAlerts.BEGIN, CalendarAlerts.END, CalendarAlerts.ALL_DAY, CalendarAlerts.TITLE, CalendarAlerts.EVENT_LOCATION,
                CalendarAlerts.CALENDAR_ID, CalendarAlerts.DISPLAY_COLOR, CalendarAlerts.ALARM_TIME, Calendars.ACCOUNT_NAME, CalendarAlerts.VISIBLE,
            ),
            "${CalendarAlerts.ALARM_TIME}>? AND ${CalendarAlerts.ALARM_TIME}<=? AND ${CalendarAlerts.STATE}<>${CalendarAlerts.STATE_DISMISSED}", arrayOf("$since", "$now"), null,
        )?.use {
            while (it.moveToNext()) {
                if (!shows(it.getLong(6), it.getString(9).orEmpty(), it.getInt(10) == 1)) continue
                val h = Happening(
                    it.getLong(0), it.getLong(1), it.getLong(2), it.getInt(3) == 1, it.getString(4)?.trim().orEmpty().ifEmpty { "No title" }, it.getString(5)?.trim().orEmpty(),
                    CalendarBox.choices.colour(it.getLong(6), it.getString(9).orEmpty()) ?: it.getInt(7), it.getLong(6), false, ZoneId.systemDefault(),
                )
                val time = h.time(DateFormat.is24HourFormat(c)).let { t -> if (h.first == java.time.LocalDate.now()) t else if (h.long) t else "${h.first.withDay()}, $t" }
                val open = PendingIntent.getActivity(c, h.key.hashCode(), CalendarActivity.event(c, h.event, h.begin), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                manager.notify(h.key, 1, Notification.Builder(c, CHANNEL)
                    .setSmallIcon(R.drawable.ic_calendar_small).setColor(h.colour).setContentTitle(h.title).setContentText(time + if (h.place.isEmpty()) "" else "  ${h.place}")
                    .setCategory(Notification.CATEGORY_EVENT).setWhen(h.begin).setShowWhen(false).setAutoCancel(true).setContentIntent(open).build())
            }
        }
        prefs.edit().putLong("reminded", now).apply()
    }

    companion object {
        private const val CHANNEL = "calendar"

        private fun channel(c: Context) = c.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Calendar reminders", NotificationManager.IMPORTANCE_HIGH))

        fun switch(c: Context, on: Boolean) {
            CalendarBox.choices.remind = on && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (on) channel(c)
            // Only from now on, so there is no pile of old ones.
            c.getSharedPreferences("calendar", Context.MODE_PRIVATE).edit().putLong("reminded", System.currentTimeMillis()).apply()
            c.packageManager.setComponentEnabledSetting(
                ComponentName(c, CalendarRemind::class.java),
                if (CalendarBox.choices.remind) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP,
            )
        }
    }
}
