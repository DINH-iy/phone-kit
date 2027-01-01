package nl.phonekit

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** The parts of Phone Kit that can be switched off on the Phone Kit page. */
enum class Part { STRIP, WEATHER, EDGE, CONNECT, DISCOVER }

private const val PANEL =
    "M7.5 4H16.5A3.5 3.5 0 0 1 20 7.5V16.5A3.5 3.5 0 0 1 16.5 20H7.5A3.5 3.5 0 0 1 4 16.5V7.5A3.5 3.5 0 0 1 7.5 4ZM14.5 4v16"

/** A page with lines on it, left of the home screen. */
private const val DISCOVER = "M4 4v16M8.5 6.5a2 2 0 0 1 2-2H18a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2h-7.5a2 2 0 0 1-2-2zM12 9h4.5M12 12h4.5M12 15h2.5"

private const val WIDGETS = "M6 4h12a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2zM5.500 15.500h4v4h-4zM14.500 15.500h4v4h-4z"
private const val PAGES = "M9 4.500h6a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H9a2 2 0 0 1-2-2v-11a2 2 0 0 1 2-2zM3.500 7v10M20.500 7v10"
private const val SHAPES = "M4 8a3.700 3.700 0 1 0 7.400 0a3.700 3.700 0 1 0-7.400 0zM14 4.500h6v6.500h-6zM4.500 14h6v6h-6zM17 13.500l3.500 6.500h-7z"
private const val BIN = "M6 6l12 12M18 6L6 18"
private const val GAUGE = "M5.500 18a8.500 8.500 0 1 1 13 0M12 13.500l3.500-4.500M12 13.500v.01"
private const val PARK = "M7.500 4h9A3.500 3.500 0 0 1 20 7.500v9a3.500 3.500 0 0 1-3.500 3.500h-9A3.500 3.500 0 0 1 4 16.500v-9A3.500 3.500 0 0 1 7.500 4zM10 16.500V8h2.700a2.600 2.600 0 0 1 0 5.200H10"
private const val LOCK = "M7 11V8a5 5 0 0 1 10 0v3M7.500 11h9a2 2 0 0 1 2 2v5a2 2 0 0 1-2 2h-9a2 2 0 0 1-2-2v-5a2 2 0 0 1 2-2z"

/** Which parts are on. Like [Store], it can be read before the first unlock after a restart. */
object Switches {
    fun prefs(c: Context): SharedPreferences =
        c.createDeviceProtectedStorageContext().getSharedPreferences("parts", Context.MODE_PRIVATE)

    fun on(c: Context, part: Part) = prefs(c).getBoolean(part.name, true)
    fun set(c: Context, part: Part, on: Boolean) = prefs(c).edit().putBoolean(part.name, on).apply()
}

/**
 * The page with everything Phone Kit does: first its apps, then all parts. A tap opens a part or its settings, the switch
 * turns it on or off. For a part without settings a tap does the same as the switch. Something new needs a line here.
 */
@Composable
fun KitScreen(
    access: Boolean, clearAll: Boolean, scroll: ScrollState, back: () -> Unit, buttons: () -> Unit, folders: () -> Unit, edge: () -> Unit,
    sound: () -> Unit, connect: () -> Unit, permissions: () -> Unit, setClearAll: (Boolean) -> Unit,
) {
    val kit = LocalKit.current
    val c = LocalContext.current
    Column(Modifier.page().verticalScroll(scroll).padding(bottom = 16.dp)) {
        Title(stringResource(R.string.app_name), back)
        Column(Modifier.padding(horizontal = 20.dp)) {
            Group("Apps") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp)) {
                    AppTile("Weather", CLOUD) { c.startActivity(WeatherActivity.intent(c)) }
                    AppTile("Rain", Marks.UMBRELLA) { c.startActivity(RainActivity.intent(c)) }
                    AppTile("Calendar", Span.MONTH.mark) { c.startActivity(Intent(c, CalendarActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    AppTile("Parking", PARK) { c.startActivity(ParkActivity.intent(c)) }
                    AppTile("Device care", GAUGE) { c.startActivity(DeviceActivity.intent(c)) }
                }
            }
            Group("Home screen") {
                HomeRow()
                OnHomeRow("Widgets", Own.entries.joinToString { it.label }, WIDGETS, HomeActivity.WIDGETS)
                OnHomeRow("Pages", "Add, move and remove", PAGES, HomeActivity.PAGES)
                PartRow("Folders", "Colour and shape", Pane.APPS.drawing, true, true, {}, folders, change = null)
                PartRow("App icons", "For each app", SHAPES, true, true, {}, { Apps.all(c).let { all -> all.firstOrNull()?.let { IconActivity.open(c, it, all) } } }, change = null)
                SwitchRow(Part.DISCOVER, "Google Discover", "Left of the first page", DISCOVER)
                WeatherRow(permissions)
            }
            Group("Buttons and panel") {
                PartRow(Part.STRIP, "Swipe strip", "Back, home and recent apps", "M3 12h2.8M10.6 12h2.8M18.2 12h2.8", access, permissions, buttons)
                PartRow("Clear all", "In recent apps", BIN, clearAll, true, {}, null, change = setClearAll)
                PartRow(Part.EDGE, "Edge Panel", ((Pane.entries - Pane.TOOLS).map { it.label } + Tool.entries.map { it.label }).joinToString().lowercase().replaceFirstChar(Char::uppercase), PANEL, access, permissions, edge)
            }
            Group("Sound and devices") {
                SoundRow(sound)
                PartRow(
                    Part.CONNECT, "Open on connect", "An app opens with your car or headphones",
                    "M4 5.5a2 2 0 0 1 2-2h5a2 2 0 0 1 2 2v13a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2zM16 9.5a4 4 0 0 1 0 5M18.5 7a8 8 0 0 1 0 10",
                    access, permissions, connect,
                )
            }
            Group("Phone") {
                SecondsRow()
                PartRow("Permissions", "What this app may do", LOCK, true, true, {}, permissions, change = null)
                Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(horizontal = 16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Words("Accent colour", 17, 22, 600)
                        Words("Follows your phone", 14, 19, 400, color = Color(kit.quiet))
                    }
                    Box(Modifier.size(32.dp).clip(CircleShape).background(Color(kit.accent)))
                }
            }
            // The only place that says so: the makers of the maps and the weather ask for it.
            Words(
                "Weather: Open-Meteo, Buienradar, RainViewer. Maps: OpenFreeMap © OpenMapTiles, data from OpenStreetMap. Parking: RDW, PDOK, CBS, routes from FOSSGIS.", 12, 17, 400,
                Modifier.fillMaxWidth().padding(12.dp, 16.dp, 12.dp, 8.dp), Color(kit.quiet), TextAlign.Center,
            )
        }
    }
}

