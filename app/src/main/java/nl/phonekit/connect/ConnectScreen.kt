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
import androidx.compose.ui.semantics.clearAndSetSemantics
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

/** Which apps open when Android Auto starts or a Bluetooth device connects. */
@Composable
fun ConnectScreen(back: () -> Unit) {
    val context = LocalContext.current
    var set by remember { mutableStateOf(ConnectStore.load(context)) }
    val change = { new: Connections -> set = new; ConnectStore.save(context, new) }

    // Coming back to the screen: an app can be removed, and the permission given or taken away.
    var visits by remember { mutableIntStateOf(0) }
    var allowed by remember { mutableStateOf(mayUseBluetooth(context)) }
    var sees by remember { mutableStateOf(OpenApps.allowed(context)) }
    LifecycleResumeEffect(Unit) {
        visits++
        allowed = mayUseBluetooth(context)
        sees = OpenApps.allowed(context)
        ConnectWatcher.refresh()
        onPauseOrDispose { }
    }
    val apps by produceState<List<App>?>(null, visits) { value = withContext(Dispatchers.IO) { Apps.all(context) } }

    // The list, the paired devices, or adding an app to Android Auto or to the device with this address.
    var at by rememberSaveable { mutableStateOf(LIST) }
    var newName by rememberSaveable { mutableStateOf("") }
    BackHandler(at != LIST) { at = LIST }

    val choose = { id: String, keys: List<String> ->
        change(
            when {
                id == AUTO -> set.copy(auto = keys)
                set.devices.any { it.address == id } ->
                    set.copy(devices = set.devices.map { if (it.address == id) it.copy(apps = keys) else it })
                else -> set.copy(devices = set.devices + Paired(id, newName, keys))
            }
        )
    }

    val hush = { id: String, quiet: Boolean ->
        change(
            if (id == AUTO) set.copy(autoQuiet = quiet)
            else set.copy(devices = set.devices.map { if (it.address == id) it.copy(quiet = quiet) else it })
        )
    }

    when (at) {
        LIST -> ListPage(
            set, apps, allowed, sees, back, add = { at = it }, choose, hush, remove = { change(set.copy(devices = set.devices - it)) },
        ) {
            allowed = mayUseBluetooth(context)
            ConnectWatcher.refresh()
            if (allowed) at = ADD
        }
        ADD -> DevicesPage(set, back = { at = LIST }) { address, name -> newName = name; at = address }
        else -> {
            val chosen = if (at == AUTO) set.auto else set.devices.find { it.address == at }?.apps.orEmpty()
            AppPage(apps?.filter { it.key !in chosen }, back = { at = LIST }) { app ->
                choose(at, chosen + app)
                at = LIST
            }
        }
    }
}

private fun mayUseBluetooth(c: Context) =
    c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

@Composable
private fun ListPage(
    set: Connections, apps: List<App>?, allowed: Boolean, sees: Boolean, back: () -> Unit,
    add: (String) -> Unit, choose: (String, List<String>) -> Unit, hush: (String, Boolean) -> Unit, remove: (Paired) -> Unit, asked: () -> Unit,
) {
    val kit = LocalKit.current
    val activity = LocalActivity.current
    val permission = Manifest.permission.BLUETOOTH_CONNECT
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(RequestPermission()) { given ->
        refused = !given
        asked()
    }
    val addDevice = {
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
            Connection("Android Auto", set.auto, set.autoQuiet, apps, { add(AUTO) }, { choose(AUTO, it) }, { hush(AUTO, it) })
            set.devices.forEach { d ->
                key(d.address) {
                    Connection(d.name, d.apps, d.quiet, apps, { add(d.address) }, { choose(d.address, it) }, { hush(d.address, it) }) { remove(d) }
                }
            }
            val blocked = !allowed && (refused || set.devices.isNotEmpty())
            if (blocked) Words(
                "Bluetooth needs the Nearby devices permission.", 14, 19, 400, Modifier.padding(16.dp, 4.dp), Color(kit.quiet),
            )
            RoundButton(
                if (blocked) "Allow" else "Add Bluetooth device", addDevice,
                Modifier.padding(top = 4.dp).fillMaxWidth().heightIn(min = 56.dp), kit.control, kit.text, 17,
            )
            if (!sees && (set.auto.isNotEmpty() || set.devices.any { it.apps.isNotEmpty() })) Box(Modifier.padding(top = 4.dp)) {
                Permission(
                    "Usage access", "Lets Phone Kit see if the app is already open. Then it leaves that app alone.",
                    "M2.5 12s3.5-6.5 9.5-6.5S21.5 12 21.5 12s-3.5 6.5-9.5 6.5S2.5 12 2.5 12zM12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6z", false,
                    allow = {
                        activity?.startActivity(
                            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${activity.packageName}")),
                        )
                    },
                )
            }
        }
    }
}

