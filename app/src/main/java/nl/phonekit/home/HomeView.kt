package nl.phonekit

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class Pick { APPS, WIDGETS, FAVOURITES }

/** Where you are on the home screen: which page, which folder is open, what is typed in the search field. */
class HomeView(private val state: HomeState, val discover: Discover) {
    /** The page on the screen. In between two pages while swiping. */
    var at by mutableFloatStateOf((state.desk?.homeIndex ?: 1).toFloat())
        private set
    var folder by mutableStateOf<String?>(null)
        private set
    /** Choosing apps to put in the open folder. */
    var adding by mutableStateOf(false)
    /** The colour picker is over the open folder: everything else is darker and can't be touched. */
    var painting by mutableStateOf(false)
    var query by mutableStateOf("")
    var message by mutableStateOf<Message?>(null)
        private set

    /** A short message, with a button to take back what just happened when there is an [undo]. */
    class Message(val text: String, val undo: (() -> Unit)?)

    /** Middle of the small folder that is open, on the screen. */
    var origin = Offset.Zero
        private set
    /** 0 is closed, 1 is open. */
    val grow = Animatable(0f)

    /** Changes every quarter of an hour, but only when the home screen comes into view. The weather is drawn again then. */
    var quarter by mutableLongStateOf(0L)
        private set
    var clock24 by mutableStateOf(true)
        private set
    var weatherAllowed by mutableStateOf(false)
        private set
    var weatherOn by mutableStateOf(true)
        private set

    /** Set by the screen. Animations started in here follow the "remove animations" setting. */
    lateinit var scope: CoroutineScope
    /** Set by the screen. Stops typing, so the keyboard goes away and the cursor doesn't keep blinking. */
    var stopTyping = {}
    private var moving: Job? = null
    private var growing: Job? = null
    private var talking: Job? = null
    private var from = 0
    private var toward = 0f
    /** How far the finger pulled Google Discover over the first page. Null when it doesn't. */
    private var pulled: Float? = null

    /** Almost there doesn't count, so an app can be tapped right after a swipe. */
    val isMoving get() = moving?.isActive == true && abs(at - from) > .03f
    private val last get() = (state.shown?.pages?.size ?: 1) - 1
    /** Something covers the pages. */
    val covered get() = folder != null || allOpen || picking != null || big != null

    fun seen(c: Context) {
        clock24 = DateFormat.is24HourFormat(c)
        weatherAllowed = WeatherBox.allowed(c)
        weatherOn = Switches.on(c, Part.WEATHER)
        quarter = System.currentTimeMillis() / 900_000
    }

    /** Another app is in front now, so nobody sees this happen. */
    fun left() {
        stopTyping()
        query = ""
        closeAll(animate = false)
        editing = false
        picking = null
        closeBig(animate = false) // Also [bigger], or else the pages stay away.
    }

    // ---- Pages ----

    fun grab() {
        if (!isMoving) from = at.roundToInt() // Otherwise this is still the page it was going to.
        moving?.cancel()
        toward = 0f
        pulled = null
    }

    /** [by] is a part of the page width. */
    fun drag(by: Float) {
        if (pull(by)) return
        // Past the first and last page it only gives way a little.
        val out = at < 0f || at > last
        if (by != 0f) toward = sign(by)
        at = (at + if (out) by / 3 else by).coerceIn(-.15f, last + .15f)
    }

    /** Left of the first page is Google Discover, when that is on. True when this part of the swipe was for that. */
    private fun pull(by: Float): Boolean {
        if (pulled == null) {
            if (from != 0 || at + by >= 0f || !discover.ready) return false
            pulled = at
            at = 0f
            discover.grab()
        }
        toward = if (by != 0f) sign(by) else toward
        pulled = ((pulled ?: 0f) - by).coerceIn(0f, 1f)
        discover.drag(pulled ?: 0f)
        return true
    }

    /** [measured] is in pages per second, [time] is how many milliseconds the finger was on the screen. */
    fun letGo(measured: Float, time: Long) {
        if (toward == 0f) return go(from) // Only touched, not dragged: finish what was going on.
        if (pulled != null) {
            pulled = null
            return discover.letGo() // The Google app decides if it opens or goes back.
        }
        val way = at - from
        // When the phone is busy, only a few touches of a quick swipe arrive and the speed can't be measured well.
        val speed = when {
            sign(measured) == toward && measured != 0f -> measured
            time < 250 -> way * 1000 / time.coerceAtLeast(16)
            else -> 0f
        }
        val to = when {
            abs(speed) > .6f -> if (way == 0f || sign(way) == sign(speed)) from + sign(speed).toInt() else from
            abs(way) > .4f -> from + sign(way).toInt()
            else -> from
        }
        if (to < 0 && discover.on) discover.open()
        go(to, speed)
    }

    fun go(page: Int, speed: Float = 0f) {
        val to = page.coerceIn(0, last).toFloat()
        moving?.cancel()
        moving = scope.launch {
            animate(at, to, speed, spring(Spring.DampingRatioNoBouncy, 420f, .0005f)) { v, _ -> at = v }
        }
        if (to != from.toFloat()) query = ""
        from = to.toInt()
    }

    fun jump(page: Int) {
        moving?.cancel()
        at = page.coerceIn(0, last).toFloat()
        from = at.toInt()
    }

