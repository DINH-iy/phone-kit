package nl.phonekit

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Something that has to be drawn again after every change of [Sound]. */
@Composable
private fun <T> live(read: () -> T): T {
    var value by remember { mutableStateOf(read()) }
    DisposableEffect(Unit) {
        val look = { value = read() }
        Sound.listen(look)
        look()
        onDispose { Sound.ignore(look) }
    }
    return value
}

/** On the Phone Kit page. */
@Composable
fun SoundRow(open: () -> Unit) {
    val c = LocalContext.current
    val (set, state) = live { Sound.load(c) to Sound.state(c) }
    val paired = live { Adb.paired(c) }
    PartRow(
        "Separate app sound", "One app on your speaker, the rest on the phone", Quick.APART.drawing, set.on, !set.on || state != SoundState.NO_HELPER, open, open,
        if (paired) "Not started yet" else "Not set up yet", if (paired) "Fix" else "Set up",
    ) { Sound.save(c, set.copy(on = it)) }
}

/** What still has to be done before it works. */
@Composable
private fun StartCard() {
    val c = LocalContext.current
    val kit = LocalKit.current
    val runs = live { SoundStart.runs }
    val step = live { SoundStart.step }
    val paired = live { Adb.paired(c) }
    val wireless = live { SoundStart.wireless(c) }
    val wifi = onWifi()
    val allowed = live { SoundStart.allowed(c) }
    val activity = LocalActivity.current
    var refused by rememberSaveable { mutableStateOf(false) }
    val blocked = !allowed && (paired || refused)
    val ask = rememberLauncherForActivityResult(RequestPermission()) { given ->
        refused = !given
        Sound.changed()
        if (given && Adb.paired(c)) SoundStart.again() else if (given) SoundStart.setUp(c)
    }
    val allow = {
        // After a second no, Android doesn't ask any more. Then it can only be allowed in the phone's settings.
        if (refused && activity?.shouldShowRequestPermissionRationale(SoundStart.PERMISSION) == false) activity.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")),
        ) else ask.launch(SoundStart.PERMISSION)
    }
    // Something may have changed in Android's settings.
    LifecycleResumeEffect(Unit) {
        Sound.changed()
        onPauseOrDispose { }
    }
    val button = Modifier.padding(top = 12.dp).fillMaxWidth().height(52.dp)
    Card(inside = PaddingValues(16.dp, 14.dp)) {
        val (title, text) = when {
            !runs -> "Needs permission" to "Switch on ${stringResource(R.string.app_name)} on Android's Accessibility page first."
            blocked -> "Needs permission" to "Allow Nearby devices. It is only used to find your own phone."
            !paired && !wifi -> "Needs Wi-Fi to start" to "Only for starting, after the phone was off. Playing on your speaker works without Wi-Fi."
            !paired -> "Set up once" to "This uses a setting of Android: Wireless debugging. Wi-Fi is only needed to start it, not for playing."
            !wireless -> "Wireless debugging is off" to "Switch it on in Android's settings and tick \"Always allow on this network\". Then this starts by itself."
            step == SoundStart.Step.BUSY -> "Starting" to "This takes a few seconds."
            !wifi -> "Waits for Wi-Fi" to "It starts by itself on your own Wi-Fi. After that it works everywhere."
            step == SoundStart.Step.FAILED -> "It didn't start" to "Does this Wi-Fi network allow Wireless debugging? Then try again, or connect again."
            else -> "Starting" to "This takes a few seconds."
        }
        Words(title, 17, 22, 600, Modifier.semantics { heading() })
        Words(text, 15, 21, 400, Modifier.padding(top = 4.dp), Color(kit.quiet))
        if (runs && !paired && !blocked && wifi) STEPS.forEachIndexed { i, step ->
            Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(24.dp).clip(CircleShape).background(Color(kit.tile)), Alignment.Center) { Words("${i + 1}", 13, 17, 600, color = Color(kit.icon)) }
                Words(step, 15, 21, 400, Modifier.weight(1f).padding(top = 1.dp))
            }
        }
        when {
            !runs -> RoundButton("Open Accessibility", { c.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }, button, kit.accent, kit.onAccent, 16)
            blocked -> RoundButton("Allow", allow, button, kit.accent, kit.onAccent, 16)
            !paired && !wifi -> RoundButton("Open Wi-Fi", { c.startActivity(Intent(Settings.Panel.ACTION_WIFI)) }, button, kit.accent, kit.onAccent, 16)
            !paired -> RoundButton("Open Android's settings", { if (allowed) SoundStart.setUp(c) else allow() }, button, kit.accent, kit.onAccent, 16)
            !wireless -> RoundButton("Open Android's settings", { SoundStart.settings(c) }, button, kit.accent, kit.onAccent, 16)
            wifi && step == SoundStart.Step.FAILED -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RoundButton("Connect again", { Adb.forget(c); Sound.changed() }, button.weight(1f), kit.control, kit.text, 16)
                RoundButton("Try again", SoundStart::again, button.weight(1f), kit.accent, kit.onAccent, 16)
            }
        }
    }
}

/** Whether the phone is on Wi-Fi. */
@Composable
private fun onWifi(): Boolean {
    val c = LocalContext.current
    val networks = remember { mutableStateSetOf<Network>() }
    DisposableEffect(Unit) {
        val net = c.getSystemService(ConnectivityManager::class.java)
        val look = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                networks += network
            }

            override fun onLost(network: Network) {
                networks -= network
            }
        }
        net.registerNetworkCallback(
            NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), look, Handler(Looper.getMainLooper()),
        )
        onDispose { net.unregisterNetworkCallback(look) }
    }
    return networks.isNotEmpty()
}

