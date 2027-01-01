package nl.phonekit

import android.Manifest
import android.accounts.AccountManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch

/** The name and the picture that Android has for a kind of account. */
private class Kind(val name: String, val picture: ImageBitmap?)

private fun kind(c: Context, type: String): Kind {
    val known = runCatching { AccountManager.get(c).authenticatorTypes.find { it.type == type } }.getOrNull()
    val from = known?.let { runCatching { c.packageManager.getResourcesForApplication(it.packageName) }.getOrNull() }
    val picture: Drawable? = from?.let { runCatching { it.getDrawable(known.iconId, null) }.getOrNull() }
    val name = from?.let { runCatching { it.getString(known.labelId) }.getOrNull() }
    return Kind(
        when {
            type == GOOGLE -> "Google"
            name != null -> name
            isOutlook(type) -> "Outlook"
            else -> type.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        },
        runCatching { picture?.toBitmap(96, 96)?.asImageBitmap() }.getOrNull(),
    )
}

private const val GOOGLE = "com.google"
private const val GOOGLE_CALENDAR = "com.google.android.calendar"
private const val OUTLOOK = "com.microsoft.office.outlook"
private fun isOutlook(type: String) = type.lowercase().let { "outlook" in it || "microsoft" in it || "exchange" in it }

// ---- The menu ----

/** From the left: the ways to look, and all calendars with a tick in their own colour. The calendar makes room for it. */
@Composable
fun BoxScope.CalendarMenu(view: CalendarView, wide: Dp, slide: Animatable<Float, AnimationVector1D>) {
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    val far = with(LocalDensity.current) { wide.toPx() }
    val close = { view.menu = false }
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = slide.value }.background(Color(if (kit.dark) 0x66000000 else 0x33000000))
            .clickable(null, null, onClickLabel = "Close", role = Role.Button, onClick = close).semantics { contentDescription = "Close the menu" },
    )
    val drag = rememberDraggableState { by -> scope.launch { slide.snapTo((slide.value + by / far).coerceIn(0f, 1f)) } }
    Column(
        Modifier.align(Alignment.TopStart).graphicsLayer { translationX = (slide.value - 1) * far }.width(wide).fillMaxHeight()
            .windowInsetsPadding(WindowInsets.systemBars).clip(RoundedCornerShape(topEnd = 18.dp, bottomEnd = 18.dp)).background(Color(kit.screen))
            .clickable(null, null) { } // A tap next to a button is not one on what is behind it.
            .draggable(drag, Orientation.Horizontal, onDragStopped = { speed -> if (slide.value < .7f || speed < -1000) close() else slide.animateTo(1f, tween(200)) }),
    ) {
        Row(Modifier.fillMaxWidth().padding(end = 14.dp, top = 6.dp), Arrangement.End) { Tap(GEAR, "Settings") { view.menu = false; view.open(CalendarPage.Settings) } }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Dotted()
            for (s in Span.entries) Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (s == view.span) Color(kit.control).copy(alpha = .6f) else Color.Transparent)
                    .selectable(s == view.span, role = Role.Tab) { view.show(s) }.heightIn(min = 50.dp).padding(horizontal = 12.dp),
                Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
            ) {
                Drawing(s.mark, Color(kit.text), 1.7f, Modifier.size(24.dp))
                Words(s.label, 16, 22, if (s == view.span) 600 else 400)
            }
            Dotted()
            Accounts(view)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button) { view.menu = false; view.open(CalendarPage.Accounts) }.heightIn(min = 52.dp).padding(horizontal = 12.dp),
                Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
            ) {
                Drawing(CROSSED, Color(kit.accent), 2f, Modifier.size(24.dp))
                Words("Add account", 16, 22, 500, color = Color(kit.accent))
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

private const val GEAR = "M9 12a3 3 0 1 0 6 0a3 3 0 1 0-6 0zM10.300 3.500h3.400l.5 2.500l1.700 1l2.400-.8l1.700 2.900l-1.900 1.700v2.400l1.900 1.700l-1.700 2.900l-2.400-.8l-1.700 1l-.5 2.500h-3.400l-.5-2.500l-1.700-1l-2.400.8L4 14.900l1.900-1.700v-2.400L4 9.100l1.700-2.900l2.400.8l1.700-1z"

@Composable
private fun Dotted() {
    val line = Color(LocalKit.current.quiet).copy(alpha = .55f)
    Box(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(2.dp).drawBehind {
        drawLine(line, Offset(0f, 1.dp.toPx()), Offset(size.width, 1.dp.toPx()), 1.6.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.6.dp.toPx(), 3.6.dp.toPx())))
    })
}