/** What connects and the apps that open then. */
@Composable
private fun Connection(
    name: String, keys: List<String>, quiet: Boolean, apps: List<App>?, add: () -> Unit, choose: (List<String>) -> Unit,
    hush: (Boolean) -> Unit, remove: (() -> Unit)? = null,
) {
    val kit = LocalKit.current
    // An app that was removed from the phone isn't shown. While the apps are being looked up, its place is kept.
    val rows = keys.map { key -> key to apps?.find { it.key == key } }.filter { apps == null || it.second != null }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Color(kit.card)).padding(8.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Words(name, 17, 22, 600, Modifier.semantics { heading() })
                if (rows.size != 1) Words(
                    if (rows.isEmpty()) "Opens nothing" else if (quiet) "All of them open." else "All of them open. You see the top one.",
                    14, 19, 400, color = Color(kit.quiet),
                )
            }
            if (remove != null) Small("Remove $name", CROSS, remove)
        }
        val order = rows.map { it.first }
        rows.forEachIndexed { i, (id, app) ->
            key(id) {
                val label = app?.label.orEmpty()
                Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (app != null) Icon(app) else Spacer(Modifier.size(44.dp))
                    Words(label, 16, 22, 500, Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 6.dp))
                    if (i > 0 && !quiet) Small("Move $label up", "M12 19V5.5M6 11.5l6-6 6 6") {
                        choose(order.take(i - 1) + id + order[i - 1] + order.drop(i + 1))
                    }
                    Small("Remove $label", CROSS) { choose(order - id) }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(20.dp))
                .clickable(role = Role.Button, onClick = add).semantics { contentDescription = "Add app to $name" }
                .padding(horizontal = 8.dp),
            Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(16.dp)).background(Color(kit.tile)), Alignment.Center) {
                Drawing("M12 6v12M6 12h12", Color(kit.icon), 1.7f, Modifier.size(24.dp))
            }
            Words("Add app", 16, 22, 500, Modifier.clearAndSetSemantics { })
        }
        if (rows.isNotEmpty()) Box(Modifier.padding(start = 8.dp, end = 8.dp)) { SwitchRow("Open in the background", quiet, hush) }
    }
}

private const val CROSS = "M6.5 6.5l11 11M17.5 6.5l-11 11"

@Composable
private fun Small(name: String, drawing: String, press: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = press).semantics { contentDescription = name },
    Alignment.Center,
) { Drawing(drawing, Color(LocalKit.current.text), 2f, Modifier.size(24.dp)) }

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
    return bluetooth.bondedDevices.map { Paired(it.address, it.alias ?: it.address, emptyList()) }.sortedBy { it.name.lowercase() }
}

/** The apps that can be added. */
@Composable
private fun AppPage(apps: List<App>?, back: () -> Unit, pick: (String) -> Unit) = Page("Add app", back) {
    if (apps != null) LazyColumn(Modifier.weight(1f).list()) {
        items(apps, { it.key }) { app ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button) { pick(app.key) }.padding(16.dp, 8.dp),
                Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
            ) {
                Icon(app)
                Words(app.label, 16, 22, 500, Modifier.weight(1f))
            }
        }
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
    Column(Modifier.page()) {
        Box(Modifier.padding(end = 20.dp)) { Title(title, back) }
        content()
    }
}
