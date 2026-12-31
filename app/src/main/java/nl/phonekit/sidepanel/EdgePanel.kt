package nl.phonekit

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.net.Uri
import android.os.IBinder
import android.os.UserManager
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.animation.AnimationUtils
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.view.ViewCompat
import nl.phonekit.EdgeStore.pane
import nl.phonekit.EdgeStore.tool
import java.util.function.Consumer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The handle at the edge of the screen and the panel behind it. It lives inside [StripService], because only an
 * accessibility service may put a window on top of every app that those apps still trust, like banking apps.
 * The handle is a window as big as its touch area. The panel's window only exists while the panel is open.
 * Both are glued to one long side of the phone. When the screen turns they stay there, and don't turn along.
 */
class EdgePanel(private val service: AccessibilityService) {
    private val windows = service.getSystemService(WindowManager::class.java)
    private var look = EdgeLook()
    private var handle: HandleView? = null
    private var panel: PanelView? = null

    private var running = false
    /** False while the screen is off or locked. */
    private var awake = false
    /** An app fills the whole screen, also where Google's button bar is. Then there is no handle and no panel. */
    private var full = false
    /** Whether Google's button bar and our lines are there. */
    private var google = true
    private var lines = true
    /** Whether the lines leave one of Android's 10 blurs for the panel, and whether Android has blur switched on. */
    private var blurLeft = true
    private var blurOn = true
    private val blur get() = blurLeft && blurOn
    private var upright = Upright(0, 0, 0)
    /** The upright phone without the button bar. */
    private var free = Rect()
    /** Whether our own home screen is there, with nothing light over the wallpaper. The handle is white on it, like the lines. */
    private var wallpaper = false

    // ---- For StripService ----

    /** After a restart, settings and apps can only be read once the phone was unlocked. Until then this waits. */
    fun attach() {
        // Listens first and looks after that, so an unlock in between is not missed.
        service.registerReceiver(unlocked, IntentFilter(Intent.ACTION_USER_UNLOCKED))
        waiting = true
        if (service.getSystemService(UserManager::class.java).isUserUnlocked) unlocked()
    }

