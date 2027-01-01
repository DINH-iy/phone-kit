package nl.phonekit

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.text.format.DateFormat
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.time.LocalTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/**
 * Says when it is going to rain. Android wakes this up about every quarter of an hour, when that suits the battery, and
 * only while you have it on. It looks at the last place the weather was for: it doesn't ask where you are.
 */
class RainWatch : JobService() {
    private var job: Job? = null

    override fun onStartJob(p: JobParameters): Boolean {
        job = MainScope().launch {
            runCatching { look(applicationContext) }
            jobFinished(p, false)
        }
        return true
    }

    override fun onStopJob(p: JobParameters): Boolean {
        job?.cancel()
        return false
    }

    companion object {
        private const val ID = 71
        private const val CHANNEL = "rain"
        private const val QUARTER = 900_000L
        /** It tells about rain that starts within this time. With a look every quarter of an hour you know at least half an hour before. */
        private const val AHEAD = 45 * 60_000L

        fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("rain", Context.MODE_PRIVATE)
        private fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        fun on(c: Context) = prefs(c).getBoolean("on", false) && allowed(c)
        /** Only from moderate rain on. */
        fun onlyMore(c: Context) = prefs(c).getBoolean("more", false)
        fun quietNight(c: Context) = prefs(c).getBoolean("night", true)

        fun switch(c: Context, on: Boolean) {
            val yes = on && allowed(c)
            prefs(c).edit().putBoolean("on", yes).remove("told").apply()
            val jobs = c.getSystemService(JobScheduler::class.java)
            if (!yes) return jobs.cancel(ID)
            channel(c)
            keep(c)
        }

        /** Puts it back when it is on but Android lost it. */
        fun keep(c: Context) {
            val jobs = c.getSystemService(JobScheduler::class.java)
            if (!on(c) || jobs.getPendingJob(ID) != null) return
            jobs.schedule(
                JobInfo.Builder(ID, ComponentName(c, RainWatch::class.java)).setPeriodic(QUARTER)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build(),
            )
        }

        private fun channel(c: Context) = c.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Rain is coming", NotificationManager.IMPORTANCE_HIGH))

        private suspend fun look(c: Context) {
            if (!on(c) || !Switches.on(c, Part.WEATHER)) return
            if (quietNight(c) && LocalTime.now().hour.let { it >= 23 || it < 7 }) return
            WeatherBox.load(c)
            val r = WeatherBox.report ?: return
            val line = (RainBox.ask(r.lat, r.lon, RainBox.FIVE) ?: return).line
            val now = System.currentTimeMillis()
            val rain = RainTalk.next(line, now, if (onlyMore(c)) Pour.MODERATE.from else Pour.LIGHT.from)?.takeIf { it.from < now + AHEAD }
            val told = prefs(c).getBoolean("told", false)
            if (rain == null) return prefs(c).edit().putBoolean("told", false).apply()
            if (told) return
            prefs(c).edit().putBoolean("told", true).apply()
            tell(c, r, line, rain, now)
        }

        private fun tell(c: Context, r: Report, line: RainLine, rain: RainTalk.Shower, now: Long) {
            val clock24 = DateFormat.is24HourFormat(c)
            val clock = { t: Long -> clockOf(t, r.offset, clock24) }
            val what = if (RainTalk.snow(r, rain.from)) "snow" else "rain"
            val most = Pour.of(rain.most)!!
            val harder = if (Pour.of(line.at(now)) == most) null else line.mm.indices.firstOrNull { line.time(it) > now && line.mm[it] >= most.from }?.let(line::time)
            val title = when {
                rain.from > now -> "${most.label} $what starting at ${clock(rain.from)}"
                harder != null -> "${what.replaceFirstChar { it.uppercase() }} now, ${most.label.lowercase()} from ${clock(harder)}"
                else -> "${most.label} $what now"
            }
            val until = rain.until?.let { "Until about ${clock(it)}" } ?: "For at least 2 hours"
            val text = "$until, up to ${WeatherTalk.millimetres(rain.most)} mm/h in ${r.place}"
            val open = PendingIntent.getActivity(c, 0, RainActivity.intent(c), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            c.getSystemService(NotificationManager::class.java).notify(CHANNEL, 1, Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_rain_small).setColor(0xFF2F66D6.toInt()).setContentTitle(title).setContentText(text)
                .setStyle(Notification.BigPictureStyle().bigPicture(picture(c, RainGraphic(line, now, line.end, r.offset, clock24) { RainTalk.snow(r, it) })).setSummaryText(text))
                .setCategory(Notification.CATEGORY_EVENT).setAutoCancel(true).setContentIntent(open)
                // Old news goes away by itself.
                .setTimeoutAfter((rain.until ?: line.end) - now).build())
        }

        /** The same graph as on the screen. */
        private fun picture(c: Context, g: RainGraphic): android.graphics.Bitmap {
            val b = ImageBitmap(1000, 440)
            val dp = Density(2.5f)
            CanvasDrawScope().draw(dp, LayoutDirection.Ltr, Canvas(b), Size(1000f, 440f)) {
                drawRect(Color(0xFF181818))
                inset(36f, 28f, 36f, 24f) { rainGraph(g, GraphInk(c, Color(0xFFD0D0D0), Color(0x40FFFFFF)), 32f, 1f, null, true) }
            }
            return b.asAndroidBitmap()
        }
    }
}
