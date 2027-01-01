package nl.phonekit

import android.graphics.Rect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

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

    /** Where the first row of a page is. */
    val top = y(92)

    /** The card of an open folder. */
    val folder = DpRect(20.dp, y(326), width - 20.dp, height - 89.dp)

    fun still(i: Item, top: Dp) = Modifier.offset(12.dp + column * i.x, top + row * i.y).size(size(i))
    private fun size(i: Item) = DpSize(column * i.w, high(i))

    /** An app or folder takes some more, for the second line of its name. */
    fun high(i: Item): Dp = when {
        i.page == Desk.DOCK -> 64.dp
        i.isApp || i.isFolder -> NAMED.coerceIn(CELL, row.coerceAtLeast(CELL))
        else -> CELL + row * (i.h - 1)
    }

    /** With big letters, or on a low screen, more lines would end up on the next row. */
    fun label(text: Float) = when {
        65.dp + 45.dp * text <= row -> Label.WALL
        65.dp + 34.dp * text <= row -> Label.TWO
        else -> Label.ONE
    }

    /** The same, but it slides when the place changes, for example to make room. */
    @Composable
    fun spot(i: Item, top: Dp): Modifier {
        val to = with(LocalDensity.current) { IntOffset((12.dp + column * i.x).roundToPx(), (top + row * i.y).roundToPx()) }
        val now = animateIntOffsetAsState(to, spring(stiffness = 700f), label = "place")
        return Modifier.offset { now.value }.size(size(i))
    }

    companion object {
        val CELL = 88.dp
        private val NAMED = 102.dp
    }
}

@Composable
fun HomeScreen(act: HomeActivity, state: HomeState, view: HomeView, hand: HomeHand) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val desk = state.shown ?: return
    val window = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val places = remember(window, density) { with(density) { Places(window.width.toDp(), window.height.toDp()) } }
    SideEffect {
        view.scope = scope
        view.stopTyping = {
            focus.clearFocus()
            keyboard?.hide()
        }
        hand.places = places
        hand.density = density
    }
    val start = { a: HomeApp, from: Rect -> runCatching { Apps.start(act, a.app, from) }; Unit }
    val icons = AppIcons.version(act)
    LaunchedEffect(icons) { state.check() }
    // Not while Undo can still bring one back.
    LaunchedEffect(view.message) {
        if (view.message != null) return@LaunchedEffect
        Widgets.keepOnly(act, state.desk?.items.orEmpty().filter { it.isWidget }.map { it.widget }.toSet())
        state.tidy()
    }
    val small = remember { Animatable(0f) }
    LaunchedEffect(view.editing) { small.animateTo(if (view.editing) 1f else 0f, tween(220)) }

    CompositionLocalProvider(LocalHand provides hand) { Box(Modifier.fillMaxSize().touches(view, hand, desk.pages.size)) {
        BlurredWallpaper(view) // First: it wipes whatever is drawn before it.
        Box(Modifier.fillMaxSize().graphicsLayer {
            alpha = (1f - maxOf(view.grow.value, view.all.value, small.value, view.bigger.value))
            scaleX = 1f - .2f * small.value
            scaleY = scaleX
            translationX = view.discover.over * size.width
        }) {
            desk.pages.forEachIndexed { i, page ->
                key(page.id) {
                    Box(
                        Modifier.fillMaxSize().graphicsLayer {
                            val away = i - view.at
                            translationX = away * size.width
                            alpha = if (abs(away) < 1f) 1f else 0f
                        }
                    ) { Items(page.id, places.top, act, state, desk, view, places, hand, start) }
                }
            }
            Dots(desk, view, Modifier.offset(y = places.dots).fillMaxWidth().height(16.dp))
            Items(Desk.DOCK, places.dock, act, state, desk, view, places, hand, start)
        }
        val folder = view.folder?.let(desk::folder)
        if (folder != null) CompositionLocalProvider(LocalMarks provides hand.inFolder) { OpenFolder(state, desk, folder, view, places, start) }
        AllApps(state, view, hand, places, start)
        if (view.editing) Box(if (view.picking != null) Modifier.clearAndSetSemantics { } else Modifier) { PageCards(act, state, view, places) }
        if (view.picking == Pick.APPS) AppPicker(state, view) { view.picking = null }
        if (view.picking == Pick.FAVOURITES) FavouritePicker(state, view) { view.picking = null }
        if (view.picking == Pick.WIDGETS) {
            fun put(i: Item) {
                view.picking = null
                view.doneEditing()
                hand.add(i)
            }
            fun put(own: Own) = if (own == Own.PICTURE) act.choosePicture { put(own.item(picture = it)) } else put(own.item())
            WidgetPicker(act, places, { view.picking = null }, ::put) { id, w, h -> put(Item("@$id", "", 0, 0, w, h)) }
        }
        Sizing(state, hand, view, places)
        Tinting(state, hand, places)
        Dragged(act, state, desk, view, places, hand)
        HoldMenu(hand, places)
        view.big?.let { b -> state.desk?.item(b.id)?.let { BigPicture(it, b.from, state, view, hand) } }
        view.message?.let { Message(it, places) }
    } }
}

