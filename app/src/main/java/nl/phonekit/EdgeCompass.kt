package nl.phonekit

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A dial that turns, with the direction in the middle, and below it where you are. It points to true north when Android
 * knows about where you are, and to magnetic north otherwise. Here those are only a few degrees apart.
 */
@SuppressLint("ViewConstructor")
class CompassTool(c: Context, private val kit: Kit, private val host: EdgePanel) : SensorStack(c, 0f, Sensor.TYPE_ROTATION_VECTOR) {
    private val dial = Dial(c, kit)
    private val eight = Eight(c, kit)
    private val note = EdgeLabel(c, "", 14f, 19f, 500, kit.text)
    private val place = PlaceView(c, kit, host)
    private val quality = Stack(c, 0f)
    private val score = EdgeLabel(c, "", 22f, 30f, 600, kit.text)
    private val key = EdgeLabel(c, "Calibrate", 16f, 22f, 600, kit.text)
    private val spot = Spot(c, ::moved)

    private val turn = FloatArray(9)
    private var east = 0f
    private var north = 0f
    /** Degrees between magnetic and true north here. */
    private var declination = 0f

    /** How strong the magnetic field is, and how strong the earth's own should be here. In microtesla. */
    private var field = 0f
    private var earth = 0f
    private var accuracy = SensorManager.SENSOR_STATUS_ACCURACY_HIGH
    private var magnet = false
    private var calibrating = false

