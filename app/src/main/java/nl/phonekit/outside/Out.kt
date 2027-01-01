package nl.phonekit

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentCallbacks
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.CalendarContract
import android.text.format.DateFormat
import android.util.Log
import android.util.SizeF
import android.util.TypedValue
import android.widget.RemoteViews
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Our own widgets for every other home screen, like the one of the Pixel. Android wants a class for each. */
abstract class OutWidget(private val own: Own) : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = work {
        Out.keep(c)
        for (id in ids) Out.draw(c, own, id)
        Out.fresh(c, own)
    }
    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, new: Bundle) = work { Out.draw(c, own, id) }
    override fun onDeleted(c: Context, ids: IntArray) = ids.forEach { OutPicture.file(c, it).delete() }
    override fun onDisabled(c: Context) = Out.keep(c)

    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Out.PRESS) return super.onReceive(c, i)
        val id = i.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
        work { Out.pressed(c, own, id, i.getStringExtra(Out.PRESS).orEmpty()) }
    }

    /** Android may stop the app as soon as this is done, and gets angry after 10 seconds. */
    private fun work(what: suspend () -> Unit) {
        val busy = goAsync()
        Out.scope.launch {
            try { withTimeoutOrNull(8500) { what() } } finally { busy?.finish() }
        }
    }
}

class OutWeather : OutWidget(Own.WEATHER)
class OutForecast : OutWidget(Own.FORECAST)
class OutRain : OutWidget(Own.RAIN)
class OutCalendar : OutWidget(Own.CALENDAR)
class OutDevice : OutWidget(Own.DEVICE)
class OutPhoto : OutWidget(Own.PICTURE)

/** Draws them again now and then, and when something in the calendar changed. Only there while there is such a widget. */
class OutJob : JobService() {
    private var job: Job? = null

    override fun onStartJob(p: JobParameters): Boolean {
        job = Out.scope.launch {
            if (p.jobId == Out.EVENTS) {
                Out.drawAll(applicationContext, listOf(Own.CALENDAR))
                Out.listen(applicationContext)
            } else Out.now(applicationContext)
            jobFinished(p, false)
        }
        return true
    }

    override fun onStopJob(p: JobParameters): Boolean {
        job?.cancel()
        return p.jobId == Out.EVENTS
    }
}

/**
 * Another home screen can't run our code, so it gets a picture, made by the same code as on our own home screen. Over it
 * lie invisible buttons, where [Spots] says they are.
 */
object Out {
    const val PRESS = "nl.phonekit.OUT"
    const val EVENTS = 73
    private const val REGULAR = 72
    private const val QUARTER = 900_000L

    val scope: CoroutineScope = MainScope()
    private val kinds = mapOf(
        Own.WEATHER to OutWeather::class.java, Own.FORECAST to OutForecast::class.java, Own.RAIN to OutRain::class.java,
        Own.CALENDAR to OutCalendar::class.java, Own.DEVICE to OutDevice::class.java, Own.PICTURE to OutPhoto::class.java,
    )
    /** These change by themselves. */
    private val moving = listOf(Own.RAIN, Own.DEVICE, Own.WEATHER, Own.FORECAST)
    private val sky = listOf(Own.WEATHER, Own.FORECAST, Own.RAIN)