val LocalHand = staticCompositionLocalOf<HomeHand> { error("no home screen") }

// ---- Pages ----

/** Everything on one page, or in the dock. */
@Composable
private fun Items(
    page: String, top: Dp, act: HomeActivity, state: HomeState, desk: Desk, view: HomeView, places: Places, hand: HomeHand, start: (HomeApp, Rect) -> Unit,
) {
    val label = if (page == Desk.DOCK) Label.NONE else places.label(LocalDensity.current.fontScale)
    val back = LocalContext.current.let { Color(FolderStore.load(it).colour(it, LocalKit.current)) }
    hand.spot?.takeIf { it.page == page }?.let { Landing(it, places, top) }
    for (i in desk.on(page)) key(i.id) {
        val held = hand.held?.item?.id == i.id
        val onto = hand.onto == i.id
        val at = places.spot(i, top).graphicsLayer { alpha = if (held) 0f else 1f }.drawBehind {
            // Letting go here makes a folder, or puts it in this one.
            if (!onto) return@drawBehind
            val icon = HomeState.ICON.dp.toPx()
            val edge = 9.dp.toPx()
            val y = if (page == Desk.DOCK) (size.height - icon) / 2 else 0f
            drawRoundRect(back, Offset((size.width - icon) / 2 - edge, y - edge), Size(icon + 2 * edge, icon + 2 * edge), CornerRadius(27.dp.toPx()))
        }
        when {
            i.isFolder -> desk.folder(i.folder)?.let { FolderButton(it, state, view, at, label, i.id) }
            i.isWidget -> WidgetBox(i.widget, at)
            i.isApp -> state.apps[i.what]?.let { AppButton(it, at, label, i.id, start) }
            else -> OwnWidget(i, act, state, view, places, at, live = true)
        }
    }
}

