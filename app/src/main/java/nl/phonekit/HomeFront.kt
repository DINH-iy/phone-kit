package nl.phonekit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Lets the bottom lines know when our own home screen can be seen. There Google's bar is hidden, but the lines must
 * stay. Both run in the same process, so this is all they need.
 */
object HomeFront {
    var visible = false
        set(value) = change(field != value) { field = value }

    /** True when something light covers the wallpaper, like an open folder in light mode. The lines are dark then. */
    var light = false
        set(value) = change(field != value) { field = value }

    /** True while our window holds Google's bar and keeps it hidden. */
    var barGone = false
        set(value) = change(field != value) { field = value }

    /**
     * When you go home, Android 17 forgets the wallpaper until the app has slid away, unless the home screen is Google's
     * own: a quarter of a second of black. It doesn't forget a wallpaper that was already on. So while this is true the
     * bottom lines ask for the wallpaper too, also in apps. That costs nothing: a still picture is not drawn again, and
     * Android skips what is completely behind something else. For a moving wallpaper it stays false: that would keep
     * moving behind every app.
     */
    var keepWallpaper = false
        set(value) = change(field != value) { field = value }

    /** The bottom lines set this while they run, to hear about it. */
    var changed: (() -> Unit)? by mutableStateOf(null)

    private inline fun change(new: Boolean, set: () -> Unit) {
        if (!new) return
        set()
        changed?.invoke()
    }
}