@Composable
private fun Accounts(view: CalendarView) {
    val kit = LocalKit.current
    val c = LocalContext.current
    val choices = CalendarBox.choices
    val groups = CalendarBox.calendars.orEmpty().groupBy { if (it.local) "" else "${it.type}/${it.account}" }
    for ((id, list) in groups) key(id) {
        val first = list[0]
        val open = id !in choices.folded
        val kind = remember(first.type) { if (first.local) Kind("My phone", null) else kind(c, first.type) }
        val turn = { choices.fold(id) }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = turn).semantics { if (open) collapse { turn(); true } else expand { turn(); true } }
                .heightIn(min = 52.dp).padding(12.dp, 6.dp),
            Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
        ) {
            if (kind.picture != null) Image(kind.picture, null, Modifier.size(24.dp)) else if (first.local) Drawing(PHONE, Color(kit.text), 1.7f, Modifier.size(24.dp))
            else Box(Modifier.size(24.dp).clip(CircleShape).background(Color(kit.control)), Alignment.Center) { Line(kind.name.take(1), 13, 600) }
            Column(Modifier.weight(1f)) {
                Words(kind.name, 16, 22, 400)
                if (!first.local) Line(first.account, 13, 400, color = Color(kit.quiet))
            }
            val arrow by animateFloatAsState(if (open) 180f else 0f)
            Drawing("M6 9.500l6 6l6-6", Color(kit.quiet), 2f, Modifier.size(20.dp).rotate(arrow))
        }
        val stopped = remember(id, CalendarBox.version) { !first.local && !CalendarBox.syncs(first.account, first.type) }
        if (stopped) Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button) { c.go(Intent(Settings.ACTION_SYNC_SETTINGS)) }.heightIn(min = 48.dp).padding(start = 56.dp, end = 12.dp),
            Arrangement.SpaceBetween, Alignment.CenterVertically,
        ) {
            Words("Sync is off", 14, 20, 500, color = kit.red)
            Words("Fix", 14, 20, 600, color = Color(kit.accent))
        }
        if (open) for (cal in list) key(cal.id) {
            val on = choices.shows(cal)
            Row(verticalAlignment = Alignment.CenterVertically) { Row(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).toggleable(on, role = Role.Checkbox) { CalendarBox.show(cal, it) }.heightIn(min = 50.dp).padding(12.dp, 4.dp),
                Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
            ) {
                Box(Modifier.size(24.dp), Alignment.Center) {
                    Box(Modifier.size(20.dp).clip(CircleShape).then(if (on) Modifier.background(Color(cal.colour)) else Modifier.border(2.dp, Color(cal.colour), CircleShape)), Alignment.Center) {
                        if (on) Drawing(TICKED, tickOn(cal.colour), 3f, Modifier.size(12.dp))
                    }
                }
                Line(cal.name, 16, 400, Modifier.weight(1f), if (on) Color(kit.text) else Color(kit.quiet), lines = 2)
            }
                Box(
                    Modifier.size(44.dp, 48.dp).clip(CircleShape).clickable(role = Role.Button) { view.colouring = cal }.semantics { contentDescription = "Colour of ${cal.name}" }, Alignment.Center,
                ) { Drawing(PAINT, Color(kit.quiet), 1.8f, Modifier.size(19.dp)) }
            }
        }
        Dotted()
    }
}

