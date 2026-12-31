package nl.phonekit

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.phonekit.EdgeStore.torchLevel

/** The camera light. It is only followed between [watch] and [leave], also when it is switched somewhere else. */
class Torch(private val c: Context, private val changed: (on: Boolean, free: Boolean) -> Unit) : CameraManager.TorchCallback() {
    private val cameras = c.getSystemService(CameraManager::class.java)
    private val id = runCatching {
        cameras.cameraIdList.find { cameras.getCameraCharacteristics(it)[CameraCharacteristics.FLASH_INFO_AVAILABLE] == true }
    }.getOrNull()
    /** The brightest that this light can do. 1 means that it can only be on or off. */
    private val most = id?.let { cameras.getCameraCharacteristics(it)[CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL] } ?: 1
    val hasLevels = most >= LEVELS

    /** 1 is dim, [LEVELS] is the brightest. It is the same for the button in the quick panel. */
    var level = c.torchLevel
        private set
    private var on = false

    fun watch() {
        if (id == null) changed(false, false)
        cameras.registerTorchCallback(this, null) // Tells right away whether it is on.
    }

    fun leave() = cameras.unregisterTorchCallback(this)

    fun switch() = light(!on)

    fun set(to: Int) {
        level = to.coerceIn(1, LEVELS)
        c.torchLevel = level
        light(true)
    }

    /** Can be used on any thread. [full] is as bright as it can, whatever was chosen. */
    fun light(on: Boolean, full: Boolean = false) {
        try {
            if (on && hasLevels) cameras.turnOnTorchWithStrengthLevel(id ?: return, if (full) most else strength(level))
            else cameras.setTorchMode(id ?: return, on)
        } catch (_: CameraAccessException) {
            // Another app just took the camera. onTorchModeUnavailable follows.
        } catch (_: IllegalArgumentException) {
            // The camera went away.
        }
    }

    /** The eye sees a big difference between two dim lights and a small one between two bright ones. */
    private fun strength(level: Int) = (most * (level / LEVELS.toFloat()).pow(1.6f)).roundToInt().coerceIn(1, most)

    override fun onTorchModeChanged(camera: String, enabled: Boolean) {
        if (camera != id) return
        on = enabled
        level = c.torchLevel
        if (on && hasLevels) runCatching { cameras.getTorchStrengthLevel(camera) }.onSuccess(::isNow)
        changed(on, true)
    }

    override fun onTorchStrengthLevelChanged(camera: String, new: Int) {
        if (camera != id) return
        isNow(new)
        changed(on, true)
    }

    /** Android's own torch button can be brighter or dimmer than ours. */
    private fun isNow(strength: Int) {
        level = (1..LEVELS).minBy { abs(strength(it) - strength) }
    }

    /** An app is using the camera, or the phone is too hot. */
    override fun onTorchModeUnavailable(camera: String) {
        if (camera != id) return
        on = false
        changed(false, false)
    }

    companion object {
        const val LEVELS = 5
    }
}

/** A big button in rings of dots: the more rings have a colour, the brighter the light. */
@SuppressLint("ViewConstructor")
class TorchTool(c: Context, private val kit: Kit) : Stack(c, 0f) {
    private val rings = Rings(c, kit)
    private val main = DrawingView(c, Quick.FLASHLIGHT.drawing, 46f, 1.8f, kit.text)
    private val more = DrawingView(c, "M12 3v18M3 12h18", 30f, 1.6f, kit.text)
    private val less = DrawingView(c, "M3 12h18", 30f, 1.6f, kit.text)
    private val sos = EdgeLabel(c, "SOS", 16f, 22f, 600, kit.text)
    private val torch = Torch(c, ::show)
    private val scope = MainScope()
    private var calling: Job? = null

    init {
        gravity = Gravity.CENTER_HORIZONTAL
        val top = FrameLayout(c)
        top.addView(rings)
        top.addView(main.button("Torch") { if (calling != null) stopSos() else torch.switch() }, FrameLayout.LayoutParams(px(114f), px(114f), Gravity.CENTER))
        addView(top, LayoutParams(MATCH_PARENT, px(276f)).apply { topMargin = px(78f) })
        addView(View(c), LayoutParams(0, 0, 1f))
        if (torch.hasLevels) {
            addView(more.button("Brighter") { torch.set(torch.level + 1) }, LayoutParams(px(72f), px(66f)))
            addView(less.button("Less bright") { torch.set(torch.level - 1) }, LayoutParams(px(72f), px(66f)))
        }
        addView(View(c), LayoutParams(0, 0, 1f))
        addView(sos.button { if (calling != null) stopSos() else startSos() }, LayoutParams(px(104f), px(48f)).apply { setMargins(0, px(12f), 0, px(20f)) })
        show(on = false, free = true)
    }