    private fun ids(c: Context, own: Own) = AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c, kinds.getValue(own)))

    // ---- When ----

    private var watching = false
    private var last = 0L

    /** The app stays awake from now on, so it can hear when the phone changes. */
    fun watch(c: Context) {
        if (watching) return
        watching = true
        val app = c.applicationContext
        keep(app)
        var was = Configuration(app.resources.configuration)
        app.registerComponentCallbacks(object : ComponentCallbacks {
            override fun onConfigurationChanged(new: Configuration) {
                val what = was.diff(new)
                was = Configuration(new)
                // Dark or light, other colours, or another size of letters. Turning the phone is not one of them.
                val turned = ActivityInfo.CONFIG_ORIENTATION or ActivityInfo.CONFIG_SCREEN_SIZE or ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE or ActivityInfo.CONFIG_SCREEN_LAYOUT
                if (what and turned.inv() != 0) again(app, kinds.keys)
            }
            @Deprecated("Android still asks for it") override fun onLowMemory() = Unit
        })
    }

    /** The screen went on. */
    fun seen(c: Context) {
        if (last != 0L && SystemClock.elapsedRealtime() - last < 60_000) return
        val app = c.applicationContext
        scope.launch {
            delay(400) // First the lock screen itself.
            now(app, true)
        }
    }

    fun again(c: Context, which: Collection<Own>) {
        val app = c.applicationContext
        scope.launch { drawAll(app, which) }
    }

    /** Everything that changes by itself. New weather is only asked when the last is over an hour old. */
    suspend fun now(c: Context, seen: Boolean = false) {
        // Nobody is looking. It is done as soon as the screen goes on.
        if (watching && !seen && !c.getSystemService(PowerManager::class.java).isInteractive) return
        last = SystemClock.elapsedRealtime()
        if (seen) shifts(c).edit().clear().apply()
        drawAll(c, if (seen) moving + Own.CALENDAR else moving)
        sky.find { ids(c, it).isNotEmpty() }?.let { fresh(c, it) }
    }

    /** Asks for new weather when this widget shows that and the last is old. */
    suspend fun fresh(c: Context, own: Own) {
        if (own !in sky) return
        WeatherBox.load(c)
        WeatherBox.renew(c, 4 * QUARTER)?.join() ?: return
        drawAll(c, sky)
    }

    suspend fun drawAll(c: Context, which: Collection<Own>) {
        for (own in which) for (id in ids(c, own)) draw(c, own, id)
    }

    /** Only wakes up for what is really on a home screen. */
    fun keep(c: Context) {
        val jobs = c.getSystemService(JobScheduler::class.java)
        if (moving.none { ids(c, it).isNotEmpty() }) jobs.cancel(REGULAR)
        else if (jobs.getPendingJob(REGULAR) == null) jobs.schedule(JobInfo.Builder(REGULAR, ComponentName(c, OutJob::class.java)).setPeriodic(QUARTER).setPersisted(true).build())
        if (ids(c, Own.CALENDAR).isEmpty()) jobs.cancel(EVENTS) else if (jobs.getPendingJob(EVENTS) == null) listen(c)
    }

    /** Android starts the job when something in the calendar changes. That works once, so each time again. */
    fun listen(c: Context) {
        if (ids(c, Own.CALENDAR).isEmpty()) return
        c.getSystemService(JobScheduler::class.java).schedule(
            JobInfo.Builder(EVENTS, ComponentName(c, OutJob::class.java))
                .addTriggerContentUri(JobInfo.TriggerContentUri(CalendarContract.CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                .setTriggerContentUpdateDelay(1000).setTriggerContentMaxDelay(10_000).build(),
        )
    }

    /** At midnight the calendar has another day. It doesn't wake the phone for that. */
    private fun tomorrow(c: Context, id: Int) = c.getSystemService(AlarmManager::class.java).set(
        AlarmManager.RTC, LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + 1000, press(c, Own.CALENDAR, id, Spots.NOW),
    )

    // ---- Touch ----

    /** The month that somebody went to, for each calendar. */
    private fun shifts(c: Context) = c.getSharedPreferences("outside", Context.MODE_PRIVATE)
    private fun month(c: Context, id: Int) = YearMonth.now().plusMonths(shifts(c).getInt("$id", 0).toLong())

    suspend fun pressed(c: Context, own: Own, id: Int, what: String) {
        val by = shifts(c).getInt("$id", 0)
        when (what) {
            Spots.BACK -> shifts(c).edit().putInt("$id", by - 1).apply()
            Spots.NEXT -> shifts(c).edit().putInt("$id", by + 1).apply()
            Spots.NOW -> shifts(c).edit().remove("$id").apply()
            Spots.RENEW -> {
                WeatherBox.load(c)
                WeatherBox.renew(c, 0)?.let { withTimeoutOrNull(6500) { it.join() } }
                return drawAll(c, sky)
            }
        }
        draw(c, own, id)
    }

    private fun press(c: Context, own: Own, id: Int, what: String): PendingIntent = PendingIntent.getBroadcast(
        c, 0, Intent(c, kinds.getValue(own)).setAction(PRESS).setIdentifier("$id $what").putExtra(PRESS, what).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun open(c: Context, i: Intent, name: String): PendingIntent =
        PendingIntent.getActivity(c, 0, i.setIdentifier(name), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun target(c: Context, own: Own, id: Int, what: String): PendingIntent {
        val day = if (what.startsWith(Spots.DAY)) LocalDate.parse(what.removePrefix(Spots.DAY)) else null
        return when {
            what == Spots.ADD || own == Own.CALENDAR && (day != null || what.isEmpty()) -> {
                val m = month(c, id)
                val d = day ?: if (m == YearMonth.now()) LocalDate.now() else m.atDay(1)
                open(c, CalendarActivity.intent(c, d, what == Spots.ADD), "$what $d")
            }
            what.isNotEmpty() && day == null -> press(c, own, id, what)
            own == Own.RAIN -> open(c, RainActivity.intent(c), "rain")
            own == Own.DEVICE -> open(c, DeviceActivity.intent(c), "device")
            own == Own.PICTURE -> open(c, OutPicture.intent(c, id), "picture $id")
            else -> open(c, WeatherActivity.intent(c, day), "weather $day")
        }
    }

    private fun label(what: String) = when (what) {
        Spots.RENEW -> "Update the weather"
        Spots.BACK -> "Previous month"
        Spots.NEXT -> "Next month"
        Spots.NOW -> "Today"
        Spots.ADD -> "Add event"
        else -> what.removePrefix(Spots.DAY)
    }

    // ---- The picture ----

    /** One at a time. Somebody who changes the size asks for many, and then only the last one counts. */
    private val turn = Mutex()
    private val waiting = HashSet<Int>()

    suspend fun draw(c: Context, own: Own, id: Int) {
        val app = c.applicationContext
        val first = waiting.add(id)
        turn.withLock {
            if (!first) return
            waiting -= id
            runCatching { make(app, own, id) }.onFailure { Log.w("PhoneKit", "No picture of ${own.label}", it) }
        }
    }

    private suspend fun make(c: Context, own: Own, id: Int) {
        val all = AppWidgetManager.getInstance(c)
        val size = size(all.getAppWidgetOptions(id), own)
        val density = c.resources.displayMetrics.density
        val w = (size.width * density).roundToInt()
        val h = (size.height * density).roundToInt()
        val spots = Spots()
        val picture = if (own == Own.PICTURE) OutPicture.read(c, id, w, h) else {
            val month = month(c, id)
            prepare(c, own, month)
            if (own == Own.CALENDAR) tomorrow(c, id)
            Printer.print(c, w, h, spots) { Face(c, own, month) }
        } ?: return
        val views = RemoteViews(c.packageName, R.layout.out_widget)
        views.setImageViewBitmap(R.id.out_picture, picture)
        views.setContentDescription(R.id.out_picture, own.label)
        views.setOnClickPendingIntent(android.R.id.background, target(c, own, id, ""))
        views.removeAllViews(R.id.out_spots)
        for ((what, at) in spots.at) if (at.width > 1 && at.height > 1) views.addView(R.id.out_spots, RemoteViews(c.packageName, R.layout.out_spot).apply {
            val s = R.id.out_spot
            setViewLayoutWidth(s, at.width, TypedValue.COMPLEX_UNIT_PX)
            setViewLayoutHeight(s, at.height, TypedValue.COMPLEX_UNIT_PX)
            setViewLayoutMargin(s, RemoteViews.MARGIN_LEFT, at.left, TypedValue.COMPLEX_UNIT_PX)
            setViewLayoutMargin(s, RemoteViews.MARGIN_TOP, at.top, TypedValue.COMPLEX_UNIT_PX)
            setContentDescription(s, label(what))
            setOnClickPendingIntent(s, target(c, own, id, what))
        })
        all.updateAppWidget(id, views)
    }

    /** In dp, with the phone upright: then it is the narrowest. */
    private fun size(o: Bundle, own: Own): SizeF {
        o.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)?.filter { it.width > 0 && it.height > 0 }?.minByOrNull { it.width }?.let { return it }
        val w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        val h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
        return if (w > 0 && h > 0) SizeF(w.toFloat(), h.toFloat()) else SizeF(own.w * 72f, own.h * 90f)
    }

    private suspend fun prepare(c: Context, own: Own, month: YearMonth) {
        if (own != Own.DEVICE) WeatherBox.load(c)
        when (own) {
            Own.DEVICE -> DeviceBox.once(c)
            Own.RAIN -> if (Switches.on(c, Part.WEATHER)) WeatherBox.report?.let { withTimeoutOrNull(5000) { RainBox.ask(it.lat, it.lon, RainBox.FIVE) } }
            Own.CALENDAR -> {
                CalendarBox.load(c)
                withTimeoutOrNull(5000) { CalendarBox.ready(month) }
            }
            else -> Unit
        }
    }

    @Composable
    private fun Face(c: Context, own: Own, month: YearMonth) {
        val back = own.back?.of(LocalKit.current, null) ?: Color.Transparent
        val card = RoundedCornerShape(ROUND.dp)
        val all = Modifier.fillMaxSize()
        val filled = all.clip(card).background(back)
        if (own == Own.CALENDAR) return CalendarWidget(all, card, back, false, month)
        if (own == Own.DEVICE) return DeviceWidget(filled)
        val on = Switches.on(c, Part.WEATHER)
        val r = WeatherBox.report.takeIf { on }
        val clock24 = DateFormat.is24HourFormat(c)
        val renew = Renewing(false) { }
        when {
            r == null -> Box(filled.padding(horizontal = 12.dp), Alignment.Center) {
                val words = if (on) "Tap for the weather" else "Weather is off"
                if (own == Own.WEATHER) WallWords(words, 15, 20, 500) else Words(words, 15, 20, 500, align = TextAlign.Center)
            }
            own == Own.RAIN -> RainWidget(r, clock24, filled, false)
            own == Own.FORECAST -> WeatherCard(r, clock24, filled, renew) { }
            else -> WeatherSmall(r, filled, renew, false)
        }
    }
}
