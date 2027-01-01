package nl.phonekit

import android.Manifest
import android.app.ActivityManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.os.storage.StorageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** How warm one part of the phone is, in degrees. [kind] is Android's own number for it. */
class Heat(val kind: Int, val name: String, val degrees: Float)

/** Processor cores that are the same. Speeds are in kHz. */
class Cores(val count: Int, val now: Long, val most: Long)

/** How the phone is doing at one moment. What it doesn't want to tell is null. */
class Vitals(
    val battery: Int, val charging: Boolean, val batteryHeat: Float, val volts: Float, val watts: Float?, val health: String?, val cycles: Int?, val left: Long?,
    val memory: Long, val memoryAll: Long, val storage: Long, val storageAll: Long,
    val heats: List<Heat>, val cores: List<Cores>, val busy: Int?, val status: Int, val up: Long,
) {
    /** The warmest part of the processor. */
    val cpu get() = heats.filter { it.kind == CPU }.maxOfOrNull { it.degrees }
    val gpu get() = heats.find { it.kind == GPU }?.degrees
    val skin get() = heats.find { it.kind == SKIN }?.degrees

    companion object {
        const val CPU = 0
        const val GPU = 1
        const val SKIN = 3
    }
}

/** Reads how the phone is doing, only while something on the screen shows it. Nothing is kept and nothing leaves the phone. */
object DeviceBox {
    var now by mutableStateOf<Vitals?>(null)
        private set

    /** Android only tells the temperature of the processor to an app with this. It can be given once, from a PC. */
    fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.DUMP) == PackageManager.PERMISSION_GRANTED

    /** Goes on until it is cancelled. */
    suspend fun watch(c: Context, every: Long) {
        while (true) {
            now = withContext(Dispatchers.IO) { runCatching { read(c.applicationContext) }.getOrNull() } ?: now
            delay(if (before == null) 1000 else every)
        }
    }

    /** Only once. How busy the phone is can only be told after looking twice. */
    suspend fun once(c: Context) = withContext(Dispatchers.IO) {
        if (before == null) runCatching { read(c.applicationContext) }.onSuccess { delay(1000) }
        runCatching { read(c.applicationContext) }.getOrNull()
    }?.let { now = it }

    private fun read(c: Context): Vitals {
        val b = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: Intent()
        val battery = c.getSystemService(BatteryManager::class.java)
        val power = c.getSystemService(PowerManager::class.java)
        val charging = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val volts = b.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) / 1000f
        val current = battery.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val memory = ActivityManager.MemoryInfo().also { c.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val disk = c.getSystemService(StorageStatsManager::class.java)
        val all = disk.getTotalBytes(StorageManager.UUID_DEFAULT)
        return Vitals(
            b.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / b.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1),
            charging, b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f, volts,
            if (current == Long.MIN_VALUE || current == 0L) null else abs(current) / 1e6f * volts,
            when (b.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Too hot"
                BatteryManager.BATTERY_HEALTH_COLD -> "Too cold"
                BatteryManager.BATTERY_HEALTH_DEAD -> "Worn out"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Voltage too high"
                else -> null
            },
            b.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, 0).takeIf { it > 0 },
            runCatching { if (charging) battery.computeChargeTimeRemaining() else power.batteryDischargePrediction?.toMillis() }.getOrNull()?.takeIf { it > 0 },
            memory.totalMem - memory.availMem, memory.totalMem, all - disk.getFreeBytes(StorageManager.UUID_DEFAULT), all,
            if (allowed(c)) runCatching { heats(dump("thermalservice")) }.getOrDefault(emptyList()) else emptyList(),
            cores(), busy(), power.currentThermalStatus, SystemClock.elapsedRealtime(),
        )
    }

    // ---- Temperatures ----

    /** What Android's own service has to say, as text. */
    private fun dump(service: String): String {
        val s = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, service) as IBinder
        val (from, to) = ParcelFileDescriptor.createPipe()
        to.use { s.dumpAsync(it.fileDescriptor, emptyArray()) }
        return ParcelFileDescriptor.AutoCloseInputStream(from).bufferedReader().use { it.readText() }
    }

    private val HEAT = Regex("""Temperature\{mValue=([-\d.]+), mType=(-?\d+), mName=([^,}]+)""")

    /** The first part is what Android remembered, which can be old. After that comes what it just measured. */
    fun heats(text: String): List<Heat> {
        val fresh = text.substringAfter("Current temperatures from HAL:", text)
        return HEAT.findAll(fresh).mapNotNull { m ->
            val (degrees, kind, name) = m.destructured
            degrees.toFloatOrNull()?.takeIf { it > 0 && it < 150 }?.let { Heat(kind.toInt(), name, it) }
        }.distinctBy { it.name }.toList()
    }

    // ---- The processor ----

    private val CPUS = File("/sys/devices/system/cpu")
    private fun number(f: File) = runCatching { f.readText().trim().toLong() }.getOrNull()
    private val each by lazy { List(Runtime.getRuntime().availableProcessors()) { File(CPUS, "cpu$it") } }

    private fun cores() = each.mapNotNull { f ->
        number(File(f, "cpufreq/scaling_cur_freq"))?.let { now -> now to (number(File(f, "cpufreq/cpuinfo_max_freq")) ?: return@mapNotNull null) }
    }.filter { it.second > 100_000 }.groupBy { it.second }.map { (most, l) -> Cores(l.size, l.maxOf { it.first }, most) }.sortedByDescending { it.most }

    /** How long each core has been resting, in microseconds, and when that was. */
    private class Rest(val at: Long, val times: List<Long>)
    @Volatile private var before: Rest? = null

    /** Percent, since the time before. Android doesn't tell apps this, but it does tell how long each core rested. */
    private fun busy(): Int? {
        val times = each.map { f -> File(f, "cpuidle").listFiles()?.mapNotNull { number(File(it, "time")) }?.takeIf { it.isNotEmpty() }?.sum() ?: return null }
        val now = Rest(SystemClock.elapsedRealtimeNanos() / 1000, times)
        val old = before
        before = now
        // Longer ago says nothing about now.
        if (old == null || now.at - old.at !in 300_000..20_000_000) return null
        val rest = times.zip(old.times) { a, b -> (a - b).toFloat() / (now.at - old.at) }.average()
        return ((1 - rest) * 100).toInt().coerceIn(0, 100)
    }
}