    private fun show(on: Boolean, free: Boolean) {
        main.isEnabled = free
        sos.isEnabled = free
        if (calling != null) {
            if (!free) stopSos()
            return
        }
        look(on)
        more.isEnabled = on && torch.level < Torch.LEVELS
        less.isEnabled = on && torch.level > 1
        rings.show(if (!on) 0 else if (torch.hasLevels) torch.level else Torch.LEVELS)
        main.stateDescription = if (!on) "Off" else if (torch.hasLevels) "On, brightness ${torch.level} of ${Torch.LEVELS}" else "On"
    }

    private fun look(on: Boolean) {
        main.shape(if (on) kit.accent else kit.onPanel, 57f)
        main.color(if (on) kit.onAccent else kit.text)
    }

    // ---- SOS ----

    /** Three short, three long, three short, and again, until you stop it or close the panel. */
    private fun startSos() {
        more.isEnabled = false
        less.isEnabled = false
        sos.shape(kit.accent, 24f).setTextColor(kit.onAccent)
        sos.stateDescription = "On"
        look(true)
        calling = scope.launch {
            var at = SystemClock.uptimeMillis()
            suspend fun wait(parts: Int) {
                at += parts * PART
                delay(at - SystemClock.uptimeMillis())
            }
            withContext(line) { torch.light(false) }
            wait(1)
            while (true) for (letter in 0..2) for (flash in 0..2) {
                rings.pulse()
                withContext(line) { torch.light(true, full = true) }
                wait(if (letter == 1) 3 else 1)
                rings.show(0)
                withContext(line) { torch.light(false) }
                wait(if (flash < 2) 1 else if (letter < 2) 3 else 7)
            }
        }
    }

    private fun stopSos() {
        calling?.cancel() ?: return
        calling = null
        // After what is still waiting in that line, so the light can't go on again.
        CoroutineScope(line).launch { torch.light(false) }
        sos.shape(kit.onPanel, 24f).setTextColor(kit.text)
        sos.stateDescription = "Off"
        show(on = false, free = main.isEnabled)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        sos.shape(kit.onPanel, 24f)
        torch.watch()
    }

    override fun onDetachedFromWindow() {
        stopSos()
        scope.cancel()
        torch.leave()
        super.onDetachedFromWindow()
    }

    private class Rings(c: Context, kit: Kit) : View(c) {
        private val dp = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 4 * dp
        }
        private val lit = kit.accent
        private val dark = Kit.fade(kit.text, .22f)
        /** The dots of every ring, around 0, 0. The sides of the panel cut off a part. */
        private val dots = listOf(95f, 105f, 114.5f, 124f, 134f).map { r ->
            val n = (2 * PI * r / 11).roundToInt()
            FloatArray(n * 2) { i ->
                val a = 2 * PI * (i / 2) / n
                (r * dp * if (i % 2 == 0) sin(a) else -cos(a)).toFloat()
            }
        }
        private var count = 0
        private var wave: ValueAnimator? = null

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        fun show(rings: Int) {
            wave?.cancel()
            wave = null
            set(rings)
        }

        /** The light goes through the rings from the inside out. */
        fun pulse() {
            show(1)
            if (!ValueAnimator.areAnimatorsEnabled()) return set(dots.size)
            wave = ValueAnimator.ofInt(1, dots.size).apply {
                duration = 130
                interpolator = null
                addUpdateListener { set(it.animatedValue as Int) }
                start()
            }
        }

        private fun set(n: Int) {
            if (n == count) return
            count = n
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.translate(width / 2f, height / 2f)
            for ((i, ring) in dots.withIndex()) {
                paint.color = if (i < count) lit else dark
                canvas.drawPoints(ring, paint)
            }
        }
    }

    private companion object {
        /** How long a short flash is, in milliseconds. */
        const val PART = 220L
        /** Switching the light can take a moment, so not where the drawing is done. And always one after the other. */
        val line = Dispatchers.IO.limitedParallelism(1)
    }
}