/** A few lines that belong together, with their name above. */
@Composable
private fun Group(name: String, rows: @Composable ColumnScope.() -> Unit) {
    Words(name, 14, 20, 600, Modifier.padding(start = 16.dp, top = 14.dp, bottom = 6.dp).semantics { heading() }, Color(LocalKit.current.quiet))
    Card(inside = PaddingValues(vertical = 6.dp), content = rows)
}

/** An app of ours. */
@Composable
private fun RowScope.AppTile(name: String, drawing: String, open: () -> Unit) {
    val kit = LocalKit.current
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).clickable(role = Role.Button, onClick = open).padding(vertical = 8.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(18.dp)).background(Color(kit.tile)), Alignment.Center) {
            Drawing(drawing, Color(kit.icon), 1.7f, Modifier.size(28.dp))
        }
        Words(name, 13, 17, 500, align = TextAlign.Center)
    }
}

/** Something you do on the home screen itself. Without our home screen it asks for that first. */
@Composable
private fun OnHomeRow(name: String, does: String, drawing: String, what: String) {
    val c = LocalContext.current
    val ask = askForHome()
    PartRow(name, does, drawing, true, true, {}, { if (isHomeApp(c)) c.startActivity(HomeActivity.intent(c, what)) else ask() }, change = null)
}

/** Without its permission a part can't work, so then there is a Fix button instead of a switch. */
@Composable
fun PartRow(part: Part, name: String, does: String, drawing: String, allowed: Boolean, fix: () -> Unit, open: () -> Unit) {
    val context = LocalContext.current
    var on by remember { mutableStateOf(Switches.on(context, part)) }
    PartRow(name, does, drawing, on, allowed, fix, open) { on = it; Switches.set(context, part, it) }
}

/** The clock of Android can count the seconds, but has no switch for it. Only there when the app was allowed to over the cable. */
@Composable
private fun SecondsRow() {
    val c = LocalContext.current
    if (c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) return
    var on by remember { mutableStateOf(Settings.Secure.getInt(c.contentResolver, SECONDS, 0) == 1) }
    PartRow("Seconds in the clock", "At the top left", "M12 3.5a8.500 8.500 0 1 0 0 17a8.500 8.500 0 1 0 0-17zM12 7.500V12l3 2", on, true, {}, null) {
        if (runCatching { Settings.Secure.putInt(c.contentResolver, SECONDS, if (it) 1 else 0) }.getOrDefault(false)) on = it
    }
}

private const val SECONDS = "clock_seconds"

/** A part without settings or permission. */
@Composable
private fun SwitchRow(part: Part, name: String, does: String, drawing: String) {
    val context = LocalContext.current
    var on by remember { mutableStateOf(Switches.on(context, part)) }
    PartRow(name, does, drawing, on, true, {}, null) { on = it; Switches.set(context, part, it) }
}

/** A part that is always there has no switch: then [change] is null. [does] says in a few words what it does, [missing] is there when it can't work yet, and [repair] what is on the button then. */
@Composable
fun PartRow(
    name: String, does: String, drawing: String, on: Boolean, allowed: Boolean, fix: () -> Unit, open: (() -> Unit)?,
    missing: String = "Needs permission", repair: String = "Fix", change: ((Boolean) -> Unit)?,
) {
    val kit = LocalKit.current
    val press: () -> Unit = open ?: { if (allowed) change?.invoke(!on) else fix() }
    // The arrow belongs to the part that you can press.
    val arrow = allowed && change == null
    val tap = if (open != null) "open" else if (!allowed) "fix" else if (on) "switch off" else "switch on"
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(start = 8.dp, end = if (arrow) 8.dp else 16.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = 64.dp).clip(RoundedCornerShape(20.dp))
                .clickable(role = Role.Button, onClickLabel = tap, onClick = press)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(16.dp)).background(Color(kit.tile)), Alignment.Center) {
                Drawing(drawing, Color(kit.icon), 1.7f, Modifier.size(24.dp))
            }
            Column(Modifier.weight(1f)) {
                Words(name, 17, 22, 600)
                Words(if (allowed) does else missing, 14, 19, 400, color = Color(kit.quiet))
            }
            if (arrow) Drawing("M9.500 6l6 6l-6 6", Color(kit.quiet), 1.8f, Modifier.padding(end = 6.dp).size(22.dp))
        }
        if (!allowed) RoundButton(repair, fix, Modifier.height(48.dp).widthIn(min = 70.dp), kit.accent, kit.onAccent, 16, "$repair $name")
        else if (change != null) Box(
            Modifier.size(56.dp, 48.dp).toggleable(on, role = Role.Switch, onValueChange = change).semantics { contentDescription = name },
            Alignment.Center,
        ) { Toggle(on) }
    }
}
