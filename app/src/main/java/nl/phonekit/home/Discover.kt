package nl.phonekit

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Google Discover, left of the first page. The Google app draws it itself, in a window over ours. Google only does that
 * for some apps, so our helper (the discover folder) asks for it and passes on what we say. Without the helper, or when Google says no, the same
 * swipe opens the Google app, which starts with Discover.
 */
class Discover(private val act: HomeActivity) {
    /** How far it is over our pages: 0 is away, 1 is open. */
    var over by mutableFloatStateOf(0f)
        private set
    /** Switched on. */
    var on by mutableStateOf(Switches.on(act, Part.DISCOVER))
        private set
    /** The Google app says it can slide in. */
    val ready get() = on && google && allowed

    /** What we say to the Google app goes through here. */
    private var door: IBinder? = null
    private var google = false
    private var allowed = false
    private var linked = false
    private var front = false
    private val main = act.mainExecutor

    /** The helper tells us that the Google app is there, or that it has stopped. */
    private val news = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != 1) return super.onTransact(code, data, reply, flags)
            val there = data.readInt() != 0
            main.execute { if (linked) use(there) }
            return true
        }
    }

    private val answers = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != MOVED && code != STATUS) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(BACK)
            if (code == MOVED) data.readFloat().let { main.execute { if (google) over = it.coerceIn(0f, 1f) } }
            else data.readInt().let { main.execute { allowed = it and 1 != 0 } }
            return true
        }
    }

    private val link = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, b: IBinder) {
            door = b
            val p = Parcel.obtain()
            p.writeStrongBinder(news)
            runCatching { b.transact(HELLO, p, null, IBinder.FLAG_ONEWAY) }
            p.recycle()
        }
        override fun onServiceDisconnected(name: ComponentName) = use(false)
        /** The helper got a new version. */
        override fun onBindingDied(name: ComponentName) {
            unlink()
            if (front) start()
        }
    }

    // ---- With the home screen ----

    fun start() {
        front = true
        on = Switches.on(act, Part.DISCOVER)
        if (!on) return unlink()
        if (!linked) {
            linked = true
            val there = runCatching { act.bindService(Intent().setClassName(HELPER, "$HELPER.Door"), link, Context.BIND_AUTO_CREATE) }.getOrDefault(false)
            if (!there) unlink()
        }
        state()
    }

    fun switch(on: Boolean) {
        Switches.set(act, Part.DISCOVER, on)
        start()
    }

    fun stop() {
        front = false
        state()
    }

    /** Dark or light, or another size. */
    fun changed() {
        if (google) attach()
    }

    fun unlink() {
        if (!linked) return
        say(DETACH) { writeInt(0) }
        use(false)
        door = null
        linked = false
        runCatching { act.unbindService(link) }
    }

    private fun use(there: Boolean) {
        google = there
        allowed = false
        over = 0f
        if (there) attach()
    }

    private fun attach() {
        say(ATTACH) {
            writeInt(1)
            writeBundle(Bundle().apply {
                putParcelable("layout_params", act.window.attributes)
                putParcelable("configuration", act.resources.configuration)
                putInt("client_options", 1)
            })
            writeStrongBinder(answers)
        }
        state()
    }

    /** 1 is on the screen, 2 is in use. */
    private fun state() = say(STATE) { writeInt(if (front) 3 else 0) }

    // ---- Moving ----

    fun grab() = say(GRAB)
    /** [part] of the screen width. */
    fun drag(part: Float) = say(DRAG) { writeFloat(part) }
    fun letGo() = say(LET_GO)
    fun close(animate: Boolean) {
        say(CLOSE) { writeInt(if (animate) 1 else 0) }
        if (!animate) over = 0f
    }

    /** For a screen reader, and when the finger was too quick. */
    fun open() {
        if (ready) return say(OPEN) { writeInt(1) }
        val app = act.packageManager.getLaunchIntentForPackage(GOOGLE) ?: return
        val slide = ActivityOptions.makeCustomAnimation(act, android.R.anim.slide_in_left, android.R.anim.fade_out)
        runCatching { act.startActivity(app, slide.toBundle()) }
    }

    private fun say(code: Int, more: Parcel.() -> Unit = {}) {
        val to = door?.takeIf { google } ?: return
        val p = Parcel.obtain()
        try {
            p.writeInterfaceToken(FAR)
            p.more()
            runCatching { to.transact(code, p, null, IBinder.FLAG_ONEWAY) }
        } finally {
            p.recycle()
        }
    }

    private companion object {
        const val GOOGLE = "com.google.android.googlequicksearchbox"
        const val HELPER = "nl.phonekit.discover"
        // The names and numbers are Google's.
        const val FAR = "com.google.android.libraries.launcherclient.ILauncherOverlay"
        const val BACK = "com.google.android.libraries.launcherclient.ILauncherOverlayCallback"
        const val HELLO = 1000 // Ours.
        const val GRAB = 1
        const val DRAG = 2
        const val LET_GO = 3
        const val DETACH = 5
        const val CLOSE = 6
        const val OPEN = 9
        const val ATTACH = 14
        const val STATE = 16
        const val MOVED = 1
        const val STATUS = 2
    }
}
