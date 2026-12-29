package nl.phonekit

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.IBinder
import android.os.UserManager
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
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
 */
class EdgePanel(private val service: AccessibilityService) {
    private val windows = service.getSystemService(WindowManager::class.java)
    private var look = EdgeLook()
    private var handle: HandleView? = null
    private var panel: PanelView? = null

    private var running = false
    /** False while the screen is off or locked. */
    private var awake = false
    /** Whether Google's button bar and our lines are there. Everything here stays clear of them. */
    private var google = true
    private var lines = true
    /** Whether the lines leave one of Android's 10 blurs for the panel, and whether Android has blur switched on. */
    private var blurLeft = true
    private var blurOn = true
    private val blur get() = blurLeft && blurOn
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
     * Can be called very often. [show] is false on the lock screen and with the screen off. [google] is false when an app
     * hides Google's button bar. Without that and without our [lines] there is room at that side too. [blur] is false
     * when the lines need all of Android's blurs themselves. The panel is then solid.
     */
    fun visible(show: Boolean, google: Boolean, lines: Boolean, blur: Boolean) {
        val home = lines && HomeFront.visible && !HomeFront.light
        if (show == awake && google == this.google && lines == this.lines && blur == blurLeft && home == wallpaper) return
        val other = blur != blurLeft || lines != this.lines
        awake = show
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
            if (freeSpace() != free) update()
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
        val before = free
        free = freeSpace()
        val p = panel
        if (!awake) close(now = true)
        // A panel that is just closing must not come back, for example because the app you started goes full screen.
        else if (p != null && p.leaving) { if (free.width() != before.width()) close(now = true) }
        else if (p != null && (again || free != before)) remake(p)

        val old = handle
        if (!awake && old == null) return
        val h = old ?: HandleView(service, this)
        h.update(look, Kit(service), wallpaper)
        if (old != null) windows.updateViewLayout(h, handleParams())
        else if (add(h, handleParams())) handle = h
        showHandle()
    }

    /** It is away while the panel is open, but not under a finger that is still pulling: then Android would end the swipe. */
    private fun showHandle() {
        val h = handle ?: return
        h.visibility = if (awake && (panel == null || h.touched)) View.VISIBLE else View.GONE
    }

