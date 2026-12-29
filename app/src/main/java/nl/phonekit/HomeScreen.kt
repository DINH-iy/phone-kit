package nl.phonekit

import android.graphics.Rect
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.horizontalScrollAxisRange
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.pageLeft
import androidx.compose.ui.semantics.pageRight
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * Where everything is. The design is 412 x 915 dp; on another screen the columns get wider or narrower and the rows
 * move apart or together, while the dock keeps its distance to the bottom.
 */
class Places(val width: Dp, val height: Dp) {
    private val stretch = (height - 293.dp) / 622.dp
    fun y(design: Int): Dp = 108.dp + (design - 108).dp * stretch
    val column = (width - 24.dp) / Desk.COLUMNS
    val row = 124.dp * stretch
    val dots = height - 185.dp
    val dock = height - 139.dp

    /** Where the first row of a page is. On the main page the search field is there. */
    fun top(kind: Kind) = if (kind == Kind.MAIN) y(92) else y(108)

    fun spot(i: Item, top: Dp) = Modifier.offset(12.dp + column * i.x, top + row * i.y).size(column * i.w, CELL + row * (i.h - 1))

    companion object {
        val CELL = 88.dp
    }
}

@Composable
fun HomeScreen(act: HomeActivity, state: HomeState, view: HomeView) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    SideEffect {
        view.scope = scope
        view.stopTyping = { focus.clearFocus() }
    }
    val desk = state.desk ?: return
    val window = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val places = remember(window, density) { with(density) { Places(window.width.toDp(), window.height.toDp()) } }
    val start = { a: HomeApp, from: Rect -> runCatching { Apps.start(act, a.app, from) }; Unit }
    val icons = AppIcons.version(act)
    LaunchedEffect(icons) { state.check() }

    val hand = LocalViewConfiguration.current
    val slowHand = remember(hand) { SlowHand(hand) }
    CompositionLocalProvider(LocalViewConfiguration provides slowHand) { Box(Modifier.fillMaxSize()) {
        BlurredWallpaper(view) // First: it wipes whatever is drawn before it.
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - view.grow.value }.pageSwipes(view, desk.pages.size, places.dock).hold { act.openSettings() }) {
            desk.pages.forEachIndexed { i, page ->
                key(page.id) {
                    Box(
                        Modifier.fillMaxSize().graphicsLayer {
                            val away = i - view.at
                            translationX = away * size.width
                            alpha = if (abs(away) < 1f) 1f else 0f
                        }
                    ) {
                        when (page.kind) {
                            Kind.LEFT -> LeftPage(act, view, places)
                            Kind.MAIN -> MainPage(state, desk, page, view, places, start)
                            Kind.OTHER -> Items(page, state, desk, view, places, start)
                        }
                    }
                }
            }
            Dots(desk, view, Modifier.offset(y = places.dots).fillMaxWidth().height(16.dp))
            val dock = desk.on(Desk.DOCK)
            for (i in dock) key(i.what) {
                val at = places.spot(i, places.dock).height(64.dp)
                if (i.isFolder) desk.folder(i.folder)?.let { FolderButton(it, state, view, at, Label.NONE) }
                else state.apps[i.what]?.let { AppButton(it, at, Label.NONE, { state.near(dock.map { d -> d.what }) }, start) }
            }
        }
        val folder = view.folder?.let(desk::folder)
        if (folder != null) OpenFolder(state, desk, folder, view, places, start)
        Message(view.message, places)
    } }
}

/** Holding takes a bit longer here than Android's standard, so it doesn't happen by accident. */
private class SlowHand(usual: ViewConfiguration) : ViewConfiguration by usual {
    override val longPressTimeoutMillis = usual.longPressTimeoutMillis.coerceAtLeast(HOLD)
}