    private var waiting = false
    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = unlocked()
    }

    private fun unlocked() {
        if (!waiting) return
        stopWaiting()
        start()
    }

    private fun stopWaiting() {
        if (waiting) service.unregisterReceiver(unlocked)
        waiting = false
    }

    private fun start() {
        running = true
        look = EdgeStore.load(service)
        EdgeStore.prefs(service).registerOnSharedPreferenceChangeListener(changed)
        service.registerComponentCallbacks(config)
        displays().registerDisplayListener(service.mainExecutor, DisplayManager.EVENT_TYPE_DISPLAY_CHANGED, turned)
        windows.addCrossWindowBlurEnabledListener(service.mainExecutor, blurChanged)
        current = this
        update()
    }

    fun detach() {
        stopWaiting()
        if (!running) return
        running = false
        if (current === this) current = null
        windows.removeCrossWindowBlurEnabledListener(blurChanged)
        displays().unregisterDisplayListener(turned)
        service.unregisterComponentCallbacks(config)
        EdgeStore.prefs(service).unregisterOnSharedPreferenceChangeListener(changed)
        close(now = true)
        handle?.let { windows.removeViewImmediate(it) }
        handle = null
    }

    /**
     * Can be called very often. [show] is false on the lock screen and with the screen off, [full] is true when an app
     * fills the whole screen. [google] and [lines] tell if Google's button bar and our lines are there. [blur] is false
     * when the lines need all of Android's blurs themselves. The panel is then solid.
     */
    fun visible(show: Boolean, full: Boolean, google: Boolean, lines: Boolean, blur: Boolean) {
        val home = lines && HomeFront.visible && !HomeFront.light
        if (show == awake && full == this.full && google == this.google && lines == this.lines && blur == blurLeft && home == wallpaper) return
        val other = blur != blurLeft || lines != this.lines
        awake = show
        this.full = full
        this.google = google
        this.lines = lines
        blurLeft = blur
        wallpaper = home
        if (running) update(again = other)
    }

    /** The button bar has another size or is at another side. */
    fun moved() {
        if (running) update()
    }

    /** One of the bottom lines was used. True when the panel took care of it. */
    fun key(key: Key): Boolean {
        val p = panel?.takeIf { !it.leaving } ?: return false
        if (key == Key.BACK && p.back()) return true
        close()
        return key == Key.BACK
    }

    // ---- What can change ----

    private val changed = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        val now = EdgeStore.load(service)
        if (now != look) {
            look = now
            update()
        }
    }

    private val turned = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) = Unit
        override fun onDisplayChanged(id: Int) {
            if (held() != upright) update()
        }
    }

    /** Dark or light, theme colour, font size. */
    private val config = object : ComponentCallbacks {
        @Deprecated("Android still asks for it")
        override fun onLowMemory() = Unit
        override fun onConfigurationChanged(c: Configuration) = update(again = true)
    }

    /** Battery Saver and the setting for less blur switch it off. The panel is then solid. */
    private val blurChanged = Consumer<Boolean> { on ->
        if (on != blurOn) {
            blurOn = on
            update(again = true)
        }
    }

    // ---- The handle ----

    /** Puts the handle where it belongs. An open panel is made [again], also when the phone was turned. */
    private fun update(again: Boolean = false) {
        val before = upright to free
        upright = held()
        free = Rect(0, 0, upright.width, upright.height - bar())
        val moved = before != upright to free
        val p = panel
        if (!awake) close(now = true)
        // A panel that is just closing must not come back, for example because the app you started turns the screen.
        else if (p != null && p.leaving) { if (moved) close(now = true) }
        else if (p != null && full) close()
        else if (p != null && (again || moved)) remake(p)

        val old = handle
        if (!awake && old == null) return
        val h = old ?: HandleView(service, this)
        h.update(look, Kit(service), wallpaper, upright)
        if (old != null) windows.updateViewLayout(h, handleParams())
        else if (add(h, handleParams())) handle = h
        showHandle()
    }

    /** It is away in full screen and while the panel is open, but not under a finger that is still pulling: then Android would end the swipe. */
    private fun showHandle() {
        val h = handle ?: return
        h.visibility = if (awake && !full && (panel == null || h.touched)) View.VISIBLE else View.GONE
    }

    /** How the phone is held now. */
    private fun held(): Upright {
        val all = windows.maximumWindowMetrics.bounds
        return Upright(displays().getDisplay(Display.DEFAULT_DISPLAY).rotation, min(all.width(), all.height()), max(all.width(), all.height()))
    }

    /** How high Google's button bar is, also when it is hidden. It is always at the bottom of the upright phone. */
    private fun bar() = insets(WindowInsets.Type.navigationBars()).run { max(bottom, max(left, right)) }

    private fun insets(type: Int) = windows.maximumWindowMetrics.windowInsets.getInsetsIgnoringVisibility(type)

    private fun handleParams(): LayoutParams {
        val wide = dp(14f)
        val left = if (look.right) free.right - wide else free.left
        val top = dragged ?: handleTop(look)
        return params(Rect(left, top, left + wide, top + handleHeight()), "Phone Kit handle").apply {
            // At the top of a turned screen Android takes every swipe for the notifications. So there it is just below that.
            if (upright.turn % 2 == 1 && y == 0) y = max(dp(24f), insets(WindowInsets.Type.statusBars()).top)
        }
    }

    private fun handleHeight() = min(dp(look.touch.toFloat()), free.height())

    private fun handleTop(l: EdgeLook) = (l.top * free.height()).toInt().coerceIn(0, free.height() - handleHeight())

    // ---- Moving the handle ----

    /** Where the finger has the handle now. Null when it is not being moved. */
    private var dragged: Int? = null

    /** The finger held the handle still. From now on it moves the handle, and no panel comes out. */
    fun hold() = close(now = true)

    /** [down] is how far the finger went since it touched the handle, in pixels. It stays where the slider can put it too. */
    fun drag(down: Float) {
        val h = handle ?: return
        dragged = (handleTop(look) + down.toInt()).coerceIn(handleTop(look.copy(height = 0)), handleTop(look.copy(height = 100)))
        windows.updateViewLayout(h, handleParams())
    }

    /** The finger let go, or Android took the touch away: then it goes back to its old place. */
    fun drop(keep: Boolean) {
        val y = dragged ?: return
        dragged = null
        if (keep) put(EdgeLook.heightAt(y / free.height().toFloat())) else update()
    }

    /** For TalkBack. */
    fun step(by: Int) = put(look.height + by)

    private fun put(height: Int) {
        look = look.copy(height = height.coerceIn(0, 100))
        EdgeStore.save(service, look)
        update()
    }

    // ---- The panel ----

    /** A finger starts to pull the handle: puts the panel ready, still outside the screen. */
    fun prepare() {
        panel?.hold() ?: make(service.pane, 0f)
    }

    /** The side of the panel follows the finger. [far] is how many pixels it pulled. */
    fun pull(far: Float) {
        panel?.pull(far)
    }

    /**
     * The finger let go, after pulling [far] pixels with a [speed] in pixels per second, above 0 when opening. A panel
     * that wasn't pulled far enough goes back, unless it was a clear flick.
     */
    fun letGo(far: Float = 0f, speed: Float = 0f) {
        val p = panel ?: return
        val open = far > 0 && if (abs(speed) > dp(FLICK)) speed > 0 else far > p.wide / 3
        p.slide(open, speed)
        if (open) showHandle()
    }

    /** Opens without a finger on it. */
    fun open(pane: Pane = service.pane, message: String? = null) {
        if (!awake || full) return
        close(now = true)
        make(pane, 0f)
        val p = panel ?: return
        p.slide(true, 0f)
        if (message != null) p.say(message)
        showHandle()
    }

    /** Opens with everything that can be in it. */
    fun choose(pane: Pane) {
        open(pane)
        panel?.choose(true, now = true)
    }

    /** Puts an open panel back after something changed. A finger that was pulling it out just goes on. */
    private fun remake(p: PanelView) {
        val shown = if (handle?.touched == true) p.shown else 1f
        close(now = true)
        make(p.pane, shown)
        if (p.choosing) panel?.choose(true, now = true)
        showHandle()
    }

    fun close(now: Boolean = false) {
        val p = panel ?: return
        if (!now) return if (p.leaving) Unit else p.slide(false, 0f)
        p.stop()
        windows.removeViewImmediate(p.window)
        panel = null
        showHandle()
    }

    /** This panel has reached the edge. */
    fun gone(p: PanelView) {
        if (panel === p) close(now = true)
    }

    private fun make(pane: Pane, shown: Float) {
        val all = whole()
        val p = PanelView(service, this, Kit(service), look, blur, free, upright.copy(width = all.width(), height = all.height()), pane)
        p.shown = shown
        if (add(p.window, panelParams(p))) panel = p
    }

    /**
     * What the panel's window covers. Our lines tell the panel when they are used, but Google's own buttons don't. So
     * without the lines the window lies over those buttons too, and a tap there closes the panel, like one next to it.
     */
    private fun whole() = if (google && !lines) Rect(0, 0, upright.width, upright.height) else free

    private fun panelParams(p: PanelView) = params(whole(), "Phone Kit panel").apply {
        // Without this, a level or ruler would turn the screen as soon as you put the phone on its side.
        if (p.pane == Pane.TOOLS) screenOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        if (p.leaving) flags = flags or LayoutParams.FLAG_NOT_TOUCHABLE
    }

    /** The panel shows something else now, or starts to close. */
    fun switched(p: PanelView) {
        if (panel === p) windows.updateViewLayout(p.window, panelParams(p))
    }

    // ---- What the buttons do ----

    fun start(cell: AppCell) {
        runCatching { Apps.start(service, cell.app ?: return, cell.place()) }
        close()
    }

    /** Android's own volume sliders, where you can also switch to vibrate or silent. */
    fun sound() {
        close()
        audio().adjustSuggestedStreamVolume(AudioManager.ADJUST_SAME, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI)
    }

    /** Waits until the panel is gone. The handle stays away for a second, so it is not in the picture either. */
    fun screenshot() {
        val h = handle ?: return
        close(now = true)
        h.visibility = View.GONE
        h.postDelayed({ service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT) }, 100)
        h.postDelayed(::showHandle, 1100)
    }

    /** What a quick button does. The ones that switch something leave the panel open, so you see that it worked. */
    fun press(q: Quick) {
        if (asks(q)) return
        val on = q.on(service) == true
        when (q) {
            Quick.SOUND -> sound()
            Quick.SCREENSHOT -> screenshot()
            Quick.VIBRATE -> try {
                audio().ringerMode = if (on) AudioManager.RINGER_MODE_NORMAL else AudioManager.RINGER_MODE_VIBRATE
            } catch (_: SecurityException) {
                sound() // The phone is on silent. Only the user may end that.
            }
            Quick.DISTURB -> {
                val notifications = service.getSystemService(NotificationManager::class.java)
                notifications.setInterruptionFilter(
                    if (on) NotificationManager.INTERRUPTION_FILTER_ALL else NotificationManager.INTERRUPTION_FILTER_PRIORITY
                )
                // An app can only end what it started itself. For the rest there is Android's own page.
                if (on && q.on(service) == true) go(Intent("android.settings.ZEN_MODE_SETTINGS"))
            }
            Quick.ROTATE -> {
                // The screen stays as it is now.
                val now = displays().getDisplay(Display.DEFAULT_DISPLAY).rotation
                if (on) Settings.System.putInt(service.contentResolver, Settings.System.USER_ROTATION, now)
                Settings.System.putInt(service.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (on) 0 else 1)
            }
            Quick.CLEAR -> {
                close(now = true)
                ClearAllService.clear()
            }
            Quick.APART -> {
                val set = Sound.load(service)
                if (!Sound.ready || set.apps.isEmpty()) return go(
                    Intent(service, MainActivity::class.java).putExtra("sound", true).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
                )
                Sound.save(service, set.copy(on = !on))
                if (!on && Sound.speaker == null) panel?.say("Starts when Bluetooth connects")
            }
            Quick.PLAY -> media(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            Quick.NEXT -> media(KeyEvent.KEYCODE_MEDIA_NEXT)
            else -> {
                if (q.tool != null) panel?.show(Pane.TOOLS, q.tool)
                q.intent(service)?.let(::go)
                if (q.global != null) {
                    close(now = true)
                    service.performGlobalAction(q.global)
                }
            }
        }
    }

    /** True when the user has to allow something first. Android's page for that opens then. */
    fun asks(q: Quick): Boolean {
        val page = q.missing(service) ?: return false
        go(Intent(page).apply { if (page != Settings.ACTION_ACCESSIBILITY_SETTINGS) data = Uri.parse("package:${service.packageName}") })
        return true
    }

    fun ask(what: Ask) = go(AskActivity.intent(service, what))

    /** Calls right away. If that isn't allowed, the phone app opens with the number filled in. */
    fun call(number: String) {
        val may = service.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        go(Intent(if (may) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))
    }

    fun write(number: String) = go(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)))

    /** Their page in the contacts app, with everything else you can do there. */
    fun page(p: Person) = go(Intent(Intent.ACTION_VIEW, p.uri))

    fun calibrate() = go(Intent(service, CalibrateActivity::class.java))
    fun placeSettings() = go(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))

    private fun go(i: Intent) {
        close(now = true)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Without this you could get another page of Android's settings that was still open.
        if (i.action?.startsWith("android.settings.") == true) i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        runCatching { service.startActivity(i) }
    }

    /** As if it was pressed on a headset: it goes to the app that plays, or played last. */
    private fun media(key: Int) {
        audio().dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        audio().dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
    }

    private fun audio() = service.getSystemService(AudioManager::class.java)

    // ---- Windows ----

    /**
     * Android's proof that this service may show windows. Once, right after an update of the app, Android forgot to
     * give it for a new window while the service was running fine. So the one from the first window is kept.
     */
    private var proof: IBinder? = null

    private fun add(v: View, p: LayoutParams): Boolean = try {
        windows.addView(v, p)
        proof = p.token
        true
    } catch (_: WindowManager.BadTokenException) {
        false // The service is being switched off.
    }

    private fun displays() = service.getSystemService(DisplayManager::class.java)

    private fun dp(v: Float) = Math.round(v * service.resources.displayMetrics.density)

    /** [place] is on the upright phone. */
    private fun params(place: Rect, name: String) = LayoutParams(
        LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        val at = upright.toScreen(RectF(place))
        x = at.left.toInt()
        y = at.top.toInt()
        width = at.width().toInt()
        height = at.height().toInt()
        gravity = Gravity.TOP or Gravity.LEFT
        fitInsetsTypes = 0
        layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        setCanPlayMoveAnimation(false)
        token = proof
        title = name
    }

    companion object {
        /** From this speed on it is a flick, in dp per second. */
        private const val FLICK = 500f

        /** The one that is running, if any. */
        var current: EdgePanel? = null
            private set
    }
}

