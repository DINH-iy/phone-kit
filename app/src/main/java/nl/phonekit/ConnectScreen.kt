package nl.phonekit

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val LIST = ""
private const val ADD = "add"
private const val AUTO = "auto"

/** Which app opens when Android Auto starts or a Bluetooth device connects. */
@Composable
fun ConnectScreen(back: () -> Unit) {
    val context = LocalContext.current
    var set by remember { mutableStateOf(ConnectStore.load(context)) }
    val change = { new: Connections -> set = new; ConnectStore.save(context, new) }

    // Coming back to the screen: an app can be removed, and the permission given or taken away.
    var visits by remember { mutableIntStateOf(0) }
    var allowed by remember { mutableStateOf(mayUseBluetooth(context)) }
    LifecycleResumeEffect(Unit) {
        visits++
        allowed = mayUseBluetooth(context)
        ConnectWatcher.refresh()
        onPauseOrDispose { }
    }
    val apps by produceState<List<App>?>(null, visits) { value = withContext(Dispatchers.IO) { Apps.all(context) } }

    // The list, the paired devices, or choosing the app for Android Auto or for the device with this address.
    var at by rememberSaveable { mutableStateOf(LIST) }
    var newName by rememberSaveable { mutableStateOf("") }
    BackHandler(at != LIST) { at = LIST }

    when (at) {
        LIST -> ListPage(set, apps, allowed, back, open = { at = it }, remove = { change(set.copy(devices = set.devices - it)) }) {
            allowed = mayUseBluetooth(context)
            ConnectWatcher.refresh()
            if (allowed) at = ADD
        }
        ADD -> DevicesPage(set, back = { at = LIST }) { address, name -> newName = name; at = address }
        else -> {
            val device = set.devices.find { it.address == at }
            AppPage(
                if (at == AUTO) "Android Auto" else device?.name ?: newName,
                apps, if (at == AUTO) set.auto else device?.app.orEmpty(), back = { at = LIST },
            ) { app ->
                when {
                    at == AUTO -> change(set.copy(auto = app))
                    device != null -> change(set.copy(devices = set.devices.map { if (it == device) it.copy(app = app) else it }))
                    app.isNotEmpty() -> change(set.copy(devices = set.devices + Paired(at, newName, app)))
                }
                at = LIST
            }
        }
    }
}

private fun mayUseBluetooth(c: Context) =
    c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

@Composable
private fun ListPage(
    set: Connections, apps: List<App>?, allowed: Boolean, back: () -> Unit,
    open: (String) -> Unit, remove: (Paired) -> Unit, asked: () -> Unit,
) {
    val kit = LocalKit.current
    val activity = LocalActivity.current
    val permission = Manifest.permission.BLUETOOTH_CONNECT
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(RequestPermission()) { given ->
        refused = !given
        asked()
    }
    val add = {
        when {
            allowed -> asked()
            // After a second no, Android doesn't ask any more. Then it can only be allowed in the phone's settings.
            refused && activity?.shouldShowRequestPermissionRationale(permission) == false -> activity.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")),
            )
            else -> ask.launch(permission)
        }
    }
    Page("Open on connect", back) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp),
            Arrangement.spacedBy(8.dp),
        ) {
            Connection("Android Auto", set.auto, apps, { open(AUTO) })
            set.devices.forEach { d -> key(d.address) { Connection(d.name, d.app, apps, { open(d.address) }) { remove(d) } } }
            val blocked = !allowed && (refused || set.devices.isNotEmpty())
            if (blocked) Words(
                "Bluetooth needs the Nearby devices permission.", 14, 19, 400, Modifier.padding(16.dp, 4.dp), Color(kit.quiet),
            )
            RoundButton(
                if (blocked) "Allow" else "Add Bluetooth device", add,
                Modifier.padding(top = 4.dp).fillMaxWidth().heightIn(min = 56.dp), kit.control, kit.text, 17,
            )
        }
    }
}

/** One row: what connects and the app that opens then. */
@Composable
private fun Connection(name: String, key: String, apps: List<App>?, open: () -> Unit, remove: (() -> Unit)? = null) {
    val kit = LocalKit.current
    val app = apps?.find { it.key == key }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 84.dp).clip(RoundedCornerShape(28.dp)).background(Color(kit.card))
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = 68.dp).clip(RoundedCornerShape(20.dp))
                .clickable(role = Role.Button, onClick = open).padding(8.dp),
            Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
            if (app != null) Icon(app) else if (apps == null) Spacer(Modifier.size(44.dp)) else Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(16.dp)).background(Color(kit.tile)), Alignment.Center,
            ) { Drawing("M12 6v12M6 12h12", Color(kit.icon), 1.7f, Modifier.size(24.dp)) }
            Column {
                Words(name, 17, 22, 600)
                Words(if (apps == null) "" else if (app == null) "Opens nothing" else "Opens ${app.label}", 14, 19, 400, color = Color(kit.quiet))
            }
        }
        if (remove != null) Box(
            Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = remove)
                .semantics { contentDescription = "Remove $name" },
            Alignment.Center,
        ) { Drawing("M6.5 6.5l11 11M17.5 6.5l-11 11", Color(kit.text), 2f, Modifier.size(24.dp)) }
    }
}