private const val PAINT = "M12 3.500c3.500 4.200 6 7.400 6 10.500a6 6 0 0 1-12 0c0-3.100 2.500-6.300 6-10.500z"

/** Dark on a light dot and the other way around. */
private fun tickOn(colour: Int) = if (Color(colour).luminance() > .18f) Color(0xFF1B1B1B) else Color.White

/** Another colour for a calendar: also for its events, in the widget too. */
@Composable
fun CalendarColour(cal: Cal, close: () -> Unit) {
    val c = LocalContext.current
    val kit = LocalKit.current
    val now = remember(cal) { mutableIntStateOf(cal.colour) }
    val pick = { new: Int -> now.intValue = new or 0xFF000000.toInt() }
    Box(
        Modifier.fillMaxSize().background(Color(0x99000000)).clickable(null, null, onClickLabel = "Close", role = Role.Button, onClick = close).semantics { contentDescription = "Close" },
    )
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)).padding(16.dp), Alignment.Center) {
        Column(
            Modifier.clip(RoundedCornerShape(32.dp)).background(Color(kit.screen)).clickable(null, null) { }.verticalScroll(rememberScrollState()).padding(20.dp, 18.dp).width(336.dp)
                .semantics { paneTitle = "Colour of ${cal.name}" },
            Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.padding(horizontal = 4.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Box(Modifier.size(28.dp).clip(CircleShape).drawBehind { drawRect(Color(now.intValue)) }, Alignment.Center) { Drawing(TICKED, tickOn(now.intValue), 3f, Modifier.size(16.dp)) }
                Line(cal.name, 18, 600, Modifier.weight(1f), lines = 2)
            }
            ColourChoice(now, pick)
            RecentColours(now, pick)
            Row {
                PlainButton("Original", kit.text, Modifier.weight(1f)) { CalendarBox.colour(cal, null); close() }
                PlainButton("Cancel", kit.text, Modifier.weight(1f), close)
                PlainButton("Done", kit.accent, Modifier.weight(1f)) {
                    if (now.intValue != cal.colour) {
                        c.keepColour(now.intValue)
                        CalendarBox.colour(cal, now.intValue)
                    }
                    close()
                }
            }
        }
    }
}

private const val PHONE = "M8.500 3h7a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-7a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zM10.500 18h3"

// ---- Adding an account ----

@Composable
fun AddAccount(view: CalendarView) = Sheet("Add account", view) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(10.dp)) {
        val c = LocalContext.current
        Way("Google", "Gmail and Google calendars", app(c, GOOGLE_CALENDAR), "G") { view.open(CalendarPage.Google) }
        Way("Outlook", "Outlook.com, Hotmail, Live, work and school", app(c, OUTLOOK), "O") { view.open(CalendarPage.Outlook) }
        Way("Only on this phone", "Without an account", null, null) { view.open(CalendarPage.Phone) }
        Spacer(Modifier.height(12.dp))
    }
}

/** The icon of an app, or null when it isn't on this phone. */
@Composable
private fun app(c: Context, name: String) = remember(name) { runCatching { c.packageManager.getApplicationIcon(name).toBitmap(120, 120).asImageBitmap() }.getOrNull() }

private fun installed(c: Context, name: String) = runCatching { c.packageManager.getApplicationInfo(name, 0).enabled }.getOrDefault(false)

@Composable
private fun Way(name: String, about: String, picture: ImageBitmap?, letter: String?, press: () -> Unit) {
    val kit = LocalKit.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Color(kit.card)).clickable(role = Role.Button, onClick = press).semantics(true) { }.heightIn(min = 80.dp).padding(18.dp, 12.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        if (picture != null) Image(picture, null, Modifier.size(42.dp)) else Box(Modifier.size(42.dp).clip(RoundedCornerShape(15.dp)).background(Color(kit.tile)), Alignment.Center) {
            if (letter == null) Drawing(PHONE, Color(kit.icon), 1.7f, Modifier.size(24.dp)) else Line(letter, 20, 600, color = Color(kit.icon))
        }
        Column(Modifier.weight(1f)) {
            Words(name, 17, 22, 600)
            Words(about, 14, 19, 400, color = Color(kit.quiet))
        }
        Drawing("M9.500 6l6 6l-6 6", Color(kit.quiet), 2f, Modifier.size(20.dp))
    }
}

