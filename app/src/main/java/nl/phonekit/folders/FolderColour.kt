package nl.phonekit

import android.content.Context
import android.graphics.Color.blue
import android.graphics.Color.green
import android.graphics.Color.red
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import nl.phonekit.FolderStore.madeColours
import kotlin.math.max
import kotlin.math.roundToInt

/** The theme from dark to almost white, for a folder with a colour of its own. */
private fun shades(c: Context, kit: Kit): List<Int> =
    listOf(Shade.DARK, Shade.DEEP, Shade.MEDIUM).map { it.color(c, kit, light = true) } + kit.theme + c.getColor(android.R.color.system_accent1_50)

private infix fun Int.looksLike(other: Int) = (this xor other) and 0xFFFFFF == 0

/** In percent. */
val Int.opaque get() = ((this ushr 24) / 2.55f).roundToInt()

/**
 * What stands above an open folder while you choose its colour: the closed folder, and colours that apply at once.
 * [preview] is what the closed folder shows, also while the colour picker is still open.
 */
@Composable
fun FolderColours(state: HomeState, f: Folder, colour: Int, preview: () -> Int, places: Places, set: (Int) -> Unit, more: () -> Unit, close: () -> Unit) {
    val c = LocalContext.current
    val kit = LocalKit.current
    Box(Modifier.fillMaxSize()) {
        BigFolder(
            f.apps.mapNotNull { state.apps[it]?.app }, preview, 80.dp, Modifier.offset((places.width - 80.dp) / 2, places.y(126)),
            state.minis(f.id)?.picture,
        )
        val side = minOf(24.dp, (places.width - SEVEN) / 2)
        Row(Modifier.offset(side, places.y(262)).width(places.width - side * 2), Arrangement.SpaceBetween) {
            shades(c, kit).forEachIndexed { i, s ->
                // A folder that can hardly be seen would look as if nothing happened.
                ColourButton("Theme shade ${i + 1}", s, colour looksLike s, 26.dp, 3.dp) { set(s.opacity(max(colour.opaque, 30))) }
            }
            MoreColours(28.dp, 2.5.dp, more)
            SmallButton("Close colours", "M6 6l12 12M18 6L6 18", close)
        }
    }
}

@Composable
fun MoreColours(size: Dp, ring: Dp, press: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = press).semantics { contentDescription = "More colours" }, Alignment.Center,
) { Box(Modifier.size(size).rotate(-90f).clip(CircleShape).background(rainbow).border(ring, Color(LocalKit.current.text), CircleShape)) }

private val rainbow = Brush.sweepGradient(
    listOf(0xFFE2574C, 0xFFE0A83C, 0xFF6DB35A, 0xFF3DA7B5, 0xFF4A72CF, 0xFFA55BC2, 0xFFE2574C).map { Color(it) }
)

/**
 * Any colour you like. [now] is what is chosen here, [old] the colour the folder still has. Only the parts that show a
 * change look at [now], so it follows your finger smoothly.
 */
@Composable
fun ColourPicker(shown: Boolean, now: MutableIntState, old: Int, view: HomeView, places: Places, cancel: () -> Unit, done: () -> Unit) {
    val kit = LocalKit.current
    AnimatedVisibility(shown, Modifier.graphicsLayer { alpha = view.grow.value }, fadeIn(tween(150)), fadeOut(tween(150))) {
        // Nothing behind it can be touched.
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .45f)).pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume() } })
        // With everything on the screen set to big there is less room at the sides.
        val width = minOf(372.dp, places.width - 8.dp)
        val top = places.y(226).coerceAtMost(places.height - 640.dp).coerceAtLeast(40.dp)
        Column(
            Modifier.offset((places.width - width) / 2, top).width(width).heightIn(max = places.height - top - 30.dp)
                .clip(RoundedCornerShape(36.dp)).background(Color(kit.screen)).verticalScroll(rememberScrollState()).padding((width - SEVEN) / 2, 18.dp)
                .semantics { paneTitle = "Folder colour" },
            Arrangement.spacedBy(8.dp),
        ) { ColourPanel(now, old, cancel, done) }
    }
}