    /** The screen without the button bar, if it is there. */
    private fun freeSpace(bar: Boolean = google || lines): Rect {
        val m = windows.maximumWindowMetrics
        val all = Rect(m.bounds)
        if (bar) all.inset(m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()))
        return all
    }

    private fun handleParams() = params(dp(14f), handleHeight(), "Phone Kit handle").apply {
        x = if (look.right) free.right - width else free.left
        y = dragged ?: handleTop(look)
    }

    private fun handleHeight() = min(dp(look.touch.toFloat()), freeSpace(bar = true).height())

    private fun handleTop(l: EdgeLook): Int {
        // Always as if the bar is there, so the handle doesn't jump when an app goes full screen.
        val room = freeSpace(bar = true)
        return room.top + (l.top * room.height()).toInt().coerceIn(0, room.height() - handleHeight())
    }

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
        val room = freeSpace(bar = true)
        if (keep) put(EdgeLook.heightAt((y - room.top) / room.height().toFloat())) else update()
    }

    /** For TalkBack. */
    fun step(by: Int) = put(look.height + by)

    private fun put(height: Int) {
        look = look.copy(height = height.coerceIn(0, 100))
        EdgeStore.save(service, look)
        update()
    }

    // ---- The panel ----

    /** A finger is on the handle: puts the panel ready, still outside the screen. */
    fun prepare() {
        panel?.hold() ?: make(service.pane, 0f)
    }

    /** The side of the panel follows the finger. */
    fun pull(screenX: Float) {
        val inward = if (look.right) free.right - screenX else screenX - free.left
        panel?.pull(inward)
    }

    /** The finger let go. [speed] in pixels per second, above 0 when opening. */
    fun letGo(speed: Float, open: Boolean) {
        val p = panel ?: return
        p.slide(open, speed)
        if (open) showHandle()
    }

    /** Opens without a finger on it. */
    fun open(pane: Pane = service.pane, message: String? = null) {
        if (!awake) return
        close(now = true)
        make(pane, 0f)
        val p = panel ?: return
        p.slide(true, 0f)
        if (message != null) p.say(message)
        showHandle()
    }

    /** Puts an open panel back after something changed. A finger that was pulling it out just goes on. */
    private fun remake(p: PanelView) {
        val shown = if (handle?.touched == true) p.shown else 1f
        close(now = true)
        make(p.pane, shown)
        showHandle()
    }

    fun close(now: Boolean = false) {
        val p = panel ?: return
        if (!now) return if (p.leaving) Unit else p.slide(false, 0f)
        p.stop()
        windows.removeViewImmediate(p)
        panel = null
        showHandle()
    }

    /** This panel has reached the edge. */
    fun gone(p: PanelView) {
        if (panel === p) close(now = true)
    }

    private fun make(pane: Pane, shown: Float) {
        val m = windows.maximumWindowMetrics
        val camera = m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())
        val hidden = if (look.right) camera.right - (m.bounds.right - free.right) else camera.left - free.left
        val middle = handleTop(look) + handleHeight() / 2 - free.top
        val p = PanelView(service, this, Kit(service), look, blur, free, whole(), max(0, hidden), middle, pane)
        p.shown = shown
        if (add(p, panelParams(p))) panel = p
    }

    /**
     * What the panel's window covers. Our lines tell the panel when they are used, but Google's own buttons don't. So
     * without the lines the window lies over those buttons too, and a tap there closes the panel, like one next to it.
     */
    private fun whole() = if (google && !lines) Rect(windows.maximumWindowMetrics.bounds) else free

    private fun panelParams(p: PanelView): LayoutParams {
        val all = whole()
        return params(all.width(), all.height(), "Phone Kit panel").apply {
            x = all.left
            y = all.top
            // Without this, a level or ruler would turn the screen as soon as you put the phone on its side.
            if (p.pane == Pane.TOOLS) screenOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
            if (p.leaving) flags = flags or LayoutParams.FLAG_NOT_TOUCHABLE
        }
    }

    /** The panel shows something else now, or starts to close. */
    fun switched(p: PanelView) {
        if (panel === p) windows.updateViewLayout(p, panelParams(p))
    }

    // ---- What the buttons do ----

    fun start(cell: AppCell) {
        runCatching { Apps.start(service, cell.app ?: return, cell.place()) }
        close()
    }

    /** Android's own volume sliders, where you can also switch to vibrate or silent. */
    fun sound() {
        close()
        service.getSystemService(AudioManager::class.java)
            .adjustSuggestedStreamVolume(AudioManager.ADJUST_SAME, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI)
    }

    /** Waits until the panel is gone. The handle stays away for a second, so it is not in the picture either. */
    fun screenshot() {
        val h = handle ?: return
        close(now = true)
        h.visibility = View.GONE
        h.postDelayed({ service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT) }, 100)
        h.postDelayed(::showHandle, 1100)
    }

    fun lock() {
        close(now = true)
        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
    }

    fun calibrate() {
        close(now = true)
        service.startActivity(Intent(service, CalibrateActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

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

    private fun params(w: Int, h: Int, name: String) = LayoutParams(
        w, h, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        fitInsetsTypes = 0
        layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        setCanPlayMoveAnimation(false)
        token = proof
        title = name
    }

    companion object {
        /** The one that is running, if any. */
        var current: EdgePanel? = null
            private set
    }
}

/** The bar at the edge. Swipe it inwards or tap it. Hold it to move it up or down. */
@SuppressLint("ViewConstructor")
class HandleView(c: Context, private val host: EdgePanel) : View(c) {
    private val dp = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bar = Path()
    private var look = EdgeLook()
    private var light = true

    private var speed: VelocityTracker? = null
    /** A finger is on it. */
    val touched get() = speed != null
    private var startX = 0f
    private var startY = 0f
    private var swiping = false
    private var pulled = 0f
    private var farthest = 0f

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
    fun update(look: EdgeLook, kit: Kit, wallpaper: Boolean) {
        this.look = look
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
                farthest = 0f
                swiping = false
                speed = VelocityTracker.obtain()
                postDelayed(holding, ViewConfiguration.getLongPressTimeout().toLong())
                host.prepare()
            }
            MotionEvent.ACTION_MOVE -> if (loose) host.drag(e.rawY - startY) else follow(e)
            MotionEvent.ACTION_UP -> if (loose) end() else {
                follow(e)
                val v = inward()
                val still = still(e)
                end()
                when {
                    swiping -> host.letGo(v, open = if (abs(v) > FLING * dp) v > 0 else pulled > farthest / 2)
                    // A tap on something you can't see is never meant for it.
                    else -> host.letGo(0f, open = still && look.shown)
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                end(keep = false)
                host.letGo(0f, open = false)
            }
        }
        return true
    }

    private fun still(e: MotionEvent) = abs(e.rawX - startX) < slop && abs(e.rawY - startY) < slop

    private fun follow(e: MotionEvent) {
        // The window doesn't move, so its own coordinates are fine for the speed.
        speed?.addMovement(e)
        pulled = if (look.right) startX - e.rawX else e.rawX - startX
        farthest = max(farthest, pulled)
        if (!still(e)) removeCallbacks(holding)
        if (pulled > slop) swiping = true
        if (swiping) host.pull(e.rawX)
    }

    private fun inward(): Float {
        val v = speed ?: return 0f
        v.computeCurrentVelocity(1000)
        return if (look.right) -v.xVelocity else v.xVelocity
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
        const val FLING = 200f
    }
}

/** Everything in the panel's window: the panel itself and what its three dots open. */
@SuppressLint("ViewConstructor")
class PanelView(
    c: Context, private val host: EdgePanel, private val kit: Kit, private val look: EdgeLook,
    private val blur: Boolean, free: Rect, whole: Rect, private val camera: Int, private val handle: Int, pane: Pane,
) : FrameLayout(c) {
    private val across = free.width()
    private val room = free.height()
    var pane = pane
        private set
    private var tool = c.tool.takeIf { it in look.tools } ?: look.tools.first()

    private val side = if (look.right) Gravity.RIGHT else Gravity.LEFT
    // On a small screen, or when the phone lies on its side, everything above and below gets smaller first.
    private val tall = min(px(780f), room * 780 / 867)
    private val below = (room - tall) * 15 / 87

    private val sheet = FrameLayout(c)
    private var menu: View? = null
    private var choosing = false

    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private var speed: VelocityTracker? = null
    private var startX = 0f
    private var startY = 0f
    private var closing = false
    private var sliding: ValueAnimator? = null

    /** 0 is outside the screen, 1 is open. */
    var shown = 1f
        set(v) {
            field = v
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
        setPadding(free.left - whole.left, free.top - whole.top, whole.right - free.right, whole.bottom - free.bottom)
        addView(View(c).button("Close Edge Panel") { host.close() }, LayoutParams(MATCH_PARENT, MATCH_PARENT).apply {
            setMargins(-paddingLeft, -paddingTop, -paddingRight, -paddingBottom)
        })
        sheet.accessibilityPaneTitle = "Edge Panel"
        addView(sheet)
        fill()
    }

    private fun show(p: Pane) {
        if (p == pane) return closeMenu()
        pane = p
        context.pane = p
        fill()
        host.switched(this)
    }

    /** Back closes the menu or the list of all apps first. */
    fun back(): Boolean {
        if (menu != null) closeMenu()
        else if (choosing) choose(false)
        else return false
        return true
    }

    private fun choose(on: Boolean) {
        choosing = on
        fill()
    }

    private fun fill() {
        closeMenu()
        sheet.removeAllViews()
        val wide = min(px(if (choosing) 84f * ChooseApps.COLUMNS else if (pane == Pane.TOOLS) 158f else 84f), across - camera)
        val out = if (look.right) CORNER else -CORNER
        if (blur) sheet.addView(Glass(context, CORNER, out))
        val inside = FrameLayout(context).shape(if (blur) kit.panel else kit.panel or (0xFF shl 24), CORNER, out)
        inside.keepTouches()
        if (look.right) inside.setPadding(0, 0, camera, 0) else inside.setPadding(camera, 0, 0, 0)
        val small = !choosing && pane != Pane.TOOLS
        val high = if (small) WRAP_CONTENT else MATCH_PARENT
        inside.addView(content(), LayoutParams(MATCH_PARENT, high))
        sheet.addView(inside, LayoutParams(MATCH_PARENT, high))

        sheet.layoutParams = LayoutParams(wide + camera, if (small) WRAP_CONTENT else tall, Gravity.BOTTOM or side)
            .apply { setMargins(0, room - tall - below, 0, below) }
        place()
    }

    private fun content(): View {
        if (choosing) return ChooseApps(context, kit) { choose(false) }
        val all = FrameLayout(context)
        val underDots = LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(52f) }
        when (pane) {
            Pane.APPS -> all.addView(AppsPane(context, kit, host::start) { choose(true) }, underDots)
            Pane.QUICK -> all.addView(QuickPane(context, kit, host), underDots)
            Pane.TOOLS -> all.addView(toolView())
        }
        val dots = "M10.1 5.5a1.9 1.9 0 1 0 3.8 0a1.9 1.9 0 1 0 -3.8 0ZM10.1 12a1.9 1.9 0 1 0 3.8 0a1.9 1.9 0 1 0 -3.8 0Z" +
            "M10.1 18.5a1.9 1.9 0 1 0 3.8 0a1.9 1.9 0 1 0 -3.8 0Z"
        val spoken = if (pane == Pane.TOOLS) "Choose tool or panel" else "Choose panel"
        val more = DrawingView(context, dots, 24f, 0f, kit.text, filled = true).button(spoken) { openMenu() }
        val at = if (pane == Pane.TOOLS) side else Gravity.CENTER_HORIZONTAL
        all.addView(more, LayoutParams(px(48f), px(48f), at).apply { setMargins(px(6f), px(4f), px(6f), 0) })
        return all
    }

    private fun toolView(): View {
        val view = when (tool) {
            Tool.COMPASS -> CompassTool(context, kit)
            Tool.COUNTER -> CounterTool(context, kit)
            Tool.TORCH -> TorchTool(context, kit)
            Tool.LEVEL -> LevelTool(context, kit, tall)
            Tool.RULER -> return RulerTool(context, kit, look.right, host::calibrate)
        }
        // On its side the phone can be too low for the counter with big letters. Then it scrolls.
        return ScrollView(context).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; addView(view) }
    }

    // ---- The three dots ----

    /** The other panels come out next to a small panel. In the tools panel they are below the tools, in one list. */
    private fun openMenu() {
        val all = FrameLayout(context)
        all.addView(View(context).button("Close menu") { closeMenu() })
        val card = if (pane == Pane.TOOLS) toolMenu() else switcher()
        card.elevation = px(8f).toFloat()
        card.keepTouches()
        all.addView(card, if (pane == Pane.TOOLS) LayoutParams(px(212f), WRAP_CONTENT, side).apply {
            setMargins(px(8f) + camera, room - tall - below + px(8f), px(8f) + camera, px(8f))
        } else LayoutParams(px(48f), WRAP_CONTENT, side).apply {
            val next = wide() + px(10f)
            setMargins(next, min(sheet.top - this@PanelView.paddingTop, room - px(152f)), next, 0)
        })
        card.alpha = 0f
        card.translationX = px(if (look.right) 24f else -24f).toFloat()
        card.animate().alpha(1f).translationX(0f).duration = 150
        addView(all)
        menu = all
    }

    private fun switcher(): View {
        val keys = Stack(context, 4f)
        keys.accessibilityPaneTitle = "Choose panel"
        for (p in Pane.entries) {
            val on = p == pane
            val key = DrawingView(context, p.drawing, 24f, 1.7f, if (on) kit.onAccent else kit.text)
            key.isSelected = on
            keys.put(key.shape(if (on) kit.accent else 0, 24f).button(p.label) { show(p) }, px(48f), px(48f))
        }
        return keys.shape(kit.tile, 24f)
    }

    private fun toolMenu(): View {
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        list.setPadding(px(8f), px(8f), px(8f), px(8f))
        for (t in Tool.entries) if (t in look.tools) {
            list.addView(row(t.label, if (t == tool) "M5 12.5l4.5 4.5L19 7.5" else null, on = t == tool) { pick(t) })
        }
        list.addView(View(context).apply { setBackgroundColor(kit.border) }, LinearLayout.LayoutParams(MATCH_PARENT, px(1f)).apply {
            setMargins(px(16f), px(8f), px(16f), px(8f))
        })
        for (p in Pane.entries) if (p != Pane.TOOLS) list.addView(row(p.label, p.drawing, on = false) { show(p) })
        // On its side the phone is too low for all of them.
        val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(list) }
        scroll.accessibilityPaneTitle = "Choose tool or panel"
        return scroll.shape(kit.tile, CORNER)
    }

    private fun row(label: String, drawing: String?, on: Boolean, press: () -> Unit): View {
        val row = LinearLayout(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = px(50f)
        row.setPadding(px(16f), 0, px(16f), 0)
        val color = if (on) kit.accent else kit.text
        val words = EdgeLabel(context, label, 17f, 22f, if (on) 600 else 500, color)
        words.gravity = Gravity.LEFT
        row.addView(words, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (drawing != null) row.addView(DrawingView(context, drawing, 22f, if (on) 2f else 1.7f, color), px(22f), px(22f))
        row.isSelected = on
        return row.button(label, press)
    }

    private fun closeMenu() {
        menu?.let { removeView(it) }
        menu = null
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
        note.postDelayed({ removeView(note) }, 1500)
    }

    private fun pick(t: Tool) {
        tool = t
        context.tool = t
        fill()
    }

    /** A panel that is not as high as the screen comes out next to the [handle]. */
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val highest = paddingTop + room - tall - below
        val lowest = paddingTop + room - below - sheet.height
        sheet.offsetTopAndBottom((paddingTop + handle - sheet.height / 2).coerceIn(highest, max(highest, lowest)) - sheet.top)
    }

    // ---- Sliding ----

    private fun wide() = sheet.layoutParams.width

    private fun place() {
        val away = (1 - shown) * wide()
        sheet.translationX = if (look.right) away else -away
    }

    /** A finger takes over. */
    fun hold() {
        stop()
        leaving = false
    }

    fun pull(inward: Float) {
        hold()
        // With animations removed it is simply open or closed.
        if (ValueAnimator.areAnimatorsEnabled()) shown = (inward / wide()).coerceIn(0f, 1f)
    }

    fun slide(open: Boolean, speed: Float) {
        stop()
        if (!open) closeMenu()
        leaving = !open
        val to = if (open) 1f else 0f
        if (shown == to || !ValueAnimator.areAnimatorsEnabled()) {
            shown = to
            if (!open) post { if (leaving) host.gone(this) }
            return
        }
        // Goes on at the speed of the finger, and never takes longer than the 300 ms from the design.
        val left = abs(to - shown) * wide()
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
        sliding?.removeAllListeners()
        sliding?.cancel()
        sliding = null
    }

    // Pushing the panel back to the edge closes it.

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                closing = false
                startX = e.x
                startY = e.y
                speed?.recycle()
                speed = VelocityTracker.obtain().apply { addMovement(e) }
            }
            MotionEvent.ACTION_MOVE -> {
                speed?.addMovement(e)
                val out = outward(e)
                if (menu == null && out > slop && out > abs(e.y - startY)) {
                    closing = true
                    return true
                }
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!closing) return false
        speed?.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> pull(wide() - max(0f, outward(e) - slop))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val v = speed?.run { computeCurrentVelocity(1000); if (look.right) -xVelocity else xVelocity } ?: 0f
                slide(open = if (abs(v) > px(200f)) v > 0 else shown > .5f, speed = v)
                closing = false
            }
        }
        return true
    }

    private fun outward(e: MotionEvent) = if (look.right) e.x - startX else startX - e.x

    private companion object {
        const val CORNER = 28f
    }
}

