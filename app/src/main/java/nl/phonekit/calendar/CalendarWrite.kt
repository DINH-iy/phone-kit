package nl.phonekit

import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import android.provider.CalendarContract.Reminders
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit.DAYS

/** What a change of a repeating event is for. */
enum class Reach(val label: String) { ONE("Only this event"), NEXT("This and later events"), ALL("All events") }

/** What is typed on the page for an event. For whole days [end] is the last day. */
data class Draft(
    val calendar: Long, val start: LocalDateTime, val end: LocalDateTime, val allDay: Boolean = false, val title: String = "",
    val place: String = "", val notes: String = "", val rule: Rule? = null, /** In minutes before it starts. */ val reminders: List<Int> = emptyList(),
    /** Where the event is. It matters for a repeating one when the clocks change. */ val zone: ZoneId = ZoneId.systemDefault(),
) {
    val wrong get() = if (allDay) end.toLocalDate() < start.toLocalDate() else end < start
}

/** Everything about one event, as it is in the calendar now. */
class Detail(
    val id: Long, val calendar: Long, val title: String, val place: String, val notes: String, val allDay: Boolean, val start: Long, val end: Long?,
    val zone: ZoneId, val line: String?, val skipped: String, /** The event that this one is a changed day of. */ val of: Long?,
    val guests: Int, val canChange: Boolean, val canDelete: Boolean, val reminders: List<Int>, /** Things that only have to be passed on. */ val more: ContentValues,
) {
    val repeats get() = !line.isNullOrEmpty()
}

/** Reads and changes events. Everything here is slow. */
object CalendarWrite {
    private val COLUMNS = arrayOf(
        Events.CALENDAR_ID, Events.TITLE, Events.EVENT_LOCATION, Events.DESCRIPTION, Events.ALL_DAY, Events.DTSTART, Events.DTEND, Events.EVENT_TIMEZONE,
        Events.RRULE, Events.EXDATE, Events.ORIGINAL_ID, Events.ORGANIZER, Events.OWNER_ACCOUNT, Events.GUESTS_CAN_MODIFY, Events.CALENDAR_ACCESS_LEVEL,
        Events.EVENT_COLOR_KEY, Events.AVAILABILITY, Events.ACCESS_LEVEL, Events.DELETED,
    )

