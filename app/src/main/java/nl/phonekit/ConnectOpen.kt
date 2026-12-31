package nl.phonekit

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.AppOpsManager
import android.app.usage.UsageEvents.Event
import android.app.usage.UsageEventsQuery
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.view.Display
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
        val front = Front()
        val seen = mutableSetOf<Pair<String, String>>()
        val left = mutableMapOf<String, Long>()
        val busy = mutableSetOf<Pair<String, String>>()
        val known = events(c, begin(), System.currentTimeMillis()) { e ->
            front.add(e)
            val name = e.packageName
            val part = name to e.className.orEmpty()
            when (e.eventType) {
                Event.ACTIVITY_RESUMED -> seen += part
                Event.ACTIVITY_STOPPED -> {
                    seen -= part
                    left[name] = e.timeStamp
                }
                Event.FOREGROUND_SERVICE_START ->
                    if (seen.any { it.first == name } || e.timeStamp - (left[name] ?: 0) < JUST_LEFT) busy += part
                Event.FOREGROUND_SERVICE_STOP -> busy -= part
            }
        }
        if (!known) return null
        val see = front.screen?.packageName
        return Now(see, (seen + busy).mapTo(mutableSetOf()) { it.first }.apply { see?.let(::add) })
    }

    private fun begin() = System.currentTimeMillis() - minOf(SystemClock.elapsedRealtime(), LONG_AGO)

    /** Everything that happened from [from] up to [to]. False when Android doesn't tell. */
    private fun events(c: Context, from: Long, to: Long, each: (Event) -> Unit): Boolean {
        val events = c.getSystemService(UsageStatsManager::class.java).queryEvents(
            UsageEventsQuery.Builder(from, to).setEventTypes(
                Event.ACTIVITY_RESUMED, Event.ACTIVITY_PAUSED, Event.ACTIVITY_STOPPED,
                Event.FOREGROUND_SERVICE_START, Event.FOREGROUND_SERVICE_STOP,
            ).build()
        ) ?: return false
        val e = Event()
        while (events.getNextEvent(e)) each(e)
        return true
    }

    /**
     * Which screen is in front. Android calls a screen that opens unseen resumed for a moment too, but then the one you
     * see isn't paused.
     */
    private class Front {
        private val on = linkedSetOf<ComponentName>()
        private val paused = mutableSetOf<ComponentName>()
        var screen: ComponentName? = null
            private set

        fun add(e: Event) {
            val s = ComponentName(e.packageName, e.className.orEmpty())
            when (e.eventType) {
                Event.ACTIVITY_RESUMED -> on += s
                Event.ACTIVITY_PAUSED -> {
                    on -= s
                    paused += s
                }
                // After a pause this can be about an older screen of the same kind. Without one, the app crashed or was stopped.
                Event.ACTIVITY_STOPPED -> if (!paused.remove(s)) on -= s
            }
            if (on.isNotEmpty() && screen !in on) screen = on.last()
        }
    }

    /** Keeps an eye on what is in front, for a short time. */
    class Watch(private val c: Context) {
        private val front = Front()
        private var from = begin()

        /** Slow the first time. */
        fun look(): ComponentName? {
            val now = System.currentTimeMillis()
            events(c, from, now, front::add)
            from = now
            return front.screen
        }
    }
}

/** Opens apps without showing them. */
object Unseen {
    /** Starts [app] behind what you see. Give it a [nudge] after that. With [fresh], nothing is left of the last time. */
    fun open(c: Context, app: App, fresh: Boolean) {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(app.component)
        if (fresh) i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        start(c, i, ActivityOptions.makeTaskLaunchBehind().setLaunchDisplayId(Display.DEFAULT_DISPLAY))
    }

    /**
     * An app that has to start unseen waits until Android looks again which screens there should be. That happens when a
     * screen goes away. So this makes one that is never shown and takes it away at once. The app you see notices nothing.
     */
    fun nudge(c: Context) {
        start(c, Intent(c, BehindActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK), ActivityOptions.makeBasic())
        c.getSystemService(ActivityManager::class.java).appTasks
            .filter { it.taskInfo?.baseIntent?.component?.className == BehindActivity::class.java.name }.forEach { it.finishAndRemoveTask() }
    }

    /** Launching behind works for few apps by itself. Android has this for all of them, but without an official name. */
    private fun start(c: Context, i: Intent, how: ActivityOptions) = runCatching {
        c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), how.toBundle().apply { putBoolean("android.activity.avoidMoveToFront", true) })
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
