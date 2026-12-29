package nl.phonekit

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.util.TypedValue
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.core.graphics.PathParser
import nl.phonekit.EdgeStore.inches
import nl.phonekit.EdgeStore.pixelsPerCm
import nl.phonekit.EdgeStore.tally
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

// The tools in the side panel. Each one only uses its sensor or the camera light while it is on the screen.

/** Follows one sensor while this view is on the screen. */
@SuppressLint("ViewConstructor")
abstract class SensorStack(c: Context, gap: Float, private val type: Int) : Stack(c, gap), SensorEventListener {
    private val sensors = c.getSystemService(SensorManager::class.java)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        sensors.registerListener(this, sensors.getDefaultSensor(type), SensorManager.SENSOR_DELAY_GAME)
    }

    override fun onDetachedFromWindow() {
        sensors.unregisterListener(this)
        super.onDetachedFromWindow()
    }

    override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit

    /** From a value for each side of the phone to the one that points up on the screen. */
    protected fun up(x: Float, y: Float) = when (display?.rotation) {
        Surface.ROTATION_90 -> x
        Surface.ROTATION_180 -> -y
        Surface.ROTATION_270 -> -x
        else -> y
    }
}

/** Shows magnetic north. True north can be a few degrees off, and finding it would need your location. */
@SuppressLint("ViewConstructor")
class CompassTool(c: Context, private val kit: Kit) : SensorStack(c, 20f, Sensor.TYPE_ROTATION_VECTOR) {
    private val dial = Dial(c, kit).apply { contentDescription = "Compass dial" }
    private val degrees = EdgeLabel(c, "", 34f, 42f, 400, kit.text)
    private val direction = EdgeLabel(c, "", 17f, 22f, 400, kit.quiet)
    private val turn = FloatArray(9)
    private var east = 0f
    private var north = 0f
    private var written = -1

    init {
        put(dial, px(136f), px(136f))
        put(degrees)
        put(direction, MATCH_PARENT)
    }

    override fun onSensorChanged(e: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(turn, e.values)
        // Flat on the table, the top of the screen counts. Held upright, the back of the phone does. Both point
        // the same way when you tilt the phone, so adding them up works in every position in between.
        val x = up(turn[0], turn[1]) - turn[2]
        val y = up(turn[3], turn[4]) - turn[5]
        val first = east == 0f && north == 0f
        val follow = if (first) 1f else .2f
        east += (x - east) * follow
        north += (y - north) * follow
        val heading = (Math.toDegrees(atan2(east, north).toDouble()).toFloat() + 360) % 360
        dial.turnTo(heading)
        val weak = e.accuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW
        // Only writes when it really changed, so the number doesn't jump up and down between two values.
        val off = abs((heading - written + 540) % 360 - 180)
        if (first || off > .7f) {
            written = heading.roundToInt() % 360
            degrees.text = "$written°"
        }
        val words = if (weak) "Move the phone in a figure 8" else NAMES[(written / 45f).roundToInt() % 8]
        if (words != direction.text) direction.text = words
    }

    private class Dial(c: Context, kit: Kit) : View(c) {
        private var heading = 0f
        private val dp = resources.displayMetrics.density
        private val main = pen(kit.text, 2.5f)
        private val minor = pen(kit.quiet, 2f)
        private val tip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = kit.accent }
        private val tail = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Kit.fade(kit.quiet, .5f) }
        private val quarters = path("M68 6v12M68 118v12M6 68h12M118 68h12")
        private val between = path(
            "M37 14.3l4 7M14.3 37l7 4M14.3 99l7-4M37 121.7l4-7M99 121.7l-4-7M121.7 99l-7-4M121.7 37l-7 4M99 14.3l-4 7"
        )
        private val toNorth = path("M68 26l13 42H55z")
        private val toSouth = path("M68 110l13-42H55z")

        private fun path(d: String) = PathParser.createPathFromPathData(d)
        private fun pen(c: Int, w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c
            style = Paint.Style.STROKE
            strokeWidth = w
            strokeCap = Paint.Cap.ROUND
        }

        fun turnTo(degrees: Float) {
            if (abs(degrees - heading) < .1f) return
            heading = degrees
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.scale(dp, dp)
            canvas.rotate(-heading, 68f, 68f)
            canvas.drawPath(quarters, main)
            canvas.drawPath(between, minor)
            canvas.drawPath(toNorth, tip)
            canvas.drawPath(toSouth, tail)
        }
    }

    private companion object {
        val NAMES = listOf("North", "North-east", "East", "South-east", "South", "South-west", "West", "North-west")
    }
}

