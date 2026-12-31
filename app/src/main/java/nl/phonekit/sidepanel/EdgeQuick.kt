package nl.phonekit

import android.accessibilityservice.AccessibilityService
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.util.TypedValue
import android.view.View
import nl.phonekit.EdgeStore.quickButtons

/**
 * Everything that can be a quick button. It opens one of Android's own screens ([page]), does something that Android lets
 * this service do ([global]) or shows a [tool] in the panel. What the others do is in [EdgePanel.press]. The names are saved.
 */
enum class Quick(val label: String, val drawing: String, val page: String? = null, val global: Int? = null, val tool: Tool? = null) {
    FLASHLIGHT("Flashlight", "M8 3.5h8v3L14 10v9a1.5 1.5 0 0 1-1.5 1.5h-1A1.5 1.5 0 0 1 10 19v-9L8 6.5zM8 6.7h8M12 12.5v2"),
    SOUND("Volume", "M4 9.5h3.5L12 5.5v13l-4.5-4H4zM15.5 9a4.2 4.2 0 0 1 0 6M18 6.5a8 8 0 0 1 0 11"),
    APART("App sound", "M3.5 10h2.6L10 6.5v11L6.1 14H3.5zM12.8 9.6a3.6 3.6 0 0 1 0 4.8M15.5 4.5H19A1.5 1.5 0 0 1 20.5 6V18A1.5 1.5 0 0 1 19 19.5H15.5M17.5 16.6v.01"),
    SCREENSHOT(
        "Screenshot", "M10.5 8.5H13.5A2 2 0 0 1 15.5 10.5V13.5A2 2 0 0 1 13.5 15.5H10.5A2 2 0 0 1 8.5 13.5V10.5A2 2 0 0 1 10.5 8.5Z" +
            "M4 8.5V6a2 2 0 0 1 2-2h2.5M15.5 4H18a2 2 0 0 1 2 2v2.5M20 15.5V18a2 2 0 0 1-2 2h-2.5M8.5 20H6a2 2 0 0 1-2-2v-2.5",
    ),
    LOCK(
        "Lock", "M8 10.5H16A3 3 0 0 1 19 13.5V17.5A3 3 0 0 1 16 20.5H8A3 3 0 0 1 5 17.5V13.5A3 3 0 0 1 8 10.5Z" +
            "M8 10.5V8a4 4 0 0 1 8 0v2.5M12 14.5v2",
        global = AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN,
    ),
    VIBRATE("Vibrate", "M10 5.5H14A1.5 1.5 0 0 1 15.5 7V17A1.5 1.5 0 0 1 14 18.5H10A1.5 1.5 0 0 1 8.5 17V7A1.5 1.5 0 0 1 10 5.5ZM5.5 8.5v7M2.8 10.5v3M18.5 8.5v7M21.2 10.5v3"),
    DISTURB("Do not disturb", "M3.8 12a8.2 8.2 0 1 0 16.4 0a8.2 8.2 0 1 0 -16.4 0ZM8.5 12h7"),
    ROTATE(
        "Auto-rotate", "M10.7 8.5H13.3A1 1 0 0 1 14.3 9.5V14.5A1 1 0 0 1 13.3 15.5H10.7A1 1 0 0 1 9.7 14.5V9.5A1 1 0 0 1 10.7 8.5Z" +
            "M4.2 13.2A8 8 0 0 1 17.6 6.3M17.9 3v3.6h-3.6M19.8 10.8A8 8 0 0 1 6.4 17.7M6.1 21v-3.6h3.6",
    ),
    BRIGHTNESS(
        "Brightness", "M8 12a4 4 0 1 0 8 0a4 4 0 1 0 -8 0ZM12 3v1.8M12 19.2V21M3 12h1.8M19.2 12H21M5.6 5.6l1.3 1.3M17.1 17.1l1.3 1.3M5.6 18.4l1.3-1.3M17.1 6.9l1.3-1.3",
        page = "com.android.intent.action.SHOW_BRIGHTNESS_DIALOG",
    ),
    INTERNET(
        "Internet", "M3 9.6a13 13 0 0 1 18 0M6.2 13.1a8.4 8.4 0 0 1 11.6 0M9.3 16.4a3.9 3.9 0 0 1 5.4 0M12 19.4v.01",
        page = Settings.Panel.ACTION_INTERNET_CONNECTIVITY,
    ),
    BLUETOOTH("Bluetooth", "M7 7.8l10 8.4-5 4.3v-17l5 4.3L7 16.2", page = Settings.ACTION_BLUETOOTH_SETTINGS),
    HOTSPOT(
        "Hotspot", "M10.8 12a1.2 1.2 0 1 0 2.4 0a1.2 1.2 0 1 0 -2.4 0ZM8.4 15.6a5.1 5.1 0 0 1 0-7.2M15.6 8.4a5.1 5.1 0 0 1 0 7.2" +
            "M5.6 18.4a9 9 0 0 1 0-12.8M18.4 5.6a9 9 0 0 1 0 12.8",
        page = "android.settings.TETHER_SETTINGS",
    ),
    NFC("NFC", "M6 14.5a5 5 0 0 0 0-5M9.5 16.5a9 9 0 0 0 0-9M13 18.5a13 13 0 0 0 0-13M16.5 20.5a17 17 0 0 0 0-17", page = Settings.ACTION_NFC_SETTINGS),
    PLAY("Play/pause", "M4.5 6v12l8.5-6zM16.5 6.5v11M20 6.5v11"),
    NEXT("Next track", "M6 6v12l9.5-6zM18.5 6.5v11"),
    NOTIFICATIONS(
        "Notifications", "M6 16.5V11a6 6 0 0 1 12 0v5.5l1.5 1.5h-15zM10 20.8a2.4 2.4 0 0 0 4 0",
        global = AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS,
    ),
    SETTINGS(
        "Quick Settings", "M4 8h8.6M17 8h3M4 16h3M11.4 16H20M12.6 8a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0 -4.4 0ZM7 16a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0 -4.4 0Z",
        global = AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS,
    ),
    RECENTS(
        "Recent apps", "M8.5 4.5H15.5A2 2 0 0 1 17.5 6.5V17.5A2 2 0 0 1 15.5 19.5H8.5A2 2 0 0 1 6.5 17.5V6.5A2 2 0 0 1 8.5 4.5ZM3 7.5v9M21 7.5v9",
        global = AccessibilityService.GLOBAL_ACTION_RECENTS,
    ),
    CLEAR(
        "Clear all", "M7.5 4.5H16.5A2 2 0 0 1 18.5 6.5V17.5A2 2 0 0 1 16.5 19.5H7.5A2 2 0 0 1 5.5 17.5V6.5A2 2 0 0 1 7.5 4.5Z" +
            "M9.2 9.2l5.6 5.6M14.8 9.2l-5.6 5.6",
    ),
    POWER("Power menu", "M12 3.5v8M7.2 6.2a8 8 0 1 0 9.6 0", global = AccessibilityService.GLOBAL_ACTION_POWER_DIALOG),
    CAMERA(
        "Camera", "M5 7.5h2.8L9.3 5h5.4l1.5 2.5H19a2 2 0 0 1 2 2V17a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V9.5a2 2 0 0 1 2-2zM8.7 13a3.3 3.3 0 1 0 6.6 0a3.3 3.3 0 1 0 -6.6 0Z",
        page = MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA,
    ),
    TIMER("Timer", "M4.8 13.3a7.2 7.2 0 1 0 14.4 0a7.2 7.2 0 1 0 -14.4 0ZM12 13.3V9.3M9.5 3h5M12 3v3", page = AlarmClock.ACTION_SHOW_TIMERS),
    ALARM(
        "Alarm", "M5 13a7 7 0 1 0 14 0a7 7 0 1 0 -14 0ZM12 9.2V13l2.6 1.7M3.4 7.4l3.2-2.9M20.6 7.4l-3.2-2.9",
        page = AlarmClock.ACTION_SHOW_ALARMS,
    ),
    CALCULATOR(
        "Calculator", "M7.5 3.5H16.5A2 2 0 0 1 18.5 5.5V18.5A2 2 0 0 1 16.5 20.5H7.5A2 2 0 0 1 5.5 18.5V5.5A2 2 0 0 1 7.5 3.5Z" +
            "M9 7.5h6M9 12v.01M12 12v.01M15 12v.01M9 16.2v.01M12 16.2v.01M15 16.2v.01",
    ),
    WALLET("Wallet", "M17 7.5V6a1.5 1.5 0 0 0-1.5-1.5H5.5a1.5 1.5 0 0 0 0 3H18.5A1.5 1.5 0 0 1 20 9V17.5A2 2 0 0 1 18 19.5H6A2 2 0 0 1 4 17.5V6M16.2 13.5v.01"),
    RULER("Ruler", Pane.TOOLS.drawing, tool = Tool.RULER),
    COMPASS("Compass", "M3.8 12a8.2 8.2 0 1 0 16.4 0a8.2 8.2 0 1 0 -16.4 0ZM15.7 8.3l-2.1 5.3-5.3 2.1 2.1-5.3z", tool = Tool.COMPASS),
    LEVEL(
        "Level", "M4.5 8H19.5A2 2 0 0 1 21.5 10V14A2 2 0 0 1 19.5 16H4.5A2 2 0 0 1 2.5 14V10A2 2 0 0 1 4.5 8ZM8.5 8v8M15.5 8v8M10.8 12a1.2 1.2 0 1 0 2.4 0a1.2 1.2 0 1 0 -2.4 0Z",
        tool = Tool.LEVEL,
    ),
    COUNTER("Counter", "M4 12h7M7.5 8.5v7M14.8 8.8L18 6.5v11", tool = Tool.COUNTER);

