package nl.phonekit

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** The parts of Phone Kit that can be switched off on the Phone Kit page. */
enum class Part { STRIP, WEATHER, EDGE, CONNECT, DISCOVER }

private const val PANEL =
    "M7.5 4H16.5A3.5 3.5 0 0 1 20 7.5V16.5A3.5 3.5 0 0 1 16.5 20H7.5A3.5 3.5 0 0 1 4 16.5V7.5A3.5 3.5 0 0 1 7.5 4ZM14.5 4v16"

/** A page with lines on it, left of the home screen. */
private const val DISCOVER = "M4 4v16M8.5 6.5a2 2 0 0 1 2-2H18a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2h-7.5a2 2 0 0 1-2-2zM12 9h4.5M12 12h4.5M12 15h2.5"

/** Which parts are on. Like [Store], it can be read before the first unlock after a restart. */
object Switches {
    fun prefs(c: Context): SharedPreferences =
        c.createDeviceProtectedStorageContext().getSharedPreferences("parts", Context.MODE_PRIVATE)

    fun on(c: Context, part: Part) = prefs(c).getBoolean(part.name, true)
    fun set(c: Context, part: Part, on: Boolean) = prefs(c).edit().putBoolean(part.name, on).apply()
}

/**
 * The page with all parts of Phone Kit: a tap opens the settings of a part, the switch turns it on or off. For a part
 * without settings a tap does the same as the switch.
 */
@Composable
fun KitScreen(
    access: Boolean, back: () -> Unit, buttons: () -> Unit, folders: () -> Unit, edge: () -> Unit, sound: () -> Unit, connect: () -> Unit,
    permissions: () -> Unit,
) {
    val kit = LocalKit.current
    val c = LocalContext.current
    Column(Modifier.page().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Title(stringResource(R.string.app_name), back)
        Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
            HomeRow()
            PartRow(Part.STRIP, "Swipe strip", "M3 12h2.8M10.6 12h2.8M18.2 12h2.8", access, permissions, buttons)
            PartRow("Folders", Pane.APPS.drawing, true, true, {}, folders, change = null)
            PartRow(Part.EDGE, "Edge Panel", PANEL, access, permissions, edge)
            SwitchRow(Part.DISCOVER, "Google Discover", DISCOVER)
            SoundRow(sound)
            WeatherRow(permissions)
            PartRow("Rain", Marks.UMBRELLA, true, true, {}, { c.startActivity(RainActivity.intent(c)) }, change = null)
            PartRow("Calendar", Span.MONTH.mark, true, true, {}, { c.startActivity(Intent(c, CalendarActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }, change = null)
            SecondsRow()
            PartRow(
                Part.CONNECT, "Open on connect",
                "M4 5.5a2 2 0 0 1 2-2h5a2 2 0 0 1 2 2v13a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2zM16 9.5a4 4 0 0 1 0 5M18.5 7a8 8 0 0 1 0 10",
                access, permissions, connect,
            )
            Card(Modifier.padding(top = 4.dp).heightIn(min = 76.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Words("Accent colour", 16, 22, 500)
                        Words("Follows your phone", 14, 19, 400, color = Color(kit.quiet))
                    }
                    Box(Modifier.size(32.dp).clip(CircleShape).background(Color(kit.accent)))
                }
            }
            RoundButton("Permissions", permissions, Modifier.padding(top = 8.dp).fillMaxWidth().height(56.dp), kit.control, kit.text, 17)
            // The only place that says so: the makers of the maps and the weather ask for it.
            Words(
                "Weather: Open-Meteo, Buienradar, RainViewer. Maps: OpenFreeMap © OpenMapTiles, data from OpenStreetMap. Parking: RDW, PDOK, CBS, routes from FOSSGIS.", 12, 17, 400,
                Modifier.fillMaxWidth().padding(12.dp, 8.dp), Color(kit.quiet), TextAlign.Center,
            )
        }
    }
}

/** Without its permission a part can't work, so then there is a Fix button instead of a switch. */
@Composable
fun PartRow(part: Part, name: String, drawing: String, allowed: Boolean, fix: () -> Unit, open: () -> Unit) {
    val context = LocalContext.current
    var on by remember { mutableStateOf(Switches.on(context, part)) }
    PartRow(name, drawing, on, allowed, fix, open) { on = it; Switches.set(context, part, it) }
}

/** The clock of Android can count the seconds, but has no switch for it. Only there when the app was allowed to over the cable. */
@Composable
private fun SecondsRow() {
    val c = LocalContext.current
    if (c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) return
    var on by remember { mutableStateOf(Settings.Secure.getInt(c.contentResolver, SECONDS, 0) == 1) }
    PartRow("Seconds in the clock", "M12 3.5a8.500 8.500 0 1 0 0 17a8.500 8.500 0 1 0 0-17zM12 7.500V12l3 2", on, true, {}, null) {
        if (runCatching { Settings.Secure.putInt(c.contentResolver, SECONDS, if (it) 1 else 0) }.getOrDefault(false)) on = it
    }
}

private const val SECONDS = "clock_seconds"

/** A part without settings or permission. */
@Composable
private fun SwitchRow(part: Part, name: String, drawing: String) {
    val context = LocalContext.current
    var on by remember { mutableStateOf(Switches.on(context, part)) }
    PartRow(name, drawing, on, true, {}, null) { on = it; Switches.set(context, part, it) }
}

/** A part that is always there has no switch: then [change] is null. [missing] is what it says when it can't work yet, and [repair] what is on the button then. */
@Composable
fun PartRow(
    name: String, drawing: String, on: Boolean, allowed: Boolean, fix: () -> Unit, open: (() -> Unit)?,
    missing: String = "Needs permission", repair: String = "Fix", change: ((Boolean) -> Unit)?,
) {
    val kit = LocalKit.current
    val status = if (!allowed) missing else if (on) "On" else "Off"
    val press: () -> Unit = open ?: { if (allowed) change?.invoke(!on) else fix() }
    val does = if (open != null) "open settings" else if (!allowed) "fix" else if (on) "switch off" else "switch on"
    Row(
        Modifier.fillMaxWidth().heightIn(min = 84.dp).clip(RoundedCornerShape(28.dp)).background(Color(kit.card))
            .padding(start = 8.dp, end = 16.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = 68.dp).clip(RoundedCornerShape(20.dp))
                .clickable(role = Role.Button, onClickLabel = does, onClick = press)
                .padding(horizontal = 8.dp),
            Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(16.dp)).background(Color(kit.tile)), Alignment.Center) {
                Drawing(drawing, Color(kit.icon), 1.7f, Modifier.size(24.dp))
            }
            Column {
                Words(name, 17, 22, 600)
                if (change != null) Words(status, 14, 19, 400, color = Color(kit.quiet))
            }
        }
        if (!allowed) RoundButton(repair, fix, Modifier.height(48.dp).widthIn(min = 70.dp), kit.accent, kit.onAccent, 16, "$repair $name")
        else if (change != null) Box(
            Modifier.size(56.dp, 48.dp).toggleable(on, role = Role.Switch, onValueChange = change).semantics { contentDescription = name },
            Alignment.Center,
        ) { Toggle(on) }
    }
}
