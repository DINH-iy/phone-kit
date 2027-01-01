package nl.phonekit

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

// The app Parking for the family uses this too, see parking-app.

private val DAY = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)
val CLOCK_24 = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
private val EXACT_12 = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

fun LocalDate.short(): String = DAY.format(this)
fun LocalDateTime.exact(clock24: Boolean): String = (if (clock24) CLOCK_24 else EXACT_12).format(this)