    /** The screen or the app that this opens. Null when the phone doesn't have it. */
    fun intent(c: Context): Intent? = when (this) {
        CALCULATOR -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)
        WALLET -> c.packageManager.getLaunchIntentForPackage("com.google.android.apps.walletnfcrel")
        else -> page?.let(::Intent)
    }?.takeIf { it.resolveActivity(c.packageManager) != null }

    /** False when it can't do anything on this phone, or when its tool is switched off. */
    fun there(c: Context, tools: Set<Tool>) = when {
        tool != null -> tool in tools
        this == NFC -> c.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC)
        page != null || this == CALCULATOR || this == WALLET -> intent(c) != null
        else -> true
    }

    /** Whether it is on now, for the ones that switch something. [QuickPane] looks at the flashlight itself. */
    fun on(c: Context): Boolean? = when (this) {
        VIBRATE -> c.getSystemService(AudioManager::class.java).ringerMode == AudioManager.RINGER_MODE_VIBRATE
        DISTURB -> c.getSystemService(NotificationManager::class.java).currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
        ROTATE -> Settings.System.getInt(c.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
        APART -> Sound.ready && Sound.load(c).on
        else -> null
    }

    /** Android's page where the user still has to allow this. */
    fun missing(c: Context): String? = when (this) {
        DISTURB -> "android.settings.NOTIFICATION_POLICY_ACCESS_DETAIL_SETTINGS"
            .takeIf { !c.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted }
        ROTATE -> Settings.ACTION_MANAGE_WRITE_SETTINGS.takeIf { !Settings.System.canWrite(c) }
        CLEAR -> Settings.ACTION_ACCESSIBILITY_SETTINGS.takeIf { !ClearAllService.there() }
        else -> null
    }

    companion object {
        /** The ones that can be in the panel on this phone. */
        fun all(c: Context) = EdgeStore.load(c).tools.let { tools -> entries.filter { it.there(c, tools) } }
    }
}