    fun goHome(animate: Boolean) {
        if (!::scope.isInitialized) return // Nothing is on the screen yet.
        stopTyping()
        query = ""
        val home = state.desk?.homeIndex ?: return
        closeFolder(animate)
        closeAll(animate)
        closeBig(animate)
        editing = false
        picking = null
        if (discover.over > 0f) {
            // The pages can't be seen now, so they slide in with the main page.
            discover.close(animate)
            if (discover.over > .9f) return jump(home)
        }
        if (animate) go(home) else jump(home)
    }

    fun back() {
        when {
            big != null -> closeBig()
            adding -> adding = false
            folder != null -> closeFolder()
            allOpen -> closeAll()
            picking != null -> picking = null
            editing -> editing = false
            else -> goHome(animate = true)
        }
    }

    // ---- Folder ----

    fun openFolder(id: String, middle: Offset) {
        if (folder != null) return
        origin = middle
        adding = false
        folder = id
        growing?.cancel()
    }

    /** Called once the open folder is on the screen, still small. */
    suspend fun growFolder() = grow.animateTo(1f, tween(300, easing = CubicBezierEasing(.2f, .8f, .2f, 1f)))

    fun closeFolder(animate: Boolean = true) {
        if (folder == null) return
        growing?.cancel()
        growing = scope.launch {
            if (animate) grow.animateTo(0f, tween(220, easing = CubicBezierEasing(.3f, 0f, .8f, .15f))) else grow.snapTo(0f)
            folder = null
            adding = false
        }
    }

    // ---- A picture ----

    /** The picture with this [Item.id] fills the screen. It grew out of its widget, which is at [from]. */
    class Big(val id: String, val from: Rect)
    var big by mutableStateOf<Big?>(null)
        private set
    /** 0 is as it is on the page, 1 is open. */
    val bigger = Animatable(0f)
    private var enlarging: Job? = null

    fun enlarge(id: String, from: Rect) {
        if (covered) return
        big = Big(id, from)
        enlarging?.cancel()
        enlarging = scope.launch {
            bigger.snapTo(0f)
            bigger.animateTo(1f, tween(320, easing = CubicBezierEasing(.2f, .8f, .2f, 1f)))
        }
    }

    fun closeBig(animate: Boolean = true) {
        if (big == null) return
        enlarging?.cancel()
        enlarging = scope.launch {
            if (animate) bigger.animateTo(0f, tween(220, easing = CubicBezierEasing(.3f, 0f, .8f, .15f))) else bigger.snapTo(0f)
            big = null
        }
    }

    // ---- All apps ----

    /** 0 is away, 1 is open. */
    val all = Animatable(0f)
    /** Open, or on its way to it. */
    var allOpen by mutableStateOf(false)
        private set
    private var sliding: Job? = null

    /** How the list of apps is doing, for [peek]. */
    var peekAll = { "not made yet" }

    /** Everything that can keep a swipe from working, for finding mistakes. Nothing personal. */
    fun peek() = "all ${all.value} to ${all.targetValue} running ${all.isRunning} open $allOpen job ${sliding?.isActive}; folder ${folder != null} ${grow.value}; " +
        "picture ${big != null} ${bigger.value}; editing $editing picking $picking painting $painting; page $at moving $isMoving; typing $typing; " + peekAll()

    fun dragAll(by: Float) {
        sliding?.cancel()
        sliding = scope.launch { all.snapTo((all.value + by).coerceIn(0f, 1f)) }
    }

    /** [speed] is in times the whole way per second, up is more than 0. */
    fun letGoAll(speed: Float) = slideAll(if (abs(speed) > .8f) speed > 0 else all.value > if (allOpen) .7f else .3f, speed)

    fun closeAll(animate: Boolean = true) {
        if (all.value == 0f && !allOpen) return
        if (animate) return slideAll(false)
        sliding?.cancel()
        allOpen = false
        query = ""
        sliding = scope.launch { all.snapTo(0f) }
    }

    /** With [typing] the keyboard comes too. */
    fun openAll(typing: Boolean = false) {
        this.typing = typing
        slideAll(true)
    }
    var typing by mutableStateOf(false)

    private fun slideAll(open: Boolean, speed: Float = 0f) {
        sliding?.cancel()
        allOpen = open
        if (!open) {
            typing = false
            stopTyping()
            query = ""
        }
        sliding = scope.launch { all.animateTo(if (open) 1f else 0f, spring(Spring.DampingRatioNoBouncy, 500f, .001f), speed) }
    }

    // ---- Changing the pages ----

    /** An empty spot was held: the pages become small cards. */
    var editing by mutableStateOf(false)
        private set
    /** Choosing something to put on the page. */
    var picking by mutableStateOf<Pick?>(null)

    /** Two fingers are on the pages, so this is not a swipe. */
    var pinching = false

    fun edit() {
        editing = true
    }

    fun doneEditing() {
        editing = false
    }

    // ---- The weather ----

    /** New weather is on its way, because you asked for it. */
    var asking by mutableStateOf(false)
        private set

    fun newWeather(c: Context) {
        if (asking) return
        asking = true
        scope.launch {
            try {
                val least = launch { delay(700) } // Shorter, and you wouldn't see that it did something.
                WeatherBox.renew(c, 0)?.join()
                least.join()
                if (WeatherBox.failed) say("No new weather. Is there internet?")
            } finally {
                asking = false
            }
        }
    }

    // ---- Short messages ----

    fun say(text: String, undo: (() -> Unit)? = null) {
        talking?.cancel()
        talking = scope.launch {
            message = Message(text, undo?.let { { it(); hush() } })
            delay(if (undo == null) 1500 else 4000)
            message = null
        }
    }

    private fun hush() {
        talking?.cancel()
        message = null
    }
}
