package nl.phonekit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The places, from the left. The weather itself makes room for it. [slide] is 1 when it is all there. */
@Composable
fun BoxScope.PlacesMenu(view: WeatherView, wide: Dp, slide: Animatable<Float, AnimationVector1D>) {
    val scope = rememberCoroutineScope()
    val far = with(LocalDensity.current) { wide.toPx() }
    val close = { view.over = Over.NOTHING }
    Box(Modifier.fillMaxSize().clickable(null, null, onClickLabel = "Close", role = Role.Button, onClick = close).semantics { contentDescription = "Close the places" })
    val drag = rememberDraggableState { by -> scope.launch { slide.snapTo((slide.value + by / far).coerceIn(0f, 1f)) } }
    Column(
        Modifier.align(Alignment.TopStart).graphicsLayer { translationX = (slide.value - 1) * far }.width(wide).fillMaxHeight()
            .windowInsetsPadding(WindowInsets.systemBars).padding(top = 9.dp)
            .clip(RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp)).background(Color(0x24FFFFFF))
            .clickable(null, null) { } // A tap next to a button is not one on the weather behind it.
            .draggable(drag, Orientation.Horizontal, onDragStopped = { speed ->
                if (slide.value < .7f || speed < -1000) close() else slide.animateTo(1f, tween(200))
            }),
    ) {
        Row(Modifier.fillMaxWidth().padding(28.dp, 13.dp, 20.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Say("Places", 18f, 600, Modifier.weight(1f).semantics { heading() }, lines = 1)
            Press(GLASS, "Add a place") { view.over = Over.SEARCH }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 28.dp, end = 26.dp, bottom = 16.dp)) {
            val here = WeatherBox.report
            val now = here?.current()
            PlaceRow(here?.place ?: "Where you are", now?.degrees, now?.sky, now?.light != false, view.spot == null, true) { view.show(null) }
            for (s in view.spots) PlaceRow(s.name, s.degrees, s.sky, s.light, view.spot?.id == s.id, false) { view.show(s) }
            val none = view.spots.isEmpty()
            WideButton(if (none) "Add a place" else "Manage locations", Modifier.fillMaxWidth().padding(top = 12.dp)) {
                view.over = if (none) Over.SEARCH else Over.MANAGE
            }
        }
    }
}

@Composable
private fun PlaceRow(name: String, degrees: Int?, sky: Sky?, light: Boolean, chosen: Boolean, here: Boolean, press: () -> Unit) {
    val spoken = name + (if (here) ", where you are" else "") + (if (degrees != null && sky != null) ", $degrees degrees, ${sky.label}" else "")
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button, onClick = press).semantics(true) { contentDescription = spoken }.heightIn(min = 59.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(37.dp).padding(start = 9.dp)) { if (here) Pin(Modifier, shadow = false) }
        Say(name, 14.5f, if (chosen) 600 else 400, Modifier.weight(1f).padding(end = 10.dp), lines = 1)
        if (degrees != null && sky != null) {
            sky.Small(light, 24.dp)
            Say("$degrees°", 15f, 600, Modifier.widthIn(min = 40.dp).padding(start = 6.dp), align = androidx.compose.ui.text.style.TextAlign.End, lines = 1)
        }
    }
}

