package nl.phonekit

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

enum class Often(val word: String, val label: String) {
    DAILY("day", "Every day"), WEEKLY("week", "Every week"), MONTHLY("month", "Every month"), YEARLY("year", "Every year")
}

/**
 * How an event repeats. In the calendar storage it is one line of text, like FREQ=WEEKLY;BYDAY=MO. [rest] is what Phone
 * Kit doesn't know, for example "the second Tuesday". That stays as it is until you choose something else.
 */
data class Rule(
    val often: Often, val every: Int = 1, /** Only for weeks. */ val days: Set<DayOfWeek> = emptySet(),
    val until: LocalDate? = null, val times: Int? = null, val rest: String = "",
) {
    /** It has something that Phone Kit can't show. */
    val special get() = rest.split(';').any { it.isNotEmpty() && !it.startsWith("WKST") }

    fun words(): String {
        val on = if (days.isEmpty()) "" else " on " + days.sorted().joinToString { it.getDisplayName(TextStyle.SHORT, Locale.ENGLISH) }
        val ends = until?.let { ", until ${it.dayMonth()}" } ?: times?.let { if (it == 1) ", once" else ", $it times" }.orEmpty()
        return (if (every == 1) often.label else "Every $every ${often.word}s") + on + (if (special) " on special days" else "") + ends
    }

    /** As the calendar storage wants it. */
    fun write(allDay: Boolean): String = listOfNotNull(
        "FREQ=$often",
        if (every > 1) "INTERVAL=$every" else null,
        if (days.isNotEmpty()) "BYDAY=" + days.sorted().joinToString(",") { it.name.take(2) } else null,
        until?.let { "UNTIL=" + if (allDay) DATE.format(it) else MOMENT.format(it.plusDays(1).atStartOfDay(ZoneId.systemDefault()).minusSeconds(1).withZoneSameInstant(ZoneOffset.UTC)) },
        times?.let { "COUNT=$it" },
        rest.ifEmpty { null },
    ).joinToString(";")

    /** For an event that starts on [now] instead of [old]. */
    fun moved(old: LocalDate, now: LocalDate) = if (old == now) this else copy(
        days = if (days == setOf(old.dayOfWeek)) setOf(now.dayOfWeek) else days,
        rest = "",
    )

    companion object {
        private val DATE = DateTimeFormatter.ofPattern("yyyyMMdd")
        private val MOMENT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")

        /** Null when there is no rule that starts this way. [start] is the first day. */
        fun read(line: String?, start: LocalDate): Rule? {
            val parts = line.orEmpty().removePrefix("RRULE:").split(';').filter { '=' in it }.associate { it.substringBefore('=').uppercase() to it.substringAfter('=') }
            val often = Often.entries.find { it.name == parts["FREQ"] } ?: return null
            val rest = parts.toMutableMap()
            fun take(name: String) = rest.remove(name)
            take("FREQ")
            val every = take("INTERVAL")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            val until = take("UNTIL")?.let { u ->
                runCatching {
                    if (u.length == 8) LocalDate.parse(u, DATE)
                    else Instant.from(MOMENT.withZone(ZoneOffset.UTC).parse(u.removeSuffix("Z") + "Z")).atZone(ZoneId.systemDefault()).toLocalDate()
                }.getOrNull()
            }
            val times = take("COUNT")?.toIntOrNull()
            // Only matters for "every 2 weeks on more than one day". Then it goes back in the way it was.
            val from = take("WKST")
            val days = if (often != Often.WEEKLY) emptySet() else parts["BYDAY"].orEmpty().split(',').mapNotNull { d -> DayOfWeek.entries.find { it.name.take(2) == d } }.toSet()
            if (often == Often.WEEKLY) take("BYDAY")
            // The day of the first one, which it would do anyway.
            if (parts["BYMONTHDAY"] == start.dayOfMonth.toString()) take("BYMONTHDAY")
            if (often == Often.YEARLY && parts["BYMONTH"] == start.monthValue.toString() && "BYDAY" !in parts) take("BYMONTH")
            if (from != null && (every > 1 && days.size > 1)) return Rule(often, every, days, until, times, (rest + ("WKST" to from)).entries.joinToString(";") { "${it.key}=${it.value}" })
            return Rule(often, every, days, until, times, rest.entries.joinToString(";") { "${it.key}=${it.value}" })
        }

        /** The same rule, but it stops before [at], in milliseconds. */
        fun stop(line: String, at: Long, allDay: Boolean): String {
            val last = Instant.ofEpochMilli(at).atZone(ZoneOffset.UTC).minusSeconds(1)
            return line.split(';').filter { !it.startsWith("UNTIL=") && !it.startsWith("COUNT=") }.joinToString(";") + ";UNTIL=" + (if (allDay) DATE else MOMENT).format(last)
        }

        fun count(line: String) = line.split(';').find { it.startsWith("COUNT=") }?.substringAfter('=')?.toIntOrNull()
    }
}
