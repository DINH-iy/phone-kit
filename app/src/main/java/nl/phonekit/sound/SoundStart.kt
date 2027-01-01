package nl.phonekit

import android.accessibilityservice.AccessibilityService
import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import java.net.NetworkInterface
import java.security.SecureRandom
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Starts [SoundHelper] without a PC, through the wireless debugging of this phone. Android switches that on again by
 * itself after a restart, on a Wi-Fi network where the user always allows it.
 *
 * It lives in [StripService], which always runs. It only listens while the helper has to run but doesn't, and Android
 * calls when there is Wi-Fi or when wireless debugging is switched on. Only for the main thread.
 */
object SoundStart {
    /** What it is doing, for the screen. */
    enum class Step { WAITS, BUSY, FAILED }

    private const val CONNECT = "_adb-tls-connect._tcp"
    private const val PAIR = "_adb-tls-pairing._tcp"
    const val SWITCH = "adb_wifi_enabled"

    /** After an update of Phone Kit a helper that still runs needs a moment to say so. */
    private const val PATIENCE = 8_000L
    private const val DAY = 24 * 60 * 60_000L

    private var service: AccessibilityService? = null
    private var scope: CoroutineScope? = null
    private var unlocked = false
    private var listens = false
    private var job: Job? = null

    /** When it was started lately. A helper that keeps stopping isn't started again and again. */
    private val starts = ArrayDeque<Long>()

    var step = Step.WAITS
        private set(v) {
            if (field == v) return
            field = v
            Sound.changed()
        }

    /** False when the service of Phone Kit is off. */
    val runs get() = service != null

    /** Without this Android would ask "Choose a device to connect" every time that this looks. */
    const val PERMISSION = Manifest.permission.ACCESS_LOCAL_NETWORK

    fun allowed(c: Context) = c.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** Whether wireless debugging is on. */
    fun wireless(c: Context) = Settings.Global.getInt(c.contentResolver, SWITCH, 0) == 1

    // ---- For StripService ----

    fun start(s: AccessibilityService) {
        if (service != null) return
        service = s
        scope = MainScope()
        // Before the first unlock after a restart nothing can be read.
        s.registerReceiver(unlock, IntentFilter(Intent.ACTION_USER_UNLOCKED))
        if (s.getSystemService(UserManager::class.java).isUserUnlocked) begin()
        Sound.changed()
    }

    fun stop() {
        val s = service ?: return
        if (unlocked) Sound.ignore(look) else s.unregisterReceiver(unlock)
        unlocked = false
        listen(false)
        keys?.close()
        keys = null
        scope?.cancel()
        scope = null
        service = null
        job = null
        keeping = null
        step = Step.WAITS
        note = null
    }