/** The top of a page over the weather. */
@Composable
private fun Page(title: String, back: () -> Unit, more: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.widthIn(max = 600.dp).fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).union(WindowInsets.ime)),
) {
    Row(Modifier.fillMaxWidth().padding(13.dp, 22.dp, 18.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Press(Marks.BACK, "Back", back)
        if (title.isNotEmpty()) Say(title, 22f, 600, Modifier.weight(1f).padding(start = 12.dp).semantics { heading() })
        more()
    }
    content()
}

/** Finds a place by its name. Only the name that is typed goes to the internet. */
@Composable
fun FindPlace(view: WeatherView) {
    var name by remember { mutableStateOf("") }
    /** Null while there is nothing to show yet. */
    var found by remember { mutableStateOf<List<Found>?>(null) }
    var message by remember { mutableStateOf("Type the name of a town.") }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.requestFocus() }
    LaunchedEffect(name) {
        val ask = name.trim()
        if (ask.length < 2) return@LaunchedEffect Unit.also { found = null; message = "Type the name of a town." }
        delay(400) // Not for every letter.
        found = withContext(Dispatchers.IO) { runCatching { WeatherKept.find(ask) } }
            .onFailure { message = "No internet. Try again later." }.onSuccess { message = "No place with that name." }.getOrNull()?.takeIf { it.isNotEmpty() }
    }
    Page("", { view.over = Over.MENU }, {
        BasicTextField(
            name, { name = it }, Modifier.weight(1f).padding(start = 6.dp).focusRequester(field).semantics { contentDescription = "Name of the place" },
            singleLine = true, textStyle = TextStyle(Color.White, 17.sp, fontFamily = figtree), cursorBrush = SolidColor(Color.White),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
            decorationBox = { text ->
                Box(Modifier.clip(RoundedCornerShape(26.dp)).background(Color(0x33FFFFFF)).padding(horizontal = 20.dp).heightIn(min = 52.dp), Alignment.CenterStart) { text() }
            },
        )
    }) {
        val all = found
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
            if (all == null) Say(message, 15f, 400, Modifier.padding(16.dp, 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, quiet = true)
            else for (f in all) Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button) { view.add(f.spot) }.heightIn(min = 60.dp).padding(16.dp, 8.dp),
                Arrangement.Center,
            ) {
                Say(f.spot.name, 16f, 600)
                if (f.area.isNotEmpty()) Say(f.area, 13f, 400, quiet = true)
            }
        }
    }
}

/** Drag a place to put it higher or lower, or take it off the list. */
@Composable
fun ManagePlaces(view: WeatherView) = Page("Manage locations", { view.over = Over.MENU }, { Press(GLASS, "Add a place") { view.over = Over.SEARCH } }) {
    var held by remember { mutableStateOf<String?>(null) }
    var away by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 10.dp), Arrangement.spacedBy(10.dp)) {
        if (view.spots.isEmpty()) Say("You haven't added any places.", 15f, 400, Modifier.padding(26.dp, 12.dp), quiet = true)
        for (s in view.spots) key(s.id) {
            Row(
                Modifier.zIndex(if (held == s.id) 1f else 0f).graphicsLayer { translationY = if (held == s.id) away else 0f }
                    .fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Color(if (held == s.id) 0x4DFFFFFF else 0x1C00102E)).heightIn(min = 64.dp).padding(8.dp, 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                fun moves() = view.spots.indexOfFirst { it.id == s.id }.let { i ->
                    listOfNotNull(
                        if (i > 0) CustomAccessibilityAction("Move up") { view.move(i, i - 1); true } else null,
                        if (i < view.spots.lastIndex) CustomAccessibilityAction("Move down") { view.move(i, i + 1); true } else null,
                    )
                }
                Box(
                    Modifier.size(48.dp).semantics { contentDescription = "Move ${s.name}"; customActions = moves() }.pointerInput(s.id) {
                        val gap = 10.dp.toPx()
                        val drop = {
                            scope.launch { animate(away, 0f, animationSpec = tween(150)) { v, _ -> away = v }; held = null }
                            Unit
                        }
                        detectVerticalDragGestures({ held = s.id; away = 0f }, drop, drop) { change, by ->
                            change.consume()
                            away += by
                            // Every row is the same height, unless a name takes two lines. Then it only jumps a little.
                            val row = size.height + 16.dp.toPx() + gap
                            val rows = (away / row).roundToInt()
                            val at = view.spots.indexOfFirst { it.id == s.id }
                            val to = (at + rows).coerceIn(view.spots.indices)
                            if (to != at) { view.move(at, to); away -= (to - at) * row }
                        }
                    },
                    Alignment.Center,
                ) { Drawing(Marks.HANDLE, Color(0xCCFFFFFF), 1.9f, Modifier.size(24.dp)) }
                Say(s.name, 16f, 500, Modifier.weight(1f).padding(horizontal = 6.dp))
                Press(Marks.CLOSE, "Remove ${s.name}") { view.remove(s) }
            }
        }
    }
}
