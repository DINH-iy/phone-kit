package nl.phonekit

import android.app.Activity
import android.app.AppOpsManager
import android.app.usage.UsageEvents.Event
import android.app.usage.UsageEventsQuery
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.view.WindowManager.LayoutParams
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Tells whether an app is open already. Android only tells that with "usage access", which you can give on the Open on
 * connect page. It is only asked at the moment something connects, and nothing of it is kept.
 */
object OpenApps {
    /** An app you last looked at before this time counts as closed. */
    private const val LONG_AGO = 12 * 3_600_000L

    /** Some apps only start their service when you leave them. */
    private const val JUST_LEFT = 5_000L

    fun allowed(c: Context) = c.getSystemService(AppOpsManager::class.java)
        .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED

    /** [front] is the app you see now, or see again when you unlock the phone. It is in [all] too. */
    class Now(val front: String?, val all: Set<String>)

    /**
     * Open means that you see it, or that it still works in the background, like navigation does: then it has a service
     * running that it started while you saw it. A service that an app started all by itself doesn't count.
     *
     * Goes through what happened since the phone started. Android also writes it down when an app crashes or is stopped.
     * Null when it isn't allowed. Slow: call it away from the main thread.
     */
    fun look(c: Context): Now? {
        if (!allowed(c)) return null
        val now = System.currentTimeMillis()
        val events = c.getSystemService(UsageStatsManager::class.java).queryEvents(
            UsageEventsQuery.Builder(now - minOf(SystemClock.elapsedRealtime(), LONG_AGO), now).setEventTypes(
                Event.ACTIVITY_RESUMED, Event.ACTIVITY_STOPPED, Event.FOREGROUND_SERVICE_START, Event.FOREGROUND_SERVICE_STOP,
            ).build()
        ) ?: return null
        var front: String? = null
        val seen = mutableSetOf<Pair<String, String>>()
        val left = mutableMapOf<String, Long>()
        val busy = mutableSetOf<Pair<String, String>>()
        val e = Event()
        while (events.getNextEvent(e)) {
            val name = e.packageName
            val part = name to e.className.orEmpty()
            when (e.eventType) {
                Event.ACTIVITY_RESUMED -> {
                    front = name
                    seen += part
                }
                Event.ACTIVITY_STOPPED -> {
                    seen -= part
                    left[name] = e.timeStamp
                }
                Event.FOREGROUND_SERVICE_START ->
                    if (seen.any { it.first == name } || e.timeStamp - (left[name] ?: 0) < JUST_LEFT) busy += part
                Event.FOREGROUND_SERVICE_STOP -> busy -= part
            }
        }
        return Now(front, (seen + busy).mapTo(mutableSetOf()) { it.first }.apply { front?.let(::add) })
    }
}

/**
 * Nothing to see. When more than one app has to open, this goes just before each one that ends up behind another.
 * As soon as that app really fills the screen, Android stops this. There is no other way to hear that an app has
 * started. An app that gets covered before that doesn't start at all.
 */
class BehindActivity : Activity() {
    private val covered = now
    private var paused = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_NOT_FOCUSABLE)
        start?.invoke() ?: finish()
        start = null
    }

    /** Back again: that app didn't stay open. */
    override fun onResume() {
        super.onResume()
        if (paused) finish()
    }

    override fun onPause() {
        super.onPause()
        paused = true
    }

    override fun onStop() {
        super.onStop()
        finish()
    }

    override fun finish() {
        super.finish()
        covered.complete(Unit)
    }

    companion object {
        /** Not every app fills the screen. */
        private const val LONGEST = 5_000L

        private var start: (() -> Unit)? = null
        private var now = CompletableDeferred<Unit>()

        /** Calls [open] and waits until what it opened is there. */
        suspend fun wait(c: Context, open: () -> Unit) {
            val covered = CompletableDeferred<Unit>()
            now = covered
            start = open
            c.startActivity(
                Intent(c, BehindActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            )
            withTimeoutOrNull(LONGEST) { covered.await() }
        }
    }
}