/** How far the long side of the phone is from level. The bubble goes to the higher end. */
@SuppressLint("ViewConstructor")
class LevelTool(c: Context, kit: Kit, room: Int) : SensorStack(c, 24f, Sensor.TYPE_GRAVITY) {
    private val tube = Tube(c, kit)
    private val degrees = EdgeLabel(c, "", 34f, 42f, 400, kit.text)
    private var angle = Float.NaN
    private var written = Float.NaN

    init {
        put(tube, px(60f), minOf(px(420f), room - px(170f)))
        put(degrees)
    }

    override fun onSensorChanged(e: SensorEvent) {
        val (x, y, z) = e.values
        val size = sqrt(x * x + y * y + z * z)
        if (size == 0f) return
        val now = Math.toDegrees(asin((up(x, y) / size).coerceIn(-1f, 1f)).toDouble()).toFloat()
        angle = if (angle.isNaN()) now else angle + (now - angle) * .15f
        tube.show(angle)
        if (written.isNaN() || abs(angle - written) > .07f) {
            written = (angle * 10).roundToInt() / 10f
            degrees.text = "${abs(written)}°"
        }
    }

    private class Tube(c: Context, private val kit: Kit) : View(c) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var at = 0f

        fun show(angle: Float) {
            // 10 dp for every degree, so the bubble touches a line when it is one degree off.
            val to = angle * px(10f)
            if (abs(to - at) < .5f) return
            at = to
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val middle = height / 2f
            paint.color = kit.onPanel
            canvas.drawRoundRect(0f, 0f, w, height.toFloat(), w / 2, w / 2, paint)
            paint.color = kit.text
            val line = px(2f)
            val gap = px(32f)
            canvas.drawRect(0f, middle - gap - line, w, middle - gap, paint)
            canvas.drawRect(0f, middle + gap, w, middle + gap + line, paint)
            paint.color = kit.accent
            val most = middle - w / 2
            canvas.drawCircle(w / 2, middle - at.coerceIn(-most, most), px(23f).toFloat(), paint)
        }
    }
}

/** The camera light. It is only followed between [watch] and [leave], also when it is switched somewhere else. */
class Torch(c: Context, private val changed: (on: Boolean, free: Boolean) -> Unit) : CameraManager.TorchCallback() {
    private val cameras = c.getSystemService(CameraManager::class.java)
    private val id = runCatching {
        cameras.cameraIdList.find { cameras.getCameraCharacteristics(it)[CameraCharacteristics.FLASH_INFO_AVAILABLE] == true }
    }.getOrNull()
    private var on = false

    fun watch() {
        if (id == null) changed(false, false)
        cameras.registerTorchCallback(this, null) // Tells right away whether it is on.
    }

    fun leave() = cameras.unregisterTorchCallback(this)

    fun switch() {
        try {
            cameras.setTorchMode(id ?: return, !on)
        } catch (_: CameraAccessException) {
            // Another app just took the camera. onTorchModeUnavailable follows.
        }
    }

    override fun onTorchModeChanged(camera: String, enabled: Boolean) {
        if (camera != id) return
        on = enabled
        changed(on, true)
    }

    /** An app is using the camera, or the phone is too hot. */
    override fun onTorchModeUnavailable(camera: String) {
        if (camera != id) return
        on = false
        changed(false, false)
    }
}

@SuppressLint("ViewConstructor")
class TorchTool(c: Context, private val kit: Kit) : Stack(c, 20f) {
    private val drawing = DrawingView(c, "M12 4v8M7 6.5a8 8 0 1 0 10 0", 44f, 2.2f, kit.text)
    private val words = EdgeLabel(c, "Off", 19f, 24f, 500, kit.text)
    private val torch = Torch(c, ::show)

    init {
        put(drawing.button("Torch") { torch.switch() }, px(126f), px(200f))
        put(words)
        words.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        show(on = false, free = true)
    }