/** What is in the colour picker, on the home screen and on the Folders page. */
@Composable
fun ColumnScope.ColourPanel(now: MutableIntState, old: Int, cancel: () -> Unit, done: () -> Unit) {
    val c = LocalContext.current
    val kit = LocalKit.current
    val pick = remember(now) { { new: Int -> now.intValue = new.opacity(now.intValue.opaque) } }
    val plain = remember(now) { derivedStateOf { now.intValue.opacity(100) } }
    ColourChoice(plain, pick)
    Opacity(now)
    // With big text the values go on over two lines.
    FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        NewAndOld(now, old)
        Value("Hex") { hex(plain.value) }
        Value("Red") { "${red(plain.value)}" }
        Value("Green") { "${green(plain.value)}" }
        Value("Blue") { "${blue(plain.value)}" }
    }
    RecentColours(plain, pick)
    Row {
        PlainButton("Cancel", kit.text, Modifier.weight(1f), cancel)
        PlainButton("Done", kit.accent, Modifier.weight(1f)) {
            c.keepColour(plain.value)
            done()
        }
    }
}

/** Any colour, from a few rows or from all there are. It is as wide as [SEVEN]. */
@Composable
fun ColourChoice(now: State<Int>, pick: (Int) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    var spectrum by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.padding(bottom = 4.dp).selectableGroup()) {
        Tab("Swatches", !spectrum, Modifier.weight(1f)) { spectrum = false }
        Tab("Spectrum", spectrum, Modifier.weight(1f)) { spectrum = true }
    }
    if (spectrum) Spectrum(now, pick) else Swatches(now, pick)
}

/** The next time it is among the recent ones. */
fun Context.keepColour(colour: Int) {
    madeColours = (listOf(colour) + (madeColours - colour)).take(RECENT)
}

/** Seven buttons next to each other. */
val SEVEN = 336.dp
private const val RECENT = 6
private fun hex(colour: Int) = "#%06X".format(colour and 0xFFFFFF)

/** The colours you made last, and after those white and the theme. */
@Composable
fun RecentColours(now: State<Int>, pick: (Int) -> Unit) {
    val c = LocalContext.current
    val kit = LocalKit.current
    val all = remember(kit) {
        val made = c.madeColours.map { "Recent colour ${hex(it)}" to it }
        val theme = shades(c, kit).mapIndexed { i, s -> "Theme shade ${i + 1}" to s }
        (made + ("White" to android.graphics.Color.WHITE) + theme).distinctBy { it.second }.take(RECENT)
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        all.forEach { (name, colour) -> ColourButton(name, colour, now.value == colour, 36.dp, 1.dp) { pick(colour) } }
    }
}

@Composable
private fun Opacity(now: MutableIntState) = Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
    val percent = now.intValue.opaque
    Slider("Opacity", percent, 0..100, Modifier.weight(1f)) { now.intValue = now.intValue.opacity(it) }
    Words("$percent%", 17, 22, 500, Modifier.widthIn(min = 48.dp), align = TextAlign.End)
}

@Composable
private fun Tab(name: String, on: Boolean, modifier: Modifier, open: () -> Unit) {
    val kit = LocalKit.current
    Box(
        modifier.height(48.dp).clip(CircleShape).background(if (on) Color(kit.control) else Color.Transparent)
            .selectable(on, role = Role.Tab, onClick = open),
        Alignment.Center,
    ) { Words(name, 16, 22, 600, color = Color(if (on) kit.accent else kit.quiet)) }
}

@Composable
fun PlainButton(name: String, colour: Int, modifier: Modifier, press: () -> Unit) = Box(
    modifier.height(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = press), Alignment.Center,
) { Words(name, 17, 22, 600, color = Color(colour)) }

@Composable
private fun Value(name: String, value: () -> String) = Column(Modifier.semantics(mergeDescendants = true) { }, horizontalAlignment = Alignment.CenterHorizontally) {
    Words(name, 13, 17, 500, color = Color(LocalKit.current.quiet))
    Words(value(), 16, 21, 500)
}

/** The new colour next to the old one, on squares that show through when a colour is see-through. */
@Composable
private fun NewAndOld(now: State<Int>, old: Int) = Canvas(
    Modifier.size(64.dp, 40.dp).clip(RoundedCornerShape(14.dp)).semantics { contentDescription = "New and old colour" }
) {
    val square = 7.dp.toPx()
    drawRect(Color(0xFFC8C8C8))
    for (y in 0..5) for (x in 0..9) if ((x + y) % 2 == 1) drawRect(Color(0xFF929292), Offset(x * square, y * square), Size(square, square))
    val half = Size(size.width / 2, size.height)
    drawRect(Color(now.value), Offset.Zero, half)
    drawRect(Color(old), Offset(half.width, 0f), half)
}

