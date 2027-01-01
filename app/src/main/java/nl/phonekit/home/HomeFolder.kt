package nl.phonekit

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.view.RoundedRectBlurRegion
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun FolderButton(f: Folder, state: HomeState, view: HomeView, modifier: Modifier, label: Label, id: String = "") {
    val draw = folderDrawing(f, state)
    IconButton(id, f.name, modifier, label, { view.openFolder(f.id, Offset(it.exactCenterX(), it.exactCenterY())) }, draw)
}

/** Only the picture of a closed folder. */
@Composable
fun FolderPicture(f: Folder, state: HomeState, modifier: Modifier) = Box(modifier.drawBehind(folderDrawing(f, state)))

@Composable
private fun folderDrawing(f: Folder, state: HomeState): DrawScope.() -> Unit {
    val colour = colourOf(f)
    val round = FolderStore.load(LocalContext.current).round
    return { drawFolder(colour, round, state.minis(f.id)?.picture) }
}

/** Its own colour, or the one from the Folders page. */
@Composable
private fun colourOf(f: Folder): Int {
    val c = LocalContext.current
    return f.colour ?: FolderStore.load(c).colour(c, LocalKit.current)
}

/** A closed folder. [round] is its corners in percent, [icons] the small icons in it. */
fun DrawScope.drawFolder(colour: Int, round: Int, icons: ImageBitmap?) {
    drawRoundRect(Color(colour), cornerRadius = CornerRadius(size.width * round / 100))
    icons?.let { drawImage(it, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt())) }
}

/** An example of a closed folder, bigger than on the home screen. [first] is shown until its own small icons are ready. */
@Composable
fun BigFolder(inside: List<App>, colour: () -> Int, width: Dp, modifier: Modifier, first: ImageBitmap? = null) {
    val c = LocalContext.current
    val kit = LocalKit.current
    val look = FolderStore.load(c)
    val size = with(LocalDensity.current) { width.roundToPx() }
    val icons by produceState(first, inside, look.grid, size) {
        value = withContext(Dispatchers.Default) { look.draw(c, inside, size, kit)?.asImageBitmap() }
    }
    Canvas(modifier.size(width)) { drawFolder(colour(), look.round, icons) }
}

/** An open folder. It grows out of the small folder, over the blurred wallpaper. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OpenFolder(state: HomeState, desk: Desk, f: Folder, view: HomeView, places: Places, start: (HomeApp, Rect) -> Unit) {
    val kit = LocalKit.current
    val left = places.folder.left
    val top = places.folder.top
    val width = places.folder.width
    val height = places.folder.height
    val density = LocalDensity.current
    val from = remember(f.id, places) {
        with(density) { TransformOrigin((view.origin.x - left.toPx()) / width.toPx(), (view.origin.y - top.toPx()) / height.toPx()) }
    }
    LaunchedEffect(f.id) { view.growFolder() }
    DisposableEffect(f.id) { onDispose { view.painting = false } }

    val change = { how: (Folder) -> Folder ->
        state.desk?.let { d -> state.change(d.copy(folders = d.folders.map { if (it.id == f.id) how(it) else it })) }
        Unit
    }
    val colour = colourOf(f)
    /** Choosing a colour, from the row above the folder. */
    var colours by remember(f.id) { mutableStateOf(false) }
    /** What is chosen in the colour picker. The folder only gets it when that is closed with Done. */
    val draft = remember(f.id) { mutableIntStateOf(colour) }
    BackHandler(colours) { colours = false }
    BackHandler(view.painting) { view.painting = false }

    // TalkBack can't go to what is behind the colour picker.
    val under = if (view.painting) Modifier.clearAndSetSemantics { } else Modifier
    val keyboard = WindowInsets.isImeVisible
    Box(
        under.fillMaxSize().drawBehind { drawRect(kit.veil, alpha = view.grow.value) }
            .clickable(null, null, role = Role.Button) { if (keyboard) view.stopTyping() else view.closeFolder() }.semantics { contentDescription = "Close folder" }
    )
    Crossfade(colours, under.fillMaxSize().graphicsLayer { alpha = view.grow.value }, tween(150), "top") { choosing ->
        if (choosing) FolderColours(
            state, f, colour, { if (view.painting) draft.intValue else colour }, places,
            set = { new -> change { it.copy(colour = new) } },
            more = { draft.intValue = colour; view.painting = true },
            close = { colours = false },
        ) else Box(Modifier.fillMaxSize()) {
            FolderName(f.name, Modifier.offset(left, places.y(143)).width(width)) { new -> change { it.copy(name = new) } }
            Row(Modifier.offset(y = places.y(262)).fillMaxWidth().padding(end = 20.dp), Arrangement.spacedBy(4.dp, Alignment.End)) {
                if (view.adding) SmallButton("Done adding", "M5 12.5l4.5 4.5L19 7.5") { view.adding = false }
                else {
                    SmallButton("Add apps", "M12 4.5v15M4.5 12h15") { view.stopTyping(); view.adding = true }
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { view.stopTyping(); colours = true }
                            .semantics { contentDescription = "Folder colour" },
                        Alignment.Center,
                    ) { Box(Modifier.size(26.dp).background(Color(colour), CircleShape).border(1.dp, Color(kit.border), CircleShape)) }
                }
            }
        }
    }
    val shown = if (!view.adding) f.apps.mapNotNull(state.apps::get) else remember(f, state.apps) {
        val inside = f.apps.toSet()
        state.apps.values.filter { it.app.key !in inside }
    }
    LazyVerticalGrid(
        GridCells.Fixed(4),
        under.offset(left, top).size(width, height).graphicsLayer {
            transformOrigin = from
            val g = view.grow.value
            scaleX = .18f + .82f * g
            scaleY = scaleX
            alpha = g
        }.clip(RoundedCornerShape(36.dp)).background(kit.folder),
        contentPadding = PaddingValues(14.dp, 32.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        items(shown, key = { it.app.key }) { a ->
            AppButton(a, Modifier.fillMaxWidth().heightIn(min = Places.CELL), Label.FOLDER) { app, at ->
                if (view.adding) {
                    state.change(desk.intoFolder(app.app.key, f.id))
                    view.say("${app.app.label} added")
                } else start(app, at)
            }
        }
    }
    ColourPicker(
        view.painting, draft, colour, view, places, { view.painting = false },
        done = {
            change { it.copy(colour = draft.intValue) }
            view.painting = false
        },
    )
}