/**
 * The phone, or a window, as if it was held upright. The panel and the handle are glued to the phone, so everything is
 * worked out in here, and only turned to how the screen is now at the very end. [turn] is a quarter turn, as in Surface.
 */
data class Upright(val turn: Int, val width: Int, val height: Int) {
    fun toScreen(r: RectF) = when (turn) {
        Surface.ROTATION_90 -> RectF(r.top, width - r.right, r.bottom, width - r.left)
        Surface.ROTATION_180 -> RectF(width - r.right, height - r.bottom, width - r.left, height - r.top)
        Surface.ROTATION_270 -> RectF(height - r.bottom, r.left, height - r.top, r.right)
        else -> RectF(r)
    }

    /** The way back, for a distance or a speed on the screen: how much of it goes to the right of the upright phone. */
    fun right(x: Float, y: Float) = when (turn) {
        Surface.ROTATION_90 -> -y
        Surface.ROTATION_180 -> -x
        Surface.ROTATION_270 -> y
        else -> x
    }

    /** And how much of it goes down. */
    fun down(x: Float, y: Float) = when (turn) {
        Surface.ROTATION_90 -> x
        Surface.ROTATION_180 -> -y
        Surface.ROTATION_270 -> -x
        else -> y
    }

    /** What to do with something of this size that was drawn upright: turn it around its left top corner, and then move it. */
    val degrees get() = -90f * turn
    val moveX get() = (if (turn == Surface.ROTATION_180) width else if (turn == Surface.ROTATION_270) height else 0).toFloat()
    val moveY get() = (if (turn == Surface.ROTATION_90) width else if (turn == Surface.ROTATION_180) height else 0).toFloat()
}