/** Greys and six colours, each from light to dark. */
private val swatches: List<List<Pair<String, Int>>> = run {
    val hues = listOf("Red" to 2, "Orange" to 30, "Green" to 140, "Turquoise" to 180, "Blue" to 212, "Purple" to 272)
    val greys = listOf(100, 80, 62, 44, 26, 6)
    listOf(86, 73, 60, 47, 34, 20).mapIndexed { row, light ->
        listOf((if (row == 0) "White" else "Grey $row") to hsl(0f, 0f, greys[row] / 100f)) +
            hues.map { (name, hue) -> "$name ${row + 1}" to hsl(hue.toFloat(), .68f, light / 100f) }
    }
}

private fun hsl(hue: Float, colourful: Float, light: Float) = ColorUtils.HSLToColor(floatArrayOf(hue, colourful, light))

@Composable
private fun Swatches(now: State<Int>, pick: (Int) -> Unit) = Column(Modifier.clip(RoundedCornerShape(16.dp)).selectableGroup()) {
    swatches.forEach { row ->
        Row {
            row.forEach { (name, colour) ->
                val on = now.value == colour
                val edge = if (red(colour) + green(colour) + blue(colour) > 380) Color(0xFF1F1F1F) else Color.White
                Box(
                    Modifier.size(48.dp).background(Color(colour)).then(if (on) Modifier.border(3.dp, edge) else Modifier)
                        .selectable(on, role = Role.RadioButton) { pick(colour) }.semantics { contentDescription = name }
                )
            }
        }
    }
}

/** All colours: sideways another colour, up is lighter and down is darker. */
@Composable
private fun Spectrum(now: State<Int>, pick: (Int) -> Unit) {
    // White and black don't say which colour you came from, so the place itself is remembered as well.
    var last by remember { mutableStateOf(Offset.Zero) }
    val spot by remember { derivedStateOf { if (now.value == colourAt(last)) last else spotOf(now.value) } }
    val send by rememberUpdatedState { to: Offset ->
        last = Offset(to.x.coerceIn(0f, 1f), to.y.coerceIn(0f, 1f))
        pick(colourAt(last))
    }
    Box(
        Modifier.fillMaxWidth().height(288.dp)
            .drawBehind {
                val round = CornerRadius(16.dp.toPx())
                drawRoundRect(allHues, cornerRadius = round)
                drawRoundRect(lightToDark, cornerRadius = round)
            }
            .semantics {
                contentDescription = "Spectrum"
                stateDescription = hex(now.value)
                progressBarRangeInfo = ProgressBarRangeInfo(spot.x, 0f..1f)
                setProgress { send(Offset(it, spot.y)); true }
                customActions = listOf(
                    CustomAccessibilityAction("Lighter") { send(spot.copy(y = spot.y - .1f)); true },
                    CustomAccessibilityAction("Darker") { send(spot.copy(y = spot.y + .1f)); true },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    send(Offset(down.position.x / size.width, down.position.y / size.height))
                    drag(down.id) {
                        it.consume()
                        send(Offset(it.position.x / size.width, it.position.y / size.height))
                    }
                }
            }
    ) {
        Box(
            Modifier.graphicsLayer {
                translationX = spot.x * SEVEN.toPx() - 12.dp.toPx()
                translationY = spot.y * 288.dp.toPx() - 12.dp.toPx()
            }.size(24.dp).shadow(3.dp, CircleShape).drawBehind { drawCircle(Color(now.value)) }.border(3.dp, Color.White, CircleShape)
        )
    }
}

private val allHues = Brush.horizontalGradient(listOf(0xFFFF0000, 0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF, 0xFF0000FF, 0xFFFF00FF, 0xFFFF0000).map { Color(it) })
private val lightToDark = Brush.verticalGradient(
    0f to Color.White, .5f to Color.White.copy(alpha = 0f), .5f to Color.Black.copy(alpha = 0f), 1f to Color.Black,
)

private fun colourAt(spot: Offset) = hsl((spot.x * 360).coerceAtMost(359f), 1f, 1 - spot.y)
private fun spotOf(colour: Int): Offset {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(colour.opacity(100), hsl)
    return Offset(hsl[0] / 360, 1 - hsl[2])
}