/** One thing to do. */
private class Step(val title: String, val text: String, val button: String? = null, val press: () -> Unit = {})

/** What to do one after the other. At the top is whether it worked: that changes by itself. */
@Composable
private fun Steps(title: String, view: CalendarView, mine: (Cal) -> Boolean, steps: List<Step>, trouble: List<String>, other: Step? = null) = Sheet(title, view) {
    val kit = LocalKit.current
    val found = CalendarBox.calendars.orEmpty().filter { !it.local && mine(it) }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(10.dp)) {
        Card(inside = PaddingValues(18.dp, 14.dp)) {
            Row(Modifier.semantics(true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                if (found.isEmpty()) Drawing("M12 3.500a8.500 8.500 0 1 0 0 17a8.500 8.500 0 0 0 0-17zM12 7.500V12l3 2", Color(kit.quiet), 2f, Modifier.size(26.dp))
                else Drawing(TICKED, Color(kit.accent), 2.4f, Modifier.size(26.dp))
                Column(Modifier.weight(1f)) {
                    Words(if (found.isEmpty()) "Nothing here yet" else "It works", 17, 23, 600)
                    val names = found.map { it.account }.distinct()
                    Words(if (found.isEmpty()) "It shows here when a calendar comes in." else "${names.joinToString()}: ${found.size} " + if (found.size == 1) "calendar" else "calendars", 14, 20, 400, color = Color(kit.quiet))
                }
            }
            if (found.isNotEmpty()) RoundButton("Look for changes now", { CalendarBox.sync(); view.say("Looking for changes") }, Modifier.padding(top = 12.dp).fillMaxWidth().height(48.dp), kit.control, kit.text, 15)
        }
        steps.forEachIndexed { i, s ->
            Card(inside = PaddingValues(18.dp, 14.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.size(28.dp).clip(CircleShape).background(Color(kit.tile)), Alignment.Center) { Line("${i + 1}", 14, 600, color = Color(kit.icon)) }
                    Column(Modifier.weight(1f)) {
                        Words(s.title, 17, 24, 600, Modifier.semantics { heading() })
                        Words(s.text, 15, 22, 400, Modifier.padding(top = 2.dp), Color(kit.quiet))
                        if (s.button != null) RoundButton(s.button, s.press, Modifier.padding(top = 10.dp).fillMaxWidth().height(48.dp), kit.accent, kit.onAccent, 15)
                    }
                }
            }
        }
        Words("If it doesn't come", 15, 21, 600, Modifier.padding(8.dp, 10.dp, 8.dp, 0.dp).semantics { heading() })
        for (t in trouble) Words(t, 15, 22, 400, Modifier.padding(horizontal = 8.dp), Color(kit.quiet))
        if (other?.button != null) {
            Words(other.title, 15, 21, 600, Modifier.padding(8.dp, 10.dp, 8.dp, 0.dp).semantics { heading() })
            Words(other.text, 15, 22, 400, Modifier.padding(horizontal = 8.dp), Color(kit.quiet))
            RoundButton(other.button, other.press, Modifier.fillMaxWidth().height(48.dp), kit.control, kit.text, 15)
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** Looks again when you come back from another app. */
@Composable
private fun back(): Int {
    var times by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        times++
        onPauseOrDispose { }
    }
    return times
}

private fun Context.store(app: String) {
    if (!go(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$app")))) go(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$app")))
}

private fun Context.start(app: String) {
    packageManager.getLaunchIntentForPackage(app)?.let { go(it) } ?: store(app)
}

