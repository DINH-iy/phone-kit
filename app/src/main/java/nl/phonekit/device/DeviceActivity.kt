package nl.phonekit

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

/** Everything about how the phone is doing. It opens from the Device care widget. */
class DeviceActivity : ComponentActivity() {
    private var kit by mutableStateOf<Kit?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        kit = Kit(this)
        setContent { kit?.let { KitTheme(it) { DeviceScreen(::finish, ::go) } } }
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.RESUMED) { DeviceBox.watch(this@DeviceActivity, 2000) } }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        kit = Kit(this)
    }

    private fun go(page: String) {
        runCatching { startActivity(Intent(page)) }
    }

    companion object {
        fun intent(c: Context): Intent = Intent(c, DeviceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** It grows out of the widget. */
        fun open(from: View, at: Rect) = from.context.startActivity(
            intent(from.context),
            ActivityOptions.makeScaleUpAnimation(from, at.left.toInt(), at.top.toInt(), at.width.toInt(), at.height.toInt()).toBundle(),
        )
    }
}

@Composable
private fun DeviceScreen(back: () -> Unit, go: (String) -> Unit) {
    Column(Modifier.page()) {
        Title("Device care", back)
        val v = DeviceBox.now ?: return@Column
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp, 0.dp, 20.dp, 16.dp), Arrangement.spacedBy(8.dp)) {
            Card(inside = PaddingValues(12.dp, 18.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    for (g in gauges(v)) Column(Modifier.weight(1f).semantics(true) { }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Ring(g, 68.dp)
                        Words(g.name, 13, 18, 500, Modifier.padding(top = 6.dp), Color(LocalKit.current.quiet))
                    }
                }
            }
            CleanNow(DeviceClean.way()) { go(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
            Temperatures(v)
            Part("Processor") {
                v.busy?.let { Fact("In use", "$it%", 15) }
                for (c in v.cores) Fact(if (c.count == 1) "1 core" else "${c.count} cores", "${ghz(c.now)} of ${ghz(c.most)} GHz", 15)
                if (v.busy == null && v.cores.isEmpty()) Fact("Cores", "${Runtime.getRuntime().availableProcessors()}", 15)
            }
            Part("Battery", { go(Intent.ACTION_POWER_USAGE_SUMMARY) }) {
                Fact("Level", "${v.battery}%" + if (v.charging) ", on the charger" else "", 15)
                v.left?.let { Fact(if (v.charging) "Full in about" else "Lasts about", lasting(it), 15) }
                v.watts?.let { Fact(if (v.charging) "Going in" else "In use", "%.1f W".format(it), 15) }
                Fact("Voltage", "%.2f V".format(v.volts), 15)
                v.health?.let { Fact("Health", it, 15) }
                v.cycles?.let { Fact("Times charged", "$it", 15) }
            }
            Part("Memory") {
                Fact("In use", memory(v.memory), 15)
                Fact("Free", memory(v.memoryAll - v.memory), 15)
                Fact("Total", memory(v.memoryAll), 15)
            }
            Part("Storage", { go(Settings.ACTION_INTERNAL_STORAGE_SETTINGS) }) {
                Fact("In use", gigabytes(v.storage), 15)
                Fact("Free", gigabytes(v.storageAll - v.storage), 15)
                Fact("Total", gigabytes(v.storageAll), 15)
            }
            Part("Phone") {
                Fact("Model", Build.MODEL, 15)
                Fact("Android", Build.VERSION.RELEASE, 15)
                Fact("Security update", Build.VERSION.SECURITY_PATCH, 15)
                Fact("On since", lasting(v.up), 15)
            }
        }
    }
}

@Composable
private fun CleanNow(way: DeviceClean.Way, allow: () -> Unit) {
    val kit = LocalKit.current
    val c = LocalContext.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Color(kit.accent)).clickable(!DeviceClean.busy, role = Role.Button) { if (way == DeviceClean.Way.NONE) allow() else DeviceClean.start(c) }.padding(20.dp, 13.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Words(if (DeviceClean.busy) "Cleaning…" else "Clean now", 17, 24, 600, color = Color(kit.onAccent))
        Words(
            when (way) {
                DeviceClean.Way.BACKGROUND -> "Closes apps in the background"
                DeviceClean.Way.RECENTS -> "Closes your recent apps"
                DeviceClean.Way.NONE -> "Switch on Clear all first"
            }, 13, 18, 400, color = Color(kit.onAccent),
        )
    }
}

@Composable
private fun Temperatures(v: Vitals) = Part("Temperature") {
    Fact(
        "Right now", when (v.status) {
            0 -> "Fine"
            1 -> "A bit warm"
            2 -> "Warm, a little slower"
            3 -> "Hot, slower"
            else -> "Much too hot"
        }, 15,
    )
    val cpu = v.heats.filter { it.kind == Vitals.CPU }.sortedByDescending { it.degrees }
    for (h in cpu) Fact(if (cpu.size == 1) "CPU" else "CPU ${h.name}", exact(h.degrees), 15)
    v.gpu?.let { Fact("Graphics chip (GPU)", exact(it), 15) }
    Fact("Battery", exact(v.batteryHeat), 15)
    v.skin?.let { Fact("Outside of the phone", exact(it), 15) }
    if (cpu.isEmpty()) Words(
        if (DeviceBox.allowed(LocalContext.current)) "This phone doesn't tell the temperature of the CPU."
        else "For the CPU this app still needs permission. That can be given once, with a cable and a PC.",
        14, 19, 400, Modifier.padding(top = 6.dp), Color(LocalKit.current.quiet),
    )
}

/** With [open] a tap goes to Android's own page about it. */
@Composable
private fun Part(name: String, open: (() -> Unit)? = null, lines: @Composable ColumnScope.() -> Unit) {
    val kit = LocalKit.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Color(kit.card))
            .then(if (open == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "open settings", onClick = open)).padding(20.dp, 14.dp),
        Arrangement.spacedBy(5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Words(name, 17, 24, 600, Modifier.weight(1f).semantics { heading() })
            if (open != null) Drawing("M9.5 5.5L16 12l-6.5 6.5", Color(kit.quiet), 2f, Modifier.size(20.dp))
        }
        lines()
    }
}

private fun exact(t: Float) = "%.1f °C".format(t)
private fun ghz(k: Long) = "%.1f".format(k / 1e6)
/** Memory is counted in steps of 1024. */
private fun memory(bytes: Long) = "%.1f GB".format(bytes / 1073741824f)