    init {
        gravity = Gravity.CENTER_HORIZONTAL
        val top = FrameLayout(c)
        top.addView(dial)
        top.addView(eight)
        addView(top, LayoutParams(MATCH_PARENT, px(304f)).apply { topMargin = px(74f) })
        val middle = FrameLayout(c)
        middle.setPadding(px(8f), 0, px(8f), 0)
        middle.minimumHeight = px(86f)
        note.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        middle.addView(note, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))
        addView(middle, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        quality.setPadding(0, px(16f), 0, 0)
        quality.put(EdgeLabel(c, "Accuracy", 13f, 18f, 500, Kit.fade(kit.text, .7f)).oneLine(142f))
        quality.put(score)
        val low = FrameLayout(c)
        low.addView(place, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))
        low.addView(quality, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))
        addView(low, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(View(c), LayoutParams(0, 0, 1f))
        addView(key.button { calibrate(!calibrating) }, LayoutParams(px(120f), px(48f)).apply { setMargins(0, px(12f), 0, px(20f)) })
        calibrate(false)
    }

    /** Android has no command for this. It measures better all by itself once the phone was turned every way. */
    private fun calibrate(on: Boolean) {
        calibrating = on
        dial.visibility = if (on) INVISIBLE else VISIBLE
        eight.visibility = if (on) VISIBLE else INVISIBLE
        place.visibility = if (on) GONE else VISIBLE
        quality.visibility = if (on) VISIBLE else GONE
        key.text = if (on) "Done" else "Calibrate"
        key.shape(if (on) kit.accent else kit.onPanel, 24f).setTextColor(if (on) kit.onAccent else kit.text)
        judge()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        sensors.registerListener(this, sensors.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD), SensorManager.SENSOR_DELAY_UI)
        spot.watch()
    }

    override fun onDetachedFromWindow() {
        spot.leave()
        super.onDetachedFromWindow()
    }

    private fun moved() {
        place.show(spot)
        val l = spot.near ?: return
        val here = GeomagneticField(l.latitude.toFloat(), l.longitude.toFloat(), l.altitude.toFloat(), System.currentTimeMillis())
        declination = here.declination
        earth = here.fieldStrength / 1000
    }

    override fun onSensorChanged(e: SensorEvent) = if (e.sensor.type == Sensor.TYPE_MAGNETIC_FIELD) measured(e) else turned(e)

    private fun measured(e: SensorEvent) {
        val (x, y, z) = e.values
        val now = sqrt(x * x + y * y + z * z)
        field = if (field == 0f) now else field + (now - field) * .1f
        accuracy = e.accuracy
        // The earth's own field is 25 to 65 everywhere. Much more or less than it should be here is a magnet or metal.
        val room = if (magnet) .25f else .35f
        magnet = if (earth > 0) abs(field - earth) > earth * room else field < 45 * (1 - room) - 8 || field > 45 * (1 + room) + 10
        judge()
    }

    /** Says what is wrong, or nothing. */
    private fun judge() {
        val good = accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_HIGH
        val fair = accuracy == SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM
        dial.sure(!magnet && (good || fair))
        write(note, when {
            magnet && calibrating -> "Too close to a magnet or metal. Move away from it, or take the case off."
            calibrating -> "Move the phone in a figure 8 until it says good."
            magnet -> "A magnet or metal is close, so this can be wrong."
            good || fair -> ""
            else -> "Not accurate now. Press Calibrate."
        })
        if (!calibrating) return
        write(score, if (magnet) "Bad" else if (good) "Good" else if (fair) "Fair" else "Low")
        score.setTextColor(if (good && !magnet) kit.accent else kit.text)
    }

    private fun write(label: EdgeLabel, words: String) {
        if (words != label.text.toString()) label.text = words
    }

    private fun turned(e: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(turn, e.values)
        // Flat on the table, the top of the screen counts. Held upright, the back of the phone does. Both point
        // the same way when you tilt the phone, so adding them up works in every position in between.
        val x = up(turn[0], turn[1]) - turn[2]
        val y = up(turn[3], turn[4]) - turn[5]
        val follow = if (east == 0f && north == 0f) 1f else .2f
        east += (x - east) * follow
        north += (y - north) * follow
        dial.turnTo((Math.toDegrees(atan2(east, north).toDouble()).toFloat() + declination + 720) % 360)
    }

    private class Dial(c: Context, private val kit: Kit) : View(c) {
        private var heading = 0f
        private var written = -1
        private var sure = true
        private val dp = resources.displayMetrics.density
        private val small = lines((0 until 360 step 2).filter { it % 30 != 0 }, 148f, 140f)
        private val big = lines((0 until 360 step 30).toList(), 148f, 136f)
        private val minor = pen(Kit.fade(kit.text, .5f), 1.2f)
        private val major = pen(kit.text, 2f)
        private val ring = pen(kit.accent, 3f)
        private val pointer = Path().apply { moveTo(-5f, -72f); lineTo(0f, -80f); lineTo(5f, -72f); close() }
        private val number = words(12f, 500, kit.text)
        private val letter = words(16f, 700, kit.text)
        private val name = words(14f, 600, kit.accent)
        private val degrees = words(34f, 400, kit.text)
        // Red for north and blue for south, as on the user's old phone.
        private val red = if (kit.dark) 0xFFFF6B5E.toInt() else 0xFFC62828.toInt()
        private val blue = if (kit.dark) 0xFF4D94FF.toInt() else 0xFF1A5FCC.toInt()

        private fun lines(at: List<Int>, from: Float, to: Float) = at.flatMap {
            val a = it * PI / 180
            listOf(from * sin(a), -from * cos(a), to * sin(a), -to * cos(a)).map(Double::toFloat)
        }.toFloatArray()

        private fun pen(c: Int, w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c
            style = Paint.Style.STROKE
            strokeWidth = w
            strokeCap = Paint.Cap.ROUND
        }

        /** Not bigger with a bigger font: it has to stay inside the dial. */
        private fun words(size: Float, weight: Int, c: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c
            textSize = size
            typeface = figtree(context, weight)
            textAlign = Paint.Align.CENTER
        }

        fun turnTo(to: Float) {
            // Only another number when it really changed, so it doesn't jump up and down between two values.
            if (written < 0 || abs((to - written + 540) % 360 - 180) > .7f) written = to.roundToInt() % 360
            if (abs(to - heading) < .1f) return
            heading = to
            invalidate()
        }

        /** Grey when it can't be trusted. */
        fun sure(now: Boolean) {
            if (now == sure) return
            sure = now
            ring.color = if (now) kit.accent else kit.quiet
            name.color = ring.color
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.translate(width / 2f, height / 2f)
            canvas.scale(dp, dp)
            canvas.save()
            canvas.rotate(-heading)
            canvas.drawLines(small, minor)
            canvas.drawLines(big, major)
            for (i in 0 until 12) {
                canvas.drawText((i * 30).toString(), 0f, -117f, number)
                if (i % 3 == 0) {
                    letter.color = if (i == 0) red else if (i == 6) blue else kit.text
                    canvas.drawText(NAMES[i / 3 * 2].first, 0f, -97f, letter)
                }
                canvas.rotate(30f)
            }
            canvas.restore()

            ring.style = Paint.Style.STROKE
            canvas.drawCircle(0f, 0f, 71f, ring)
            canvas.drawLine(0f, -72f, 0f, -91f, ring)
            ring.style = Paint.Style.FILL
            canvas.drawPath(pointer, ring)

            if (written < 0) return
            val short = NAMES[(written / 45f).roundToInt() % 8].first
            val figure = "$written°"
            val a = name.measureText(short)
            val b = degrees.measureText(figure)
            val from = -(a + 7 + b) / 2
            canvas.drawText(short, from + a / 2, 12f, name)
            canvas.drawText(figure, from + a + 7 + b / 2, 12f, degrees)
        }

        /** Only made when TalkBack asks for it, because it changes all the time. */
        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.contentDescription = if (written < 0) "Compass" else "${NAMES[(written / 45f).roundToInt() % 8].second}, $written degrees"
        }

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        }
    }

    /** Shows how to move the phone. */
    private class Eight(c: Context, kit: Kit) : View(c) {
        private val dp = resources.displayMetrics.density
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Kit.fade(kit.text, .22f)
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        private val phone = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = kit.accent }
        private val hole = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = kit.onAccent }
        private val path = Path().apply {
            for (i in 0..120) at(i * 2 * PI / 120).let { (x, y) -> if (i == 0) moveTo(x, y) else lineTo(x, y) }
        }
        private var now = .8
        private val moving = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 3200
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                now = it.animatedFraction * 2 * PI
                invalidate()
            }
        }

        private fun at(t: Double) = Pair((44 * sin(2 * t)).toFloat(), (-96 * cos(t)).toFloat())

        override fun onVisibilityAggregated(visible: Boolean) {
            super.onVisibilityAggregated(visible)
            if (!visible) moving.cancel() else if (ValueAnimator.areAnimatorsEnabled()) moving.start()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.translate(width / 2f, height / 2f)
            canvas.scale(dp, dp)
            canvas.drawPath(path, track)
            val (x, y) = at(now)
            canvas.translate(x, y)
            canvas.rotate((40 * sin(now)).toFloat())
            canvas.drawRoundRect(-13f, -25f, 13f, 25f, 6f, 6f, phone)
            canvas.drawCircle(0f, -19f, 1.8f, hole)
        }
    }

    companion object {
        val NAMES = listOf(
            "N" to "North", "NE" to "North-east", "E" to "East", "SE" to "South-east",
            "S" to "South", "SW" to "South-west", "W" to "West", "NW" to "North-west",
        )
    }
}