    private val unlock = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = begin()
    }

    private fun begin() {
        val s = service ?: return
        if (unlocked) return
        unlocked = true
        s.unregisterReceiver(unlock)
        Sound.listen(look)
        look()
    }

    // ---- Waiting ----

    private val look = {
        val s = service
        if (s != null) listen(!Sound.ready && Sound.load(s).on && Adb.paired(s))
        if (Sound.ready) step = Step.WAITS
    }

    private fun listen(on: Boolean) {
        val s = service ?: return
        if (on == listens) return
        listens = on
        val net = s.getSystemService(ConnectivityManager::class.java)
        if (on) {
            s.contentResolver.registerContentObserver(Settings.Global.getUriFor(SWITCH), false, switched)
            // It says right away when there is Wi-Fi already.
            net.registerNetworkCallback(
                NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), wifi, Handler(Looper.getMainLooper()),
            )
        } else {
            s.contentResolver.unregisterContentObserver(switched)
            net.unregisterNetworkCallback(wifi)
        }
    }

    private val switched = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(self: Boolean) {
            Sound.changed()
            go(PATIENCE / 4)
        }
    }
    private val wifi = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = go(PATIENCE)
    }

    // ---- Starting ----

    /** The user asks for it. */
    fun again() {
        starts.clear()
        go(0)
    }

    private fun go(wait: Long) {
        val s = service ?: return
        if (job?.isActive == true) return
        job = scope?.launch {
            delay(wait)
            if (Sound.ready || !wireless(s) || !Adb.paired(s) || !allowed(s)) return@launch
            val now = SystemClock.elapsedRealtime()
            starts.removeAll { now - it > 10 * 60_000 }
            if (starts.size >= 3) {
                step = Step.FAILED
                return@launch
            }
            step = Step.BUSY
            val port = withTimeoutOrNull(25_000) { ports(s, CONNECT).filterNotNull().first() }
            if (port != null) starts += now
            val said = if (port == null) null else withContext(Dispatchers.IO) {
                runCatching { Adb.run(s, port, "CLASSPATH=${s.applicationInfo.sourceDir} app_process / ${SoundHelper::class.java.name} start") }
                    .onFailure { Log.w("PhoneKit", "The sound helper doesn't start", it) }
            }
            if (said?.exceptionOrNull() is Adb.Unknown) Adb.forget(s)
            // The helper says hello itself.
            for (i in 1..10) if (!Sound.ready) delay(300)
            step = if (Sound.ready) Step.WAITS else Step.FAILED
            Sound.changed()
        }
    }

    /** Where this phone waits for adb. Null when that isn't there any more. Other phones on the same Wi-Fi are left out. */
    private fun ports(c: Context, type: String): Flow<Int?> = callbackFlow {
        val nsd = c.getSystemService(NsdManager::class.java)
        val following = mutableMapOf<String, NsdManager.ServiceInfoCallback>()
        val finder = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(found: NsdServiceInfo) {
                if (found.serviceName in following) return
                val follow = object : NsdManager.ServiceInfoCallback {
                    override fun onServiceUpdated(info: NsdServiceInfo) {
                        if (info.port > 0 && info.hostAddresses.any { NetworkInterface.getByInetAddress(it) != null }) trySend(info.port)
                    }

                    override fun onServiceLost() = Unit
                    override fun onServiceInfoCallbackRegistrationFailed(error: Int) = Unit
                    override fun onServiceInfoCallbackUnregistered() = Unit
                }
                following[found.serviceName] = follow
                nsd.registerServiceInfoCallback(found, c.mainExecutor, follow)
            }

            override fun onServiceLost(gone: NsdServiceInfo) {
                following.remove(gone.serviceName)?.let { runCatching { nsd.unregisterServiceInfoCallback(it) } }
                trySend(null)
            }

            override fun onStartDiscoveryFailed(type: String, error: Int) {
                Log.w("PhoneKit", "Can't look for $type: $error")
                close()
            }

            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
        }
        nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, null, c.mainExecutor, finder)
        awaitClose {
            runCatching { nsd.stopServiceDiscovery(finder) }
            following.values.forEach { runCatching { nsd.unregisterServiceInfoCallback(it) } }
        }
    }

    // ---- With the help of the helper ----

    /** What the switch for after a restart is doing, or why it didn't go on. */
    var note: String? = null
        private set(v) {
            field = v
            Sound.changed()
        }
    private var keeping: Job? = null

    /** Whether it starts by itself after a restart. */
    fun stays(c: Context) = Adb.paired(c) && wireless(c)

    /** While the helper runs it can arrange everything for the next start, so there is no code to type. */
    fun keep(on: Boolean) {
        val s = service ?: return
        if (keeping?.isActive == true) return
        keeping = scope?.launch {
            if (!on) {
                Adb.forget(s)
                Sound.ask(SoundHelper.RELEASE) { }
                note = null
                return@launch
            }
            note = "One moment"
            val network = Sound.ask(SoundHelper.KEEP, { writeString(null) }) { readString() }
            if (network == null) {
                note = "Connect to your Wi-Fi first."
                return@launch
            }
            Sound.prefs(s).edit().putString("network", network).apply()
            val done = connect(s)
            for (i in 1..10) if (!wireless(s)) delay(200)
            note = if (done && wireless(s)) null else "That didn't work. Try again."
        }
    }

    private suspend fun connect(c: Context): Boolean {
        val password = List(16) { SecureRandom().nextInt(10) }.joinToString("")
        val port = Sound.ask(SoundHelper.PAIR, { writeString("phonekit"); writeString(password) }) { readInt() } ?: 0
        if (port == 0) return false
        val done = withContext(Dispatchers.IO) { runCatching { Adb.pair(c, port, password) } }
        Sound.ask(SoundHelper.PAIRED) { }
        done.onFailure { Log.w("PhoneKit", "Not connected with wireless debugging", it) }
        return done.isSuccess
    }

    /** When the screen goes on. Android forgets Phone Kit after a week without a start, so once a day this renews it. */
    fun daily() {
        val s = service ?: return
        if (!unlocked || !Sound.ready || keeping?.isActive == true) return
        if (!Adb.paired(s) || abs(System.currentTimeMillis() - Adb.since(s)) < DAY) return
        keeping = scope?.launch {
            connect(s)
            // At home there can be more than one Wi-Fi point with the same name, and Android asks for each of them.
            val network = Sound.prefs(s).getString("network", null)
            if (network != null && wireless(s)) Sound.ask(SoundHelper.KEEP, { writeString(network) }) { readString() }
        }
    }

    // ---- Connecting for the first time ----

    private var keys: SoundKeys? = null
    private var pairing: Job? = null

    /** Android's page with the switch of wireless debugging. */
    fun settings(c: Context) {
        val row = "toggle_adb_wireless"
        c.startActivity(
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra(":settings:fragment_args_key", row)
                .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", row) }),
        )
    }

    /** Opens Android's page, and shows keys to type the code with as soon as Android shows a code. */
    fun setUp(c: Context) {
        settings(c)
        val s = service ?: return
        if (!allowed(s)) return
        pairing?.cancel()
        pairing = scope?.launch {
            try {
                withTimeoutOrNull(10 * 60_000) {
                    ports(s, PAIR).collect { port ->
                        keys?.close()
                        keys = port?.let { SoundKeys(s) { code -> pair(s, it, code) } }
                    }
                }
            } finally {
                keys?.close()
                keys = null
            }
        }
    }

    private fun pair(s: AccessibilityService, port: Int, code: String) {
        val shown = keys ?: return
        shown.busy()
        scope?.launch {
            val done = withContext(Dispatchers.IO) {
                runCatching { Adb.pair(s, port, code) }.onFailure { Log.w("PhoneKit", "Not connected with wireless debugging", it) }.isSuccess
            }
            if (!done) return@launch shown.wrong()
            pairing?.cancel()
            if (!Sound.load(s).on) Sound.save(s, Sound.load(s).copy(on = true))
            look()
            again()
            open(s)
        }
    }

    /** Back to the page of separate app sound, where you see that it starts. */
    @SuppressLint("ImplicitSamInstance")
    private fun open(c: Context) = c.startActivity(
        Intent(c, MainActivity::class.java).putExtra("sound", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
    )
}