/** Four buttons for things you do often. */
@SuppressLint("ViewConstructor")
class QuickPane(c: Context, private val kit: Kit, host: EdgePanel) : ScrollView(c) {
    private val list = Stack(c, 14f).apply { setPadding(0, px(4f), 0, px(20f)) }
    private val light = add("Flashlight", "M8 3.5h8v3L14 10v9a1.5 1.5 0 0 1-1.5 1.5h-1A1.5 1.5 0 0 1 10 19v-9L8 6.5zM8 6.7h8M12 12.5v2") { torch.switch() }
    private val torch: Torch = Torch(c) { on, free ->
        light.getChildAt(0).shape(if (on) kit.accent else kit.onPanel, 24f)
        (light.getChildAt(0) as DrawingView).color(if (on) kit.onAccent else kit.text)
        light.isEnabled = free
        light.stateDescription = if (on) "On" else "Off"
    }

    init {
        isVerticalScrollBarEnabled = false
        addView(list)
        add("Sound", "M4 9.5h3.5L12 5.5v13l-4.5-4H4zM15.5 9a4.2 4.2 0 0 1 0 6M18 6.5a8 8 0 0 1 0 11") { host.sound() }
        add(
            "Screenshot", "M10.5 8.5H13.5A2 2 0 0 1 15.5 10.5V13.5A2 2 0 0 1 13.5 15.5H10.5A2 2 0 0 1 8.5 13.5V10.5A2 2 0 0 1 10.5 8.5Z" +
                "M4 8.5V6a2 2 0 0 1 2-2h2.5M15.5 4H18a2 2 0 0 1 2 2v2.5M20 15.5V18a2 2 0 0 1-2 2h-2.5M8.5 20H6a2 2 0 0 1-2-2v-2.5",
        ) { host.screenshot() }
        add(
            "Lock", "M8 10.5H16A3 3 0 0 1 19 13.5V17.5A3 3 0 0 1 16 20.5H8A3 3 0 0 1 5 17.5V13.5A3 3 0 0 1 8 10.5Z" +
                "M8 10.5V8a4 4 0 0 1 8 0v2.5M12 14.5v2",
        ) { host.lock() }
    }

    private fun add(name: String, drawing: String, press: () -> Unit): Stack {
        val key = Stack(context, 4f)
        key.put(DrawingView(context, drawing, 24f, 1.7f, kit.text).shape(kit.onPanel, 24f), px(48f), px(48f))
        val words = EdgeLabel(context, name, 13f, 17f, 500, kit.text).oneLine(78f)
        words.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        key.put(words)
        list.put(key.button(name, press), MATCH_PARENT)
        return key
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