/** The name of the place and where that is. A tap copies it. */
@SuppressLint("ViewConstructor")
private class PlaceView(c: Context, private val kit: Kit, private val host: EdgePanel) : Stack(c, 0f) {
    private val name = EdgeLabel(c, "", 20f, 28f, 600, kit.text)
    private val north = EdgeLabel(c, "", 14f, 21f, 400, kit.text)
    private val east = EdgeLabel(c, "", 14f, 21f, 400, kit.text)
    private val where = Stack(c, 0f)
    private val ask = EdgeLabel(c, "", 15f, 20f, 600, kit.text)
    private var copy = ""

    init {
        setPadding(px(8f), 0, px(8f), 0)
        where.setPadding(0, px(4f), 0, px(4f))
        where.addView(DrawingView(c, PIN, 24f, 1.7f, kit.text), px(24f), px(30f))
        for (l in listOf(name, north, east)) where.addView(l, MATCH_PARENT, WRAP_CONTENT)
        addView(where.button { copy() }, MATCH_PARENT, WRAP_CONTENT)
        ask.setPadding(px(16f), px(8f), px(16f), px(8f))
        ask.minHeight = px(48f)
        addView(ask.shape(kit.onPanel, 24f), LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = px(6f) })
    }

    fun show(s: Spot) {
        val l = s.at
        where.visibility = if (l == null && s.allowed) GONE else if (l == null) GONE else VISIBLE
        if (l != null) {
            write(name, s.name, 20f)
            write(north, "Lat. " + degrees(l.latitude, 'N', 'S', s.exact), 14f)
            write(east, "Lon. " + degrees(l.longitude, 'E', 'W', s.exact), 14f)
            copy = String.format(Locale.US, if (s.exact) "%.5f, %.5f" else "%.2f, %.2f", l.latitude, l.longitude)
            where.contentDescription = "${s.name}, ${north.text}, ${east.text}. Copy"
        }
        val (words, press) = when {
            s.allowed && s.off -> "Location is off" to host::placeSettings
            !s.allowed -> "Show my place" to host::askPlace
            !s.exact -> "Show exact place" to host::askPlace
            l == null -> "Looking for your place" to null
            else -> "" to null
        }
        ask.visibility = if (words.isEmpty()) GONE else VISIBLE
        write(ask, words, 15f)
        if (press != null) ask.button { press() } else ask.isClickable = false
        ask.background?.alpha = if (press != null) 255 else 0
    }

    private fun write(label: EdgeLabel, words: String, size: Float) {
        if (words == label.text.toString()) return
        label.text = words
        label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, size)
        label.oneLine(if (label === ask) 110f else 142f)
    }

    /** Android shows by itself that something was copied. */
    private fun copy() = context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Place", copy))

    /** In degrees, minutes and seconds. Without seconds when it is only [exact] to a few kilometres. */
    private fun degrees(v: Double, plus: Char, minus: Char, exact: Boolean): String {
        val side = if (v < 0) minus else plus
        if (!exact) return (abs(v) * 60).roundToInt().let { "%d°%02d' %c".format(Locale.US, it / 60, it % 60, side) }
        return (abs(v) * 3600).roundToInt().let { "%d°%02d'%02d\" %c".format(Locale.US, it / 3600, it / 60 % 60, it % 60, side) }
    }

    private companion object {
        const val PIN = "M12 21c4.300-4.400 6.500-7.800 6.500-10.700a6.500 6.500 0 0 0-13 0c0 2.900 2.200 6.300 6.500 10.700zM12 7.800a2.500 2.500 0 1 0 0 5a2.500 2.500 0 1 0 0-5z"
    }
}

