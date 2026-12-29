package nl.phonekit

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Region
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.hardware.display.DisplayManager
import android.os.Binder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.SurfaceControl
import android.view.SurfaceControlViewHost
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import java.io.FileDescriptor
import java.io.PrintWriter
import kotlin.math.roundToInt

/**
 * Our own Clear all button in Google's recent apps. A tap on it presses Google's Clear all, which is hidden at the
 * far end. That needs the right to read the screen, so this is a separate service that is off until the user
 * switches it on. How little it uses that right:
 * - Android only tells it the names of the launcher's screens, nothing about other apps.
 * - It reads nothing until the button is tapped. [pressGoogles] is the only place that reads.
 * - There it looks up one button by its id, in the one window our button hangs on. Nothing is kept or logged.
 */
class ClearAllService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())

    /** One button, used again every time: Android remembers every new one until the service stops. */
    private var button: SurfaceControlViewHost? = null
    private var surface: SurfaceControl? = null
    private var made = emptyList<Any>()
    private var window = NONE

    /** Recent apps is a screen of its own, that turns with the phone. Not so while Google's home screen is in use. */
    private var turns = false
    private var waitUntil = 0L
    private var tapped = 0L
    private var lastTap = "none"

    override fun onServiceConnected() {
        if (running === this) return
        setCacheEnabled(false)
        registerReceiver(homePressed, IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS), Context.RECEIVER_NOT_EXPORTED)
        running = this
        current() // Making it takes a moment, and then the first time it would come too late.
    }

    override fun onDestroy() {
        if (running === this) {
            running = null
            unregisterReceiver(homePressed)
        }
        hide()
        throwAway()
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    /** Only the name of the screen is used, never the content that belongs to the event. */
    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (e.packageName != LAUNCHER || e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        fun change(type: Int) = e.contentChangeTypes and type != 0
        val now = SystemClock.uptimeMillis()
        if (e.text.firstOrNull()?.toString() != recentsName()) {
            // Google's "Choose another app" for split screen needs the same place. It says Recent apps again right after.
            // Google's home screen often doesn't tell us about it, and then our button stays over part of that text.
            if (e.windowId == window && change(AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED)) waitUntil = now + 1000
            hide()
        } else if (change(AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_DISAPPEARED)) {
            hide()
        } else if (now >= waitUntil) {
            turns = e.className == "com.android.quickstep.RecentsActivity"
            show(e.windowId)
        }
    }

    /** Google's home screen says that recent apps closes when it is already gone, so there this is the first sign. */
    private val homePressed = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (turns || window == NONE || i.getStringExtra("reason") != "homekey") return
            takeOff()
            handler.postDelayed(stillOpen, 1000)
        }
    }

    /** Google ignores the home button while recent apps is still opening. */
    private val stillOpen = Runnable { if (window != NONE) show(window) }

    /** Dark or light mode, theme colour, text size and turning the phone. */
    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        if (window != NONE) show(window) else current()
    }

    /** What Google calls this screen, in the language of the phone. Unknown means the button never shows. */
    private fun recentsName(): String? = runCatching {
        val r = packageManager.getResourcesForApplication(LAUNCHER)
        r.getString(r.getIdentifier("accessibility_recent_apps", "string", LAUNCHER))
    }.getOrNull()

    // ---- The button ----

    /** Hangs the button on the recent apps window itself, so Android moves, covers and removes it with that window. */
    private fun show(id: Int) {
        if (id == NONE) return
        handler.removeCallbacks(stillOpen)
        if (id != window) stopTap()
        window = id
        val view = current().view as ClearAllButton
        val s = surface ?: return
        val (x, y) = place(view) ?: return takeOff()
        SurfaceControl.Transaction().use { it.setPosition(s, x, y).setLayer(s, 1).setVisibility(s, true).apply() }
        attachAccessibilityOverlayToWindow(id, s)
    }

    private fun hide() {
        stopTap()
        handler.removeCallbacks(stillOpen)
        window = NONE
        takeOff()
    }

    private fun takeOff() {
        val s = surface ?: return
        SurfaceControl.Transaction().use { it.reparent(s, null).apply() }
    }

    /** Only a different colour or size needs a new button. */
    private fun current(): SurfaceControlViewHost {
        val kit = Kit(this)
        val now = resources.configuration.run { listOf(kit.accent, kit.onAccent, densityDpi, fontScale) }
        button?.let { if (made == now) return it }
        throwAway()
        made = now
        return build(kit).also {
            button = it
            surface = it.surfacePackage?.surfaceControl
        }
    }

    private fun throwAway() {
        takeOff()
        button?.release()
        surface?.release()
        button = null
        surface = null
    }

    private fun build(kit: Kit): SurfaceControlViewHost {
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val context = createDisplayContext(display)
            .createWindowContext(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
        val view = ClearAllButton(context, kit, ::tap)
        view.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        return SurfaceControlViewHost(context, display, Binder()).apply {
            // Not focusable, otherwise it takes the keyboard focus away from Google's screen.
            setView(view, SurfaceControlViewHost.LayoutParams(view.measuredWidth, view.measuredHeight, false))
        }
    }

    /**
     * Above the lines in the middle, or next to them in the bottom corner when they are at the side. Whole pixels.
     * Null when there is no right place: over a sideways app, Google's home screen shows recent apps in an upright
     * window that it turns by itself, and a button in there would end up lying on its side somewhere else.
     */
    private fun place(v: ClearAllButton): Pair<Float, Float>? {
        val m = getSystemService(WindowManager::class.java).maximumWindowMetrics
        if (m.bounds.width() > m.bounds.height() && !turns) return null
        val bar = m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())
        val side = v.dp(16f)
        val w = v.measuredWidth - 2 * v.room
        val x = when {
            bar.right > 0 -> m.bounds.width() - bar.right - side - w
            bar.left > 0 -> bar.left + side
            else -> (m.bounds.width() - w) / 2
        }
        val y = m.bounds.height() - bar.bottom - v.dp(15f) - (v.measuredHeight - 2 * v.room)
        return (x - v.room).toFloat() to (y - v.room).toFloat()
    }

    // ---- The tap ----

    private fun tap() {
        if (tapped != 0L) return
        tapped = SystemClock.uptimeMillis()
        listWindows(true)
        press.run()
    }

    /** Google's button can still be getting ready when recents has only just opened, so try for a moment. */
    private val press = object : Runnable {
        override fun run() {
            val done = pressGoogles()
            val time = SystemClock.uptimeMillis() - tapped
            if (!done && time < PATIENCE) {
                handler.postDelayed(this, 16)
                return
            }
            lastTap = "${if (done) "pressed" else "not found"} after $time ms"
            hide()
        }
    }

    private fun stopTap() {
        if (tapped == 0L) return
        tapped = 0
        handler.removeCallbacks(press)
        listWindows(false)
    }

    /** Android only gives the list of windows, needed to find recent apps again, while this is on. */
    private fun listWindows(on: Boolean) {
        val flag = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        serviceInfo = serviceInfo?.apply { flags = if (on) flags or flag else flags and flag.inv() } ?: return
    }

    /**
     * The only place that reads from the screen, and only during a tap. [window] was named by Google's launcher
     * itself, and that is checked once more before looking for the button.
     */
    private fun pressGoogles(): Boolean {
        if (tapped == 0L || window == NONE) return false
        val root = windows.find { it.id == window }?.getRoot(0) ?: return false
        if (root.packageName != LAUNCHER) return false
        val clear = root.findAccessibilityNodeInfosByViewId("$LAUNCHER:id/clear_all").firstOrNull() ?: return false
        if (!clear.isClickable) {
            clear.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
            clear.refresh()
        }
        return clear.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    /** For checking from the computer: adb shell dumpsys activity service nl.phonekit/.ClearAllService */
    override fun dump(fd: FileDescriptor?, out: PrintWriter, args: Array<out String>?) {
        out.println("window=$window button=${button != null} tapping=${tapped != 0L} flags=${serviceInfo?.flags} lastTap=$lastTap")
    }

    companion object {
        private const val LAUNCHER = "com.google.android.apps.nexuslauncher"
        private const val NONE = -1
        private const val PATIENCE = 1200L
        private var running: ClearAllService? = null

        /** Switches itself off in Android's settings. False when it is not running. */
        fun stop(): Boolean = running?.let { it.disableSelf(); true } ?: false
    }
}

