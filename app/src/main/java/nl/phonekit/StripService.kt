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
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import java.io.FileDescriptor
import java.io.PrintWriter
import java.util.function.Consumer
import java.util.function.IntConsumer

/**
 * Puts the strip exactly over Google's button bar. It asks for no events and cannot read the screen.
 * There are no timers: everything below runs only when Android reports a change.
 * If this service stops, Android removes its windows and Google's buttons are back.
 */
class StripService : AccessibilityService() {
    private lateinit var windows: WindowManager
    private lateinit var turning: WindowManager
    private lateinit var strip: StripView
    private lateinit var glow: GlowView
    private var running = false

    private var probe: View? = null
    private var probeWindows: WindowManager? = null
    private var barVisible = true
    private var screenOn = true
    private var blurOn = true
    private var googleMargin = 0

    private data class Place(val edge: Edge, val size: Int)
    private var place: Place? = null

    override fun onServiceConnected() {
        if (running) return
        windows = getSystemService(WindowManager::class.java)
        glow = GlowView(this)
        strip = StripView(this, glow, ::press)
        googleMargin = findGoogleMargin()
        blurOn = windows.isCrossWindowBlurEnabled
        place = findBar()
        val p = place ?: Place(Edge.BOTTOM, dp(48f))
        try {
            windows.addView(strip, stripParams(p))
            windows.addView(glow, glowParams(p))
        } catch (e: WindowManager.BadTokenException) {
            return // Switched off again while it was still starting. Android ends the service by itself.
        }
        running = true

        Store.prefs(this).registerOnSharedPreferenceChangeListener(lookChanged)
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        })
        // DISPLAY_CHANGED covers turning the phone, but not refresh rate changes, which happen all the time.
        getSystemService(DisplayManager::class.java)
            .registerDisplayListener(mainExecutor, DisplayManager.EVENT_TYPE_DISPLAY_CHANGED, turned)
        getSystemService(AppOpsManager::class.java)
            .startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, permissionChanged)
        windows.addCrossWindowBlurEnabledListener(mainExecutor, blurChanged)
        turning = windowContext(LayoutParams.TYPE_ACCESSIBILITY_OVERLAY).getSystemService(WindowManager::class.java)
        turning.addProposedRotationListener(mainExecutor, heldSideways)
        HomeFront.changed = ::updateVisible
        updateProbe()
        updateLook()
        updateVisible()
    }

    override fun onDestroy() {
        if (running) {
            running = false
            HomeFront.changed = null
            Store.prefs(this).unregisterOnSharedPreferenceChangeListener(lookChanged)
            unregisterReceiver(screen)
            getSystemService(DisplayManager::class.java).unregisterDisplayListener(turned)
            getSystemService(AppOpsManager::class.java).stopWatchingMode(permissionChanged)
            windows.removeCrossWindowBlurEnabledListener(blurChanged)
            turning.removeProposedRotationListener(heldSideways)
            strip.removeCallbacks(rotateButtonGone)
            removeProbe()
            windows.removeViewImmediate(glow)
            windows.removeViewImmediate(strip)
        }
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    private fun press(key: Key) {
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

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            screenOn = i.action != Intent.ACTION_SCREEN_OFF
            updateVisible()
        }
    }

    private val turned = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) = Unit
        override fun onDisplayChanged(id: Int) {
            if (id == Display.DEFAULT_DISPLAY) updatePlace()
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

    private fun updateLook() {
        val look = Store.load(this)
        val pictures = if (look.style == Style.OWN) Store.pictures(this) else emptyMap()
        strip.update(look, Kit(this), pictures, place?.edge ?: Edge.BOTTOM, blurOn, googleMargin)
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
            updateLook()
        }
        updateVisible()
    }

    private fun updateVisible() {
        val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
        // On our own home screen Google's bar is hidden, but the lines stay.
        val show = place != null && (barVisible || HomeFront.visible) && screenOn && !locked
        val p = place
        if (p != null && (strip.layoutParams as LayoutParams).flags != TOUCHABLE or wallpaper) windows.updateViewLayout(strip, stripParams(p))
        // The probe is not told when it was hidden, as Android's Settings does with windows like that.
        val bar = barVisible && !HomeFront.barGone
        strip.covering = bar
        strip.onWallpaper = HomeFront.visible && !HomeFront.light && !bar
        strip.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) glow.visibility = View.INVISIBLE
    }

    /** Where Google's bar is, also when it is hidden for a moment. Null when there is none. */
    private fun findBar(): Place? {
        val i = windows.maximumWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())
        return when {
            i.bottom > 0 -> Place(Edge.BOTTOM, i.bottom)
            i.right > 0 -> Place(Edge.RIGHT, i.right)
            i.left > 0 -> Place(Edge.LEFT, i.left)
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
        view.setOnApplyWindowInsetsListener { _, insets ->
            val visible = insets.isVisible(WindowInsets.Type.navigationBars())
            if (visible != barVisible) {
                barVisible = visible
                updateVisible()
            }
            updatePlace()
            insets
        }
        val p = LayoutParams(1, 1, type, UNTOUCHABLE, PixelFormat.TRANSLUCENT)
        p.gravity = Gravity.TOP or Gravity.LEFT
        p.fitInsetsTypes = 0
        p.layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        p.title = "Phone Kit bar check"
        val wm = context.getSystemService(WindowManager::class.java)
        wm.addView(view, p)
        probe = view
        probeWindows = wm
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

    /** See [HomeFront.keepWallpaper]. */
    private val wallpaper get() = if (HomeFront.keepWallpaper) LayoutParams.FLAG_SHOW_WALLPAPER else 0
    private fun stripParams(p: Place) = params(p.edge, p.size, 0, TOUCHABLE or wallpaper, PixelFormat.TRANSLUCENT, "Phone Kit strip")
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
        out.println("place=$place barVisible=$barVisible blur=$blurOn probe=${probe != null} googleMargin=$googleMargin")
    }

    private companion object {
        const val TOUCHABLE = LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            LayoutParams.FLAG_LAYOUT_NO_LIMITS or LayoutParams.FLAG_HARDWARE_ACCELERATED
        const val UNTOUCHABLE = TOUCHABLE or LayoutParams.FLAG_NOT_TOUCHABLE
    }
}
