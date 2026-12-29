package nl.phonekit

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothLeAudio
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserManager
import android.view.Display
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Opens the chosen app when Android Auto starts or a chosen Bluetooth device connects.
 * It lives in [StripService]: Android lets an app with a running accessibility service open other apps.
 * The switch on the Phone Kit page starts and stops it. Off means that nothing listens at all.
 *
 * It only listens for what is set, and Android wakes it when something connects. No app set, nothing running.
 * Android Auto goes first: while it is on, Bluetooth devices don't open anything.
 */
object ConnectWatcher {
    /** Lost and back within this time counts as the same connection, so the app doesn't open again. */
    private const val SHORT = 2 * 60_000L

    /** Android Auto may first show something of its own on the phone. */
    private const val AFTER_AUTO = 3_000L

    /** Phones also connect in the background for a moment. Android ends such a link after 4 idle seconds. */
    private const val STEADY = 6_000L

    private const val AUTO = "auto"

    private var context: Context? = null
    private var scope: CoroutineScope? = null
    private var ready = false
    private var set = Connections()

    private var hearsAuto = false
    private var devices = emptySet<String>()

    /** What is connected now: [AUTO] or the address of a device. */
    private val on = mutableSetOf<String>()
    private val lost = mutableMapOf<String, Long>()
    private val settling = mutableMapOf<String, Job>()

    /** Its app opens as soon as the phone is unlocked and the screen is on. */
    private var waiting: String? = null
    private var hearsScreen = false

    fun start(service: Context) {
        if (context != null) return
        val c = service.applicationContext
        context = c
        scope = MainScope()
        c.registerReceiver(unlocked, IntentFilter(Intent.ACTION_USER_UNLOCKED))
        if (c.getSystemService(UserManager::class.java).isUserUnlocked) begin(restarted = false)
    }

    fun stop() {
        val c = context ?: return
        if (!ready) c.unregisterReceiver(unlocked)
        ready = false
        set = Connections()
        listen(restarted = false)
        scope?.cancel()
        scope = null
        context = null
    }

    /** After a change on the screen. */
    fun refresh() {
        if (!ready) return
        set = ConnectStore.load(context!!)
        listen(restarted = false)
    }

