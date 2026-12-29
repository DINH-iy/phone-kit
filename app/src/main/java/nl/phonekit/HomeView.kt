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
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Where you are on the home screen: which page, which folder is open, what is typed in the search field. */
class HomeView(private val state: HomeState) {
    /** The page on the screen. In between two pages while swiping. */
    var at by mutableFloatStateOf((state.desk?.homeIndex ?: 1).toFloat())
        private set
    var folder by mutableStateOf<String?>(null)
        private set
    /** Choosing apps to put in the open folder. */
    var adding by mutableStateOf(false)
    var query by mutableStateOf("")
    var message by mutableStateOf("")
        private set

    /** Middle of the small folder that is open, on the screen. */
    var origin = Offset.Zero
        private set
    /** 0 is closed, 1 is open. */
    val grow = Animatable(0f)

    /** Changes every quarter of an hour, but only when the home screen comes into view. The weather is drawn again then. */
    var quarter by mutableLongStateOf(0L)
        private set
    var clock24 = true
        private set
    var weatherAllowed by mutableStateOf(false)
        private set

    /** Set by the screen. Animations started in here follow the "remove animations" setting. */
    lateinit var scope: CoroutineScope
    private var moving: Job? = null
    private var growing: Job? = null
    private var talking: Job? = null
    private var from = 0

    val isMoving get() = moving?.isActive == true
    private val last get() = (state.desk?.pages?.size ?: 1) - 1

    fun seen(c: Context) {
        clock24 = DateFormat.is24HourFormat(c)
        weatherAllowed = WeatherBox.allowed(c)
        quarter = System.currentTimeMillis() / 900_000
    }

    /** Another app is in front now, so nobody sees this happen. */
    fun left() {
        query = ""
    }

    // ---- Pages ----

    fun grab() {
        moving?.cancel()
        from = at.roundToInt()
    }

    /** [by] is a part of the page width. */
    fun drag(by: Float) {
        // Past the first and last page it only gives way a little.
        val out = at < 0f || at > last
        at = (at + if (out) by / 3 else by).coerceIn(-.15f, last + .15f)
    }

    /** [speed] is in pages per second. */
    fun letGo(speed: Float) {
        val way = at - from
        val to = when {
            abs(speed) > .6f -> if (way == 0f || sign(way) == sign(speed)) from + sign(speed).toInt() else from
            abs(way) > .4f -> from + sign(way).toInt()
            else -> from
        }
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

    private fun jump(page: Int) {
        moving?.cancel()
        at = page.coerceIn(0, last).toFloat()
        from = at.toInt()
    }

    fun goHome(animate: Boolean) {
        query = ""
        val home = state.desk?.homeIndex ?: return
        closeFolder(animate)
        if (animate) go(home) else jump(home)
    }

    fun back() {
        when {
            adding -> adding = false
            folder != null -> closeFolder()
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

    // ---- Short messages ----

    fun say(text: String) {
        talking?.cancel()
        talking = scope.launch {
            message = text
            delay(1500)
            message = ""
        }
    }
}