@SuppressLint("ViewConstructor")
class QuickCell(
    c: Context, private val kit: Kit, private val icon: DrawingView = DrawingView(c, "", 24f, 1.7f, kit.text),
) : Cell(c, kit, 4f, 7f, icon, 48f) {
    private var back = kit.onPanel
    private var front = kit.text
    private var on: Boolean? = null
    private var turning: ValueAnimator? = null

    init {
        icon.shape(back, 24f)
    }

    fun show(q: Quick, chosen: Boolean? = null) {
        icon.draw(q.drawing)
        show(q.name, q.label, chosen)
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        name.oneLine(74f)
    }

    /** For a button that switches something. It is not [free] when Android doesn't let it right now. */
    fun state(on: Boolean, free: Boolean = true) {
        isEnabled = free
        stateDescription = if (on) "On" else "Off"
        if (on == this.on) return
        val known = this.on != null
        this.on = on
        turning?.cancel()
        // Only when it changes while you look at it, not when the panel opens.
        if (known) turning = ValueAnimator.ofFloat(0f, 1f).apply {
            val was = back to front
            duration = 200
            addUpdateListener {
                val mix = ArgbEvaluator()
                paint(mix.evaluate(animatedFraction, was.first, back(on)) as Int, mix.evaluate(animatedFraction, was.second, front(on)) as Int)
            }
            start()
        } else paint(back(on), front(on))
    }

    private fun back(on: Boolean) = if (on) kit.accent else kit.onPanel
    private fun front(on: Boolean) = if (on) kit.onAccent else kit.text

    private fun paint(back: Int, front: Int) {
        this.back = back
        this.front = front
        icon.setBackgroundColor(back)
        icon.color(front)
    }
}