    /** After a restart, nothing can be read before you unlock the phone for the first time. */
    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = begin(restarted = true)
    }

    private fun begin(restarted: Boolean) {
        val c = context ?: return
        if (ready) return
        c.unregisterReceiver(unlocked)
        ready = true
        set = ConnectStore.load(c)
        listen(restarted)
    }

    /**
     * Listens for exactly what is set. Something that is already connected doesn't open its app,
     * unless the phone was [restarted] and connected before you unlocked it.
     */
    @SuppressLint("MissingPermission")
    private fun listen(restarted: Boolean) {
        val c = context ?: return
        val auto = set.auto.isNotEmpty()
        if (auto != hearsAuto) {
            hearsAuto = auto
            if (auto) {
                c.registerReceiver(autoChanged, IntentFilter(CAR_CHANGED), Context.RECEIVER_EXPORTED)
                askAuto(alreadyOn = !restarted)
            } else {
                c.unregisterReceiver(autoChanged)
                asking?.cancel()
                forget(AUTO)
            }
        }

        val allowed = c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        val now = if (allowed) set.devices.filter { it.app.isNotEmpty() }.map { it.address }.toSet() else emptySet()
        val before = devices
        devices = now
        if (now.isEmpty() != before.isEmpty()) {
            // Exported, because Bluetooth is a separate app. Android doesn't let other apps send these messages.
            if (now.isEmpty()) c.unregisterReceiver(bluetooth)
            else c.registerReceiver(bluetooth, IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
                addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
                addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
                addAction(BluetoothLeAudio.ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED)
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            }, Context.RECEIVER_EXPORTED)
        }
        (before - now).forEach(::forget)
        val new = now - before
        if (new.isNotEmpty()) c.getSystemService(BluetoothManager::class.java).adapter?.bondedDevices.orEmpty()
            .filter { it.address in new && there(it) }
            .forEach { if (restarted) connected(it.address, STEADY) else on += it.address }
    }

    // ---- Android Auto ----

    // The official way to know this, from Google's androidx.car.app library.
    private const val CAR = "androidx.car.app.connection"
    private const val CAR_CHANGED = "androidx.car.app.connection.action.CAR_CONNECTION_UPDATED"
    private const val CAR_STATE = "CarConnectionState"
    private const val CAR_SHOWS_PHONE = 2

    private var asking: Job? = null
    private var askAgain = false

    /** Any app can send this message, so it is only a reason to ask Android Auto itself. */
    private val autoChanged = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = askAuto(alreadyOn = false)
    }

    private fun askAuto(alreadyOn: Boolean) {
        val c = context ?: return
        askAgain = true
        if (asking?.isActive == true) return
        asking = scope?.launch {
            var first = alreadyOn
            while (askAgain && hearsAuto) {
                askAgain = false
                val running = withContext(Dispatchers.IO) { autoRuns(c) }
                if (!hearsAuto) break
                if (!running) gone(AUTO) else if (first) on += AUTO else connected(AUTO, AFTER_AUTO)
                first = false
            }
        }
    }

    /** Only believes the real Android Auto: that name, and part of the phone's own system. */
    private fun autoRuns(c: Context): Boolean = runCatching {
        val owner = c.packageManager.resolveContentProvider(CAR, 0)!!
        if (owner.packageName != "com.google.android.projection.gearhead") return false
        if (owner.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0) return false
        c.contentResolver.acquireUnstableContentProviderClient(CAR)!!.use { car ->
            car.query(Uri.parse("content://$CAR"), arrayOf(CAR_STATE), null, null, null)!!.use {
                it.moveToFirst() && it.getInt(it.getColumnIndexOrThrow(CAR_STATE)) == CAR_SHOWS_PHONE
            }
        }
    }.getOrDefault(false)

    // ---- Bluetooth ----

    @SuppressLint("MissingPermission")
    private val bluetooth = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            // Not every sound and call connection says goodbye when you switch Bluetooth off.
            if (i.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                if (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0) != BluetoothAdapter.STATE_OFF) return
                sound.clear()
                return devices.forEach(::gone)
            }
            val d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
            if (d.address !in devices) return
            when (i.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> if (!forSound(d)) connected(d.address, STEADY)
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    // Without the link, what went over it is gone too.
                    val small = i.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT, 0) == BluetoothDevice.TRANSPORT_LE
                    sound.removeAll { it.first == d.address && (it.second == BluetoothLeAudio.ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED) == small }
                    if (!there(d)) gone(d.address)
                }
                else -> when (i.getIntExtra(BluetoothProfile.EXTRA_STATE, 0)) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        sound += d.address to i.action!!
                        connected(d.address, 0)
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        sound -= d.address to i.action!!
                        if (!there(d)) gone(d.address)
                    }
                }
            }
        }
    }

    /** The sound and call connections of each device. */
    private val sound = mutableSetOf<Pair<String, String>>()

    /**
     * Cars, headphones and speakers also link up for other reasons, so for them only a sound or call
     * connection counts. Watches, keyboards and so on have just the link.
     */
    @SuppressLint("MissingPermission")
    private fun forSound(d: BluetoothDevice) = d.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO

    /** Headphones can keep their small low energy link when they are off, so that one doesn't count for them. */
    @SuppressLint("MissingPermission")
    private fun there(d: BluetoothDevice) = d.isConnected(BluetoothDevice.TRANSPORT_BREDR) ||
        if (forSound(d)) sound.any { it.first == d.address } else d.isConnected(BluetoothDevice.TRANSPORT_LE)

    // ---- Opening ----

    /** Opens the app if the connection is new and still there after [wait] milliseconds. */
    private fun connected(id: String, wait: Long) {
        if (!on.add(id)) return
        val since = lost[id]
        if (since != null && SystemClock.elapsedRealtime() - since < SHORT) return
        settling[id] = scope!!.launch {
            delay(wait)
            settling -= id
            if (app(id) != null && (id == AUTO || AUTO !in on || app(AUTO) == null)) {
                waiting = id
                open()
            }
        }
    }

    private fun gone(id: String) {
        if (!on.remove(id)) return
        if (waiting == id) waiting = null
        // One that didn't last was never a real connection.
        val job = settling.remove(id)
        if (job != null) job.cancel() else lost[id] = SystemClock.elapsedRealtime()
        hearScreen()
    }

    private fun forget(id: String) {
        gone(id)
        lost -= id
        sound.removeAll { it.first == id }
    }

    /** Null when that app was removed from the phone. */
    private fun app(id: String): App? =
        ConnectStore.app(context!!, if (id == AUTO) set.auto else set.devices.find { it.address == id }?.app.orEmpty())

    /** Never over the lock screen and never with the screen off: then it waits until you unlock the phone. */
    private fun open() {
        val c = context ?: return
        val id = waiting ?: return
        val free = c.getSystemService(PowerManager::class.java).isInteractive &&
            !c.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        if (free) {
            waiting = null
            // On the phone's own screen, also when the app is open on the car's screen.
            val here = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle()
            // The same as tapping its icon, so an app that is already in front just stays as it is.
            app(id)?.let {
                runCatching { c.getSystemService(LauncherApps::class.java).startMainActivity(it.component, it.user, null, here) }
            }
        }
        hearScreen()
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = open()
    }

    private fun hearScreen() {
        val c = context ?: return
        val need = waiting != null
        if (need == hearsScreen) return
        hearsScreen = need
        if (need) c.registerReceiver(screen, IntentFilter(Intent.ACTION_USER_PRESENT).apply { addAction(Intent.ACTION_SCREEN_ON) })
        else c.unregisterReceiver(screen)
    }
}
