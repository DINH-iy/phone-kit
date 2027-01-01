package nl.phonekit

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import android.view.WindowInsetsAnimationControlListener
import android.view.WindowInsetsAnimationController
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import java.io.FileDescriptor
import java.io.PrintWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The home screen. Android keeps it for as long as the phone is on, so it only has to be built once. */
class HomeActivity : ComponentActivity() {
    private lateinit var state: HomeState
    private lateinit var view: HomeView
    private lateinit var hand: HomeHand
    private lateinit var discover: Discover
    private var kit by mutableStateOf<Kit?>(null)
    private var hiding = false
    private var gone = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(null) // Nothing to restore: the home screen always starts at the main page.
        window.setDecorFitsSystemWindows(false)
        kit = Kit(this)
        state = HomeState.get(this)
        discover = Discover(this)
        view = HomeView(state, discover)
        hand = HomeHand(this, state, view)
        HomeFront.ready = true
        WeatherBox.load(this)
        RainWatch.keep(applicationContext)
        onBackPressedDispatcher.addCallback(object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = if (hand.busy) hand.letGo() else view.back() // Back never leaves the home screen.
        })
        if (savedInstanceState == null) showWhat(intent)
        setContent { kit?.let { KitTheme(it) { HomeScreen(this, state, view, hand); StatusBar(); Bar() } } }
        window.insetsController?.systemBarsBehavior = WindowInsetsController.BEHAVIOR_DEFAULT
        window.decorView.setWindowInsetsAnimationCallback(object : WindowInsetsAnimation.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
            /** A swipe up from the bottom also makes Android bring the bar back. */
            override fun onStart(animation: WindowInsetsAnimation, bounds: WindowInsetsAnimation.Bounds): WindowInsetsAnimation.Bounds {
                val shows = window.decorView.rootWindowInsets?.isVisible(BAR) == true
                // Right after this animation has started: before that it can't be replaced.
                if (shows && hiding && pushing == null && animation.typeMask and BAR != 0) {
                    window.decorView.handler.postAtFrontOfQueue { pushBack() }
                }
                return bounds
            }
            override fun onProgress(insets: WindowInsets, running: List<WindowInsetsAnimation>) = insets
        })
        // After unlocking, Android gives us the bar while it can still be seen, also when we had hidden it before.
        window.insetsController?.addOnControllableInsetsChangedListener { _, types ->
            val before = ours
            ours = types and BAR != 0
            arrived = hiding && ours && (arrived || !before) // Pushing back makes Android call this as well.
            if (arrived) barFading(2000) // After a PIN it can take a while before Android lets us.
            HomeFront.barGone = hiding && ours && !HomeFront.under
            if (arrived) pushBack()
        }
        getSystemService(WallpaperManager::class.java).addOnColorsChangedListener(wallpaperChanged, Handler(mainLooper))
    }

    override fun onDestroy() {
        HomeFront.ready = false
        discover.unlink()
        Widgets.close()
        if (isFinishing) HomeState.close() // Switched off on the Phone Kit page.
        getSystemService(WallpaperManager::class.java).removeOnColorsChangedListener(wallpaperChanged)
        super.onDestroy()
    }

    // ---- The clock and icons at the top ----

    private var lightWallpaper by mutableStateOf(false)
    private val wallpaperChanged = WallpaperManager.OnColorsChangedListener { _, _ -> lookAtWallpaper() }

    /** Android itself says if dark text is best on this wallpaper. */
    private fun lookAtWallpaper() {
        lifecycleScope.launch(Dispatchers.Default) {
            val colors = getSystemService(WallpaperManager::class.java).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
            lightWallpaper = colors != null && colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0
        }
    }

    @Composable
    private fun StatusBar() {
        val light = if (view.covered) kit?.dark == false && !view.painting else lightWallpaper
        LaunchedEffect(view.covered, light) {
            HomeFront.light = view.covered && light
            val which = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
            window.insetsController?.setSystemBarsAppearance(if (light) which else 0, which)
        }
    }

    /** Home was pressed or swiped, or Phone Kit puts it back as it was. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra(STAY)) return
        hand.letGo()
        view.goHome(animate = !gone)
        showWhat(intent)
    }

    /** Asked for on the Phone Kit page. */
    private fun showWhat(i: Intent) = when (i.getStringExtra(SHOW)) {
        WIDGETS -> view.picking = Pick.WIDGETS
        PAGES -> view.edit()
        else -> {}
    }

    override fun onStart() {
        super.onStart()
        HomeFront.visible = true
        lookAtWallpaper()
        state.check()
        discover.start()
        Widgets.seen(this, true)
    }

    override fun onResume() {
        super.onResume()
        gone = false
        view.seen(this)
        WeatherBox.seen(this)
        hideBar()
    }

    /** adb shell dumpsys activity nl.phonekit/.HomeActivity */
    override fun dump(prefix: String, fd: FileDescriptor?, writer: PrintWriter, args: Array<out String>?) {
        writer.println("${prefix}Swiping: ${view.peek()}; busy ${hand.busy}")
        super.dump(prefix, fd, writer, args)
    }

    override fun onStop() {
        gone = true
        HomeFront.visible = false
        HomeFront.under = false
        HomeFront.barGone = false
        stopPushing()
        hand.letGo()
        view.left()
        discover.stop()
        Widgets.seen(this, false)
        super.onStop()
    }

    private var chosen: ((String) -> Unit)? = null
    private val chooser = registerForActivityResult(PickVisualMedia()) { uri ->
        val use = chosen
        chosen = null
        if (uri != null && use != null) lifecycleScope.launch {
            if (!state.pictures.take(uri, use)) view.say("That picture could not be opened")
        }
    }

    /** Android's photo picker, which only shows us the picture you tap. [use] gets the name of our copy of it. */
    fun choosePicture(use: (String) -> Unit) {
        if (chosen != null) return // Tapped twice.
        chosen = use
        runCatching { chooser.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }.onFailure { chosen = null }
    }

    /** Android's own questions about widgets still answer this way. */
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        Widgets.answer(this, code, result)
    }

    /** Dark or light, theme colour, text size. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        kit = Kit(this)
        state.check()
        discover.changed()
        Widgets.changed(this)
    }

    // ---- Google's button bar ----

    /** Only when our own lines are there. Otherwise there would be no buttons at all. */
    private fun hideBar() {
        hiding = HomeFront.changed != null || starting
        val bars = window.insetsController ?: return
        // The bar was still there, for example because our lines were just switched on. Android fades it away slowly.
        if (hiding && ours && window.decorView.rootWindowInsets?.isVisible(BAR) == true) barFading(HomeFront.barTime(comes = false))
        HomeFront.barGone = hiding && ours && hasWindowFocus()
        if (hiding) bars.hide(BAR) else bars.show(BAR)
    }

    /** When the phone has just started, the lines come a moment later than the home screen. */
    private var starting = false

    @Composable
    private fun Bar() = LaunchedEffect(HomeFront.changed != null) {
        starting = HomeFront.changed == null && Switches.on(this@HomeActivity, Part.STRIP) && packageName in
            Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        hideBar()
        if (!starting) return@LaunchedEffect
        delay(8000)
        starting = false
        hideBar()
    }

    /** Android lets our window decide about the bar. */
    private var ours = false

    /** It just started to, so the bar can still be on the screen. */
    private var arrived = false

    private val barFaded = Runnable { HomeFront.barFading = false }
    private fun barFading(ms: Long) {
        HomeFront.barFading = true
        window.decorView.removeCallbacks(barFaded)
        window.decorView.postDelayed(barFaded, ms)
    }

    /** The notification panel shows Google's bar over us. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // When the panel closes, Android lets the bar fade away slowly. So it is pushed back, and covered until it is gone.
        if (hasFocus && HomeFront.under && hiding && ours) {
            arrived = true
            barFading(2000)
        }
        if (!hasFocus) HomeFront.under = hiding && !gone
        HomeFront.barGone = hasFocus && hiding && ours
        if (hasFocus) HomeFront.under = false
        if (!hasFocus) stopPushing() else if (arrived) pushBack()
    }

    private var pushing: CancellationSignal? = null
    private var pushes = 0
    private var lastPush = 0L

    /**
     * Hides the bar at once, without Android's animation, before it can be seen. For that Android first shows it for a
     * moment, which can look like a new reason to push back. So there is a limit: after three times it has to be
     * quiet for two seconds.
     */
    private fun pushBack() {
        val bars = window.insetsController
        if (bars == null || pushing != null || !hiding || !ours || gone || !hasWindowFocus()) return
        arrived = false
        val now = SystemClock.uptimeMillis()
        if (now - lastPush > 2000) pushes = 0
        lastPush = now
        if (++pushes > 3) return bars.hide(BAR)
        val stop = CancellationSignal()
        pushing = stop
        window.decorView.postDelayed(noAnswer, 150)
        bars.controlWindowInsetsAnimation(
            BAR, 0, null, stop,
            object : WindowInsetsAnimationControlListener {
                override fun onReady(control: WindowInsetsAnimationController, types: Int) {
                    window.decorView.removeCallbacks(noAnswer)
                    control.setInsetsAndAlpha(control.hiddenStateInsets, 0f, 1f)
                    control.finish(false)
                }
                override fun onFinished(control: WindowInsetsAnimationController) {
                    if (pushing === stop) pushed()
                }
                override fun onCancelled(control: WindowInsetsAnimationController?) {
                    if (pushing === stop) stopPushing()
                }
            },
        )
    }

    /** Sometimes Android forgets our question, when it lets us have the bar a second time just then. */
    private val noAnswer = Runnable {
        val old = pushing
        pushed()
        old?.cancel()
        barFading(2000)
        pushBack()
    }

    private fun stopPushing() {
        val old = pushing ?: return
        pushed()
        old.cancel()
        if (hiding) window.insetsController?.hide(BAR)
    }

    private fun pushed() {
        window.decorView.removeCallbacks(noAnswer)
        pushing = null
        if (HomeFront.barFading) barFading(300)
    }

    /** Google's own screen for the wallpaper and the colours. */
    fun openWallpapers() {
        val google = Intent(Intent.ACTION_SET_WALLPAPER).setPackage("com.google.android.apps.wallpaper")
        if (!open(google)) open(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), null))
    }

    fun openSettings() = open(Intent(this, MainActivity::class.java))
    private fun open(i: Intent) = runCatching { startActivity(i) }.isSuccess

    companion object {
        /** With this it comes back exactly as you left it, also when that was another page. */
        const val STAY = "stay"
        private const val SHOW = "show"
        const val WIDGETS = "widgets"
        const val PAGES = "pages"

        /** Goes to the home screen with the list of widgets or the page editor open. */
        fun intent(c: Context, show: String): Intent = Intent(c, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(SHOW, show)
    }
}

private val BAR = WindowInsets.Type.navigationBars()