/** The name above an open folder. A tap on it lets you type another one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FolderName(name: String, modifier: Modifier, rename: (String) -> Unit) {
    val kit = LocalKit.current
    val accent = Color(kit.accent)
    val focus = LocalFocusManager.current
    var text by remember(name) { mutableStateOf(name) }
    var typing by remember { mutableStateOf(false) }
    val done by rememberUpdatedState {
        typing = false
        text = text.trim().ifEmpty { "Folder" }
        if (text != name) rename(text)
    }
    DisposableEffect(Unit) { onDispose { if (typing) done() } }
    // The Back button closes the keyboard. Then typing is over too.
    val keyboard = WindowInsets.isImeVisible
    LaunchedEffect(keyboard) { if (!keyboard && typing) focus.clearFocus() }
    Box(modifier, Alignment.TopCenter) {
        CompositionLocalProvider(LocalTextSelectionColors provides TextSelectionColors(accent, accent.copy(alpha = .4f))) {
            BasicTextField(
                // A real keyboard has no Done, but Enter.
                text, { if (it.replace("\n", "") == text) focus.clearFocus() else text = it.replace("\n", " ") },
                Modifier.width(IntrinsicSize.Max).onFocusChanged { if (it.isFocused) typing = true else if (typing) done() }.semantics { heading() },
                textStyle = TextStyle(Color(kit.text), 34.sp, FontWeight(400), fontFamily = figtree, lineHeight = 42.sp, textAlign = TextAlign.Center),
                cursorBrush = SolidColor(accent),
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions { focus.clearFocus() },
                maxLines = 2,
                decorationBox = { field -> Box(Modifier.sizeIn(96.dp, 48.dp).padding(horizontal = 16.dp), Alignment.Center) { field() } },
            )
        }
    }
}

@Composable
fun SmallButton(name: String, drawing: String, press: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = press).semantics { contentDescription = name },
    Alignment.Center,
) { Drawing(drawing, Color(LocalKit.current.text), 2f, Modifier.size(26.dp)) }

/**
 * Lets Android blur the wallpaper while a folder, a picture or the list of apps is open. The app itself never sees the wallpaper. Android only
 * does this again when something on the screen changes, so an open folder that doesn't move costs nothing.
 */
@Composable
fun BlurredWallpaper(view: HomeView) = AndroidView({ BlurView(it) }, Modifier.fillMaxSize()) { it.show(maxOf(view.grow.value, view.all.value, view.bigger.value)) }

@SuppressLint("ViewConstructor")
private class BlurView(c: Context) : SurfaceView(c) {
    private var strength = 0f

    init {
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setCompositionOrder(-1)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun show(strength: Float) {
        if (strength == this.strength) return
        this.strength = strength
        HomeFront.blurred = strength > 0f
        val all = RectF(0f, 0f, width.toFloat(), height.toFloat())
        setBlurRegions(if (strength == 0f) emptyList() else listOf(RoundedRectBlurRegion(all, FloatArray(8), strength, RADIUS)))
    }

    private companion object {
        const val RADIUS = 70f
    }
}
