package nl.phonekit

import android.Manifest
import android.accounts.Account
import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import android.text.format.DateFormat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One calendar on this phone. An account can have more than one. */
data class Cal(
    val id: Long, val name: String, val account: String, val type: String, val owner: String, val colour: Int, val canWrite: Boolean,
    /** What the other calendar apps do with it. */ val visible: Boolean,
    /** Its events come to this phone. */ val synced: Boolean, val primary: Boolean,
) {
    val key get() = "$id/$account"
    /** Not from an account: it is only on this phone. */
    val local get() = type == CalendarContract.ACCOUNT_TYPE_LOCAL
}

/** One time that an event happens. A repeating event has many. */
class Happening(
    val event: Long, val begin: Long, val end: Long, val allDay: Boolean, val title: String, val place: String, colour: Int,
    val calendar: Long, val repeats: Boolean, zone: ZoneId,
) {
    val key get() = "$event/$begin"
    val colour = calm(colour)
    /** On the clock of this phone. A whole day is the same day everywhere. */
    val from: LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(begin), if (allDay) ZoneOffset.UTC else zone)
    val to: LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(end), if (allDay) ZoneOffset.UTC else zone)
    val first: LocalDate = from.toLocalDate()
    /** Until midnight is not on the next day any more. */
    val last: LocalDate = maxOf(first, to.minusNanos(1).toLocalDate())
    val long get() = first != last
    /** Too long for the hours of one day. */
    val wide get() = allDay || end - begin >= 86_400_000

    private companion object {
        /** White words have to be readable on it, and it has to stand out on black and on white. */
        fun calm(colour: Int): Int {
            var c = colour or 0xFF000000.toInt()
            while (Color.luminance(c) > .18f) c = mix(c, 0f)
            while (Color.luminance(c) < .07f) c = mix(c, 255f)
            return c
        }

        fun mix(c: Int, to: Float): Int {
            fun part(v: Int) = v + (to - v) * .06f + if (to > 0) 1 else 0
            return Color.rgb(part(Color.red(c)).toInt(), part(Color.green(c)).toInt(), part(Color.blue(c)).toInt())
        }
    }
}

/** What you chose for the calendar. Only Phone Kit uses it, so other calendar apps stay as they are. */
class CalendarChoices(private val prefs: SharedPreferences) {
    var numbers by kept("numbers", true)
    var sundayFirst by kept("sunday", false)
    var weather by kept("weather", true)
    /** Phone Kit gives the reminders. */
    var remind by kept("remind", false)
    /** Accounts that are folded in the menu. */
    var folded by mutableStateOf(prefs.getStringSet("folded", null).orEmpty().toSet())
        private set
    private var shows by mutableStateOf(prefs.all.filter { it.key.startsWith(SHOW) }.mapValues { it.value == true })

    private fun kept(name: String, start: Boolean) = object : ReadWriteProperty<Any?, Boolean> {
        private val now = mutableStateOf(prefs.getBoolean(name, start))
        override fun getValue(thisRef: Any?, property: KProperty<*>) = now.value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) {
            now.value = value
            prefs.edit().putBoolean(name, value).apply()
        }
    }

    fun fold(account: String) {
        folded = if (account in folded) folded - account else folded + account
        prefs.edit().putStringSet("folded", folded).apply()
    }

    /** Until you choose, it is the same as in the other calendar apps. */
    fun shows(c: Cal) = shows(c.id, c.account, c.visible)
    fun shows(id: Long, account: String, visible: Boolean) = shows["$SHOW$id/$account"] ?: visible
    fun show(c: Cal, on: Boolean) {
        shows = shows + (SHOW + c.key to on)
        prefs.edit().putBoolean(SHOW + c.key, on).apply()
    }

    private var colours by mutableStateOf(prefs.all.filter { it.key.startsWith(COLOUR) }.mapNotNull { (k, v) -> (v as? Int)?.let { k to it } }.toMap())

    /** The colour you gave a calendar, or null for the one it has by itself. It stays in this app: an account would put its own back. */
    fun colour(id: Long, account: String): Int? = colours["$COLOUR$id/$account"]
    fun colour(c: Cal, new: Int?) {
        val name = COLOUR + c.key
        colours = if (new == null) colours - name else colours + (name to new)
        prefs.edit().run { if (new == null) remove(name) else putInt(name, new) }.apply()
    }

    /** What the screen showed last. */
    var look: String?
        get() = prefs.getString("look", null)
        set(v) = prefs.edit().putString("look", v).apply()
    var whole: Boolean
        get() = prefs.getBoolean("whole", false)
        set(v) = prefs.edit().putBoolean("whole", v).apply()
    /** The calendar of the last new event. */
    var last: Long
        get() = prefs.getLong("last", -1)
        set(v) = prefs.edit().putLong("last", v).apply()

    private companion object {
        const val SHOW = "show "
        const val COLOUR = "colour "
    }
}