/** Swiping goes one page at a time. The page follows the finger. */
@Composable
private fun Modifier.pageSwipes(view: HomeView, count: Int, dock: Dp): Modifier {
    val width = LocalWindowInfo.current.containerSize.width.toFloat()
    return pointerInput(width, dock) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            // Touching a page that still moves stops it. The dock doesn't move along, so there a tap is just a tap.
            var mine = view.isMoving && down.position.y < dock.toPx()
            if (mine) {
                down.consume()
                view.grab()
            }
            val speed = VelocityTracker().apply { addPointerInputChange(down) }
            var last = down.position.x
            var time = 0L
            do {
                val c = awaitPointerEvent().changes.find { it.id == down.id } ?: break
                val moved = c.position - down.position
                if (!mine) {
                    // Something on the page needs this swipe itself. (Every button takes the first touch, that's fine.)
                    if (c.isConsumed && c.previousPressed) return@awaitEachGesture
                    if (abs(moved.x) > viewConfiguration.touchSlop && abs(moved.x) > abs(moved.y)) {
                        mine = true
                        last += sign(moved.x) * viewConfiguration.touchSlop
                        view.stopTyping()
                        view.grab()
                    }
                }
                speed.addPointerInputChange(c)
                // Also when the finger goes up: when the phone is busy, the last part of a quick swipe can arrive only then.
                if (mine) {
                    view.drag((last - c.position.x) / width)
                    last = c.position.x
                    c.consume()
                }
                time = c.uptimeMillis - down.uptimeMillis
            } while (c.pressed)
            if (mine) view.letGo(-speed.calculateVelocity().x / width, time)
        }
    }.semantics {
        horizontalScrollAxisRange = ScrollAxisRange({ view.at }, { count - 1f })
        scrollBy { x, _ -> view.go(view.at.roundToInt() + sign(x).toInt()); true }
        pageLeft { view.go(view.at.roundToInt() - 1); true }
        pageRight { view.go(view.at.roundToInt() + 1); true }
    }
}

/** Holding an empty spot. Apps, folders and swipes take the finger for themselves, so those don't get here. */
@Composable
private fun Modifier.hold(done: () -> Unit): Modifier {
    val touch = LocalHapticFeedback.current
    val now by rememberUpdatedState(done)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val let = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                do {
                    val e = awaitPointerEvent()
                    val moved = e.changes.any { it.isConsumed || (it.position - down.position).getDistance() > viewConfiguration.touchSlop }
                } while (!moved && e.changes.size == 1 && e.changes[0].pressed)
            }
            if (let == null) {
                touch.performHapticFeedback(HapticFeedbackType.LongPress)
                now()
            }
        }
    }.semantics { onLongClick("Phone Kit settings") { now(); true } }
}

/** Milliseconds. */
private const val HOLD = 575L

// ---- Pages ----

@Composable
private fun EmptyPage(places: Places) =
    WallWords("Empty page", 17, 22, 500, Modifier.offset(y = places.y(380)).fillMaxWidth(), TextAlign.Center)

@Composable
private fun LeftPage(act: HomeActivity, view: HomeView, places: Places) {
    if (!view.weatherOn) return EmptyPage(places)
    val report = WeatherBox.report
    val kit = LocalKit.current
    val card = Modifier.offset(20.dp, 108.dp).width(places.width - 40.dp)
    Column(card) {
        if (report != null) key(view.quarter) {
            WeatherCard(
                report, view.clock24,
                Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(kit.field).padding(16.dp, 12.dp, 16.dp, 14.dp),
            )
            // The weather service asks for this in return for its free weather.
            Box(Modifier.fillMaxWidth().height(48.dp).clickable(null, null) { act.openLink("https://open-meteo.com/") }, Alignment.Center) {
                WallWords("Weather data by Open-Meteo.com", 13, 17, 400)
            }
        }
        if (!view.weatherAllowed) PlacePermission()
    }
}

@Composable
private fun MainPage(state: HomeState, desk: Desk, page: DeskPage, view: HomeView, places: Places, start: (HomeApp, Rect) -> Unit) {
    SearchField(view, Modifier.offset(20.dp, 108.dp).size(places.width - 40.dp, 52.dp))
    val query = view.query.trim().lowercase()
    if (query.isNotEmpty()) Found(query, state, places, start) else Items(page, state, desk, view, places, start)
}

/** Everything on one page. */
@Composable
private fun Items(page: DeskPage, state: HomeState, desk: Desk, view: HomeView, places: Places, start: (HomeApp, Rect) -> Unit) {
    val here = desk.on(page.id)
    for (i in here) key(i.what) {
        val at = places.spot(i, places.top(page.kind))
        when {
            i.isFolder -> desk.folder(i.folder)?.let { FolderButton(it, state, view, at, Label.WALL) }
            i.isWidget -> WidgetBox(i.widget, at)
            i.isApp -> state.apps[i.what]?.let { AppButton(it, at, Label.WALL, { state.near(here.map { o -> o.what }) }, start) }
            else -> WeatherItem(desk, view, at)
        }
    }
}