    fun load(c: Context, id: Long): Detail? = runCatching {
        val r = c.contentResolver
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, id)
        val reminders = r.query(Reminders.CONTENT_URI, arrayOf(Reminders.MINUTES, Reminders.METHOD), "${Reminders.EVENT_ID}=?", arrayOf("$id"), null)?.use {
            buildList { while (it.moveToNext()) if (it.getInt(1) != Reminders.METHOD_EMAIL && it.getInt(1) != Reminders.METHOD_SMS) add(it.getInt(0)) }
        }.orEmpty().distinct().sorted()
        val guests = r.query(CalendarContract.Attendees.CONTENT_URI, arrayOf("_id"), "${CalendarContract.Attendees.EVENT_ID}=?", arrayOf("$id"), null)?.use { it.count } ?: 0
        r.query(uri, COLUMNS, null, null, null)?.use {
            if (!it.moveToFirst() || it.getInt(18) == 1) return null
            val organizer = it.getString(11).orEmpty()
            val write = it.getInt(14) >= Calendars.CAL_ACCESS_CONTRIBUTOR
            val allDay = it.getInt(4) == 1
            Detail(
                id, it.getLong(0), it.getString(1).orEmpty(), it.getString(2).orEmpty(), it.getString(3).orEmpty(), allDay, it.getLong(5), if (it.isNull(6)) null else it.getLong(6),
                runCatching { ZoneId.of(it.getString(7)) }.getOrDefault(ZoneId.systemDefault()), it.getString(8), it.getString(9).orEmpty(), if (it.isNull(10)) null else it.getLong(10),
                // Somebody else's invitation can't be changed, only taken out of your own calendar.
                guests, write && (organizer.isEmpty() || guests < 2 || organizer.equals(it.getString(12), true) || it.getInt(13) == 1), write, reminders,
                ContentValues().apply {
                    if (!it.isNull(15)) put(Events.EVENT_COLOR_KEY, it.getString(15))
                    if (!it.isNull(16)) put(Events.AVAILABILITY, it.getInt(16))
                    if (!it.isNull(17)) put(Events.ACCESS_LEVEL, it.getInt(17))
                },
            )
        }
    }.getOrNull()

    /** The event as you can change it. [at] is the start of the one you tapped. */
    fun draft(d: Detail, at: Happening): Draft {
        val from = at.from
        val to = if (d.allDay) at.last.atStartOfDay() else at.to
        return Draft(d.calendar, from, to, d.allDay, d.title, d.place, d.notes, Rule.read(d.line, from.toLocalDate()), d.reminders, if (d.allDay) ZoneId.systemDefault() else d.zone)
    }

    private fun texts(d: Draft) = ContentValues().apply {
        put(Events.TITLE, d.title.trim())
        put(Events.EVENT_LOCATION, d.place.trim())
        put(Events.DESCRIPTION, d.notes.trim())
    }

    /** With a [rule], or for [one] day of a repeating event, the calendar wants how long it takes instead of the end. */
    private fun times(d: Draft, start: ZonedDateTime, rule: String?, one: Boolean = false) = ContentValues().apply {
        val from = if (d.allDay) start.toLocalDate().atStartOfDay(ZoneOffset.UTC) else start
        val days = DAYS.between(d.start.toLocalDate(), d.end.toLocalDate()) + 1
        val seconds = Duration.between(d.start.atZone(ZoneId.systemDefault()), d.end.atZone(ZoneId.systemDefault())).seconds
        put(Events.ALL_DAY, if (d.allDay) 1 else 0)
        put(Events.EVENT_TIMEZONE, if (d.allDay) "UTC" else d.zone.id)
        put(Events.DTSTART, from.toInstant().toEpochMilli())
        val length = if (d.allDay) "P${days}D" else "P${seconds}S"
        if (one) return@apply put(Events.DURATION, length)
        put(Events.RRULE, rule)
        put(Events.DURATION, if (rule == null) null else length)
        put(Events.DTEND, if (rule == null) (if (d.allDay) from.plusDays(days) else from.plusSeconds(seconds)).toInstant().toEpochMilli() else null)
    }

    private fun new(c: Context, d: Draft, rule: String?, more: ContentValues? = null): Long? {
        val uri = c.contentResolver.insert(Events.CONTENT_URI, ContentValues().apply {
            more?.let(::putAll)
            putAll(texts(d))
            putAll(times(d, d.start.atZone(ZoneId.systemDefault()), rule))
            put(Events.CALENDAR_ID, d.calendar)
        }) ?: return null
        return ContentUris.parseId(uri).also { remind(c, it, d.reminders) }
    }

    private fun remind(c: Context, id: Long, minutes: List<Int>) {
        val r = c.contentResolver
        // Reminders by mail stay.
        r.delete(Reminders.CONTENT_URI, "${Reminders.EVENT_ID}=? AND ${Reminders.METHOD} NOT IN (${Reminders.METHOD_EMAIL}, ${Reminders.METHOD_SMS})", arrayOf("$id"))
        for (m in minutes.distinct()) r.insert(Reminders.CONTENT_URI, ContentValues().apply {
            put(Reminders.EVENT_ID, id)
            put(Reminders.MINUTES, m)
            put(Reminders.METHOD, Reminders.METHOD_ALERT)
        })
    }

    /** On the first day that the rule allows. Otherwise the first one would be on a day you didn't choose. */
    private fun Draft.onItsDay(): Draft {
        val days = rule?.days.orEmpty()
        if (days.isEmpty()) return this
        val later = (0L..6L).first { start.plusDays(it).dayOfWeek in days }
        return if (later == 0L) this else copy(start = start.plusDays(later), end = end.plusDays(later))
    }

    /**
     * Keeps what was typed. [old] and [at] are the event and the one of its days that was opened, both null for a new
     * event. False when the calendar doesn't take it, for example because the event is gone.
     */
    fun save(c: Context, typed: Draft, old: Detail?, at: Happening?, reach: Reach): Boolean = runCatching {
        val r = c.contentResolver
        val d = if (reach == Reach.ONE && old?.repeats == true) typed else typed.onItsDay()
        // Moving means a new event and deleting the old one, and then all its other days or its guests would be gone.
        if (old != null && d.calendar != old.calendar && (old.repeats || old.of != null || old.guests > 1)) return@runCatching false
        val rule = d.rule?.write(d.allDay)
        if (old == null || at == null) return@runCatching new(c, d, rule) != null
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, old.id)
        if (d.calendar != old.calendar) return@runCatching new(c, d, rule, old.more.apply { remove(Events.EVENT_COLOR_KEY) }) != null && r.delete(uri, null, null) > 0
        val before = draft(old, at)
        val sameTimes = d.start == before.start && d.end == before.end && d.allDay == before.allDay
        when {
            !old.repeats -> {
                val same = sameTimes && d.rule == null
                if (r.update(uri, texts(d).apply { if (!same) putAll(times(d, d.start.atZone(ZoneId.systemDefault()), rule)) }, null, null) == 0) return@runCatching false
                if (d.reminders != old.reminders) remind(c, old.id, d.reminders)
            }
            reach == Reach.ONE -> {
                named(c, old)
                val made = r.insert(ContentUris.withAppendedId(Events.CONTENT_EXCEPTION_URI, old.id), texts(d).apply {
                    putAll(times(d, d.start.atZone(ZoneId.systemDefault()), null, one = true))
                    put(Events.ORIGINAL_INSTANCE_TIME, at.begin)
                    put(Events.STATUS, Events.STATUS_CONFIRMED)
                }) ?: return@runCatching false
                if (d.reminders != old.reminders) remind(c, ContentUris.parseId(made), d.reminders)
            }
            reach == Reach.NEXT && at.begin > old.start -> {
                // The old one stops before this day, and from here on there is a new one.
                val left = d.rule?.let { now -> if (now.times != null && now.times == before.rule?.times) now.copy(times = (now.times - passed(c, old, at.begin)).coerceAtLeast(1)) else now }
                new(c, d, left?.write(d.allDay), old.more) ?: return@runCatching false
                stop(c, old, at.begin)
            }
            else -> {
                if (sameTimes && d.rule == before.rule) {
                    if (r.update(uri, texts(d), null, null) == 0) return@runCatching false
                } else {
                    // The first one moves as much as the one you changed.
                    val zone = if (old.allDay) ZoneOffset.UTC else if (d.allDay) ZoneId.systemDefault() else old.zone
                    val first = Instant.ofEpochMilli(old.start).atZone(zone).toLocalDateTime()
                    val by = Duration.between(before.start, d.start)
                    val now = first.plus(by).atZone(if (old.allDay || d.allDay) ZoneId.systemDefault() else old.zone)
                    // First these: changing the event itself makes Android work out all its days again.
                    changedDays(c, old, d, before)
                    if (r.update(uri, texts(d).apply { putAll(times(d, now, rule)) }, null, null) == 0) return@runCatching false
                }
                if (d.reminders != old.reminders) remind(c, old.id, d.reminders)
            }
        }
        true
    }.getOrDefault(false)

    /** How many times it has already been, also the ones that were changed or deleted. */
    private fun passed(c: Context, old: Detail, at: Long): Int {
        val uri = Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, old.start); ContentUris.appendId(it, at) }.build()
        val seen = c.contentResolver.query(uri, arrayOf(Instances.BEGIN), "${Instances.EVENT_ID}=? AND ${Instances.BEGIN}<?", arrayOf("${old.id}", "$at"), null)?.use { it.count } ?: 0
        val changed = c.contentResolver.query(
            Events.CONTENT_URI, arrayOf("_id"), "${Events.ORIGINAL_ID}=? AND ${Events.ORIGINAL_INSTANCE_TIME}<?", arrayOf("${old.id}", "$at"), null,
        )?.use { it.count } ?: 0
        return seen + changed + old.skipped.split(',').count { it.isNotBlank() }
    }

    /** The name of the account when this calendar is only on this phone. */
    private fun phoneAccount(c: Context, calendar: Long): String? =
        c.contentResolver.query(ContentUris.withAppendedId(Calendars.CONTENT_URI, calendar), arrayOf(Calendars.ACCOUNT_NAME, Calendars.ACCOUNT_TYPE), null, null, null)
            ?.use { if (it.moveToFirst() && it.getString(1) == CalendarContract.ACCOUNT_TYPE_LOCAL) it.getString(0) else null }

    /**
     * Android knows which changed day belongs to which event by the name that the server of an account gave it. Events
     * that are only on this phone have none, and then all other days would go away. So they get one here.
     */
    private fun named(c: Context, old: Detail) {
        val events = adapter(Events.CONTENT_URI, phoneAccount(c, old.calendar) ?: return)
        c.contentResolver.update(events, ContentValues().apply { put(Events._SYNC_ID, "phone-kit-${old.id}") }, "${Events._ID}=? AND ${Events._SYNC_ID} IS NULL", arrayOf("${old.id}"))
    }

    /** Ends a repeating event before [at]. */
    private fun stop(c: Context, old: Detail, at: Long): Boolean {
        val r = c.contentResolver
        r.delete(Events.CONTENT_URI, "${Events.ORIGINAL_ID}=? AND ${Events.ORIGINAL_INSTANCE_TIME}>=?", arrayOf("${old.id}", "$at"))
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, old.id)
        return r.update(uri, ContentValues().apply { put(Events.DTSTART, old.start); put(Events.RRULE, Rule.stop(old.line!!, at, old.allDay)) }, null, null) > 0
    }

    /**
     * A day that was changed or deleted remembers which one it was. When the whole row moves, those have to move along,
     * or they come back. For an account its own server does that, so this is only for the calendars of this phone.
     */
    private fun changedDays(c: Context, old: Detail, d: Draft, before: Draft) {
        val r = c.contentResolver
        val events = adapter(Events.CONTENT_URI, phoneAccount(c, old.calendar) ?: return)
        val mine = "${Events.ORIGINAL_ID}=?"
        val id = arrayOf("${old.id}")
        fun shape(rule: Rule?) = rule?.copy(until = null, times = null)
        if (shape(d.rule) != shape(before.rule?.moved(before.start.toLocalDate(), d.start.toLocalDate()))) {
            r.delete(events, mine, id)
            return
        }
        val was = if (old.allDay) ZoneOffset.UTC else old.zone
        val now = if (d.allDay) ZoneOffset.UTC else d.zone
        val by = Duration.between(before.start, d.start)
        val ops = ArrayList<ContentProviderOperation>()
        r.query(events, arrayOf(Events._ID, Events.ORIGINAL_INSTANCE_TIME), mine, id, null)?.use {
            while (it.moveToNext()) {
                val moved = Instant.ofEpochMilli(it.getLong(1)).atZone(was).toLocalDateTime().plus(by).let { t -> if (d.allDay) t.toLocalDate().atStartOfDay() else t }
                ops += ContentProviderOperation.newUpdate(ContentUris.withAppendedId(events, it.getLong(0)))
                    .withValue(Events.ORIGINAL_INSTANCE_TIME, moved.atZone(now).toInstant().toEpochMilli()).withValue(Events.ORIGINAL_ALL_DAY, if (d.allDay) 1 else 0).build()
            }
        }
        if (ops.isNotEmpty()) r.applyBatch(CalendarContract.AUTHORITY, ops)
    }

    fun delete(c: Context, old: Detail, at: Happening, reach: Reach): Boolean = runCatching {
        val r = c.contentResolver
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, old.id)
        when {
            // A changed day of a repeating event. Without this the old one would come back.
            old.of != null -> r.update(uri, ContentValues().apply { put(Events.STATUS, Events.STATUS_CANCELED) }, null, null) > 0
            old.repeats && reach == Reach.ONE -> {
                named(c, old)
                r.insert(ContentUris.withAppendedId(Events.CONTENT_EXCEPTION_URI, old.id), ContentValues().apply {
                    put(Events.ORIGINAL_INSTANCE_TIME, at.begin)
                    put(Events.STATUS, Events.STATUS_CANCELED)
                }) != null
            }
            old.repeats && reach == Reach.NEXT && at.begin > old.start -> stop(c, old, at.begin)
            else -> {
                r.delete(Events.CONTENT_URI, "${Events.ORIGINAL_ID}=?", arrayOf("${old.id}"))
                r.delete(uri, null, null) > 0
            }
        }
    }.getOrDefault(false)

    // ---- Calendars that are only on this phone ----

    /** Android only lets you make these when you say that you look after them yourself. */
    private fun adapter(uri: Uri, account: String): Uri = uri.buildUpon().appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(Calendars.ACCOUNT_NAME, account).appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL).build()

    fun newCalendar(c: Context, name: String, colour: Int): Boolean = runCatching {
        c.contentResolver.insert(adapter(Calendars.CONTENT_URI, PHONE), ContentValues().apply {
            put(Calendars.ACCOUNT_NAME, PHONE)
            put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(Calendars.OWNER_ACCOUNT, PHONE)
            put(Calendars.NAME, name)
            put(Calendars.CALENDAR_DISPLAY_NAME, name)
            put(Calendars.CALENDAR_COLOR, colour)
            put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER)
            put(Calendars.CALENDAR_TIME_ZONE, ZoneId.systemDefault().id)
            put(Calendars.VISIBLE, 1)
            put(Calendars.SYNC_EVENTS, 1)
        }) != null
    }.getOrDefault(false)

    /** With all its events. */
    fun removeCalendar(c: Context, cal: Cal): Boolean = runCatching {
        c.contentResolver.delete(ContentUris.withAppendedId(adapter(Calendars.CONTENT_URI, cal.account), cal.id), null, null) > 0
    }.getOrDefault(false)

    /** The first name of the app. It stays, because calendars that were made before are kept under it. */
    private const val PHONE = "Phone Kit"
}