/**
 * The bar at the edge. Pull it inwards to open the panel. Hold it to move it up or down. A tap does nothing, and neither
 * does a short pull or a swipe along the side of the phone: your hand touches it all the time.
 */
@SuppressLint("ViewConstructor")
class HandleView(c: Context, private val host: EdgePanel) : View(c) {
    // You can change the display size at any time.
    private val dp get() = resources.displayMetrics.density
    private val slop get() = ViewConfiguration.get(context).scaledTouchSlop
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bar = Path()
    private var look = EdgeLook()
    private var light = true
    private var upright = Upright(0, 0, 0)

    private var speed: VelocityTracker? = null
    /** A finger is on it. */
    val touched get() = speed != null
    private var startX = 0f
    private var startY = 0f
    /** The panel is ready, but still outside the screen. */
    private var ready = false
    private var swiping = false
    /** The finger went up or down, so this touch isn't meant for the panel. */
    private var lost = false
    private var pulled = 0f

    /** The finger held it, so now it moves along. It is thicker and brighter then. */
    private var loose = false
    private val holding = Runnable {
        loose = true
        draw(Kit(context))
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        host.hold()
    }

    init {
        button("Open Edge Panel") { host.open() }
        stateListAnimator = null
        ViewCompat.addAccessibilityAction(this, "Move up") { _, _ -> host.step(-10); true }
        ViewCompat.addAccessibilityAction(this, "Move down") { _, _ -> host.step(10); true }
    }

    /** What is behind it can't be known, but apps are dark or light like the phone, and on a [wallpaper] white is best. */
    fun update(look: EdgeLook, kit: Kit, wallpaper: Boolean, upright: Upright) {
        this.look = look
        this.upright = upright
        light = kit.dark || wallpaper
        draw(kit)
    }

    private fun draw(kit: Kit) {
        val wide = if (loose) 6 else 2
        val x = (if (look.right) 11 - wide else 3) * dp
        bar.reset()
        bar.addRoundRect(x, 12 * dp, x + wide * dp, (12 + look.length) * dp, 3 * dp, 3 * dp, Path.Direction.CW)
        val color = look.shade.color(context, kit, light)
        val strength = if (loose) 1f else if (look.shown) look.opacity / 100f else 0f
        paint.color = Kit.fade(color, strength)
        // A soft edge the other way round, so it can also be seen where the guess is wrong.
        shadow.setShadowLayer(2 * dp, 0f, 0f, Kit.fade(if (color == Shade.BLACK) Color.WHITE else Color.BLACK, strength / 2))
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (paint.alpha == 0) return
        val sideways = upright.turn % 2 == 1
        upright.copy(width = if (sideways) height else width, height = if (sideways) width else height).run {
            canvas.translate(moveX, moveY)
            canvas.rotate(degrees)
        }
        canvas.save()
        canvas.clipOutPath(bar)
        canvas.drawPath(bar, shadow)
        canvas.restore()
        canvas.drawPath(bar, paint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = e.rawX
                startY = e.rawY
                ready = false
                swiping = false
                lost = false
                speed = VelocityTracker.obtain()
                postDelayed(holding, max(HOLD, ViewConfiguration.getLongPressTimeout().toLong()))
            }
            MotionEvent.ACTION_MOVE -> if (loose) host.drag(along(e)) else follow(e)
            MotionEvent.ACTION_UP -> if (loose) end() else {
                follow(e)
                val v = speed?.run { computeCurrentVelocity(1000); inward(xVelocity, yVelocity) } ?: 0f
                end()
                if (swiping) host.letGo(pulled, v) else host.letGo()
            }
            MotionEvent.ACTION_CANCEL -> {
                end(keep = false)
                host.letGo()
            }
        }
        return true
    }

    private fun inward(x: Float, y: Float) = upright.right(x, y).let { if (look.right) -it else it }

    /** How far the finger went down along the side of the phone. */
    private fun along(e: MotionEvent) = upright.down(e.rawX - startX, e.rawY - startY)

    private fun follow(e: MotionEvent) {
        // The window doesn't move, so its own coordinates are fine for the speed.
        speed?.addMovement(e)
        val far = inward(e.rawX - startX, e.rawY - startY)
        val along = abs(along(e))
        if (abs(far) > slop || along > slop) removeCallbacks(holding)
        if (!swiping && !lost) {
            if (along > START * dp && along >= far) lost = true
            else if (far > slop && !ready) {
                ready = true
                host.prepare()
            }
            if (!lost && far > START * dp) {
                swiping = true
                if (look.buzz) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            }
        }
        // From where it took hold of the finger, so nothing jumps.
        pulled = max(0f, far - START * dp)
        if (swiping) host.pull(pulled)
    }

    private fun end(keep: Boolean = true) {
        removeCallbacks(holding)
        speed?.recycle()
        speed = null
        if (!loose) return
        loose = false
        draw(Kit(context))
        host.drop(keep)
    }

    private companion object {
        /** How far the finger has to go inwards before the panel comes along, in dp. */
        const val START = 24f

        /** Milliseconds. Longer than usual, so it doesn't start to move when your hand just rests on it. */
        const val HOLD = 800L
    }
}