/** Where the phone is. It is only followed between [watch] and [leave], and it never leaves the phone from here. */
private class Spot(private val c: Context, private val changed: () -> Unit) : LocationListener {
    private val places = c.getSystemService(LocationManager::class.java)
    private var scope: CoroutineScope? = null

    /** Where you are now. Null as long as that isn't known. */
    var at: Location? = null
        private set
    /** Also when it is from a while ago: good enough for how the earth's magnetic field is here. */
    var near: Location? = null
        private set
    var name = ""
        private set
    private var named: Location? = null

    val exact get() = c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val allowed get() = WeatherBox.allowed(c)
    val off get() = !places.isLocationEnabled

    @SuppressLint("MissingPermission")
    fun watch() {
        val by = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER).find { places.hasProvider(it) }
        if (allowed && !off && by != null) {
            scope = MainScope()
            val quality = if (exact) LocationRequest.QUALITY_HIGH_ACCURACY else LocationRequest.QUALITY_LOW_POWER
            places.requestLocationUpdates(by, LocationRequest.Builder(5000).setQuality(quality).build(), c.mainExecutor, this)
            places.getLastKnownLocation(by)?.let {
                near = it
                if (SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < 60_000_000_000) return onLocationChanged(it)
            }
        }
        changed()
    }

    fun leave() {
        places.removeUpdates(this)
        scope?.cancel()
        scope = null
    }

    override fun onLocationChanged(l: Location) {
        near = l
        val last = named
        if (last != null && last.distanceTo(l) < 300) {
            at = l
            return changed()
        }
        named = l
        scope?.launch {
            name = withContext(Dispatchers.IO) { WeatherBox.nameOf(c, l.latitude, l.longitude) }
            at = l
            changed()
        }
    }

    override fun onProviderDisabled(provider: String) = changed()
    override fun onProviderEnabled(provider: String) = changed()
}

/** Invisible. Only there because Android wants to ask for your location from a screen, not from the side panel. */
class PlaceActivity : Activity() {
    private var asked = 0L

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        asked = SystemClock.uptimeMillis()
        if (state == null) requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1)
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<String>, answers: IntArray) {
        finish()
        val yes = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        // After saying no twice Android doesn't ask any more. Then only the settings can change it.
        if (!yes && SystemClock.uptimeMillis() - asked < 400)
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        else EdgePanel.current?.open(Pane.TOOLS)
    }
}
