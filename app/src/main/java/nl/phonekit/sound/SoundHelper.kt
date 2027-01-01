package nl.phonekit

import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.content.pm.ProviderInfo
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.Process
import android.os.RemoteException
import java.io.File
import kotlin.system.exitProcess

/**
 * Lets some apps play on another speaker than the rest. Android keeps that for itself and for adb, so this part doesn't
 * run in the app. It is started with adb and then runs next to it, with adb's rights, until the phone restarts.
 *
 * It only does what Phone Kit tells it, and it answers nobody else. What it changed is gone as soon as it stops. It
 * waits until Android or Phone Kit calls, so it costs no battery.
 *
 * Android has no official way to do this, so everything here is looked up by name.
 */
object SoundHelper {
    /** What Phone Kit and the helper say to each other. */
    const val SET = 1
    const val STATE = 2
    const val VOLUME = 3
    const val PAIR = 4
    const val PAIRED = 5
    const val KEEP = 6
    const val RELEASE = 7
    const val CLEAN = 8

    private const val APP = "nl.phonekit"
    private const val PROCESS = "phonekit_sound"
    private val SPACES = Regex("\\s+")

    /** The name of the Wi-Fi network, and which of its points the phone is connected to. */
    private val NETWORK = Regex("^WifiInfo: SSID: (.+), BSSID: ([0-9a-f:]{17}),.*Supplicant state: COMPLETED", RegexOption.MULTILINE)

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val context by lazy { AsShell(system()) }
    private val audio by lazy { context.getSystemService(AudioManager::class.java) }

    /** Phone Kit: its number in Android and the line to it. */
    private var uid = -1
    private var app: IBinder? = null
    private var set = Bundle()

    /** What is in force now, and Android's object for it. */
    private var plan = emptyList<Way>()
    private var policy: Any? = null
    private var failed = false
    private val focus by lazy { SoundFocus(context, audio, ::log) }

    /** The sound of [uids] goes to [device], or with [others] that of everything except them. */
    private data class Way(val uids: List<Int>, val others: Boolean, val type: Int, val address: String)

