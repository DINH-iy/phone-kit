package nl.phonekit

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.Cursor
import android.media.AudioDeviceInfo
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.Process
import android.os.RemoteException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Separate app sound: [apps] play on Bluetooth and the rest on the phone. With [phone] it is the other way around. */
data class SoundSet(
    val on: Boolean = false,
    /** As [App.key]. */
    val apps: List<String> = emptyList(),
    val phone: Boolean = false,
    /** Another app that starts to play doesn't stop the music. */
    val together: Boolean = true,
)

/** What there is to say about it. */
enum class SoundState { NO_HELPER, OFF, NO_APPS, NO_BLUETOOTH, FAILED, WORKS }

/** The app's side of separate app sound. The work is done by [SoundHelper]. Only for the main thread. */
object Sound {
    /** More than enough, and Android takes at most 20. */
    const val MOST = 10

    private val main = Handler(Looper.getMainLooper())
    private var helper: IBinder? = null
    private var failed = false

    /** False until the helper was started after a restart. */
    val ready get() = helper != null

    /** The Bluetooth device that sound can go to now, and how loud that and the phone are, in percents. The helper tells. */
    var speaker: String? = null
        private set
    var volumes = 0 to 0
        private set
    private val listeners = mutableSetOf<() -> Unit>()

    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("sound", Context.MODE_PRIVATE)

    fun load(c: Context) = prefs(c).run {
        SoundSet(
            getBoolean("on", false), getString("apps", null)?.split(' ')?.filter { it.isNotEmpty() }.orEmpty(),
            getBoolean("phone", false), getBoolean("together", true),
        )
    }

    fun save(c: Context, set: SoundSet) {
        prefs(c).edit().putBoolean("on", set.on).putString("apps", set.apps.joinToString(" "))
            .putBoolean("phone", set.phone).putBoolean("together", set.together).apply()
        send(c)
        changed()
    }

    fun state(c: Context): SoundState = load(c).let { set ->
        when {
            helper == null -> SoundState.NO_HELPER
            !set.on -> SoundState.OFF
            uids(c, set).isEmpty() -> SoundState.NO_APPS
            speaker == null -> SoundState.NO_BLUETOOTH
            failed -> SoundState.FAILED
            else -> SoundState.WORKS
        }
    }

    /** The first is the phone, the second the Bluetooth device. */
    fun loud(phone: Int, bluetooth: Int) {
        val before = volumes
        volumes = phone to bluetooth
        if (phone != before.first) tell(SoundHelper.VOLUME) { writeInt(phone); writeInt(0) }
        if (bluetooth != before.second) tell(SoundHelper.VOLUME) { writeInt(bluetooth); writeInt(1) }
        changed()
    }

    /** Asks the helper how it is now. The answer comes through [listen]. */
    fun refresh(c: Context) = send(c)

    /** [what] is called after every change, until [ignore]. */
    fun listen(what: () -> Unit) {
        listeners += what
    }

    fun ignore(what: () -> Unit) {
        listeners -= what
    }

    /** For [SoundStart], when it does something else. */
    fun changed() = listeners.toList().forEach { it() }

    // ---- The helper ----

    /** A helper has started. An older one that is still there stops by itself. */
    fun hello(new: IBinder) = main.post {
        helper = new
        runCatching {
            new.linkToDeath({ main.post { if (helper === new) { helper = null; speaker = null; failed = false; changed() } } }, 0)
        }.onFailure { helper = null }
        changed()
    }

    /** What the helper has to do. */
    fun orders(c: Context) = load(c).let { set ->
        Bundle().apply {
            putBoolean("on", set.on)
            putBoolean("phone", set.phone)
            putBoolean("together", set.together)
            putIntArray("uids", uids(c, set).toIntArray())
        }
    }

    /** Android knows the sound of an app by its number. A new one after it was removed and installed again. */
    private fun uids(c: Context, set: SoundSet) = set.apps.mapNotNull { key ->
        runCatching { c.packageManager.getPackageUid(key.substringBefore('/'), 0) }.getOrNull()
    }.distinct().take(MOST)

    private fun send(c: Context) = tell(SoundHelper.SET) { writeBundle(orders(c)) }

    private fun tell(what: Int, words: Parcel.() -> Unit) {
        val data = Parcel.obtain()
        try {
            data.words()
            helper?.transact(what, data, null, IBinder.FLAG_ONEWAY)
        } catch (_: RemoteException) {
            // It just stopped.
        } finally {
            data.recycle()
        }
    }

    /** Asks the helper something and waits for the [answer]. Null when it can't. */
    suspend fun <T> ask(what: Int, words: Parcel.() -> Unit = {}, answer: Parcel.() -> T): T? {
        val line = helper ?: return null
        return withContext(Dispatchers.IO) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.words()
                if (line.transact(what, data, reply, 0)) reply.answer() else null
            } catch (_: RemoteException) {
                null
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    /** What the helper says back. */
    val line = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != SoundHelper.STATE) return super.onTransact(code, data, reply, flags)
            if (!SoundLine.trusted()) return false
            val state = data.readBundle(javaClass.classLoader) ?: return true
            main.post {
                speaker = state.getString("speaker")
                volumes = state.getInt("phone") to state.getInt("bluetooth")
                failed = state.getBoolean("failed")
                changed()
            }
            return true
        }
    }
}

/** Where the helper finds Phone Kit. Only adb can use it. */
class SoundLine : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (!trusted() || method != HELLO) return null
        val c = context!!
        Sound.hello(extras?.getBinder("line") ?: return null)
        return Sound.orders(c).apply { putBinder("line", Sound.line) }
    }

    override fun query(uri: Uri, columns: Array<String>?, where: String?, words: Array<String>?, order: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, where: String?, words: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, where: String?, words: Array<String>?) = 0

    companion object {
        const val NAME = "nl.phonekit.sound"
        const val HELLO = "hello"

        val BLUETOOTH = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BLE_BROADCAST, AudioDeviceInfo.TYPE_HEARING_AID,
        )

        fun trusted() = Binder.getCallingUid().let { it == Process.SHELL_UID || it == 0 }
    }
}