@Composable
fun GoogleSteps(view: CalendarView) {
    val c = LocalContext.current
    val there = back().let { remember(it) { installed(c, GOOGLE_CALENDAR) } }
    Steps("Google", view, { it.type == GOOGLE }, listOf(
        Step("Add your Google account", "Skip this if it is already on this phone. You can add more than one.", "Add Google account") {
            if (!c.go(Intent(Settings.ACTION_ADD_ACCOUNT).putExtra(Settings.EXTRA_ACCOUNT_TYPES, arrayOf(GOOGLE)))) c.go(Intent(Settings.ACTION_SYNC_SETTINGS))
        },
        Step("Switch on Calendar for the account", "Tap your account, then Account sync, and switch on Calendar.", "Open accounts") { c.go(Intent(Settings.ACTION_SYNC_SETTINGS)) },
        Step(
            "Let other apps see it", "In Google Calendar: tap the three lines, Settings, General. Switch on “Share Google Calendar data with other apps”.",
            if (there) "Open Google Calendar" else "Get Google Calendar",
        ) { c.start(GOOGLE_CALENDAR) },
    ), listOf(
        "The first time can take a few minutes.",
        "On the page with your accounts, “Automatically sync app data” has to be on.",
        "Keep the Google Calendar app on your phone, also when you don't use it.",
        "A calendar you made yourself: in Google Calendar, Settings, tap that calendar and switch on Sync.",
    ))
}

@Composable
fun OutlookSteps(view: CalendarView) {
    val c = LocalContext.current
    val there = back().let { remember(it) { installed(c, OUTLOOK) } }
    Steps("Outlook", view, { isOutlook(it.type) }, listOf(
        Step(
            if (there) "Sign in to the Outlook app" else "Get the Outlook app", "Sign in there with your Outlook, Hotmail, work or school address. This app never sees your password.",
            if (there) "Open Outlook" else "Get Outlook",
        ) { c.start(OUTLOOK) },
        Step("Switch on Sync calendars", "In Outlook: tap your picture, then the gear. Tap your account, Calendar, and switch on “Sync calendars”. Allow it to use your calendar.", if (there) "Open Outlook" else null) { c.start(OUTLOOK) },
        Step("Let Outlook work in the background", "Tap App battery usage and allow background usage. Otherwise new events can come late.", if (there) "Open Outlook's settings" else null) { c.settingsOf(OUTLOOK) },
    ), listOf(
        "The first time can take a few minutes.",
        "The account in Outlook has to be Outlook, Exchange or Microsoft 365. With IMAP or POP there is only mail.",
        "Some companies don't allow it for a work account.",
    ), Step("Another way for work or school", "Without the Outlook app: choose Exchange in Android's own list of accounts, and switch on Calendar there.", "Open the list") {
        c.go(Intent(Settings.ACTION_ADD_ACCOUNT))
    })
}

private val COLOURS = listOf(0xFFE8730C, 0xFFD93025, 0xFFD5589B, 0xFF8E5FD6, 0xFF4B78D8, 0xFF2B9CB8, 0xFF2E9A57, 0xFF8A8D91).map { it.toInt() }
private val COLOUR_NAMES = listOf("Orange", "Red", "Pink", "Purple", "Blue", "Turquoise", "Green", "Grey")