/**
 * All calendars and events on this phone. Android keeps them, together for all accounts, and the apps of those accounts
 * bring them up to date. So Phone Kit needs no password and no internet for it.
 *
 * It only listens for changes while something shows a calendar: see [watch]. Call everything on the main thread, unless
 * it says slow.
 */
object CalendarBox {
    private val scope = MainScope()
    private lateinit var app: Context
    lateinit var choices: CalendarChoices
        private set

    var allowed by mutableStateOf(false)
        private set
    /** Null until they were read. */
    var calendars by mutableStateOf<List<Cal>?>(null)
        private set
    var today: LocalDate by mutableStateOf(LocalDate.now())
        private set
    var clock24 by mutableStateOf(true)
        private set
    /** Goes up with every change, so whoever shows events knows when to look again. */
    var version by mutableIntStateOf(0)
        private set

    private val months = HashMap<YearMonth, List<Happening>>()
    /** The months that were looked at last, the newest at the end. */
    private val wanted = LinkedHashSet<YearMonth>()

    fun load(c: Context) {
        if (::app.isInitialized) return
        app = c.applicationContext
        choices = CalendarChoices(app.getSharedPreferences("calendar", Context.MODE_PRIVATE))
        look()
    }

    private fun look() {
        allowed = app.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        today = LocalDate.now()
        clock24 = DateFormat.is24HourFormat(app)
    }

    // ---- Changes ----

    private var watching = 0
    private var listening = false
    private val hand = Handler(Looper.getMainLooper())

    private val observer = object : ContentObserver(hand) {
        override fun onChange(self: Boolean) {
            // While an account is brought up to date there can be many right after each other.
            if (!hand.hasCallbacks(renew)) hand.postDelayed(renew, 250)
        }
    }
    private val renew = Runnable { changed() }

