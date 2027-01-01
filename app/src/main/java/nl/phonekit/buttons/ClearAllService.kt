package nl.phonekit

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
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
import android.widget.TextView
import java.io.FileDescriptor
import java.io.PrintWriter
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Our own Clear all button in Google's recent apps. A tap on it presses Google's Clear all, which is hidden at the
 * far end. That needs the right to read the screen, so this is a separate service that is off until the user
 * switches it on. How little it uses that right:
 * - Android only tells it the names of the launcher's screens, and while our button is there what is tapped in recent
 *   apps, so it leaves together with Google's own buttons. Nothing about other apps.
 * - It only looks for two things, by their id, in the recent apps screen: Google's own Clear all and Screenshot buttons.
 *   When that screen opens or may close, because without Clear all there is nothing to clear and ours comes and goes
 *   together with Screenshot, and when ours is tapped. [find] is the only place that reads. Nothing is kept or logged.
 * It also brings our home screen back when Google's comes instead, see [oursAgain]. That only needs the name of the screen.
 */
class ClearAllService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())

    /** One button, used again every time: Android remembers every new one until the service stops. */
    private var button: SurfaceControlViewHost? = null
    private var surface: SurfaceControl? = null
    private var made = emptyList<Any>()
    private var window = NONE

    /** Our button is on the screen and not on its way out. */
    private var on = false
    /** How visible it is, from 0 to 1. */
    private var strength = 0f
    private var fading: ValueAnimator? = null

    /** Recent apps is a screen of its own, that turns with the phone. Not so while Google's home screen is in use. */
    private var turns = false
    private var waitUntil = 0L
    private var listening = false to false
    private var tapped = 0L
    private var lastTap = "none"
    private var lastLook = "none"
    private val scope = MainScope()
    private var looking: Job? = null

    override fun onServiceConnected() {
        if (running === this) return
        setCacheEnabled(false)
        registerReceiver(homePressed, IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS), Context.RECEIVER_NOT_EXPORTED)
        running = this
        current() // Making it takes a moment, and then the first time it would come too late.
        scope.launch {
            delay(600) // Right after an update Android is still putting screens back.
            if (!HomeFront.ready && withContext(Dispatchers.IO) { googlesHomeInFront() }) oursAgain()
        }
    }

    private var broughtBack = 0L

    /**
     * An update of this app takes our home screen out of Android's memory. Google's is still there from before, so Android
     * shows that one after the next app closes or after unlocking, until you press Home. This does that for you.
     */
    private fun oursAgain() {
        val now = SystemClock.uptimeMillis()
        if (HomeFront.ready || now - broughtBack < 2000 || !isHomeApp(this)) return
        broughtBack = now
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    /** Google's home screen can have come before this service was there to hear it. Without the right to see which apps are used it stays away. */
    private fun googlesHomeInFront(): Boolean {
        val now = System.currentTimeMillis()
        val all = getSystemService(UsageStatsManager::class.java).queryEvents(now - 30_000, now) ?: return false
        val e = UsageEvents.Event()
        var last: String? = null
        while (all.getNextEvent(e)) if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) last = e.className
        return last == GOOGLES_HOME
    }

    override fun onDestroy() {
        if (running === this) {
            running = null
            unregisterReceiver(homePressed)
        }
        hide()
        throwAway()
        scope.cancel()
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    /** Only the name of the screen, or of what was tapped, is used, never the content that belongs to the event. */
    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (e.packageName != LAUNCHER) return
        if (e.className == GOOGLES_HOME) oursAgain()
        if (e.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            // If it was one of the apps, that opens now. Android only tells that recent apps is gone when all is done.
            if (on) scope.launch {
                val what = withContext(Dispatchers.IO) { e.source?.viewIdResourceName }
                if (what?.startsWith("$LAUNCHER:id/task_view") == true) leave()
            }
            return
        }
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
            look(e.windowId)
        }
    }

    /** Shows our button as soon as Google's buttons are there. With no apps to clear it stays away. */
    private fun look(id: Int, patience: Long = PATIENCE) {
        looking?.cancel()
        handler.removeCallbacks(stillOpen)
        listen(windows = true)
        val began = SystemClock.uptimeMillis()
        looking = scope.launch {
            // Without any sign recent apps can have been gone in between, and ours with it. Then it comes in again.
            if (on && !withContext(Dispatchers.IO) { googlesThere(id) }) takeOff()
            val found = withContext(Dispatchers.IO) { appears(id, patience) }
            lastLook = "${if (found) "something" else "nothing"} to clear after ${SystemClock.uptimeMillis() - began} ms"
            if (asked) {
                handler.removeCallbacks(forget)
                asked = false
                if (found) {
                    window = id
                    tap()
                } else performGlobalAction(GLOBAL_ACTION_HOME)
            } else if (found) show(id)
            listen(taps = on)
        }
    }

    /**
     * Waits until there is something to clear and Google shows its Screenshot button. That one comes at the end of the
     * opening, or right away from the home screen. With two apps next to each other it doesn't come at all.
     */
    private suspend fun appears(id: Int, patience: Long): Boolean {
        val end = SystemClock.uptimeMillis() + patience
        var clear = 0L
        while (SystemClock.uptimeMillis() < end) {
            if (clear == 0L && find(id, "clear_all") != null) clear = SystemClock.uptimeMillis()
            if (clear != 0L) {
                if (googlesThere(id)) return true
                if (SystemClock.uptimeMillis() - clear > ALONE) return true
            }
            delay(16)
        }
        return false
    }

    /** Google's home screen says that recent apps closes when it is already gone, so there this is the first sign. */
    private val homePressed = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.getStringExtra("reason") == "homekey") leave()
        }
    }

    /** Recent apps is about to close. Our button goes along with Google's. */
    private fun leave() {
        if (!on) return
        fade(0f, OUT)
        handler.postDelayed(stillOpen, 1000)
    }

    /** After Back or Recents. Mostly recent apps closes then, but it can also be just a menu in there: Google's button tells. */
    private fun follow() {
        if (!on) return
        looking?.cancel()
        listen(windows = true)
        looking = scope.launch {
            val gone = withContext(Dispatchers.IO) { goes(window) }
            listen(taps = on)
            if (gone) leave()
        }
    }

    private suspend fun goes(id: Int): Boolean {
        val end = SystemClock.uptimeMillis() + 2000
        var seen = false
        while (SystemClock.uptimeMillis() < end) {
            if (googlesThere(id)) seen = true else if (seen) return true
            delay(16)
        }
        return !seen
    }

    /** It didn't close after all. Google ignores the home button while recent apps is still opening. */
    private val stillOpen = Runnable { if (window != NONE) look(window, 300) }

    /** Dark or light mode, theme colour, text size and turning the phone. */
    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        if (on) show(window) else current()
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
        SurfaceControl.Transaction().use { it.setPosition(s, x, y).setLayer(s, 1).setAlpha(s, strength).setVisibility(s, true).apply() }
        attachAccessibilityOverlayToWindow(id, s)
        if (!on) fade(1f, IN)
    }

    private fun hide() {
        looking?.cancel()
        stopTap()
        listen()
        handler.removeCallbacks(stillOpen)
        window = NONE
        if (on) fade(0f, OUT)
    }

    /** As fast as Google's own buttons. With animations removed it is there or gone at once. */
    private fun fade(to: Float, time: Long) {
        on = to > 0f
        fading?.removeAllListeners()
        fading?.cancel()
        fading = ValueAnimator.ofFloat(strength, to).apply {
            duration = time
            addUpdateListener {
                strength = it.animatedValue as Float
                surface?.let { s -> SurfaceControl.Transaction().use { t -> t.setAlpha(s, strength).apply() } }
            }
            if (!on) addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) = takeOff()
            })
            start()
        }
    }

    private fun takeOff() {
        on = false
        strength = 0f
        fading?.removeAllListeners()
        fading?.cancel()
        if (looking?.isActive != true) listen()
        val s = surface ?: return
        SurfaceControl.Transaction().use { it.reparent(s, null).apply() }
    }

    /** Only a different colour or size needs a new button. */
    private fun current(): SurfaceControlViewHost {
        val kit = Kit(this)
        val back = GoogleLook.back(this, kit.dark, solid = turns)
        val words = GoogleLook.words(this, kit.dark)
        val now = resources.configuration.run { listOf(back, words, densityDpi, fontScale) }
        button?.let { if (made == now) return it }
        throwAway()
        made = now
        return build(back, words).also {
            button = it
            surface = it.surfacePackage?.surfaceControl?.also(::watch)
        }
    }

    /** Recent apps can also go away without any sign, like when a notification is opened. Then nobody sees ours any more. */
    private fun watch(s: SurfaceControl) = SurfaceControl.Transaction().use {
        val any = SurfaceControl.TrustedPresentationThresholds(.01f, .01f, 100)
        it.setTrustedPresentationCallback(s, any, mainExecutor) { seen -> if (!seen && on && s === surface) takeOff() }.apply()
    }

    private fun throwAway() {
        surface?.let { s -> SurfaceControl.Transaction().use { it.reparent(s, null).apply() } }
        button?.release()
        surface?.release()
        button = null
        surface = null
    }

    private fun build(back: Int, words: Int): SurfaceControlViewHost {
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val context = createDisplayContext(display)
            .createWindowContext(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
        val view = ClearAllButton(context, back, words, ::tap)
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
        val w = v.measuredWidth
        val x = when {
            bar.right > 0 -> m.bounds.width() - bar.right - side - w
            bar.left > 0 -> bar.left + side
            else -> (m.bounds.width() - w) / 2
        }
        val y = m.bounds.height() - bar.bottom - v.dp(if (bar.bottom > 0) 22f else 15f) - v.measuredHeight
        return x.toFloat() to y.toFloat()
    }

    // ---- The tap ----

    /** The side panel asked to clear all. That goes by itself as soon as recent apps is open, and our button stays away. */
    private var asked = false
    private val forget = Runnable { asked = false }

    private fun openAndClear() {
        if (on) return tap()
        asked = performGlobalAction(GLOBAL_ACTION_RECENTS)
        handler.removeCallbacks(forget)
        handler.postDelayed(forget, 3000)
    }

    private fun tap() {
        if (tapped != 0L) return
        tapped = SystemClock.uptimeMillis()
        listen(windows = true)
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
        listen(taps = on)
    }

    /**
     * Android only gives the list of [windows], needed to find recent apps again, while this is on. And it only tells what
     * is tapped in there with [taps].
     */
    private fun listen(windows: Boolean = false, taps: Boolean = false) {
        if (windows to taps == listening) return
        listening = windows to taps
        val list = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        val screens = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        serviceInfo = serviceInfo?.apply {
            flags = if (windows) flags or list else flags and list.inv()
            eventTypes = if (taps) screens or AccessibilityEvent.TYPE_VIEW_CLICKED else screens
        } ?: return
    }

    /**
     * One of Google's own buttons. The only place that reads from the screen. Google's launcher itself named the window
     * with this [id], and that is checked once more before looking for the button.
     */
    private fun find(id: Int, button: String): AccessibilityNodeInfo? = windows.find { it.id == id }?.getRoot(0)
        ?.takeIf { it.packageName == LAUNCHER }?.findAccessibilityNodeInfosByViewId("$LAUNCHER:id/$button")?.firstOrNull()

    private fun googlesThere(id: Int) = find(id, "action_screenshot")?.isVisibleToUser == true

    private fun pressGoogles(): Boolean {
        if (tapped == 0L || window == NONE) return false
        val clear = find(window, "clear_all") ?: return false
        if (!clear.isClickable) {
            clear.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
            clear.refresh()
        }
        return clear.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    /** For checking from the computer: adb shell dumpsys activity service nl.phonekit/.ClearAllService */
    override fun dump(fd: FileDescriptor?, out: PrintWriter, args: Array<out String>?) {
        out.println("window=$window on=$on strength=$strength button=${button != null} tapping=${tapped != 0L} flags=${serviceInfo?.flags} lastTap=$lastTap lastLook=$lastLook")
    }

    companion object {
        private const val LAUNCHER = "com.google.android.apps.nexuslauncher"
        private const val GOOGLES_HOME = "$LAUNCHER.NexusLauncherActivity"
        private const val NONE = -1
        private const val PATIENCE = 1200L
        /** After this our button comes without Google's. */
        private const val ALONE = 700L
        /** How long Google's own buttons take to come and go, measured on Android 17. */
        private const val IN = 100L
        private const val OUT = 70L
        private var running: ClearAllService? = null

        fun there() = running != null

        /** For the button in the side panel. */
        fun clear() {
            running?.openAndClear()
        }

        /** Switches itself off in Android's settings. False when it is not running. */
        fun stop(): Boolean = running?.let { it.disableSelf(); true } ?: false

        /** One of the bottom lines was used. Android tells about Home itself, but in a screen of its own that comes too late. */
        fun key(key: Key) {
            running?.run { if (key != Key.HOME) follow() else if (turns) leave() }
        }
    }
}

/** What Google's own buttons in recent apps look like. Ours there and under an opened picture look the same. */
object GoogleLook {
    /**
     * See-through over a blurred background, and solid when it isn't blurred. That is in battery saver, or in recent apps
     * while another app is the home screen. Android has no official name for the see-through colour, but Google's buttons
     * use exactly that one.
     */
    @SuppressLint("DiscouragedApi")
    fun back(c: Context, dark: Boolean, solid: Boolean = false): Int {
        val mode = if (dark) "dark" else "light"
        val clear = if (solid || !blurs(c)) 0
        else c.resources.getIdentifier("system_surface_effect_1_$mode", "color", "android")
        return c.getColor(
            when {
                clear != 0 -> clear
                dark -> android.R.color.system_surface_bright_dark
                else -> android.R.color.system_surface_bright_light
            }
        )
    }

    /** The grey that recent apps has behind everything while another app is the home screen. Here the blurred wallpaper shines through. */
    fun haze(c: Context, dark: Boolean): Int {
        val grey = ColorStateList.valueOf(c.getColor(android.R.color.system_neutral2_500)).withLStar(if (dark) 35f else 80f).defaultColor
        return if (blurs(c)) Kit.fade(grey, .75f) else grey
    }

    private fun blurs(c: Context) = c.getSystemService(WindowManager::class.java).isCrossWindowBlurEnabled

    fun words(c: Context, dark: Boolean) = c.getColor(if (dark) android.R.color.system_on_surface_dark else android.R.color.system_on_surface_light)

    @SuppressLint("DiscouragedApi")
    fun letters(c: Context): Typeface {
        val font = c.resources.getIdentifier("config_bodyFontFamilyMedium", "string", "android")
        val family = if (font != 0) c.resources.getString(font) else "sans-serif-medium"
        return Typeface.create(Typeface.create(family, Typeface.NORMAL), 600, false)
    }
}

/** Looks like Google's own buttons above it: same colours, letters and height. */
@SuppressLint("ViewConstructor", "SetTextI18n")
private class ClearAllButton(context: Context, back: Int, words: Int, press: () -> Unit) : TextView(context) {
    init {
        text = "Clear all"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTextColor(words)
        typeface = GoogleLook.letters(context)
        gravity = Gravity.CENTER
        minHeight = dp(48f)
        setPadding(dp(16f), 0, dp(16f), 0)
        val cross = Cross(words, dp(20f), dp(1.8f).toFloat())
        cross.setBounds(0, 0, dp(20f), dp(20f))
        setCompoundDrawables(cross, null, null, null)
        compoundDrawablePadding = dp(8f)
        defaultFocusHighlightEnabled = false
        val pill = GradientDrawable().apply { setColor(back); cornerRadius = dp(28f).toFloat() }
        background = RippleDrawable(ColorStateList.valueOf(Kit.fade(words, .16f)), pill, null)
        setOnClickListener { press() }
    }

    fun dp(v: Float) = (v * resources.displayMetrics.density).roundToInt()

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    private class Cross(color: Int, private val size: Int, width: Float) : Drawable() {
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            strokeWidth = width
            strokeCap = Paint.Cap.ROUND
        }

        override fun draw(c: Canvas) {
            val a = size * .24f
            val b = size - a
            c.drawLine(a, a, b, b, pen)
            c.drawLine(b, a, a, b, pen)
        }

        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(filter: ColorFilter?) = Unit
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