/** Calendars without an account. */
@Composable
fun PhoneCalendars(view: CalendarView) = Sheet("Only on this phone", view) {
    val kit = LocalKit.current
    var name by remember { mutableStateOf("") }
    var colour by remember { mutableIntStateOf(0) }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(10.dp)) {
        Words("These events are nowhere else. If you lose this phone, they are gone.", 15, 22, 400, Modifier.padding(horizontal = 8.dp), Color(kit.quiet))
        val mine = CalendarBox.calendars.orEmpty().filter { it.local }
        if (mine.isNotEmpty()) Card {
            for (cal in mine) Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Box(Modifier.size(16.dp).clip(CircleShape).background(Color(cal.colour)))
                Words(cal.name, 16, 22, 500, Modifier.weight(1f))
                Tap(Marks.CLOSE, "Remove ${cal.name}", color = Color(kit.quiet)) { view.removeCalendar(cal) }
            }
        }
        Card(inside = PaddingValues(16.dp, 14.dp)) {
            Words("New calendar", 17, 23, 600, Modifier.semantics { heading() })
            BasicTextField(
                name, { name = it }, Modifier.padding(vertical = 10.dp).fillMaxWidth().semantics { contentDescription = "Name" }, singleLine = true,
                textStyle = TextStyle(Color(kit.text), 16.sp, FontWeight(500), fontFamily = figtree), cursorBrush = SolidColor(Color(kit.accent)),
                decorationBox = { field ->
                    Box(Modifier.clip(RoundedCornerShape(18.dp)).background(Color(kit.tile)).heightIn(min = 52.dp).padding(16.dp, 12.dp), Alignment.CenterStart) {
                        if (name.isEmpty()) Words("Name", 16, 22, 400, color = Color(kit.quiet))
                        field()
                    }
                },
            )
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { for (row in COLOURS.indices.chunked(8)) for (i in row) ColourDot(COLOUR_NAMES[i], COLOURS[i], i == colour, Modifier.weight(1f)) { colour = i } }
            RoundButton("Add", {
                if (name.isBlank()) view.say("Give it a name") else {
                    view.newCalendar(name.trim(), COLOURS[colour])
                    name = ""
                    colour = (colour + 1) % COLOURS.size
                }
            }, Modifier.padding(top = 10.dp).fillMaxWidth().height(50.dp), kit.accent, kit.onAccent, 16)
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ColourDot(name: String, colour: Int, on: Boolean, modifier: Modifier, pick: () -> Unit) = Box(
    modifier.height(48.dp).clip(CircleShape).selectable(on, role = Role.RadioButton, onClick = pick).semantics { contentDescription = name }, Alignment.Center,
) { Box(Modifier.size(30.dp).clip(CircleShape).background(Color(colour)).then(if (on) Modifier.border(3.dp, Color(LocalKit.current.text), CircleShape) else Modifier)) }

// ---- Settings ----

@Composable
fun CalendarSettings(view: CalendarView) = Sheet("Calendar settings", view) {
    val kit = LocalKit.current
    val c = LocalContext.current
    val choices = CalendarBox.choices
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes ->
        if (yes) CalendarRemind.switch(c, true) else view.say("Notifications are not allowed")
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(10.dp)) {
        Card {
            SwitchRow("Week numbers", choices.numbers) { choices.numbers = it }
            SwitchRow("Week starts on Sunday", choices.sundayFirst) { choices.sundayFirst = it }
            SwitchRow("Weather", choices.weather) { choices.weather = it }
        }
        Card {
            SwitchRow("Reminders from this app", choices.remind) { on ->
                if (on && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                else CalendarRemind.switch(c, on)
            }
            Words(
                if (choices.remind) "Switch off the notifications of your other calendar app, or you get them twice." else "Now your other calendar app gives the reminders.",
                14, 20, 400, Modifier.padding(bottom = 10.dp), Color(kit.quiet),
            )
            if (choices.remind && installed(c, GOOGLE_CALENDAR)) RoundButton("Notifications of Google Calendar", {
                c.go(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, GOOGLE_CALENDAR))
            }, Modifier.padding(bottom = 10.dp).fillMaxWidth().height(48.dp), kit.control, kit.text, 15)
        }
        RoundButton("Add account", { view.open(CalendarPage.Accounts) }, Modifier.fillMaxWidth().height(52.dp), kit.control, kit.text, 16)
        RoundButton("Calendars on this phone", { view.open(CalendarPage.Phone) }, Modifier.fillMaxWidth().height(52.dp), kit.control, kit.text, 16)
        if (CalendarBox.calendars.orEmpty().any { !it.local }) RoundButton("Look for changes now", { CalendarBox.sync(); view.say("Looking for changes") }, Modifier.fillMaxWidth().height(52.dp), kit.control, kit.text, 16)
        Spacer(Modifier.height(16.dp))
    }
}
