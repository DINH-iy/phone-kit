package nl.phonekit

import android.accessibilityservice.AccessibilityService
import android.app.AppOpsManager
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.InputMethodManager
import java.io.FileDescriptor
import java.io.PrintWriter
import java.util.function.Consumer
import java.util.function.IntConsumer

/**
 * Puts the strip exactly over Google's button bar. It asks for no events and cannot read the screen.
 * Everything below runs only when Android reports a change. The one exception is waiting for the lock screen to
 * open, see [updateVisible]; that stops as soon as the phone is unlocked or the screen is off.
 * If this service stops, Android removes its windows and Google's buttons are back.
 */
class StripService : AccessibilityService() {
    private lateinit var windows: WindowManager
    private lateinit var turning: WindowManager
    private lateinit var strip: StripView
    private lateinit var glow: GlowView
    private lateinit var edge: EdgeView
    private lateinit var parts: SharedPreferences
    private var edgePanel: EdgePanel? = null
    private var running = false

    private var probe: View? = null
    private var probeWindows: WindowManager? = null
    private var stripOn = true
    private var barVisible = true
    private var probeSaid = true
    private var screenOn = false
    private var blurOn = true
    private var googleMargin = 0
    private var keyboards = false

    /** [density] is here because all windows need another size when that changes. */
    private data class Place(val edge: Edge, val size: Int, val density: Float)
    private var place: Place? = null