private val STEPS = listOf(
    "Switch on \"Wireless debugging\". Tick \"Always allow on this network\" and tap Allow.",
    "Tap the words \"Wireless debugging\", and then \"Pair device with pairing code\".",
    "Number keys appear below the code. Type the code with them.",
    "Done. From now on it starts by itself, also after a restart, as soon as your phone is on this Wi-Fi.",
)

/** Which apps play on the Bluetooth speaker while the rest plays on the phone, or the other way around. */
@Composable
fun SoundScreen(back: () -> Unit) {
    val c = LocalContext.current
    val kit = LocalKit.current
    val (set, state) = live { Sound.load(c) to Sound.state(c) }
    val save = { new: SoundSet -> Sound.save(c, new) }
    val apps by produceState<List<App>?>(null) { value = withContext(Dispatchers.IO) { Apps.all(c) } }
    // The volume can also change with the buttons.
    DisposableEffect(Unit) {
        val louder = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = Sound.refresh(c)
        }
        c.registerReceiver(louder, IntentFilter("android.media.VOLUME_CHANGED_ACTION"), Context.RECEIVER_NOT_EXPORTED)
        Sound.refresh(c)
        onDispose { c.unregisterReceiver(louder) }
    }
    var adding by rememberSaveable { mutableStateOf(false) }
    BackHandler(adding) { adding = false }

    if (adding) return AppPage(apps?.filter { it.key !in set.apps }, { adding = false }) {
        save(set.copy(apps = set.apps + it, on = true))
        adding = false
    }
    Column(Modifier.page().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Title("Separate app sound", back)
        Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
            if (state == SoundState.NO_HELPER) StartCard()
            Card(inside = PaddingValues(16.dp, 4.dp)) {
                SwitchRow("On", set.on) { save(set.copy(on = it)) }
                val speaker = live { Sound.speaker }
                val what = when (state) {
                    SoundState.NO_HELPER, SoundState.OFF -> null
                    SoundState.NO_APPS -> "Add an app first."
                    SoundState.NO_BLUETOOTH -> "Starts as soon as a Bluetooth speaker or headphones connect."
                    SoundState.FAILED -> "Android refused this for $speaker."
                    SoundState.WORKS -> if (set.phone) "These apps play on the phone, the rest on $speaker."
                    else "These apps play on $speaker, the rest on the phone."
                }
                if (what != null) Words(what, 14, 19, 400, Modifier.padding(bottom = 12.dp), Color(kit.quiet))
            }
            Card(inside = PaddingValues(8.dp)) {
                set.apps.forEach { key ->
                    val app = apps?.find { it.key == key }
                    if (apps == null || app != null) key(key) {
                        val label = app?.label.orEmpty()
                        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (app != null) RowIcon(app) else Spacer(Modifier.size(44.dp))
                            Words(label, 16, 22, 500, Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 6.dp))
                            SmallButton("Remove $label", "M6.5 6.5l11 11M17.5 6.5l-11 11") { save(set.copy(apps = set.apps - key)) }
                        }
                    }
                }
                if (set.apps.size < Sound.MOST) Row(
                    Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(20.dp))
                        .clickable(role = Role.Button) { adding = true }.padding(horizontal = 8.dp),
                    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(16.dp)).background(Color(kit.tile)), Alignment.Center) {
                        Drawing("M12 6v12M6 12h12", Color(kit.icon), 1.7f, Modifier.size(24.dp))
                    }
                    Words("Add app", 16, 22, 500)
                }
            }
            Card(inside = PaddingValues(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Words("Play on", 16, 22, 500)
                    Row(
                        Modifier.clip(CircleShape).background(Color(kit.control)).padding(4.dp).selectableGroup(),
                        Arrangement.spacedBy(4.dp),
                    ) {
                        Segment("Bluetooth", !set.phone) { save(set.copy(phone = false)) }
                        Segment("Phone", set.phone) { save(set.copy(phone = true)) }
                    }
                }
            }
            Card(inside = PaddingValues(16.dp, 4.dp)) {
                SwitchRow("Play at the same time", set.together) { save(set.copy(together = it)) }
                Words("A video on the phone doesn't stop the music on the speaker.", 14, 19, 400, Modifier.padding(bottom = 12.dp), Color(kit.quiet))
            }
            if (state != SoundState.NO_HELPER) Card(inside = PaddingValues(16.dp, 4.dp)) {
                val note = live { SoundStart.note }
                var refused by rememberSaveable { mutableStateOf(false) }
                val ask = rememberLauncherForActivityResult(RequestPermission()) {
                    refused = !it
                    if (it) SoundStart.keep(true)
                }
                SwitchRow("Start after a restart", live { SoundStart.stays(c) && SoundStart.allowed(c) }) {
                    if (it && !SoundStart.allowed(c)) ask.launch(SoundStart.PERMISSION) else SoundStart.keep(it)
                }
                Words(
                    note ?: if (refused) "This needs the Nearby devices permission." else "It starts by itself on the Wi-Fi you are on now. Playing works without Wi-Fi. This keeps Android's Wireless debugging on.", 14, 19, 400,
                    Modifier.padding(bottom = 12.dp), Color(kit.quiet),
                )
            }
            if (state == SoundState.WORKS) Card(inside = PaddingValues(16.dp, 2.dp)) {
                val (phone, bluetooth) = live { Sound.volumes }
                SliderRow("Phone", phone, 0..100) { Sound.loud(it, bluetooth) }
                SliderRow("Bluetooth", bluetooth, 0..100) { Sound.loud(phone, it) }
            }
        }
    }
}