    private fun show(on: Boolean, free: Boolean) {
        drawing.shape(if (on) kit.accent else kit.onPanel, 63f)
        drawing.color(if (on) kit.onAccent else kit.text)
        drawing.isEnabled = free
        words.text = if (on) "On" else "Off"
        drawing.stateDescription = words.text
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        torch.watch()
    }

    override fun onDetachedFromWindow() {
        torch.leave()
        super.onDetachedFromWindow()
    }
}

@SuppressLint("ViewConstructor")
class CounterTool(c: Context, kit: Kit) : Stack(c, 14f) {
    private val number = EdgeLabel(c, "", 60f, 90f, 400, kit.text)

    init {
        setPadding(px(16f), 0, px(16f), 0)
        number.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        number.maxLines = 1
        // Big numbers get smaller, so they always fit.
        number.setAutoSizeTextTypeUniformWithConfiguration(16, 60, 2, TypedValue.COMPLEX_UNIT_SP)
        put(number, MATCH_PARENT, px(90f))
        put(DrawingView(c, "M12 4v16M4 12h16", 40f, 2f, kit.onAccent).shape(kit.accent, 40f).button("Add one") { set(context.tally + 1) }, px(126f), px(126f))
        put(DrawingView(c, "M5 12h14", 26f, 2f, kit.text).shape(kit.onPanel, 28f).button("Take one off") { set(context.tally - 1) }, MATCH_PARENT, px(56f))
        put(EdgeLabel(c, "Reset", 16f, 22f, 600, kit.text).shape(kit.onPanel, 28f).button { set(0) }, MATCH_PARENT, px(56f))
        number.text = context.tally.toString()
    }

    private fun set(n: Int) {
        context.tally = maxOf(0, n)
        number.text = context.tally.toString()
    }
}

/** The ruler runs along the edge of the screen, so you can lay something against it. */
@SuppressLint("ViewConstructor")
class RulerTool(c: Context, private val kit: Kit, private val right: Boolean, calibrate: () -> Unit) : FrameLayout(c) {
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    init {
        setWillNotDraw(false)
        val cm = TurnedWords(c, "cm", 15f, 600, kit.text)
        val inch = TurnedWords(c, "inch", 15f, 600, kit.text)
        fun choose(inches: Boolean) {
            context.inches = inches
            for (key in listOf(cm, inch)) {
                val on = (key == inch) == inches
                key.isSelected = on
                key.shape(if (on) kit.accent else 0, 24f).color(if (on) kit.onAccent else kit.text)
            }
            invalidate()
        }
        choose(c.inches)
        val units = Stack(c, 0f).shape(kit.onPanel, 24f)
        units.put(cm.button("Centimetres") { choose(false) }, px(48f), px(56f))
        units.put(inch.button("Inches") { choose(true) }, px(48f), px(56f))
        val keys = Stack(c, 14f)
        keys.put(units)
        keys.put(TurnedWords(c, "Calibrate", 15f, 600, kit.text).shape(kit.onPanel, 24f).button("Calibrate") { calibrate() }, px(48f), px(112f))
        addView(keys, LayoutParams(px(48f), LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or if (right) Gravity.LEFT else Gravity.RIGHT).apply {
            setMargins(px(16f), 0, px(16f), px(20f))
        })
    }

    override fun onDraw(canvas: Canvas) {
        val inches = context.inches
        val parts = if (inches) 16 else 10
        val step = context.pixelsPerCm * (if (inches) 2.54f else 1f) / parts
        paint.typeface = figtree(context, 500)
        paint.textSize = 19 * dp // Not bigger with a bigger font: the numbers have to stay between the marks.
        var i = 0
        while (64 * dp + i * step <= height - 16 * dp) {
            val y = 64 * dp + i * step
            val whole = i % parts == 0
            val half = i % (parts / 2) == 0
            val number = i / parts
            val special = whole && number > 0 && number % (if (inches) 1 else 5) == 0
            paint.color = if (special) kit.accent else if (whole || half) kit.text else kit.quiet
            paint.strokeWidth = dp * if (special) 2.5f else if (whole || half) 2f else 1f
            val long = dp * if (whole) 24 else if (half) 16 else 11
            canvas.drawLine(if (right) width - long else 0f, y, if (right) width.toFloat() else long, y, paint)
            if (whole) canvas.turned(number.toString(), if (right) width - 50 * dp else 50 * dp, y, paint)
            i++
        }
    }
}
