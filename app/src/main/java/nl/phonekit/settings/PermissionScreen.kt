package nl.phonekit

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect

/** Something the app may do, and which parts [use] it. [rights] are its names in the manifest. */
private class Right(
    val name: String, val use: String, val mark: String, vararg val rights: String,
    /** The page of Android where you give it or take it away. Without one Android asks it in a small window. */ val page: String? = null,
    /** That page opens at this app. */ val own: Boolean = false,
    /** When having all [rights] isn't what counts. */ val has: ((Context) -> Boolean)? = null,
) {
    fun given(c: Context) = has?.invoke(c) ?: rights.all { c.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
}

private fun service(c: Context, s: Class<*>) = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
    .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == ComponentName(c, s) }

private const val DOTS = "M3 12h2.8M10.6 12h2.8M18.2 12h2.8"
private const val PIN = "M12 21c-4.500-4.600-6.800-7.900-6.800-11a6.800 6.800 0 0 1 13.600 0c0 3.100-2.300 6.400-6.800 11zM9.600 10a2.400 2.400 0 1 0 4.800 0a2.400 2.400 0 1 0-4.800 0z"

/** What decides what you see and press everywhere on the phone. */
private val SCREEN = listOf(
    Right("Home app", "Home screen", "M4 11l8-7 8 7v7.500a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2zM9.500 20.500v-6h5v6", page = Settings.ACTION_HOME_SETTINGS, has = ::isHomeApp),
    Right("Accessibility", "Bottom buttons, Edge Panel, Open on connect, Separate app sound. Can't read the screen.", DOTS, page = Settings.ACTION_ACCESSIBILITY_SETTINGS, has = { service(it, StripService::class.java) }),
    Right("Accessibility: Clear all", "Clear all, Clean now, home screen after an update. Reads only Google's recent apps.", "M6 6l12 12M18 6L6 18", page = Settings.ACTION_ACCESSIBILITY_SETTINGS, has = { service(it, ClearAllService::class.java) }),
    Right("Show on top of apps", "Bottom buttons, in full screen", "M8 4h9a3 3 0 0 1 3 3v9M4 11a3 3 0 0 1 3-3h6a3 3 0 0 1 3 3v6a3 3 0 0 1-3 3H7a3 3 0 0 1-3-3z", Manifest.permission.SYSTEM_ALERT_WINDOW, page = Settings.ACTION_MANAGE_OVERLAY_PERMISSION, own = true, has = Settings::canDrawOverlays),
)