    override fun onServiceConnected() {
        if (running) return
        windows = getSystemService(WindowManager::class.java)
        glow = GlowView(this)
        strip = StripView(this, glow, ::press, ::swiping, ::touched, ::touchedOutside)
        edge = EdgeView(this, strip)
        googleMargin = findGoogleMargin()
        blurOn = windows.isCrossWindowBlurEnabled
        place = findBar()
        val p = place ?: Place(Edge.BOTTOM, dp(48f), resources.displayMetrics.density)
        try {
            windows.addView(strip, stripParams(p))
            windows.addView(glow, glowParams(p))
            windows.addView(edge, edgeParams(p))
        } catch (e: WindowManager.BadTokenException) {
            return // Switched off again while it was still starting. Android ends the service by itself.
        }
        running = true
        Out.watch(this)

        Store.prefs(this).registerOnSharedPreferenceChangeListener(lookChanged)
        parts = Switches.prefs(this)
        parts.registerOnSharedPreferenceChangeListener(partsChanged)
        registerReceiver(power, IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_UNLOCKED)
            addAction(Intent.ACTION_DREAMING_STARTED)
            addAction(Intent.ACTION_DREAMING_STOPPED)
        })
        // DISPLAY_CHANGED covers turning the phone, but not refresh rate changes, which happen all the time.
        getSystemService(DisplayManager::class.java).registerDisplayListener(
            mainExecutor, DisplayManager.EVENT_TYPE_DISPLAY_CHANGED or DisplayManager.EVENT_TYPE_DISPLAY_STATE, screen,
        )
        contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ENABLED_INPUT_METHODS), false, keyboardsChanged,
        )
        getSystemService(AppOpsManager::class.java)
            .startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, permissionChanged)
        windows.addCrossWindowBlurEnabledListener(mainExecutor, blurChanged)
        turning = windowContext(LayoutParams.TYPE_ACCESSIBILITY_OVERLAY).getSystemService(WindowManager::class.java)
        turning.addProposedRotationListener(mainExecutor, heldSideways)
        updateProbe()
        updateLook()
        updateParts()
        SoundStart.start(this)
    }

    override fun onDestroy() {
        if (running) {
            running = false
            HomeFront.changed = null
            ConnectWatcher.stop()
            SoundStart.stop()
            edgePanel?.detach()
            edgePanel = null
            Store.prefs(this).unregisterOnSharedPreferenceChangeListener(lookChanged)
            parts.unregisterOnSharedPreferenceChangeListener(partsChanged)
            unregisterReceiver(power)
            getSystemService(DisplayManager::class.java).unregisterDisplayListener(screen)
            contentResolver.unregisterContentObserver(keyboardsChanged)
            getSystemService(AppOpsManager::class.java).stopWatchingMode(permissionChanged)
            windows.removeCrossWindowBlurEnabledListener(blurChanged)
            turning.removeProposedRotationListener(heldSideways)
            strip.removeCallbacks(rotateButtonGone)
            strip.removeCallbacks(lockCheck)
            strip.removeCallbacks(peekOver)
            strip.removeCallbacks(barStill)
            strip.removeCallbacks(ask)
            strip.removeCallbacks(wallpaperGone)
            removeProbe()
            windows.removeViewImmediate(edge)
            windows.removeViewImmediate(glow)
            windows.removeViewImmediate(strip)
        }
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    private fun press(key: Key) {
        if (edgePanel?.key(key) == true) return // The side panel was open, and going back closed it.
        ClearAllService.key(key)
        performGlobalAction(
            when (key) {
                Key.RECENTS -> GLOBAL_ACTION_RECENTS
                Key.HOME -> GLOBAL_ACTION_HOME
                Key.BACK -> GLOBAL_ACTION_BACK
            }
        )
    }

    // ---- What can change ----

    private val lookChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> updateLook() }

    /** A switch on the Phone Kit page. With the strip off, Google's buttons are back. */
    private val partsChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> updateParts() }

    private val keyboardsChanged = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(self: Boolean) {
            if (running) updateLook()
        }
    }

    /**
     * For when you switch the screen off and on again so quickly that it never really went off. And for the first
     * unlock after a restart: some keyboards are only there from then on.
     */
    private val power = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (!running) return
            when (i.action) {
                Intent.ACTION_USER_UNLOCKED -> updateLook()
                Intent.ACTION_SCREEN_ON -> {
                    SoundStart.daily()
                    Out.seen(c)
                }
                Intent.ACTION_DREAMING_STARTED -> dreaming = true
                Intent.ACTION_DREAMING_STOPPED, Intent.ACTION_SCREEN_OFF -> {
                    dreaming = false
                    unlockSoonSince = SystemClock.uptimeMillis()
                }
            }
            updateVisible()
        }
    }

    /** The screen goes on or off, or the phone is turned. */
    private val screen = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) = Unit
        override fun onDisplayChanged(id: Int) {
            if (id != Display.DEFAULT_DISPLAY || !running) return
            updateVisible()
            updatePlace()
        }
    }

    /** Battery Saver and the setting for less blur switch it off. */
    private val blurChanged = Consumer<Boolean> { on ->
        if (running && on != blurOn) {
            blurOn = on
            updateLook()
        }
    }

    /** Android tells this when you hold the phone another way. Google's rotate button then shows for 5 seconds. */
    private val heldSideways = IntConsumer { rotation ->
        if (running) {
            val locked = Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 0
            val shown = locked && rotation != display().rotation
            strip.removeCallbacks(rotateButtonGone)
            strip.openForRotateButton(shown)
            if (shown) {
                val time = getSystemService(AccessibilityManager::class.java)
                    .getRecommendedTimeoutMillis(5000, AccessibilityManager.FLAG_CONTENT_CONTROLS)
                strip.postDelayed(rotateButtonGone, time + 500L)
            }
        }
    }
    private val rotateButtonGone = Runnable { strip.openForRotateButton(false) }

    private val permissionChanged = AppOpsManager.OnOpChangedListener { _, _ ->
        mainExecutor.execute { if (running) updateProbe() }
    }

    /** Dark or light mode, theme colour and turning the phone. */
    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        if (!running) return
        googleMargin = findGoogleMargin()
        updatePlace()
        updateLook()
    }

    // ---- Reacting ----

    private fun updateParts() {
        stripOn = Switches.on(this, Part.STRIP)
        // Without our lines the home screen has to leave Google's bar alone.
        HomeFront.changed = if (stripOn) ::homeChanged else null
        val panel = edgePanel
        if (!Switches.on(this, Part.EDGE)) {
            panel?.detach()
            edgePanel = null
        } else if (panel == null) edgePanel = EdgePanel(this).apply { attach() }
        updateVisible()
        if (Switches.on(this, Part.CONNECT)) ConnectWatcher.start(this) else ConnectWatcher.stop()
    }

    /**
     * Something about our own home screen. The probe hears nothing while an app hides such windows, like banking apps
     * and Android's Settings do. Going there from home, the lines could stay away. So this asks Android itself, and
     * twice more after leaving home, because on a busy phone Android can still be on its way.
     */
    private fun homeChanged() {
        if (HomeFront.barGone) {
            peeking = false
            strip.removeCallbacks(peekOver)
        } else lookAtBar()
        updateVisible()
        if (!HomeFront.visible) askAgain()
    }

    private fun updateLook() {
        val look = Store.load(this)
        val pictures = if (look.style == Style.OWN) Store.pictures(this) else emptyMap()
        val several = severalKeyboards()
        strip.update(look, Kit(this), pictures, place?.edge ?: Edge.BOTTOM, blurOn, googleMargin, several)
        if (several != keyboards) {
            keyboards = several
            updateVisible() // For the side panel, see there.
        }
    }

    /** Counts languages too, but not voice typing. Google only shows its switch button when there is a choice. */
    private fun severalKeyboards(): Boolean {
        val m = getSystemService(InputMethodManager::class.java)
        return m.enabledInputMethodList.sumOf { keyboard ->
            m.getEnabledInputMethodSubtypeList(keyboard, true).let { l -> if (l.isEmpty()) 1 else l.count { !it.isAuxiliary } }
        } > 1
    }

    private fun updatePlace() {
        if (!running) return
        val now = findBar()
        if (now == place) return
        place = now
        rotateButtonGone.run()
        if (now != null) {
            windows.updateViewLayout(strip, stripParams(now))
            windows.updateViewLayout(glow, glowParams(now))
            windows.updateViewLayout(edge, edgeParams(now))
            updateLook()
        }
        edgePanel?.moved()
        updateVisible()
    }

    /** Only asks the things that can have changed. The screen going off is always told in time. */
    private val lockCheck = Runnable {
        val now = SystemClock.uptimeMillis()
        if (locked() && (!stripOn || now - barAsked < 45 || barShows().also { barAsked = now } == overLock)) checkLockSoon()
        else {
            overLock = !overLock // Only counts while the phone is locked.
            updateVisible()
        }
    }

    private fun checkLockSoon() {
        strip.removeCallbacks(lockCheck)
        val soon = SystemClock.uptimeMillis() - unlockSoonSince < 15_000
        if (!dreaming) strip.postDelayed(lockCheck, if (!soon) 250 else if (overLock) 100 else 16)
    }

    /**
     * The phone is locked, but Google's buttons are there: an app is over the lock screen, like the camera or a call, or
     * you are typing your PIN. Then the lines are there too. The lock screen itself has no buttons.
     */
    private var overLock = false
    private var barAsked = 0L

    private fun locked() = getSystemService(KeyguardManager::class.java).isKeyguardLocked

    /** Android's screen saver is on, such as the clock while charging. The phone locks behind it without telling us. */
    private var dreaming = false

    /** While LOCKED or in a FULL_SCREEN app, the strip is ready behind the scenes: invisible, and touches go through it. */
    private enum class Mode { GONE, LOCKED, FULL_SCREEN, SHOWN }
    private var mode = Mode.GONE
    /** The strip's window is invisible as a whole, also for Android's drawing. */
    private var away = false

    /** In a full screen app the strip shows from the start of a swipe until Google's bar is gone again. */
    private var peeking = false
    private var finger = false

    /**
     * Google's bar just started to come or go. Android tells that at the start, and then takes up to 1.5 seconds to
     * fade the bar away or a third of a second to slide it off the screen, whatever the app chose. It doesn't say
     * which, so the covers stay for the longest. The lines go away at once, and touches are for the app right away.
     */
    private var barMoves = false
    private var barWas = true
    private val barStill = Runnable {
        barMoves = false
        updateVisible()
    }

    /** When something last happened after which the phone may be unlocked at any moment. */
    private var unlockSoonSince = 0L

    /**
     * Android tells apps half a second or more too late that the phone was unlocked, and Google's buttons would
     * be seen until then. So while the lock screen is lit, this looks for itself whether it is still there: at every
     * frame after the screen went on or was touched, and less often when nothing happens. Building the strip takes a
     * few frames too, so it already waits on the lock screen and only has to appear.
     */
    private fun updateVisible() {
        val locked = locked()
        val lit = display().state == Display.STATE_ON
        if (lit && !screenOn) unlockSoonSince = SystemClock.uptimeMillis()
        screenOn = lit
        val home = HomeFront.visible
        if (!locked || !lit) overLock = false
        // When our home screen gets hold of Google's bar, the lock screen is already on its way out.
        val shut = dreaming || locked && !HomeFront.barGone
        val waits = shut && (dreaming || !overLock)
        if (lookLater && lit && !shut) {
            lookLater = false
            askAgain()
        }
        val now = when {
            !stripOn || !lit -> Mode.GONE
            waits -> Mode.LOCKED
            place == null -> Mode.GONE
            // On our own home screen Google's bar is hidden, but the lines stay.
            barVisible || peeking || home || overLock -> Mode.SHOWN
            else -> Mode.FULL_SCREEN
        }
        if (lit && shut && (stripOn || edgePanel != null)) checkLockSoon() else strip.removeCallbacks(lockCheck)
        // The probe is not told when our home screen hides the bar, coming from an app that hides windows like that.
        val bar = (barVisible || overLock || home && HomeFront.under) && !HomeFront.barGone
        strip.onWallpaper = home && !HomeFront.light && !bar
        // Our own home screen hides the bar at once. Other apps can also do it while they still open on top of that.
        val inApp = !HomeFront.barGone && (now == Mode.SHOWN || now == Mode.FULL_SCREEN)
        if (bar != barWas || !inApp) {
            strip.removeCallbacks(barStill)
            // Over our own home screen it comes with the notification panel.
            barMoves = inApp && (if (bar) mode == Mode.FULL_SCREEN || home else mode != Mode.GONE)
            if (barMoves) strip.postDelayed(barStill, HomeFront.barTime(bar))
        }
        barWas = bar
        val away = now == Mode.LOCKED || now == Mode.FULL_SCREEN && !barMoves
        if (now != mode || away != this.away) {
            val soft = !peeking && !away && (mode == Mode.FULL_SCREEN || now == Mode.FULL_SCREEN)
            mode = now
            this.away = away
            strip.importantForAccessibility =
                if (now == Mode.SHOWN) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            strip.lines(now == Mode.SHOWN, soft)
            place?.let { windows.updateViewLayout(strip, stripParams(it)) }
        }
        // On our own home screen there is only something to cover while that bar comes or goes.
        val cover = now == Mode.SHOWN && (bar || peeking || home && HomeFront.barFading) || barMoves
        strip.cover(on = cover, sliding = peeking || barMoves, fewer = home && HomeFront.blurred)
        strip.visibility = if (now == Mode.GONE) View.GONE else View.VISIBLE
        if (now != Mode.SHOWN) glow.visibility = View.INVISIBLE
        // It has to stay while the finger is down, or Android ends the swipe.
        val busy = now == Mode.SHOWN && finger && edge.visibility == View.VISIBLE
        edge.visibility = if (now == Mode.FULL_SCREEN || busy) View.VISIBLE else View.GONE
        // With several keyboards the lines need all of Android's blurs while they cover Google's buttons.
        edgePanel?.visible(
            lit && !shut, full = !barVisible && !home, google = bar && place != null, lines = now == Mode.SHOWN, blur = !(cover && keyboards),
        )
    }

    /**
     * In a full screen app the first swipe normally only brings back Google's bar for a moment, and you have to
     * press again. Here the lines appear on top of that bar, and the same swipe already does its work.
     */
    private fun swiping(now: Boolean) {
        finger = now
        if (now && mode == Mode.FULL_SCREEN) peeking = true
        if (peeking || edge.visibility == View.VISIBLE) updateVisible()
        strip.removeCallbacks(peekOver)
        if (peeking && !now) strip.postDelayed(peekOver, GOOGLE_BAR_STAYS)
    }
    private val peekOver = Runnable {
        peeking = false
        askForBar()
    }

    /**
     * After a swipe in a full screen app, Android forgets to tell when Google's bar is really back, like when you
     * went to another app. So this asks for it. A new probe is needed then, or it would miss the next change too.
     */
    private fun askForBar() {
        if (!running) return
        if (!HomeFront.barGone && lookAtBar() && barVisible != probeSaid) {
            removeProbe()
            updateProbe()
        }
        updateVisible()
    }

    /**
     * The lock screen has no bar, and that says nothing about the app behind it. So then this waits until the phone is
     * unlocked. False when there was nothing to see.
     */
    private fun lookAtBar(): Boolean {
        if (probe == null) return false
        lookLater = !screenOn || dreaming || locked()
        if (!lookLater) barVisible = barShows()
        return !lookLater
    }
    private var lookLater = false
    private fun barShows() = windows.maximumWindowMetrics.windowInsets.isVisible(WindowInsets.Type.navigationBars())
    private val ask = Runnable { askForBar() }

    /** A few times, because on a busy phone Android can still be on its way. */
    private fun askAgain() {
        strip.removeCallbacks(ask)
        for (ms in longArrayOf(500, 1500, GOOGLE_BAR_STAYS)) strip.postDelayed(ask, ms)
    }

    /** Where Google's bar is, also when it is hidden for a moment. Null when there is none. */
    private fun findBar(): Place? {
        val i = windows.maximumWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())
        val density = resources.displayMetrics.density
        return when {
            i.bottom > 0 -> Place(Edge.BOTTOM, i.bottom, density)
            i.right > 0 -> Place(Edge.RIGHT, i.right, density)
            i.left > 0 -> Place(Edge.LEFT, i.left, density)
            else -> null
        }
    }

    /** The space Google keeps free at both ends of its bar, read from Google's own app. */
    private fun findGoogleMargin(): Int = runCatching {
        val app = "com.google.android.apps.nexuslauncher"
        val r = packageManager.getResourcesForApplication(app)
        listOf("taskbar_phone_rounded_corner_content_margin", "taskbar_phone_content_padding")
            .sumOf { r.getDimensionPixelSize(r.getIdentifier(it, "dimen", app)) }
    }.getOrElse { dp(34.7f) } // Measured on the Pixel 11 Pro, for when Google renames them.

    /**
     * Android does not tell windows above the button bar whether that bar is hidden, for example during
     * full-screen video. A window below it is told. So this is one empty pixel that cannot be touched.
     */
    private fun updateProbe() {
        val allowed = Settings.canDrawOverlays(this)
        if (allowed == (probe != null)) return
        if (!allowed) {
            removeProbe()
            barVisible = true
            updateVisible()
            return
        }
        val type = LayoutParams.TYPE_APPLICATION_OVERLAY
        val context = windowContext(type)
        val view = View(context)
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        fun bar(visible: Boolean) {
            probeSaid = visible
            if (visible == barVisible) return
            barVisible = visible
            updateVisible()
        }
        // This old way tells the same as the insets below, but one frame earlier. Google's bar is moving by then.
        @Suppress("DEPRECATION")
        view.setOnSystemUiVisibilityChangeListener { bar(visible = it and View.SYSTEM_UI_FLAG_HIDE_NAVIGATION == 0) }
        view.setOnApplyWindowInsetsListener { _, insets ->
            bar(visible = insets.isVisible(WindowInsets.Type.navigationBars()))
            updatePlace()
            insets
        }
        val p = LayoutParams(1, 1, type, UNTOUCHABLE, PixelFormat.TRANSLUCENT)
        p.gravity = Gravity.TOP or Gravity.LEFT
        p.fitInsetsTypes = 0
        p.layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        p.alpha = 0f // Otherwise every touch counts as partly covered, and banking apps can refuse those.
        p.title = "Phone Kit bar check"
        val wm = context.getSystemService(WindowManager::class.java)
        wm.addView(view, p)
        probe = view
        probeWindows = wm
        probeSaid = barVisible
    }

    private fun removeProbe() {
        probe?.let { probeWindows?.removeViewImmediate(it) }
        probe = null
        probeWindows = null
    }

    // ---- Windows ----

    private fun display() = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)

    private fun windowContext(type: Int) = createDisplayContext(display()).createWindowContext(type, null)

    private fun dp(v: Float) = Math.round(v * resources.displayMetrics.density)

    /**
     * When you go home, Android 17 only shows the wallpaper once the app has slid away, unless the home screen is
     * Google's own. That is a quarter of a second of black. It leaves a wallpaper alone that was already on. So from
     * the moment a finger touches the strip until just after, the strip asks for the wallpaper itself.
     */
    private fun askForWallpaper(on: Boolean) {
        val p = place
        if (!running || p == null || on == wallpaper || on && (!HomeFront.ready || HomeFront.visible)) return
        wallpaper = on
        windows.updateViewLayout(strip, stripParams(p))
    }
    private var wallpaper = false
    private val wallpaperGone = Runnable { askForWallpaper(false) }
    private fun touched(finger: Boolean) {
        strip.removeCallbacks(wallpaperGone)
        if (finger) askForWallpaper(true) else if (wallpaper) strip.postDelayed(wallpaperGone, 1500)
    }

    private fun stripParams(p: Place): LayoutParams {
        var flags = when (mode) {
            Mode.LOCKED -> UNTOUCHABLE or LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            Mode.FULL_SCREEN -> UNTOUCHABLE
            else -> TOUCHABLE
        }
        if (wallpaper) flags = flags or LayoutParams.FLAG_SHOW_WALLPAPER
        return params(p.edge, p.size, 0, flags, PixelFormat.TRANSLUCENT, "Phone Kit strip")
            .apply { if (away) alpha = 0f }
    }

    /** The lock screen or a full screen app was touched somewhere. Android doesn't tell where. */
    private fun touchedOutside() {
        if (mode == Mode.LOCKED) {
            unlockSoonSince = SystemClock.uptimeMillis()
            checkLockSoon()
        }
        // A swipe from the top brings Google's own buttons, and one of those may have been pressed.
        if (mode == Mode.FULL_SCREEN) askAgain()
    }

    private fun edgeParams(p: Place) = params(
        p.edge, dp(EdgeView.SIZE), 0, TOUCHABLE or LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH, PixelFormat.TRANSLUCENT, "Phone Kit edge",
    )

    private fun glowParams(p: Place) =
        params(p.edge, dp(GlowView.OUT), p.size, UNTOUCHABLE, PixelFormat.TRANSLUCENT, "Phone Kit glow")

    private fun params(edge: Edge, size: Int, offset: Int, flags: Int, format: Int, name: String): LayoutParams {
        val full = LayoutParams.MATCH_PARENT
        val bottom = edge == Edge.BOTTOM
        return LayoutParams(
            if (bottom) full else size, if (bottom) size else full,
            LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, format,
        ).apply {
            gravity = when (edge) {
                Edge.BOTTOM -> Gravity.BOTTOM or Gravity.LEFT
                Edge.LEFT -> Gravity.LEFT or Gravity.TOP
                Edge.RIGHT -> Gravity.RIGHT or Gravity.TOP
            }
            if (bottom) y = offset else x = offset
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setCanPlayMoveAnimation(false)
            title = name
        }
    }

    /** For checking from the computer: adb shell dumpsys activity service nl.phonekit/.StripService */
    override fun dump(fd: FileDescriptor?, out: PrintWriter, args: Array<out String>?) {
        out.println("strip=$stripOn panel=${edgePanel != null} place=$place barVisible=$barVisible blur=$blurOn probe=${probe != null} googleMargin=$googleMargin keyboards=${severalKeyboards()} screenOn=$screenOn mode=$mode")
    }

    private companion object {
        /** After a swipe in a full screen app Google's bar stays for about 2.3 seconds. In milliseconds. */
        const val GOOGLE_BAR_STAYS = 2700L

        const val TOUCHABLE = LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            LayoutParams.FLAG_LAYOUT_NO_LIMITS or LayoutParams.FLAG_HARDWARE_ACCELERATED
        const val UNTOUCHABLE = TOUCHABLE or LayoutParams.FLAG_NOT_TOUCHABLE
    }
}
