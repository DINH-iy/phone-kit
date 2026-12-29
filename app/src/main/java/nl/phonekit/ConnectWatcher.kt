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
import android.window.SplashScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Opens the chosen apps when Android Auto starts or a chosen Bluetooth device connects.
 * It lives in [StripService]: Android lets an app with a running accessibility service open other apps.
 * The switch on the Phone Kit page starts and stops it. Off means that nothing listens at all.
 *
 * It only listens for what is set, and Android wakes it when something connects. No app set, nothing running.
 *
 * A car often connects with Bluetooth and Android Auto, in any order. It ends the same: every app of both had one turn,
 * and you see the first app of Android Auto. An app that is open already isn't touched.
 */
object ConnectWatcher {
    /** Lost and back within this time counts as the same connection, so its apps don't open again. */
    private const val SHORT = 2 * 60_000L

    /** Android Auto may first show something of its own on the phone. */
    private const val AFTER_AUTO = 3_000L

    /** Phones also connect in the background for a moment. Android ends such a link after 4 idle seconds. */
    private const val STEADY = 6_000L

    /** Many apps first show a loading screen. Covered too soon, they come back over the others when they are ready. */
    private const val LOADING = 1_500L

    /** Some need even longer. After this time, one look whether that happened. */
    private const val LATE = 3_000L

    private const val AUTO = "auto"

    private var context: Context? = null
    private var scope: CoroutineScope? = null
    private var ready = false
    private var set = Connections()

    private var hearsAuto = false
    private var devices = emptySet<String>()

    /** What is connected now, the newest last: [AUTO] or the address of a device. */
    private val on = linkedSetOf<String>()
    private val lost = mutableMapOf<String, Long>()
    private val settling = mutableMapOf<String, Job>()

    /** The apps that had their turn. It counts for every connection that has the same app. */
    private val done = mutableSetOf<String>()

    private var opening: Job? = null

    /** An app that belongs behind another is still in front of it. */
    private var covered = false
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
        covered = false
        listen(restarted = false)
        scope?.cancel()
        hearScreen()
        scope = null
        context = null
    }

    /** After a change on the screen. An app you add to something that is connected waits for the next time. */
    fun refresh() {
        if (!ready) return
        val before = set
        set = ConnectStore.load(context!!)
        on.forEach { done += apps(it) - apps(it, before).toSet() }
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
     * Listens for exactly what is set. Something that is already connected doesn't open its apps,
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
        val now = if (allowed) set.devices.filter { it.apps.isNotEmpty() }.map { it.address }.toSet() else emptySet()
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
            .forEach { if (restarted) connected(it.address, STEADY) else already(it.address) }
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
                if (!running) gone(AUTO) else if (first) already(AUTO) else connected(AUTO, AFTER_AUTO)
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

    private fun apps(id: String, from: Connections = set): List<String> =
        if (id == AUTO) from.auto else from.devices.find { it.address == id }?.apps.orEmpty()

    /** Its apps get their turn if the connection is still there after [wait] milliseconds. */
    private fun connected(id: String, wait: Long) {
        if (id in on) return
        // An app gets a new turn when everything it belongs to was gone for a while.
        val now = SystemClock.elapsedRealtime()
        val still = on + lost.filterValues { now - it < SHORT }.keys
        done.retainAll(still.flatMap { apps(it) }.toSet())
        on += id
        settling[id] = scope!!.launch {
            delay(wait)
            settling -= id
            open()
        }
    }

    /** It was connected before this listened, so its apps don't open. */
    private fun already(id: String) {
        on += id
        done += apps(id)
    }

    private fun gone(id: String) {
        if (!on.remove(id)) return
        // One that didn't last was never a real connection.
        val job = settling.remove(id)
        if (job != null) job.cancel() else lost[id] = SystemClock.elapsedRealtime()
        open()
    }

    private fun forget(id: String) {
        gone(id)
        lost -= id
        sound.removeAll { it.first == id }
    }

    /** The apps of everything that is connected, the one to see last. Without apps that were removed from the phone. */
    private fun wanted(): List<App> {
        val c = context ?: return emptyList()
        val keys = (on - settling.keys).sortedBy { it == AUTO }.flatMap { apps(it).asReversed() }
        return keys.filterIndexed { i, key -> keys.lastIndexOf(key) == i }.mapNotNull { ConnectStore.app(c, it) }
    }

    /**
     * Never over the lock screen and never with the screen off: then it waits until you unlock the phone.
     * And when Android Auto is there in a moment, its apps and the others open in one go.
     */
    private fun free(c: Context) = AUTO !in settling && c.getSystemService(PowerManager::class.java).isInteractive &&
        !c.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun open() {
        val c = context ?: return
        if (opening?.isActive == true) return // It looks again itself.
        if (free(c)) opening = scope?.launch {
            openAll(c)
            hearScreen()
        } else hearScreen()
    }

    private suspend fun openAll(c: Context) {
        val open = withContext(Dispatchers.IO) { OpenApps.look(c) }?.all
        val new = mutableListOf<App>()
        // An app that had its turn and that you closed since then stays closed.
        fun row() = wanted().filter { it.key !in done || it in new || open == null || it.component.packageName in open }
        while (free(c)) {
            val app = row().find { it.key !in done } ?: break
            done += app.key
            if (open != null && app.component.packageName in open) continue
            new += app
            covered = app != row().lastOrNull()
            if (covered) {
                BehindActivity.wait(c) { start(c, app, quiet = true) }
                delay(LOADING)
            } else start(c, app)
        }
        if (!free(c)) return
        // The one to see was open already, and now another app is over it.
        if (covered) row().lastOrNull()?.let { start(c, it) }
        covered = false
        if (new.any { it != row().lastOrNull() }) scope?.launch {
            delay(LATE)
            val app = row().lastOrNull() ?: return@launch
            val now = withContext(Dispatchers.IO) { OpenApps.look(c) }
            // When Phone Kit may not see it, starting the app once more is harmless: in front already, it stays as it is.
            val again = if (now == null) !HomeFront.visible
            else now.front != app.component.packageName && new.any { it.component.packageName == now.front }
            if (again && free(c)) start(c, app)
        }
    }

    /** The same as tapping its icon. A [quiet] one goes behind another, so it comes without moving pictures. */
    private fun start(c: Context, app: App, quiet: Boolean = false) {
        val how = if (quiet) ActivityOptions.makeCustomAnimation(c, 0, 0).setSplashScreenStyle(SplashScreen.SPLASH_SCREEN_STYLE_SOLID_COLOR)
        else ActivityOptions.makeBasic()
        // On the phone's own screen, also when the app is open on the car's screen.
        how.setLaunchDisplayId(Display.DEFAULT_DISPLAY)
        runCatching { c.getSystemService(LauncherApps::class.java).startMainActivity(app.component, app.user, null, how.toBundle()) }
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = open()
    }

    /** Only listens for the screen while something waits for it. */
    private fun hearScreen() {
        val c = context ?: return
        val need = AUTO !in settling && (covered || wanted().any { it.key !in done })
        if (need == hearsScreen) return
        hearsScreen = need
        if (need) c.registerReceiver(screen, IntentFilter(Intent.ACTION_USER_PRESENT).apply { addAction(Intent.ACTION_SCREEN_ON) })
        else c.unregisterReceiver(screen)
    }
}