@Composable
private fun WeatherItem(desk: Desk, view: HomeView, modifier: Modifier) {
    val report = WeatherBox.report ?: return
    key(view.quarter) {
        val left = desk.pages.indexOfFirst { it.kind == Kind.LEFT }
        Box(
            modifier.clickable(null, null, left >= 0, role = Role.Button) { view.go(left) }
                .semantics { contentDescription = "Weather, ${report.place}, ${report.current().degrees} degrees" },
            Alignment.Center,
        ) { WeatherNow(report, Modifier.clearAndSetSemantics { }) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchField(view: HomeView, modifier: Modifier) {
    val kit = LocalKit.current
    val text = Color(kit.text)
    // The Back button first closes the keyboard. Then typing is over too.
    val keyboard = WindowInsets.isImeVisible
    LaunchedEffect(keyboard) { if (!keyboard) view.stopTyping() }
    Row(
        modifier.clip(RoundedCornerShape(26.dp)).background(kit.field).padding(horizontal = 18.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Drawing("M10.5 4a6.5 6.5 0 1 0 0 13a6.5 6.5 0 0 0 0-13zM15.3 15.3L20 20", text, 2f, Modifier.size(22.dp))
        BasicTextField(
            view.query, { view.query = it }, Modifier.weight(1f).semantics { contentDescription = "Search apps" },
            singleLine = true,
            textStyle = TextStyle(text, 17.sp, FontWeight.Normal, fontFamily = figtree),
            cursorBrush = SolidColor(Color(kit.accent)),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
            decorationBox = { field -> Box(Modifier.height(52.dp), Alignment.CenterStart) { field() } },
        )
    }
}

/** What the search field finds: installed apps only. */
@Composable
private fun Found(query: String, state: HomeState, places: Places, start: (HomeApp, Rect) -> Unit) {
    val found = remember(query, state.apps) {
        state.apps.values.filter { query in it.app.label.lowercase() }.sortedBy { !it.app.label.lowercase().startsWith(query) }.take(20)
    }
    Column(
        Modifier.offset(12.dp, 188.dp).size(places.width - 24.dp, places.dots - 188.dp).windowInsetsPadding(WindowInsets.ime)
            .verticalScroll(rememberScrollState()),
        Arrangement.spacedBy(24.dp),
    ) {
        found.chunked(Desk.COLUMNS).forEach { row ->
            Row { row.forEach { a -> key(a.app.key) { AppButton(a, Modifier.size(places.column, Places.CELL), Label.WALL, { found.map { it.app } }, start) } } }
        }
    }
}

@Composable
private fun Dots(desk: Desk, view: HomeView, modifier: Modifier) {
    val now by remember { derivedStateOf { view.at.roundToInt() } }
    Row(
        modifier.semantics { contentDescription = "Page ${now + 1} of ${desk.pages.size}" },
        Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) { desk.pages.forEachIndexed { i, p -> PageDot(p.kind == Kind.LEFT, p.id == desk.home, i == now) } }
}

/** A short message above the dock. */
@Composable
private fun Message(text: String, places: Places) {
    if (text.isEmpty()) return
    val kit = LocalKit.current
    Box(Modifier.offset(y = places.dots - 46.dp).fillMaxWidth(), Alignment.Center) {
        Words(
            text, 15, 20, 500,
            Modifier.clip(RoundedCornerShape(24.dp)).background(Color(kit.tile)).padding(20.dp, 12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

// ---- Apps and folders ----

/** How the name under an icon is written: not, on the wallpaper, or on the open folder. */
enum class Label { NONE, WALL, FOLDER }

/** [near] are the apps around it, for the screen that changes icons. Null when holding should do nothing. */
@Composable
fun AppButton(a: HomeApp, modifier: Modifier, label: Label, near: (() -> List<App>)?, start: (HomeApp, Rect) -> Unit) {
    val tile = Color(LocalKit.current.tile)
    val c = LocalContext.current
    val hold = if (near == null) null else changeIcon?.let { change -> { change(c, a.app, near()) } }
    IconButton(a.app.label, modifier, label, { start(a, it) }, hold) { drawIcon(a.icon, tile) }
}

/** An icon that isn't drawn yet is an empty tile. */
fun DrawScope.drawIcon(icon: Kept, tile: Color) {
    val picture = icon.picture
    if (picture != null) drawImage(picture) else drawRoundRect(tile, cornerRadius = CornerRadius(20.dp.toPx()))
}

@Composable
fun IconButton(
    name: String, modifier: Modifier, label: Label, press: (Rect) -> Unit, hold: (() -> Unit)? = null, draw: DrawScope.() -> Unit,
) {
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Column(
        modifier.combinedClickable(null, null, role = Role.Button, onLongClickLabel = hold?.let { "Change icon" }, onLongClick = hold) {
            at[0]?.boundsInWindow()?.let { press(Rect(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt())) }
        }
            .semantics { contentDescription = name },
        Arrangement.spacedBy(8.dp, if (label == Label.NONE) Alignment.CenterVertically else Alignment.Top), Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(HomeState.ICON.dp).onPlaced { at[0] = it }.drawBehind(draw))
        when (label) {
            Label.NONE -> Unit
            Label.WALL -> WallWords(name, 13, 17, 500, Modifier.clearAndSetSemantics { })
            Label.FOLDER -> NameWords(name, Modifier.clearAndSetSemantics { })
        }
    }
}