    /** Another day, another time zone, or another clock. */
    private val clock = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            look()
            changed()
        }
    }

    /** From now on somebody sees the calendar. Every one needs a [leave]. */
    fun watch() {
        look()
        if (watching++ > 0) return
        app.registerReceiver(clock, IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, Context.RECEIVER_NOT_EXPORTED)
        listen()
        changed()
    }

    /** Waits until this month was read. For somebody who shows it once and doesn't [watch]. */
    suspend fun ready(m: YearMonth) {
        if (watching == 0) {
            look()
            changed()
        }
        need(m)
        job?.join()
    }

    fun leave() {
        if (--watching > 0) return
        app.unregisterReceiver(clock)
        if (listening) app.contentResolver.unregisterContentObserver(observer)
        listening = false
        hand.removeCallbacks(renew)
    }

    private fun listen() {
        if (listening || !allowed || watching == 0) return
        app.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer)
        listening = true
    }

    /** Android's question was answered. */
    fun asked() {
        look()
        listen()
        changed()
    }

    /** Reads everything again. What is on the screen stays there until then. */
    fun changed() {
        if (!allowed) return
        stale = true
        todo += wanted
        work()
    }

    private var stale = true
    private val todo = LinkedHashSet<YearMonth>()
    private var job: Job? = null

    private fun work() {
        if (job?.isActive == true) return
        job = scope.launch {
            while (true) {
                if (stale) {
                    stale = false
                    calendars = withContext(Dispatchers.IO) { readCalendars() }
                    version++
                }
                val m = todo.lastOrNull() ?: break
                todo -= m
                val new = withContext(Dispatchers.IO) { read(m.atDay(1).minusDays(7), m.atEndOfMonth().plusDays(14)) }
                if (m !in wanted) continue
                months[m] = new
                version++
            }
        }
    }

    // ---- Events ----

    /** Somebody is going to show this month. */
    fun need(m: YearMonth) {
        wanted -= m
        wanted += m
        while (wanted.size > KEPT) wanted.first().let { wanted -= it; months -= it }
        if (m in months || !allowed) return
        todo += m
        work()
    }

    private val shown get() = calendars.orEmpty().filter(choices::shows).mapTo(HashSet()) { it.id }

    /** The events of a month, with the days around it that are in the same weeks. */
    fun month(m: YearMonth): List<Happening> = shown.let { s -> months[m].orEmpty().filter { it.calendar in s } }

    /** [m] is a month that was read and that has this day in one of its weeks. */
    fun on(d: LocalDate, m: YearMonth = YearMonth.from(d)) = month(m).filter { d in it.first..it.last }.sortedWith(IN_DAY)

    fun between(a: LocalDate, b: LocalDate) = (month(YearMonth.from(a)) + month(YearMonth.from(b))).distinctBy { it.key }
        .filter { it.first <= b && it.last >= a }

    /** For what [read] gave. */
    fun visible(all: List<Happening>) = shown.let { s -> all.filter { it.calendar in s } }

    fun calendar(id: Long) = calendars?.find { it.id == id }

    /** Slow. Everything from [a] up to and including [b], or only what has the words [find] in it. */
    fun read(a: LocalDate, b: LocalDate, find: String? = null): List<Happening> = runCatching {
        val zone = ZoneId.systemDefault()
        // Whole days are kept in the time of Greenwich, so they need a day more on both sides.
        val from = a.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val to = b.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
        val r = app.contentResolver
        val q = if (find != null) Instances.query(r, COLUMNS, from, to, find) else {
            val uri = Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, from); ContentUris.appendId(it, to) }.build()
            r.query(uri, COLUMNS, null, null, null)
        }
        // An event that has a colour of its own keeps it.
        val mine = readCalendars().associate { it.id to choices.colour(it.id, it.account) }
        q?.use {
            buildList {
                while (it.moveToNext()) {
                    if (it.getInt(9) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED || it.getInt(10) == CalendarContract.Events.STATUS_CANCELED) continue
                    add(Happening(
                        it.getLong(0), it.getLong(1), it.getLong(2), it.getInt(3) == 1, it.getString(4)?.trim().orEmpty().ifEmpty { "No title" },
                        it.getString(5)?.trim().orEmpty(), (if (it.getInt(11) == 0) mine[it.getLong(7)] else null) ?: it.getInt(6), it.getLong(7), !it.getString(8).isNullOrEmpty(), zone,
                    ))
                }
            }.filter { h -> h.first <= b && h.last >= a }
        }
    }.getOrNull().orEmpty()

    private fun readCalendars(): List<Cal> = runCatching {
        app.contentResolver.query(
            Calendars.CONTENT_URI,
            arrayOf(
                Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME, Calendars.ACCOUNT_TYPE, Calendars.OWNER_ACCOUNT,
                Calendars.CALENDAR_COLOR, Calendars.CALENDAR_ACCESS_LEVEL, Calendars.VISIBLE, Calendars.SYNC_EVENTS, Calendars.IS_PRIMARY,
            ), null, null, null,
        )?.use {
            buildList {
                while (it.moveToNext()) add(Cal(
                    it.getLong(0), it.getString(1).orEmpty().ifEmpty { it.getString(2).orEmpty() }, it.getString(2).orEmpty(), it.getString(3).orEmpty(), it.getString(4).orEmpty(),
                    choices.colour(it.getLong(0), it.getString(2).orEmpty()) ?: (it.getInt(5) or 0xFF000000.toInt()), it.getInt(6) >= Calendars.CAL_ACCESS_CONTRIBUTOR, it.getInt(7) == 1, it.getInt(8) == 1, it.getInt(9) == 1,
                ))
            }
        }
    }.getOrNull().orEmpty().sortedWith(compareBy({ !it.local }, { it.type }, { it.account }, { !it.primary }, { it.name.lowercase() }))

    // ---- Accounts ----

    /** Asks the apps of the accounts to look for changes now. */
    fun sync() = calendars.orEmpty().filter { !it.local }.map { Account(it.account, it.type) }.distinct().forEach {
        runCatching {
            ContentResolver.requestSync(it, CalendarContract.AUTHORITY, Bundle().apply {
                putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)
                putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
            })
        }
    }

    /** False when Android doesn't bring the calendar of this account up to date by itself. */
    fun syncs(account: String, type: String) = runCatching {
        ContentResolver.getMasterSyncAutomatically() && Account(account, type).let {
            ContentResolver.getIsSyncable(it, CalendarContract.AUTHORITY) <= 0 || ContentResolver.getSyncAutomatically(it, CalendarContract.AUTHORITY)
        }
    }.getOrDefault(true)

    /** A calendar without its events on this phone can only be shown when they come here. */
    fun show(cal: Cal, on: Boolean) {
        choices.show(cal, on)
        version++
        if (!on || cal.synced) return
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    app.contentResolver.update(uri(cal), android.content.ContentValues().apply { put(Calendars.SYNC_EVENTS, 1) }, null, null)
                }
            }
            sync()
        }
    }

    /** Null gives it its own colour back. */
    fun colour(cal: Cal, new: Int?) {
        choices.colour(cal, new)
        changed()
    }

    fun uri(cal: Cal): Uri = ContentUris.withAppendedId(Calendars.CONTENT_URI, cal.id)

    private const val KEPT = 9
    private val COLUMNS = arrayOf(
        Instances.EVENT_ID, Instances.BEGIN, Instances.END, Instances.ALL_DAY, Instances.TITLE, Instances.EVENT_LOCATION, Instances.DISPLAY_COLOR,
        Instances.CALENDAR_ID, Instances.RRULE, Instances.SELF_ATTENDEE_STATUS, Instances.STATUS, Instances.EVENT_COLOR,
    )
    private val IN_DAY = compareByDescending<Happening> { it.allDay }.thenBy { it.begin }.thenBy { it.title }
}