/** Buttons for things you do often. It only listens to what they switch while it can be seen. */
@SuppressLint("ViewConstructor")
class QuickPane(c: Context, kit: Kit, dots: Dots, private val host: EdgePanel, change: () -> Unit) :
    ChosenPane(c, kit, dots, "Add or remove buttons", change) {
    private val buttons: Map<Quick, QuickCell> = Quick.all(c).let { all -> saved.mapNotNull { name -> all.find { it.name == name } } }.associateWith { q ->
        QuickCell(c, kit).apply {
            show(q)
            button(q.label) { if (q == Quick.FLASHLIGHT) torch?.switch() else host.press(q) }
        }
    }
    private val torch: Torch? = buttons[Quick.FLASHLIGHT]?.let { Torch(c, it::state) }

    override var saved: List<String>
        get() = context.quickButtons
        set(v) {
            context.quickButtons = v
        }

    private val changed = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = look()
    }
    private val sound = { look() }
    private val turning = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(self: Boolean) = look()
    }

    init {
        fill(buttons.values.toList())
    }

    private fun look() {
        for ((q, button) in buttons) q.on(context)?.let { button.state(it) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        context.registerReceiver(changed, IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION).apply {
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
        })
        context.contentResolver.registerContentObserver(Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION), false, turning)
        Sound.listen(sound)
        torch?.watch()
        look()
    }

    override fun onDetachedFromWindow() {
        torch?.leave()
        Sound.ignore(sound)
        context.contentResolver.unregisterContentObserver(turning)
        context.unregisterReceiver(changed)
        super.onDetachedFromWindow()
    }
}

/** All quick buttons. */
@SuppressLint("ViewConstructor")
class ChooseQuick(c: Context, private val kit: Kit, private val host: EdgePanel, done: () -> Unit) :
    Chooser<Quick>(c, kit, c.quickButtons, Quick::name, done) {
    init {
        all = Quick.all(c)
    }

    override fun cell(item: Quick, old: View?, chosen: Boolean) = (old as? QuickCell ?: QuickCell(context, kit)).apply { show(item, chosen) }

    override fun save(chosen: List<String>, added: String?) {
        context.quickButtons = chosen
        if (added != null) host.asks(Quick.valueOf(added))
    }
}