/** Everything in the panel's window: the panel itself and what its three dots open. */
@SuppressLint("ViewConstructor")
class PanelView(
    c: Context, private val host: EdgePanel, private val kit: Kit, private val look: EdgeLook,
    private val blur: Boolean, free: Rect, whole: Upright, pane: Pane,
) : FrameLayout(c) {
    private val across = free.width()
    private val room = free.height()
    private val glass = if (blur) Glass(c, CORNER, whole, look.right) else null

    /** What Android shows: this panel, turned back to how the phone is held, with the blur behind it. */
    val window = FrameLayout(c)
    var pane = pane
        private set
    private var tool = c.tool.takeIf { it in look.tools } ?: look.tools.first()

    private val side = if (look.right) Gravity.RIGHT else Gravity.LEFT
    // On a small screen everything above and below gets smaller first.
    private val tall = min(px(780f), room * 780 / 867)
    private val below = (room - tall) * 15 / 87

    /**
     * The panel. It is always as wide as the widest one. The part that is too wide for what is in it now is outside the
     * screen, so nothing has to be measured again when it grows or shrinks.
     */
    private val sheet = FrameLayout(c)
    private val inside = FrameLayout(c)
    private val widest = min(px(84f * Chooser.COLUMNS), across)
    /** How much of it can be seen when it is open, in pixels. */
    var wide = 0f
        private set
    private var change: Change? = null
    private var menu: Card? = null
    /** It shows everything that can be in it. */
    var choosing = false
        private set

    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private var speed: VelocityTracker? = null
    private var startX = 0f
    private var startY = 0f
    private var closing = false
    private var turning = false
    /** The finger came down on the panel, not next to it. */
    private var over = false
    private var sliding: ValueAnimator? = null

    /** 0 is outside the screen, 1 is open. */
    var shown = 1f
        set(v) {
            field = v
            place()
        }

    /**
     * How far the things in the panel came in. They go along with the panel, but after a quick pull they take a moment
     * longer. Otherwise you would never see them come.
     */
    private var fanned = 1f
    private var behind = false
    private var last = 0L
    private val coming = Runnable {
        behind = false
        val time = AnimationUtils.currentAnimationTimeMillis() - last
        fanned = min(shown, fanned + time / (FAN * ValueAnimator.getDurationScale()))
        place()
    }

    /** On its way out. Touches then already go to the app behind it. */
    var leaving = false
        private set(v) {
            if (field == v) return
            field = v
            host.switched(this)
        }

    init {
        // Android leaves out a window with a blur when it thinks nothing is drawn in it, and there it forgets that this
        // panel is turned. So the whole window says that it draws.
        window.setWillNotDraw(false)
        glass?.let(window::addView) // First: it wipes whatever is drawn before it.
        window.addView(this, LayoutParams(whole.width, whole.height, Gravity.TOP or Gravity.LEFT))
        pivotX = 0f
        pivotY = 0f
        rotation = whole.degrees
        translationX = whole.moveX
        translationY = whole.moveY
        setPadding(0, 0, 0, whole.height - free.bottom)
        addView(View(c).button("Close Edge Panel") { host.close() }, LayoutParams(MATCH_PARENT, MATCH_PARENT).apply {
            bottomMargin = -this@PanelView.paddingBottom
        })
        sheet.accessibilityPaneTitle = "Edge Panel"
        // Always the same height, so nothing jumps when you change to another panel.
        addView(sheet, LayoutParams(widest, tall, Gravity.BOTTOM or side).apply { bottomMargin = below })
        inside.shape(if (blur) kit.panel else kit.panel or (0xFF shl 24), CORNER, if (look.right) CORNER else -CORNER)
        inside.keepTouches()
        sheet.addView(inside)
        fill()
    }

    fun show(p: Pane, t: Tool = tool) {
        closeMenu()
        change?.hurry()
        if (p == pane && t == tool) return
        now(p, t)
        swap()
    }

    private fun now(p: Pane, t: Tool) {
        pane = p
        tool = t
        context.pane = p
        context.tool = t
        host.switched(this)
    }

    /** Back closes the menu or the list of all apps first. */
    fun back(): Boolean {
        if (menu != null) closeMenu()
        else if (choosing) choose(false)
        else return false
        return true
    }

    /** Changes what is in this panel, or goes back to it. Without an animation when it has to be there [now]. */
    fun choose(on: Boolean, now: Boolean = false) {
        if (on && pane == Pane.PEOPLE && !People.allowed(context)) return host.ask(Ask.PEOPLE)
        closeMenu()
        change?.hurry()
        choosing = on
        if (now) fill() else swap()
    }

    private fun width(of: Pane) =
        min(px(if (choosing) 84f * Chooser.COLUMNS else if (of == Pane.TOOLS) 158f else 84f), across)

    private fun fill() {
        inside.removeAllViews()
        add(content(pane, tool), width(pane))
        wide = width(pane).toFloat()
        place()
    }

    /** The same, but you see one go and the other come. */
    private fun swap() {
        if (shown > 0 && ValueAnimator.areAnimatorsEnabled()) Swap().start() else fill()
    }

    /** It lies against the side of the panel that is in the screen. */
    private fun add(content: View, width: Int) =
        inside.addView(content, LayoutParams(width, MATCH_PARENT, if (look.right) Gravity.LEFT else Gravity.RIGHT))

    /** Puts something in the panel [x] pixels from the left of what can be seen of it. */
    private fun put(content: View, x: Float) {
        content.translationX = if (look.right) x else x - wide + content.layoutParams.width
    }

    /** What is in the panel comes in from the side, [way] pixels. [open] goes from 0 to 1. */
    private fun fan(content: View, open: Float, way: Int = px(if (look.right) 56f else -56f)) {
        if (content is Chooser<*>) return
        val main = (content as FrameLayout).getChildAt(0)
        if (main is ChosenPane) main.fan(open, way.toFloat()) else main.comeIn(open, 2, way.toFloat())
    }

    private fun content(pane: Pane, tool: Tool): View {
        if (choosing) {
            val done = { choose(false) }
            return when (pane) {
                Pane.QUICK -> ChooseQuick(context, kit, host, done)
                Pane.PEOPLE -> ChoosePeople(context, kit, done)
                else -> ChooseApps(context, kit, done)
            }
        }
        val all = FrameLayout(context)
        val dots = Dots(context, kit).button("Choose tool or panel", soft = true) { openMenu() }
        val change = { choose(true) }
        val underDots = LayoutParams(MATCH_PARENT, MATCH_PARENT).apply { topMargin = px(52f) }
        when (pane) {
            Pane.APPS -> all.addView(AppsPane(context, kit, dots, host::start, change), underDots)
            Pane.PEOPLE -> all.addView(PeoplePane(context, kit, dots, ::openPerson, change), underDots)
            Pane.QUICK -> all.addView(QuickPane(context, kit, dots, host, change), underDots)
            Pane.TOOLS -> all.addView(toolView(tool))
        }
        // In the middle of the narrow panels, and at the same place in the wide one.
        all.addView(dots, LayoutParams(px(48f), px(48f), side).apply { setMargins(px(18f), px(4f), px(18f), 0) })
        return all
    }

    private fun toolView(tool: Tool): View {
        val view = when (tool) {
            Tool.COMPASS -> CompassTool(context, kit, host)
            Tool.COUNTER -> CounterTool(context, kit)
            Tool.TORCH -> TorchTool(context, kit)
            Tool.LEVEL -> LevelTool(context, kit, tall)
            Tool.RULER -> return RulerTool(context, kit, look.right, host::calibrate)
        }
        // A small screen can be too low for the counter with big letters. Then it scrolls.
        return ScrollView(context).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; addView(view) }
    }

    // ---- Lists that open on top of the panel ----

    /** All tools and the other panels in one list. It is the same in every panel. */
    private fun openMenu() {
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        list.setPadding(px(8f), px(8f), px(8f), px(8f))
        for (t in Tool.entries) if (t in look.tools) {
            list.addView(row(t.label, null, on = pane == Pane.TOOLS && t == tool) { show(Pane.TOOLS, t) })
        }
        list.addView(View(context).apply { setBackgroundColor(kit.border) }, LinearLayout.LayoutParams(MATCH_PARENT, px(1f)).apply {
            setMargins(px(16f), px(8f), px(16f), px(8f))
        })
        for (p in Pane.entries) if (p != Pane.TOOLS) list.addView(row(p.label, p.drawing, on = p == pane) { show(p) })

        // Out of the dots themselves.
        pop(list, "Choose tool or panel", px(8f), px(42f), room - tall - below + px(28f)) { 0 }
    }

    /** What you can do with somebody, next to their photo. */
    private fun openPerson(cell: PersonCell, friend: Friend) {
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        list.setPadding(px(8f), px(8f), px(8f), px(8f))
        fun words(text: String, size: Float, line: Float, weight: Int, color: Int, above: Float, under: Float) {
            val words = EdgeLabel(context, text, size, line, weight, color)
            words.gravity = Gravity.LEFT
            words.setPadding(px(16f), px(above), px(16f), px(under))
            list.addView(words)
        }
        words(friend.person.name, 17f, 22f, 600, kit.text, 10f, 0f)
        for (n in friend.numbers) {
            words("${n.kind}  ${n.number}", 13f, 17f, 500, kit.quiet, 4f, 2f)
            list.addView(row("Call", CALL, on = false) { host.call(n.number) })
            list.addView(row("Message", MESSAGE, on = false) { host.write(n.number) })
        }
        list.addView(row("Open contact", Pane.PEOPLE.drawing, on = false) { host.page(friend.person) })

        val at = Rect(0, 0, cell.width, cell.height)
        offsetDescendantRectToMyCoords(cell, at)
        val away = min(wide.toInt(), across - px(CARD) - px(16f)) + px(8f)
        pop(list, friend.person.name, away, wide.toInt() / 2, at.centerY()) { tall -> at.centerY() - tall / 2 }
    }

    /** A card on top of the panel, or next to it. Once it is not the [menu] any more, nothing in it can be touched. */
    private inner class Card(val card: View) : FrameLayout(context) {
        override fun dispatchTouchEvent(e: MotionEvent) = menu === this && super.dispatchTouchEvent(e)
    }

    /**
     * A card with this [list], [away] from the side of the phone. [top] gets how tall it is. It always stays next to the
     * panel. It grows out of what you tapped, which is [x] from the side of the phone and [y] from the top.
     */
    private fun pop(list: View, title: String, away: Int, x: Int, y: Int, top: (Int) -> Int) {
        closeMenu()
        // With big letters there may be no room for all of them. Then it scrolls.
        val card = ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(list) }
        card.accessibilityPaneTitle = title
        card.shape(kit.tile, CORNER).elevation = px(8f).toFloat()
        card.keepTouches()

        val high = room - tall - below + px(8f)
        val fits = room - high - px(8f)
        card.measure(MeasureSpec.makeMeasureSpec(px(CARD), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(fits, MeasureSpec.AT_MOST))
        val down = top(card.measuredHeight).coerceIn(high, high + fits - card.measuredHeight)
        val all = Card(card)
        all.addView(View(context).button("Close menu") { closeMenu() })
        all.addView(card, LayoutParams(px(CARD), card.measuredHeight, side).apply { setMargins(away, down, away, 0) })
        addView(all)
        menu = all

        card.pivotX = (if (look.right) px(CARD) + away - x else x - away).toFloat()
        card.pivotY = (y - down).toFloat()
        card.alpha = 0f
        card.scaleX = .7f
        card.scaleY = .7f
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).setInterpolator(DecelerateInterpolator(2f)).duration = 200
    }

    /** The one that is [on] now has a check instead of its [drawing]. */
    private fun row(label: String, drawing: String?, on: Boolean, press: () -> Unit): View {
        val row = LinearLayout(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = px(50f)
        row.setPadding(px(16f), 0, px(16f), 0)
        val color = if (on) kit.accent else kit.text
        val words = EdgeLabel(context, label, 17f, 22f, if (on) 600 else 500, color)
        words.gravity = Gravity.LEFT
        row.addView(words, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val picture = if (on) "M5 12.5l4.5 4.5L19 7.5" else drawing
        if (picture != null) row.addView(DrawingView(context, picture, 22f, if (on) 2f else 1.7f, color), px(22f), px(22f))
        row.isSelected = on
        return row.button(label, press = press)
    }

    /** From now on it is closed, also while you still see it go. */
    private fun closeMenu() {
        val old = menu ?: return
        menu = null
        old.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        old.card.animate().alpha(0f).scaleX(.85f).scaleY(.85f).setDuration(120).withEndAction { removeView(old) }
    }

    /** A short message. Android's own would be behind the panel. */
    fun say(message: String) {
        val note = EdgeLabel(context, message, 15f, 20f, 500, kit.text).shape(kit.tile, 24f)
        note.setPadding(px(20f), px(12f), px(20f), px(12f))
        note.elevation = px(8f).toFloat()
        note.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        addView(note, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = room * 139 / 867
        })
        val low = px(16f).toFloat()
        note.alpha = 0f
        note.translationY = low
        note.animate().alpha(1f).translationY(0f).duration = 200
        note.postDelayed({ note.animate().alpha(0f).translationY(low).setDuration(150).withEndAction { removeView(note) } }, 1500)
    }

    // ---- Sliding ----

    private fun place() {
        val away = widest - shown * wide
        sheet.translationX = if (look.right) away else -away
        if (fanned >= shown || !ValueAnimator.areAnimatorsEnabled()) fanned = shown
        else if (!behind) {
            behind = true
            last = AnimationUtils.currentAnimationTimeMillis()
            postOnAnimation(coming)
        }
        fan(inside.getChildAt(0), fanned)
        val left = if (look.right) across - widest + away else -away
        glass?.follow(RectF(left, (room - below - tall).toFloat(), left + widest, (room - below).toFloat()))
    }

    /** A finger takes over. */
    fun hold() {
        stop()
        leaving = false
    }

    fun pull(inward: Float) {
        hold()
        // With animations removed it is simply open or closed.
        if (ValueAnimator.areAnimatorsEnabled()) shown = (inward / wide).coerceIn(0f, 1f)
    }

    fun slide(open: Boolean, speed: Float) {
        halt()
        if (!open) closeMenu()
        leaving = !open
        val to = if (open) 1f else 0f
        if (shown == to || !ValueAnimator.areAnimatorsEnabled()) {
            shown = to
            if (!open) post { if (leaving) host.gone(this) }
            return
        }
        // Goes on at the speed of the finger, and never takes longer than the 300 ms from the design.
        val left = abs(to - shown) * wide
        val towards = if (open) speed else -speed
        sliding = ValueAnimator.ofFloat(shown, to).apply {
            duration = if (towards > 0) (3000 * left / towards).toLong().coerceIn(120, 300) else 300
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener { shown = it.animatedValue as Float }
            if (!open) addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) = host.gone(this@PanelView)
            })
            start()
        }
    }

    fun stop() {
        change?.hurry()
        halt()
    }

    private fun halt() {
        sliding?.removeAllListeners()
        sliding?.cancel()
        sliding = null
    }

    // ---- Something else in the panel ----

    /** What is in the panel makes place for something [new], and the panel grows or shrinks along to how wide that is. */
    private abstract inner class Change(protected val new: View, protected val next: Int) {
        protected val old: View = inside.getChildAt(0)
        protected val from = wide
        private var going: ValueAnimator? = null

        /** From 0 to 1. */
        protected var part = 0f
            set(v) {
                field = v
                wide = from + (next - from) * v
                move(v)
                place()
            }

        /** Puts both at their place. */
        protected abstract fun move(v: Float)

        /** The new one is there. */
        protected open fun there() = Unit

        open fun start() {
            change = this
            add(new, next)
            part = 0f
        }

        /** To the new one when [goal] is 1, and back to the old one when it is 0. */
        protected fun go(goal: Float, time: Long) {
            if (part == goal || !ValueAnimator.areAnimatorsEnabled()) return end(goal)
            going = ValueAnimator.ofFloat(part, goal).apply {
                duration = time
                interpolator = DecelerateInterpolator(1.5f)
                addUpdateListener { part = it.animatedValue as Float }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(a: Animator) = end(goal)
                })
                start()
            }
        }

        /** A finger came before it was there. */
        fun hurry() = going?.end() ?: end(0f)

        private fun end(goal: Float) {
            change = null
            inside.removeView(if (goal == 1f) old else new)
            part = goal
            if (goal == 1f) there()
        }
    }

    /** Both stay where they are on the screen: one fades away and the other comes in, while the side of the panel moves. */
    private inner class Swap : Change(content(pane, tool), width(pane)) {
        override fun move(v: Float) {
            for (one in listOf(old, new)) put(one, if (look.right) wide - one.layoutParams.width else 0f)
            old.transitionAlpha = (1 - v / .35f).coerceAtLeast(0f)
            if (new is Chooser<*>) new.transitionAlpha = ((v - .2f) / .8f).coerceIn(0f, 1f) else fan(new, min((v - .15f) / .85f, fanned))
        }

        override fun start() {
            old.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            super.start()
            go(1f, 300)
        }
    }

    // ---- Swiping to the next one ----

    /** What is next to this one, in the order of the menu. After the last comes the first. */
    private fun beside(step: Int): Pair<Pane, Tool> {
        val all = Tool.entries.filter { it in look.tools }.map { Pane.TOOLS to it } + (Pane.entries - Pane.TOOLS).map { it to tool }
        return all[(all.indexOf(pane to tool) + step).mod(all.size)]
    }

    /** From this one to the one beside it, like pages next to each other. */
    private inner class Turn(val step: Int, private val to: Pair<Pane, Tool> = beside(step)) :
        Change(content(to.first, to.second), width(to.first)) {
        /** How far the finger has to go for all of it, so that what is under the finger stays there. */
        private val path = if ((step > 0) == look.right) next else from.toInt()

        override fun move(v: Float) {
            put(old, if (step > 0) -v * from else v * next)
            put(new, if (step > 0) (1 - v) * from else (v - 1) * next)
            fan(new, v, px(if (step > 0) 28f else -28f))
        }

        override fun there() = now(to.first, to.second)

        fun pull(far: Float) {
            // With animations removed it only changes when you let go.
            if (ValueAnimator.areAnimatorsEnabled()) part = (far / path).coerceIn(0f, 1f)
        }

        /** [speed] in pixels per second, above 0 when going on. [far] is how far the finger went. */
        fun letGo(far: Float, speed: Float) {
            val on = if (abs(speed) > px(200f)) speed > 0 else far > path * .4f
            val goal = if (on) 1f else 0f
            val towards = if (on) speed else -speed
            go(goal, if (towards > 0) (2500 * abs(goal - part) * path / towards).toLong().coerceIn(100, 250) else 250)
        }
    }

    /** [along] is how far the finger went to the left. */
    private fun follow(along: Float) {
        val step = if (along > 0) 1 else -1
        if ((change as? Turn)?.step != step) {
            change?.hurry()
            Turn(step).start()
        }
        (change as? Turn)?.pull(abs(along))
    }

    // Swiping over the panel goes to the next one. Pushing next to it, or over a list to choose from, closes it.

    private fun onSheet(e: MotionEvent) = e.x >= sheet.x && e.x < sheet.x + sheet.width && e.y >= sheet.y && e.y < sheet.y + sheet.height

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Next to the panel it closes, and then what was going on can just go on.
                if (onSheet(e)) change?.hurry()
                over = onSheet(e)
                closing = false
                turning = false
                startX = e.x
                startY = e.y
                speed?.recycle()
                speed = VelocityTracker.obtain().apply { addMovement(e) }
            }
            MotionEvent.ACTION_MOVE -> {
                speed?.addMovement(e)
                val out = outward(e)
                val turns = !choosing && !leaving && over
                if (menu == null && (if (turns) abs(out) else out) > slop && abs(out) > abs(e.y - startY)) {
                    if (turns) turning = true else closing = true
                    if (look.buzz) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    return true
                }
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (turning) return turned(e)
        if (!closing) return false
        speed?.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> pull(wide - max(0f, outward(e) - slop))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val v = speed?.run { computeCurrentVelocity(1000); if (look.right) -xVelocity else xVelocity } ?: 0f
                slide(open = if (abs(v) > px(200f)) v > 0 else shown > .5f, speed = v)
                closing = false
            }
        }
        return true
    }

    private fun turned(e: MotionEvent): Boolean {
        speed?.addMovement(e)
        val far = startX - e.x
        // Starts where the panel took hold of the finger, so nothing jumps.
        val along = if (far > 0) max(0f, far - slop) else min(0f, far + slop)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (along != 0f) follow(along)
            MotionEvent.ACTION_UP -> {
                val v = speed?.run { computeCurrentVelocity(1000); -xVelocity } ?: 0f
                (change as? Turn)?.run { letGo(along * step, v * step) }
                turning = false
            }
            MotionEvent.ACTION_CANCEL -> {
                (change as? Turn)?.letGo(0f, 0f)
                turning = false
            }
        }
        return true
    }

    private fun outward(e: MotionEvent) = if (look.right) e.x - startX else startX - e.x

    private companion object {
        const val CORNER = 28f

        /** Milliseconds. A bit less than the panel itself takes at most. */
        const val FAN = 240f

        /** How wide the lists on top of the panel are. */
        const val CARD = 212f
        const val CALL = "M6.6 4.5h2.6l1.5 4-1.9 1.3a11 11 0 0 0 5.4 5.4l1.3-1.9 4 1.5v2.6a2 2 0 0 1-2.200 2A15.500 15.500 0 0 1 4.600 6.700a2 2 0 0 1 2-2.200z"
        const val MESSAGE = "M6 5H18A2.500 2.500 0 0 1 20.500 7.500V14A2.500 2.500 0 0 1 18 16.500H11.500L7.500 20V16.500H6A2.500 2.500 0 0 1 3.500 14V7.500A2.500 2.500 0 0 1 6 5Z"
    }
}