// ---- How days and times are written ----

private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val DAY_MONTH_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val WITH_DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val WITH_DAY_YEAR = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
private val WHOLE = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
private val WHOLE_YEAR = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)

private fun LocalDate.written(short: DateTimeFormatter, year: DateTimeFormatter) = (if (this.year == CalendarBox.today.year) short else year).format(this)
/** 31 Dec, with the year when that is another one. */
fun LocalDate.dayMonth(): String = written(DAY_MONTH, DAY_MONTH_YEAR)
fun LocalDate.withDay(): String = written(WITH_DAY, WITH_DAY_YEAR)
fun LocalDate.whole(): String = written(WHOLE, WHOLE_YEAR)

/** The time, or "All day". When it is on more days, those too. */
fun Happening.time(clock24: Boolean) = when {
    allDay && !long -> "All day"
    allDay -> "${first.dayMonth()} – ${last.dayMonth()}"
    begin == end -> from.exact(clock24)
    from.toLocalDate() == to.toLocalDate() || to == first.plusDays(1).atStartOfDay() -> "${from.exact(clock24)} – ${to.exact(clock24)}"
    else -> "${first.dayMonth()}, ${from.exact(clock24)} – ${to.toLocalDate().dayMonth()}, ${to.exact(clock24)}"
}
