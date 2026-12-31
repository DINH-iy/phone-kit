package nl.phonekit

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Where the moon is, worked out on the phone: the weather service doesn't tell. The short formulas are from Montenbruck and
 * Pfleger, "Astronomy on the Personal Computer". Rise and set come out within a minute or two.
 */
object Moon {
    /** How far the moon is on its way around: 0 is new, 90 first quarter, 180 full, 270 last quarter. */
    fun phase(at: LocalDateTime, offset: ZoneOffset) = look(at.toEpochSecond(offset)).phase

    fun name(phase: Double) = when {
        phase < 6 || phase > 354 -> "New moon"
        phase < 84 -> "Waxing crescent"
        phase < 96 -> "First quarter"
        phase < 174 -> "Waxing gibbous"
        phase < 186 -> "Full moon"
        phase < 264 -> "Waning gibbous"
        phase < 276 -> "Last quarter"
        else -> "Waning crescent"
    }

    /** The first time from the start of [day] that it comes up, or goes down. Some days it doesn't, then it is the day after. */
    fun next(day: LocalDate, offset: ZoneOffset, lat: Double, lon: Double, up: Boolean): LocalDateTime? {
        val start = day.atStartOfDay()
        val from = start.toEpochSecond(offset)
        var before = height(from, lat, lon) - EDGE
        for (i in 1..2 * 24 * 3600 / STEP) {
            val now = height(from + i * STEP, lat, lon) - EDGE
            if ((before < 0) != (now < 0) && up == now >= 0) return start.plusSeconds(((i - 1 + before / (before - now)) * STEP).toLong() + 30)
            before = now
        }
        return null
    }

    /** All in turns of the circle, except [phase]. */
    private class Place(val lon: Double, val lat: Double, val phase: Double)

    private fun look(seconds: Long): Place {
        val t = (days(seconds)) / 36525
        val mean = part(.606433 + 1336.855225 * t)
        val l = TURN * part(.374897 + 1325.552410 * t)
        val s = TURN * part(.993133 + 99.997361 * t)
        val d = TURN * part(.827361 + 1236.853086 * t)
        val f = TURN * part(.259086 + 1342.227825 * t)
        val off = 22640 * sin(l) - 4586 * sin(l - 2 * d) + 2370 * sin(2 * d) + 769 * sin(2 * l) - 668 * sin(s) - 412 * sin(2 * f) -
            212 * sin(2 * l - 2 * d) - 206 * sin(l + s - 2 * d) + 192 * sin(l + 2 * d) - 165 * sin(s - 2 * d) - 125 * sin(d) -
            110 * sin(l + s) + 148 * sin(l - s) - 55 * sin(2 * f - 2 * d)
        val b = f + (off + 412 * sin(2 * f) + 541 * sin(s)) / SECONDS
        val h = f - 2 * d
        val n = -526 * sin(h) + 44 * sin(l + h) - 31 * sin(h - l) - 23 * sin(s + h) + 11 * sin(h - s) - 25 * sin(f - 2 * l) + 21 * sin(f - l)
        val lon = part(mean + off / 1296e3)
        val sun = part(.7859453 + s / TURN + (6191.2 * t + 6893 * sin(s) + 72 * sin(2 * s)) / 1296e3)
        return Place(lon, (18520 * sin(b) + n) / SECONDS / TURN, part(lon - sun) * 360)
    }

    /** How high it is above the horizon, in degrees. */
    private fun height(seconds: Long, lat: Double, lon: Double): Double {
        val moon = look(seconds)
        val x = cos(moon.lat * TURN) * cos(moon.lon * TURN)
        val y = cos(moon.lat * TURN) * sin(moon.lon * TURN)
        val z = sin(moon.lat * TURN)
        val tilt = Math.toRadians(23.43929111 - .0130042 * days(seconds) / 36525)
        val east = cos(tilt) * y - sin(tilt) * z
        val north = asin(sin(tilt) * y + cos(tilt) * z)
        val turned = Math.toRadians(280.46061837 + 360.98564736629 * days(seconds) + lon)
        val here = Math.toRadians(lat)
        return Math.toDegrees(asin(sin(here) * sin(north) + cos(here) * cos(north) * cos(turned - atan2(east, x))))
    }

    /** Since noon on 1 January 2000. */
    private fun days(seconds: Long) = seconds / 86400.0 + 40587 - 51544.5
    private fun part(v: Double) = v - floor(v)

    private const val TURN = 2 * PI
    private const val SECONDS = 206264.8
    private const val STEP = 600L
    /** It is up when its top edge is seen, with the bending of light by the air. */
    private const val EDGE = 8 / 60.0
}