    @JvmStatic
    fun main(args: Array<String>) {
        if (Process.myUid() != Process.SHELL_UID && Process.myUid() != 0) exitProcess(1)
        if (args.firstOrNull() == "start") begin()
        Looper.prepareMainLooper()
        audio.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(new: Array<AudioDeviceInfo>) = apply()
            override fun onAudioDevicesRemoved(gone: Array<AudioDeviceInfo>) = apply()
        }, main)
        hello(0)
        Looper.loop()
    }

    /** What [SoundStart] calls, and the file for the PC. The helper has to go on when the cable is out, so it gets a life of its own. */
    private fun begin(): Nothing {
        ProcessBuilder("sh", "-c", start(System.getenv("CLASSPATH")!!)).start().waitFor()
        Thread.sleep(2_500)
        val runs = ProcessBuilder("pgrep", "-f", "^$PROCESS").start().waitFor() == 0
        println(if (runs) "Separate app sound has started." else "It did not start. See /data/local/tmp/$PROCESS.log")
        exitProcess(if (runs) 0 else 1)
    }

    // ---- Phone Kit ----

    /** Tells Phone Kit that this runs, and gets what it has to do. After an update that can take a few tries. */
    private fun hello(turn: Int) {
        val answer = runCatching { tell() }.onFailure { log("no answer: $it") }.getOrNull()
        if (answer != null) {
            set = answer
            return apply()
        }
        // Phone Kit isn't on this phone any more.
        if (turn == 6) exitProcess(0)
        main.postDelayed({ hello(turn + 1) }, 2_000L shl turn)
    }

    private fun tell(): Bundle? {
        val activities = Class.forName("android.app.IActivityManager")
        val manager = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)
        val token = Binder()
        val holder = activities.getMethod("getContentProviderExternal", String::class.java, Int::class.java, IBinder::class.java, String::class.java)
            .invoke(manager, SoundLine.NAME, 0, token, PROCESS) ?: return null
        try {
            val owner = (holder.javaClass.getField("info").get(holder) as ProviderInfo).applicationInfo
            if (owner.packageName != APP) return null
            follow(owner)
            val provider = holder.javaClass.getField("provider").get(holder)
            val answer = Class.forName("android.content.IContentProvider")
                .getMethod("call", AttributionSource::class.java, String::class.java, String::class.java, String::class.java, Bundle::class.java)
                .invoke(provider, context.attributionSource, SoundLine.NAME, SoundLine.HELLO, null, Bundle().apply { putBinder("line", line) }) as Bundle?
            uid = owner.uid
            app = answer?.getBinder("line")?.also { it.linkToDeath({ main.postDelayed({ hello(0) }, 3_000) }, 0) }
            return answer?.takeIf { app != null }
        } finally {
            activities.getMethod("removeContentProviderExternalAsUser", String::class.java, IBinder::class.java, Int::class.java)
                .invoke(manager, SoundLine.NAME, token, 0)
        }
    }

    /** After an update of Phone Kit, the new helper takes over. */
    private fun follow(now: ApplicationInfo) {
        if (now.sourceDir == System.getenv("CLASSPATH")) return
        log("follows the update")
        ProcessBuilder("sh", "-c", start(now.sourceDir)).start().waitFor()
        exitProcess(0)
    }

    /** The command that starts the helper, apart from whatever starts it. An older one stops first. */
    fun start(apk: String) = "pkill -f '^$PROCESS'; sleep .5; CLASSPATH=$apk setsid app_process / --nice-name=$PROCESS nl.phonekit.SoundHelper " +
        "</dev/null >/data/local/tmp/$PROCESS.log 2>&1 &"

    private val line = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (getCallingUid() != uid) return false
            when (code) {
                SET -> data.readBundle(javaClass.classLoader)?.let { main.post { set = it; apply() } }
                VOLUME -> {
                    val percent = data.readInt()
                    val bluetooth = data.readInt() == 1
                    main.post { volume(percent, bluetooth) }
                }
                PAIR -> reply?.writeInt(trying(0) { pair(data.readString()!!, data.readString()!!) })
                PAIRED -> trying(Unit) { adb("disablePairing") }
                KEEP -> reply?.writeString(trying(null) { keep(data.readString()) })
                RELEASE -> trying(Unit) { wireless(false) }
                // Only what Android itself calls safe: not what plays, runs or is on the screen.
                CLEAN -> reply?.writeInt(trying(0) { if (ProcessBuilder("am", "kill-all").start().waitFor() == 0) 1 else 0 })
                else -> return super.onTransact(code, data, reply, flags)
            }
            return true
        }
    }

    private fun <T> trying(otherwise: T, what: () -> T) = runCatching(what).getOrElse { log("failed: ${it.cause ?: it}"); otherwise }

    // ---- Starting again after a restart ----

    /** Android's own service for adb. */
    private fun adb(what: String, vararg words: Any?): Any? {
        val service = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "adb")
        val adb = Class.forName("android.debug.IAdbManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, service)
        val method = Class.forName("android.debug.IAdbManager").methods.first { it.name == what }
        return method.invoke(adb, *words.take(method.parameterCount).toTypedArray())
    }

    /** Lets Phone Kit connect with wireless debugging, with a [password] instead of a code to type. Gives back where. */
    private fun pair(name: String, password: String): Int {
        adb("disablePairing")
        val before = ports()
        adb("enablePairingByQrCode", name, password)
        repeat(40) {
            Thread.sleep(50)
            (ports() - before).firstOrNull()?.let { return it }
        }
        return 0
    }

    /** Where Android itself waits for connections. */
    private fun ports() = listOf("/proc/net/tcp", "/proc/net/tcp6").flatMap { File(it).readLines().drop(1) }.map { it.trim().split(SPACES) }
        .filter { it[3] == "0A" && it[7] == "${Process.SYSTEM_UID}" }.map { it[1].substringAfterLast(':').toInt(16) }.toSet()

    /**
     * Keeps wireless debugging on for the Wi-Fi network of now, also after a restart. With [only], not when it is another
     * network. Gives back the name of the network, or null.
     */
    private fun keep(only: String?): String? {
        val status = ProcessBuilder("cmd", "wifi", "status").start().inputStream.bufferedReader().readText()
        val (name, at) = NETWORK.find(status)?.destructured ?: return null
        if (only != null && only != name) return null
        adb("allowWirelessDebugging", true, at, name)
        wireless(true)
        return name
    }

    private fun wireless(on: Boolean) {
        ProcessBuilder("settings", "put", "global", SoundStart.SWITCH, if (on) "1" else "0").start().waitFor()
    }

    // ---- Sound ----

    /** Makes it as it should be with what is connected now. */
    private fun apply() {
        val devices = devices()
        val bluetooth = bluetooth(devices)
        val phone = phone(devices)
        val uids = set.getIntArray("uids")?.toList().orEmpty()
        val want = when {
            !set.getBoolean("on") || uids.isEmpty() || bluetooth == null || phone == null -> emptyList()
            // Without anything else, all sound goes to Bluetooth.
            set.getBoolean("phone") -> listOf(way(uids, false, phone))
            else -> listOf(way(uids, false, bluetooth), way(uids, true, phone))
        }
        if (want != plan) {
            stop()
            plan = want
            failed = want.isNotEmpty() && !runCatching { register(want, devices) }.onFailure { log("failed: ${it.cause ?: it}") }.getOrDefault(false)
            log("$want, failed = $failed")
        }
        focus.set(if (policy != null && set.getBoolean("together")) uids.toSet() else emptySet())
        report(bluetooth, phone)
    }

    private fun devices() = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)

    private fun bluetooth(all: Array<AudioDeviceInfo> = devices()) = all.find { it.type in SoundLine.BLUETOOTH }

    /** Where the phone itself plays: with a cable in it, that goes first. */
    private fun phone(all: Array<AudioDeviceInfo> = devices()) =
        all.find { it.type in CABLES } ?: all.find { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }

    private fun way(uids: List<Int>, others: Boolean, to: AudioDeviceInfo) = Way(uids, others, to.type, to.address)

    private fun register(ways: List<Way>, devices: Array<AudioDeviceInfo>): Boolean {
        val rule = Class.forName("android.media.audiopolicy.AudioMixingRule")
        val rules = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
        val mix = Class.forName("android.media.audiopolicy.AudioMix")
        val mixes = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
        val policies = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
        val all = policies.getConstructor(Context::class.java).newInstance(context)
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(48_000)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        for (w in ways) {
            val r = rules.getConstructor().newInstance()
            val add = rules.getMethod("addMixRule", Int::class.java, Any::class.java)
            // Calls, the ringtone and the alarm stay where they always are.
            for (u in USAGES) add.invoke(r, MATCH_USAGE, AudioAttributes.Builder().setUsage(u).build())
            val apps = if (w.others) rules.getMethod("excludeMixRule", Int::class.java, Any::class.java) else add
            for (u in w.uids) apps.invoke(r, MATCH_UID, u)
            val m = mixes.getConstructor(rule).newInstance(rules.getMethod("build").invoke(r))
            mixes.getMethod("setFormat", AudioFormat::class.java).invoke(m, format)
            mixes.getMethod("setRouteFlags", Int::class.java).invoke(m, ROUTE_RENDER)
            mixes.getMethod("setDevice", AudioDeviceInfo::class.java).invoke(m, devices.first { it.type == w.type && it.address == w.address })
            policies.getMethod("addMix", mix).invoke(all, mixes.getMethod("build").invoke(m))
        }
        val made = policies.getMethod("build").invoke(all)!!
        val ok = AudioManager::class.java.getDeclaredMethod("registerAudioPolicyStatic", POLICY).apply { isAccessible = true }.invoke(null, made) == 0
        if (ok) policy = made
        return ok
    }

    private fun stop() {
        val p = policy ?: return
        policy = null
        runCatching {
            AudioManager::class.java.getDeclaredMethod("unregisterAudioPolicyAsyncStatic", POLICY).apply { isAccessible = true }.invoke(null, p)
        }.onFailure { log("not undone: ${it.cause ?: it}"); exitProcess(1) }
    }

    /** The volume keys only change one of the two, so both have a slider in Phone Kit. In percents. */
    private fun volume(percent: Int, bluetooth: Boolean) {
        val device = (if (bluetooth) bluetooth() else phone()) ?: return
        runCatching { volume(percent, ATTRIBUTES.getConstructor(AudioDeviceInfo::class.java).newInstance(device)) }
            .onFailure { log("no volume: ${it.cause ?: it}") }
    }

    private fun volume(percent: Int, at: Any) {
        val now = level(at)
        val index = Math.round(percent / 100f * now.of("getMaxVolumeIndex"))
        if (index == now.of("getVolumeIndex")) return
        val builder = Class.forName("android.media.VolumeInfo\$Builder")
        val new = builder.getConstructor(VOLUME_INFO).newInstance(now)
        builder.getMethod("setVolumeIndex", Int::class.java).invoke(new, index)
        builder.getMethod("setMuted", Boolean::class.java).invoke(new, false)
        VOLUMES.getMethod("setDeviceVolume", VOLUME_INFO, ATTRIBUTES).invoke(volumes, builder.getMethod("build").invoke(new), at)
        // Android skips the device that the volume keys are for.
        if (level(at).of("getVolumeIndex") != index) audio.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0)
    }

    private val volumes by lazy { VOLUMES.getConstructor(Context::class.java).newInstance(context) }

    /** How loud music is on this device now. */
    private fun level(at: Any): Any {
        val music = Class.forName("android.media.VolumeInfo\$Builder").run {
            getMethod("build").invoke(getConstructor(Int::class.java).newInstance(AudioManager.STREAM_MUSIC))
        }
        return VOLUMES.getMethod("getDeviceVolume", VOLUME_INFO, ATTRIBUTES).invoke(volumes, music, at)!!
    }

    private fun Any.of(number: String) = VOLUME_INFO.getMethod(number).invoke(this) as Int

    private fun report(bluetooth: AudioDeviceInfo?, phone: AudioDeviceInfo?) {
        val now = Bundle()
        now.putBoolean("failed", failed)
        now.putString("speaker", bluetooth?.productName?.toString())
        for ((name, device) in listOf("phone" to phone, "bluetooth" to bluetooth)) if (device != null) runCatching {
            val level = level(ATTRIBUTES.getConstructor(AudioDeviceInfo::class.java).newInstance(device))
            now.putInt(name, level.of("getVolumeIndex") * 100 / level.of("getMaxVolumeIndex"))
        }.onFailure { log("volume unknown: ${it.cause ?: it}") }
        val data = Parcel.obtain()
        try {
            data.writeBundle(now)
            app?.transact(STATE, data, null, IBinder.FLAG_ONEWAY)
        } catch (_: RemoteException) {
            // It is gone. Then hello() comes by itself.
        } finally {
            data.recycle()
        }
    }

    // ---- Android ----

    private val POLICY get() = Class.forName("android.media.audiopolicy.AudioPolicy")
    private val ATTRIBUTES get() = Class.forName("android.media.AudioDeviceAttributes")
    private val VOLUMES get() = Class.forName("android.media.AudioDeviceVolumeManager")
    private val VOLUME_INFO get() = Class.forName("android.media.VolumeInfo")
    private const val MATCH_USAGE = 1
    private const val MATCH_UID = 4
    private const val ROUTE_RENDER = 1
    private val CABLES = setOf(
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_LINE_ANALOG,
    )
    private val USAGES = listOf(
        AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN, AudioAttributes.USAGE_ASSISTANT,
        AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, AudioAttributes.USAGE_ASSISTANCE_SONIFICATION, AudioAttributes.USAGE_NOTIFICATION,
    )

    private fun system(): Context {
        val thread = Class.forName("android.app.ActivityThread")
        return thread.getMethod("getSystemContext").invoke(thread.getMethod("systemMain").invoke(null)) as Context
    }

    /** Android checks that the name and the number of a caller belong together. */
    private class AsShell(c: Context) : ContextWrapper(c) {
        override fun getPackageName() = "com.android.shell"
        override fun getOpPackageName() = "com.android.shell"
        override fun getApplicationContext() = this
        override fun getAttributionSource() = AttributionSource.Builder(Process.myUid()).setPackageName("com.android.shell").build()
    }

    private fun log(what: String) = println("${java.time.LocalTime.now().withNano(0)} $what")
}