/** The devices this phone is paired with. It doesn't search for others. */
@Composable
private fun DevicesPage(set: Connections, back: () -> Unit, pick: (String, String) -> Unit) {
    val context = LocalContext.current
    val kit = LocalKit.current
    var paired by remember { mutableStateOf(paired(context)) }
    LifecycleResumeEffect(Unit) {
        paired = paired(context)
        val changed = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { paired = paired(context) }
        }
        context.registerReceiver(
            changed,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply { addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED) },
            Context.RECEIVER_EXPORTED,
        )
        onPauseOrDispose { context.unregisterReceiver(changed) }
    }
    val new = paired?.filter { p -> set.devices.none { it.address == p.address } }
    Page("Add Bluetooth device", back) {
        if (new.isNullOrEmpty()) Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) {
            Words(
                if (new == null) "Bluetooth is off." else "There is no other paired device.",
                16, 22, 500, Modifier.padding(4.dp, 0.dp),
            )
            RoundButton(
                "Bluetooth settings", { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                Modifier.fillMaxWidth().heightIn(min = 56.dp), kit.control, kit.text, 17,
            )
        } else LazyColumn(Modifier.weight(1f, fill = false).list()) {
            items(new, { it.address }) { d ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button) { pick(d.address, d.name) }
                        .padding(16.dp, 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) { Words(d.name, 16, 22, 500) }
            }
        }
    }
}

/** Null when Bluetooth is off, because Android doesn't tell then. */
@SuppressLint("MissingPermission")
private fun paired(c: Context): List<Paired>? {
    val bluetooth = c.getSystemService(BluetoothManager::class.java).adapter
    if (bluetooth?.isEnabled != true || !mayUseBluetooth(c)) return null
    return bluetooth.bondedDevices.map { Paired(it.address, it.alias ?: it.address, "") }.sortedBy { it.name.lowercase() }
}

/** All apps, with nothing at the top. */
@Composable
private fun AppPage(title: String, apps: List<App>?, chosen: String, back: () -> Unit, pick: (String) -> Unit) {
    val kit = LocalKit.current
    Page(title, back) {
        if (apps != null) LazyColumn(Modifier.weight(1f).list().selectableGroup()) {
            val none = apps.none { it.key == chosen }
            item {
                Choice("Nothing", none, { pick("") }) {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(16.dp)).background(Color(kit.tile)), Alignment.Center) {
                        Drawing("M4.5 12a7.5 7.5 0 1 0 15 0a7.5 7.5 0 1 0-15 0M6.8 6.8l10.4 10.4", Color(kit.icon), 1.7f, Modifier.size(24.dp))
                    }
                }
            }
            items(apps, { it.key }) { app -> Choice(app.label, app.key == chosen, { pick(app.key) }) { Icon(app) } }
        }
    }
}

@Composable
private fun Choice(name: String, on: Boolean, pick: () -> Unit, icon: @Composable () -> Unit) {
    val kit = LocalKit.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).selectable(on, role = Role.RadioButton, onClick = pick).padding(16.dp, 8.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        icon()
        Words(name, 16, 22, 500, Modifier.weight(1f))
        if (on) Drawing("M5 12.5l4.5 4.5L19 7.5", Color(kit.accent), 2f, Modifier.size(22.dp))
    }
}

/** Drawn away from the main thread, so scrolling never waits for it. */
@Composable
private fun Icon(app: App) {
    val context = LocalContext.current
    val kit = LocalKit.current
    val size = with(LocalDensity.current) { 44.dp.roundToPx() }
    val picture by produceState<ImageBitmap?>(null, app.key, AppIcons.version(context), kit) {
        value = withContext(Dispatchers.IO) { runCatching { AppIcons.draw(context, app, size, kit).asImageBitmap() }.getOrNull() }
    }
    Box(Modifier.size(44.dp)) { picture?.let { Image(it, null, Modifier.fillMaxSize()) } }
}

/** One big card that scrolls inside itself. */
@Composable
private fun Modifier.list() = padding(20.dp, 0.dp, 20.dp, 16.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp))
    .background(Color(LocalKit.current.card))

@Composable
private fun Page(title: String, back: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val kit = LocalKit.current
    Column(
        Modifier.fillMaxSize().background(Color(kit.screen))
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
    ) {
        Row(Modifier.padding(start = 10.dp, end = 20.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = back)
                    .semantics { contentDescription = "Back" },
                Alignment.Center,
            ) { Drawing("M14.5 5.5L8 12l6.5 6.5", Color(kit.text), 2f, Modifier.size(26.dp)) }
            Words(title, 24, 48, 500, Modifier.padding(start = 4.dp).semantics { heading() })
        }
        content()
    }
}