/** A page to look at, on its small card. */
@Composable
fun StillPage(page: DeskPage, act: HomeActivity, state: HomeState, desk: Desk, view: HomeView, places: Places) {
    val label = places.label(LocalDensity.current.fontScale)
    for (i in desk.on(page.id)) {
        val at = places.still(i, places.top)
        when {
            i.isFolder -> desk.folder(i.folder)?.let { FolderButton(it, state, view, at, label) }
            i.isWidget -> Widgets.picture(i.widget)?.let { Image(it, null, at) }
            i.isApp -> state.apps[i.what]?.let { AppButton(it, at, label) { _, _ -> } }
            else -> OwnWidget(i, act, state, view, places, at)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchField(view: HomeView, modifier: Modifier, focus: FocusRequester) {
    val kit = LocalKit.current
    val text = Color(kit.text)
    // The Back button first closes the keyboard. Then typing is over too.
    val keyboard = WindowInsets.isImeVisible
    LaunchedEffect(keyboard) { if (!keyboard) view.stopTyping() }
    Row(
        modifier.clip(RoundedCornerShape(26.dp)).background(kit.field).padding(horizontal = 18.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Drawing(GLASS, text, 2f, Modifier.size(22.dp))
        BasicTextField(
            view.query, { view.query = it }, Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = "Search apps" },
            singleLine = true,
            textStyle = TextStyle(text, 17.sp, FontWeight.Normal, fontFamily = figtree),
            cursorBrush = SolidColor(Color(kit.accent)),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
            decorationBox = { field -> Box(Modifier.height(52.dp), Alignment.CenterStart) { field() } },
        )
    }
}

@Composable
private fun Dots(desk: Desk, view: HomeView, modifier: Modifier) {
    val now by remember { derivedStateOf { view.at.roundToInt() } }
    PageDots(desk, modifier.semantics { contentDescription = "Page ${now + 1} of ${desk.pages.size}" }, lead = view.discover.on) { view.at - view.discover.over }
}

/** A short message above the dock. */
@Composable
private fun Message(m: HomeView.Message, places: Places) {
    val kit = LocalKit.current
    Box(Modifier.offset(y = places.dots - 60.dp).fillMaxWidth(), Alignment.Center) {
        Row(
            Modifier.clip(RoundedCornerShape(24.dp)).background(Color(kit.tile)).semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Words(m.text, 15, 20, 500, Modifier.padding(20.dp, 14.dp))
            if (m.undo != null) Box(Modifier.height(48.dp).clickable(role = Role.Button, onClick = m.undo).padding(start = 8.dp, end = 20.dp), Alignment.Center) {
                Words("Undo", 15, 20, 600, color = Color(kit.accent))
            }
        }
    }
}

// ---- Apps and folders ----

/** How the name under an icon is written: not, on the wallpaper, or on the open folder. And on how many [lines] at most. */
enum class Label(val lines: Int) { NONE(0), WALL(3), TWO(2), ONE(1), FOLDER(3) }

@Composable
fun AppButton(a: HomeApp, modifier: Modifier, label: Label, id: String = a.app.key, start: (HomeApp, Rect) -> Unit) {
    val tile = Color(LocalKit.current.tile)
    IconButton(id, a.app.label, modifier, label, { start(a, it) }) { drawIcon(a.icon, tile) }
}

/** An icon that isn't drawn yet is an empty tile. */
fun DrawScope.drawIcon(icon: Kept, tile: Color) {
    val picture = icon.picture
    if (picture != null) drawImage(picture) else drawRoundRect(tile, cornerRadius = CornerRadius(20.dp.toPx()))
}

@Composable
fun IconButton(id: String, name: String, modifier: Modifier, label: Label, press: (Rect) -> Unit, draw: DrawScope.() -> Unit) {
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val hand = LocalHand.current
    val marks = LocalMarks.current
    if (marks != null) DisposableEffect(id) { onDispose { marks.remove(id) } }
    Column(
        modifier.onPlaced { marks?.put(id, it) }.clickable(null, null, role = Role.Button) {
            at[0]?.boundsInWindow()?.let { press(Rect(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt())) }
        }.semantics {
            contentDescription = name
            onLongClick("Options") { hand.options(id); true }
        },
        Arrangement.spacedBy(8.dp, if (label == Label.NONE) Alignment.CenterVertically else Alignment.Top), Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(HomeState.ICON.dp).onPlaced { at[0] = it }.drawBehind(draw))
        when (label) {
            Label.NONE -> Unit
            Label.FOLDER -> NameWords(name)
            else -> IconName(name, wallStyle(13, 17, 500, TextAlign.Center), label.lines)
        }
    }
}