/** The button from the design, with [room] around it for its shadow. */
@SuppressLint("ViewConstructor", "SetTextI18n")
private class ClearAllButton(context: Context, kit: Kit, press: () -> Unit) : FrameLayout(context) {
    val room = dp(20f)
    private val round = dp(28f).toFloat()
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = kit.accent
        setShadowLayer(dp(14f).toFloat(), 0f, dp(4f).toFloat(), Kit.fade(0xFF000000.toInt(), .35f))
    }
    private val label = object : TextView(context) {
        override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
    }

    init {
        setWillNotDraw(false)
        setPadding(room, room, room, room)
        clipToPadding = false
        label.text = "Clear all"
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        label.setTextColor(kit.onAccent)
        label.typeface = semiBold(context)
        label.gravity = Gravity.CENTER
        label.minHeight = dp(56f)
        label.setPadding(dp(40f), 0, dp(40f), 0)
        label.defaultFocusHighlightEnabled = false
        val pill = GradientDrawable().apply { setColor(kit.accent); cornerRadius = round }
        label.background = RippleDrawable(ColorStateList.valueOf(Kit.fade(kit.onAccent, .2f)), pill, null)
        label.setOnClickListener { press() }
        addView(label, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    fun dp(v: Float) = (v * resources.displayMetrics.density).roundToInt()

    override fun onDraw(c: Canvas) = c.drawRoundRect(
        label.left.toFloat(), label.top.toFloat(), label.right.toFloat(), label.bottom.toFloat(), round, round, shadow,
    )

    /** The shadow is not part of the button: touching there still reaches Google's screen. */
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        rootSurfaceControl?.setTouchableRegion(Region(label.left, label.top, label.right, label.bottom))
    }

    private fun semiBold(c: Context): Typeface {
        val font = Font.Builder(c.resources, R.font.figtree).setWeight(600).setFontVariationSettings("'wght' 600").build()
        return Typeface.CustomFallbackBuilder(FontFamily.Builder(font).build()).build()
    }
}
