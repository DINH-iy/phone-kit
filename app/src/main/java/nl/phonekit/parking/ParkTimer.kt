package nl.phonekit

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.text.format.DateFormat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** Where the car is, since when, and when you want to be warned. */
class Parked(val name: String, val code: String, val zone: String, val at: ParkSpot, val from: Long, val until: Long, /** Of the car that is there. */ val plate: String)

/**
 * Remembers where the car is and warns before the time is over. It only reminds: starting, stopping and paying happens in
 * the app you pay with, and this one can't see that.
 */
class ParkTimer : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        load(c)
        val p = now ?: return
        when (i.action) {
            STOP -> stop(c)
            SOON -> {
                // Android can be a bit late, or the time was changed in the meantime.
                show(c, p)
                if (System.currentTimeMillis() > p.until - AHEAD - 60_000) warn(c, p)
                if (System.currentTimeMillis() < p.until - 30_000) wake(c, p)
            }
            Intent.ACTION_BOOT_COMPLETED -> { show(c, p); wake(c, p) }
        }
    }

    companion object {
        private const val STOP = "nl.phonekit.PARK_STOP"
        private const val SOON = "nl.phonekit.PARK_SOON"
        private const val QUIET = "parked"
        private const val LOUD = "parking"
        private const val AHEAD = 10 * 60_000L

        var now by mutableStateOf<Parked?>(null)
            private set

        fun allowed(c: Context) = Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        fun load(c: Context) {
            ParkWords.load(c)
            val p = ParkBox.prefs(c)
            now = if (!p.contains("until")) null else Parked(
                p.getString("where", "")!!, p.getString("code", "")!!, p.getString("zone", "")!!,
                ParkSpot(p.getString("lat", "0")!!.toDouble(), p.getString("lon", "0")!!.toDouble()), p.getLong("from", 0), p.getLong("until", 0), p.getString("parked", null) ?: p.getString("plate", "")!!,
            )
        }

        fun start(c: Context, v: Parked) {
            ParkBox.prefs(c).edit().putString("where", v.name).putString("code", v.code).putString("zone", v.zone).putString("lat", "${v.at.lat}").putString("lon", "${v.at.lon}")
                .putLong("from", v.from).putLong("until", v.until).putString("parked", v.plate).apply()
            now = v
            c.getSystemService(NotificationManager::class.java).cancel(LOUD, 1)
            show(c, v)
            wake(c, v)
        }

        fun stop(c: Context) {
            ParkBox.prefs(c).edit().remove("where").remove("code").remove("zone").remove("lat").remove("lon").remove("from").remove("until").remove("parked").apply()
            now = null
            c.getSystemService(AlarmManager::class.java).cancel(send(c, SOON))
            c.getSystemService(NotificationManager::class.java).run { cancel(QUIET, 1); cancel(LOUD, 1) }
        }

        private fun send(c: Context, what: String) =
            PendingIntent.getBroadcast(c, 0, Intent(c, ParkTimer::class.java).setAction(what), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private fun open(c: Context) = PendingIntent.getActivity(c, 0, ParkActivity.intent(c), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        /** Ten minutes before, and once more when it is time. */
        private fun wake(c: Context, p: Parked) {
            val t = System.currentTimeMillis()
            val at = listOf(p.until - AHEAD, p.until).firstOrNull { it > t + 1000 } ?: return
            val clock = c.getSystemService(AlarmManager::class.java)
            // On Android 12 this can be switched off for an app. Then it may come a little late.
            if (Build.VERSION.SDK_INT >= 31 && !clock.canScheduleExactAlarms()) clock.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, send(c, SOON))
            else clock.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, send(c, SOON))
        }

        private fun clock(c: Context, t: Long) = LocalDateTime.ofInstant(Instant.ofEpochMilli(t), ZoneId.systemDefault()).exact(DateFormat.is24HourFormat(c))

        private fun make(c: Context, channel: String, name: String, how: Int): Notification.Builder {
            c.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(channel, name, how))
            return Notification.Builder(c, channel).setSmallIcon(R.drawable.ic_park_small).setColor(0xFF2F6FE4.toInt()).setContentIntent(open(c))
        }

        /** Stays there as long as the car is parked. Android itself counts the time, so this costs no battery. */
        private fun show(c: Context, p: Parked) {
            if (!allowed(c)) return
            val walk = PendingIntent.getActivity(c, 1, Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${p.at.lat},${p.at.lon}&mode=w")), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val text = clock(c, p.until).let { if (p.code.isEmpty()) say("Reminder at {time}", it) else say("Zone {code}, reminder at {time}", p.code, it) }
            c.getSystemService(NotificationManager::class.java).notify(QUIET, 1, make(c, QUIET, say("Parked car"), NotificationManager.IMPORTANCE_LOW)
                .setContentTitle(say("Parked: {place}", p.name)).setContentText(text)
                .setOngoing(true).setShowWhen(true).setWhen(p.from).setUsesChronometer(true).setCategory(Notification.CATEGORY_STATUS)
                .addAction(Notification.Action.Builder(null, say("Walk to the car"), walk).build())
                .addAction(Notification.Action.Builder(null, say("I'm leaving"), send(c, STOP)).build()).build())
        }

        private fun warn(c: Context, p: Parked) {
            if (!allowed(c)) return
            val left = ((p.until - System.currentTimeMillis() + 30_000) / 60_000).toInt()
            c.getSystemService(NotificationManager::class.java).notify(LOUD, 1, make(c, LOUD, say("Parking time is over"), NotificationManager.IMPORTANCE_HIGH)
                .setContentTitle(if (left > 0) say("{n} minutes left to park", left) else say("Your parking time is over"))
                .setContentText(say("Don't forget to stop it in the app you paid with.")).setCategory(Notification.CATEGORY_ALARM).setAutoCancel(true)
                .addAction(Notification.Action.Builder(null, say("I'm leaving"), send(c, STOP)).build()).build())
        }
    }
}