/** What is yours. */
private val YOURS = listOf(
    Right("Location, roughly", "Weather, Rain", PIN, Manifest.permission.ACCESS_COARSE_LOCATION),
    Right("Location, exact", "Parking, compass", PIN, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION),
    Right("Contacts", "Edge Panel", "M8.500 8a3.500 3.500 0 1 0 7 0a3.500 3.500 0 1 0-7 0zM5 20c0-4 3-6 7-6s7 2 7 6", Manifest.permission.READ_CONTACTS),
    Right("Phone calls", "Edge Panel, to call a contact at once", "M6 4h3l1.500 4.500-2 1.500a11 11 0 0 0 5.500 5.500l1.500-2L20 15v3a2 2 0 0 1-2.200 2A15.500 15.500 0 0 1 4 6.200 2 2 0 0 1 6 4z", Manifest.permission.CALL_PHONE),
    Right("Calendar", "Calendar", "M4 8a2.500 2.500 0 0 1 2.500-2.500h11A2.500 2.500 0 0 1 20 8v9.500a2.500 2.500 0 0 1-2.500 2.500h-11A2.500 2.500 0 0 1 4 17.500zM4 10.500h16M8 3.500v4M16 3.500v4", Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
    Right("Notifications", "Parking, Rain, calendar reminders", "M6.500 10a5.500 5.500 0 0 1 11 0c0 5 2 6 2 6.500h-15c0-.5 2-1.500 2-6.500zM10 19.500a2 2 0 0 0 4 0", Manifest.permission.POST_NOTIFICATIONS),
)

/** What works with the rest of the phone. */
private val PHONE = listOf(
    Right("Which apps you use", "Recent apps on the home screen, Open on connect, home screen after an update", "M12 3.500a8.500 8.500 0 1 0 0 17a8.500 8.500 0 1 0 0-17zM12 7.500V12l3 2", Manifest.permission.PACKAGE_USAGE_STATS, page = Settings.ACTION_USAGE_ACCESS_SETTINGS, own = true, has = OpenApps::allowed),
    Right("Bluetooth devices", "Open on connect", "M7 8l10 8-5 4V4l5 4-10 8", Manifest.permission.BLUETOOTH_CONNECT),
    Right("Devices on your Wi-Fi", "Separate app sound, to find this phone itself", "M4 9.500a12 12 0 0 1 16 0M7 13a7.500 7.500 0 0 1 10 0M10 16.500a3 3 0 0 1 4 0M12 19.500h.01", Manifest.permission.ACCESS_LOCAL_NETWORK),
    Right("Change settings", "Auto-rotate in Edge Panel", "M4 7h9M17 7h3M13 7a2 2 0 1 0 4 0a2 2 0 1 0-4 0zM4 17h3M11 17h9M7 17a2 2 0 1 0 4 0a2 2 0 1 0-4 0z", Manifest.permission.WRITE_SETTINGS, page = Settings.ACTION_MANAGE_WRITE_SETTINGS, own = true, has = Settings.System::canWrite),
    Right("Do not disturb", "Its button in Edge Panel", "M12 3.500a8.500 8.500 0 1 0 0 17a8.500 8.500 0 1 0 0-17zM8 12h8", Manifest.permission.ACCESS_NOTIFICATION_POLICY, page = Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS, has = { it.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted }),
)

/** Android only lets a PC give these. */
private val CABLE = listOf(
    Right("State of the phone", "Processor temperature in Device care", "M10 14V5.500a2 2 0 0 1 4 0V14a4 4 0 1 1-4 0zM12 11v6", Manifest.permission.DUMP),
    Right("Protected settings", "Seconds in the clock", "M7 11V8a5 5 0 0 1 10 0v3M7.500 11h9a2 2 0 0 1 2 2v5a2 2 0 0 1-2 2h-9a2 2 0 0 1-2-2v-5a2 2 0 0 1 2-2z", Manifest.permission.WRITE_SECURE_SETTINGS),
)

/** What every app gets from Android without a question. */
private val ALWAYS = listOf(
    Right("Internet", "Weather, Rain, Parking", "", Manifest.permission.INTERNET),
    Right("See if there is Wi-Fi", "Separate app sound, Rain", "", Manifest.permission.ACCESS_NETWORK_STATE),
    Right("Start after a restart", "Parking and rain alerts", "", Manifest.permission.RECEIVE_BOOT_COMPLETED),
    Right("Alarms on time", "Parking", "", Manifest.permission.USE_EXACT_ALARM),
    Right("See if accounts sync", "Calendar", "", Manifest.permission.READ_SYNC_SETTINGS),
    Right("Ask to uninstall an app", "Home screen", "", Manifest.permission.REQUEST_DELETE_PACKAGES),
    Right("Our own helper app", "Google Discover", "", "nl.phonekit.DISCOVER"),
)

/** What the app asks of Android but what isn't in one of the lists. So nothing can be forgotten here. */
private fun others(c: Context): List<Right> {
    val known = (SCREEN + YOURS + PHONE + CABLE + ALWAYS).flatMapTo(HashSet()) { it.rights.asList() }
    return c.packageManager.getPackageInfo(c.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        // That one is made by Android's own building blocks, to keep other apps out.
        .filter { it !in known && !it.endsWith(".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION") }
        .map { Right(it.substringAfterLast('.').lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase), "", "", it) }
}

/** Everything the app may do, and what for. A tap gives it, or opens the page of Android where you can take it away. */
@Composable
fun PermissionScreen(back: () -> Unit) {
    val c = LocalContext.current
    val kit = LocalKit.current
    // The answer is given on a screen of Android, so it looks again when this one comes back.
    var looked by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        looked++
        onPauseOrDispose { }
    }
    var asked by remember { mutableLongStateOf(0) }
    fun open(page: String, own: Boolean) {
        val at = Uri.parse("package:${c.packageName}")
        if (!own || runCatching { c.startActivity(Intent(page, at)) }.isFailure) runCatching { c.startActivity(Intent(page)) }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got ->
        looked++
        // After saying no twice Android doesn't ask any more. An answer this quick was not given by a person.
        if (got.values.any { !it } && SystemClock.uptimeMillis() - asked < 400) open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
    }
    val home = askForHome()

    @Composable
    fun group(name: String, all: List<Right>, cable: Boolean = false) {
        Words(name, 14, 19, 600, Modifier.padding(start = 16.dp, top = 12.dp).semantics { heading() }, Color(kit.quiet))
        Card(inside = PaddingValues(8.dp, 6.dp)) {
            for (r in all) {
                val on = remember(looked) { r.given(c) }
                val press: (() -> Unit)? = when {
                    cable -> null
                    !on && r.page == Settings.ACTION_HOME_SETTINGS -> home
                    r.page != null -> ({ open(r.page, r.own) })
                    on -> ({ open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true) })
                    else -> ({ asked = SystemClock.uptimeMillis(); ask.launch(arrayOf(*r.rights)) })
                }
                RightRow(r, on, press)
            }
        }
    }

    Column(Modifier.page().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Title("Permissions", back)
        Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
            group("Screen", SCREEN)
            group("Yours", YOURS)
            group("Phone", PHONE)
            group("Given from a PC", CABLE, true)
            Words("Always on", 14, 19, 600, Modifier.padding(start = 16.dp, top = 12.dp).semantics { heading() }, Color(kit.quiet))
            Card(inside = PaddingValues(16.dp, 10.dp)) {
                for (r in ALWAYS + remember { others(c) }) Column(Modifier.padding(vertical = 6.dp)) {
                    Words(r.name, 16, 21, 500)
                    if (r.use.isNotEmpty()) Words(r.use, 14, 19, 400, color = Color(kit.quiet))
                }
            }
        }
    }
}

@Composable
private fun RightRow(r: Right, on: Boolean, press: (() -> Unit)?) {
    val kit = LocalKit.current
    val tap = if (press == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = if (on) "change" else "allow", onClick = press)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(20.dp)).then(tap).semantics(true) { }.padding(8.dp, 8.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(Color(kit.tile)), Alignment.Center) { Drawing(r.mark, Color(kit.icon), 1.7f, Modifier.size(22.dp)) }
        Column(Modifier.weight(1f)) {
            Words(r.name, 16, 21, 600)
            Words(r.use, 14, 19, 400, color = Color(kit.quiet))
        }
        if (on) Drawing("M5 12.500l4.500 4.500L19 7.500", Color(kit.accent), 2f, Modifier.size(22.dp).semantics { contentDescription = "Allowed" })
        else Words(if (press == null) "Off" else "Allow", 15, 20, 600, color = Color(if (press == null) kit.quiet else kit.accent))
    }
}
