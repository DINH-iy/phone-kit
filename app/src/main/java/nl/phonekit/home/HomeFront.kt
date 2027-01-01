package nl.phonekit

import android.animation.ValueAnimator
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

    /** True while the wallpaper is blurred. The bottom lines then leave one of Android's blurs for that. */
    var blurred = false
        set(value) = change(field != value) { field = value }

    /** True while our window holds Google's bar and keeps it hidden. */
    var barGone = false
        set(value) = change(field != value) { field = value }

    /** True just after we got hold of Google's bar: it can still be seen for a moment, so it has to stay covered. */
    var barFading = false
        set(value) = change(field != value) { field = value }

    /**
     * True while something of Android is over our home screen, like the notification panel. That brings back Google's bar,
     * but Android still tells us that we have it and that it is hidden, and doesn't always tell the lines that it is there.
     */
    var under = false
        set(value) = change(field != value) { field = value }

    /** The longest that Android takes to let Google's bar appear or go away, with some extra for when the phone is busy. */
    fun barTime(comes: Boolean) = ((if (comes) 500 else 1500) * ValueAnimator.getDurationScale()).toLong() + 200

    /** True when our own home screen exists, so going home goes there. */
    var ready = false

    /** The bottom lines set this while they run and are switched on, to hear about it. */
    var changed: (() -> Unit)? by mutableStateOf(null)

    private inline fun change(new: Boolean, set: () -> Unit) {
        if (!new) return
        set()
        changed?.invoke()
    }
}
