package nl.phonekit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Size
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.phonekit.HomeState.Companion.px

/** What a picture widget shows. [size] is what [picture] was read for. */
class Shot {
    var picture by mutableStateOf<ImageBitmap?>(null)
    /** Only its colours, so nobody can see what it is. */
    var veil: ImageBitmap? = null
    /** How many times as wide as it is high. */
    var ratio = 1f
    /** Its file is gone or can't be read. */
    var broken by mutableStateOf(false)
    var size: Size? = null
}

/**
 * The pictures in the picture widgets. Each widget has a small copy of its own, so the photo itself is never needed
 * again. In memory there is only one as big as the widget is now. It stays there, so nothing is read
 * while you swipe. Call everything here on the main thread.
 */
class HomePictures(private val c: Context, private val scope: CoroutineScope) {
    private val folder = File(c.filesDir, "pictures")
    private val shots = mutableStateMapOf<String, Shot>()
    private var reading: Job? = null

    /** Copies that are not on the home screen yet. */
    private val fresh = HashSet<String>()

    operator fun get(name: String): Shot? = shots[name]

    /** Reads whatever is not read yet or has another size now. The main page goes first. */
    fun read(d: Desk) {
        reading?.cancel()
        val places = Widgets.places(c)
        val todo = d.items.filter { it.picture != null }.sortedBy { it.page != d.home }.mapNotNull { i ->
            val size = Size(c.px(Widgets.width(places, i.w).value), c.px(Widgets.height(places, i.h).value))
            val shot = shots.getOrPut(i.picture!!) { Shot() }
            Triple(i.picture!!, shot, size).takeIf { shot.size != size }
        }
        if (todo.isEmpty()) return
        // One by one, so there is never more than one big picture in memory.
        reading = scope.launch {
            for ((name, shot, size) in todo) {
                val now = withContext(Dispatchers.IO) { open(File(folder, name), size) }
                now?.let { shot.ratio = it.ratio }
                shot.veil = now?.veil?.asImageBitmap()
                shot.picture = now?.picture?.asImageBitmap()
                shot.broken = now == null
                shot.size = size
            }
        }
    }

    /** Makes a copy of a picture. [use] gets its name and has to put it on the home screen. False when it can't be read. */
    suspend fun take(from: Uri, use: (String) -> Unit): Boolean {
        val name = Desk.newId("p")
        fresh += name
        try {
            if (!withContext(Dispatchers.IO) { copy(from, File(folder, name)) }) return false
            use(name)
            return true
        } finally {
            fresh -= name
        }
    }

    /** Deletes every picture that isn't on the home screen any more. */
    fun tidy(used: () -> Set<String>) {
        val before = used()
        scope.launch {
            val there = withContext(Dispatchers.IO) { folder.list().orEmpty() }
            // Something can have been added in the meantime.
            val gone = there.toSet() + shots.keys - before - used() - fresh
            shots -= gone
            withContext(Dispatchers.IO) { for (name in gone) File(folder, name).delete() }
        }
    }

    /**
     * Slow. As big as the biggest widget on this screen needs, and not more. Android turns photos upright by itself.
     * A panorama would still be very big then, so there is a limit.
     */
    private fun copy(from: Uri, to: File): Boolean = runCatching {
        val places = Widgets.places(c)
        val wide = c.px(Widgets.width(places, Desk.COLUMNS).value).toFloat()
        val high = c.px(Widgets.height(places, Desk.ROWS).value).toFloat()
        val picture = ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, from)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            val w = info.size.width.toFloat()
            val h = info.size.height.toFloat()
            val by = min(max(wide / w, high / h), sqrt(MOST * wide * high / w / h))
            if (by < 1) d.setTargetSize(max(1, (w * by).roundToInt()), max(1, (h * by).roundToInt()))
        }
        folder.mkdirs()
        to.outputStream().use {
            check(picture.compress(Bitmap.CompressFormat.WEBP_LOSSY, 90, it))
            it.fd.sync() // It has to be safe before the home screen counts on it.
        }
        picture.recycle()
    }.onFailure { to.delete() }.isSuccess

    private class Opened(val picture: Bitmap, val veil: Bitmap, val ratio: Float)

    /** Slow. The whole picture, as big as it can be within [size]. A small picture isn't made bigger here. */
    private fun open(f: File, size: Size): Opened? = runCatching {
        var ratio = 1f
        val picture = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, info, _ ->
            val w = info.size.width.toFloat()
            val h = info.size.height.toFloat()
            ratio = w / h
            val by = min(1f, min(size.width / w, size.height / h))
            d.setTargetSize(max(1, (w * by).roundToInt()), max(1, (h * by).roundToInt()))
        }
        Opened(picture, veil(picture), ratio)
    }.getOrNull()

    /** Halved until there is hardly anything left, so it can't be read any more. And then big and soft again. */
    private fun veil(p: Bitmap): Bitmap {
        var b = p.copy(Bitmap.Config.ARGB_8888, false)
        while (max(b.width, b.height) > 6) b = Bitmap.createScaledBitmap(b, (b.width + 1) / 2, (b.height + 1) / 2, true)
        repeat(4) { b = Bitmap.createScaledBitmap(b, b.width * 2, b.height * 2, true) }
        return b
    }

    /** Everything there is of a picture, to look at it closely. */
    suspend fun whole(name: String): ImageBitmap? = withContext(Dispatchers.IO) {
        runCatching { ImageDecoder.decodeBitmap(ImageDecoder.createSource(File(folder, name))).asImageBitmap() }.getOrNull()
    }

    private companion object {
        /** How many times the biggest widget a picture may be, in points. Enough for any photo and for a wide screenshot. */
        const val MOST = 3f
    }
}

/**
 * A picture you chose, always the whole picture. A tap opens it. Without a picture, a tap lets you choose one. [live] is
 * false when it is only there to look at.
 */
@Composable
fun PictureWidget(i: Item, shot: Shot?, modifier: Modifier, live: Boolean) {
    val kit = LocalKit.current
    val hand = LocalHand.current
    val picture = if (shot?.picture == null) null else if (i.hidden) shot.veil else shot.picture
    if (shot != null && picture != null) {
        val here = remember { arrayOf(Rect.Zero) }
        val tap = if (live) Modifier.clickable(null, null, onClickLabel = "Open", role = Role.Button) { hand.enlarge(i.id, here[0]) } else Modifier
        return Box(modifier, Alignment.Center) {
            BoxWithConstraints(
                Modifier.aspectRatio(shot.ratio).onGloballyPositioned { here[0] = it.boundsInRoot() }.clip(CORNERS).then(tap)
                    .semantics { contentDescription = if (i.hidden) "Blurred picture" else "Picture" },
                Alignment.Center,
            ) {
                Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                if (i.hidden) Spoiler(maxWidth, maxHeight)
            }
        }
    }
    // One column is as wide as an app icon, so it gets the same corners.
    val at = modifier.clip(RoundedCornerShape(if (i.w == 1) 20.dp else 28.dp))
    val empty = shot?.broken == true
    val tap = if (empty && live) Modifier.clickable(role = Role.Button) { hand.changePicture(i.id) } else Modifier
    Box(at.background(kit.field).then(tap).semantics { contentDescription = if (empty) "Choose a picture" else "Picture" }, Alignment.Center) {
        if (empty) Drawing("M12 5v14M5 12h14", Color(kit.text), 2f, Modifier.size(30.dp))
    }
}

/** In percent of the shortest side, so the corners hide next to nothing. */
private const val ROUNDED = 9
private val CORNERS = RoundedCornerShape(ROUNDED)

/** On a blurred picture. A small one only has room for the eye. */
@Composable
private fun Spoiler(wide: Dp, high: Dp) {
    val text = LocalDensity.current.fontScale
    if (wide >= 92.dp * text && high >= 40.dp * text) Box(Modifier.clip(CircleShape).background(PILL).padding(horizontal = 12.dp, vertical = 6.dp)) {
        Words("SPOILER", 13, 17, 700, color = Color.White)
    } else Box(Modifier.size(36.dp).clip(CircleShape).background(PILL), Alignment.Center) { Drawing(HomeHand.EYE_OFF, Color.White, 2f, Modifier.size(20.dp)) }
}

private val PILL = Color(0xD1201C19)

/**
 * One picture on the whole screen, over the blurred wallpaper, with its buttons under it. A tap next to it closes it. A double tap or two fingers
 * make it bigger.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BigPicture(i: Item, from: Rect, state: HomeState, view: HomeView, hand: HomeHand) {
    val name = i.picture ?: return
    val shot = state.pictures[name] ?: return
    val whole by produceState<ImageBitmap?>(null, name) { value = state.pictures.whole(name) }
    val clear by animateFloatAsState(if (whole == null) 0f else 1f, tween(160))
    val scope = rememberCoroutineScope()
    var zooming by remember { mutableStateOf<Job?>(null) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var moved by remember { mutableStateOf(Offset.Zero) }
    // It opens as it was on the page, also when you change that here.
    val first = remember { if (i.hidden) shot.veil else shot.picture }
    val dark = LocalKit.current.dark
    val c = LocalContext.current
    val haze = remember(dark) { Color(GoogleLook.haze(c, dark)) }
    // Below the picture is room for the buttons, and with big letters for two rows of them.
    val below = if (LocalDensity.current.fontScale > 1.15f) 200.dp else 145.dp
    BoxWithConstraints(
        Modifier.fillMaxSize().drawBehind { drawRect(haze, alpha = view.bigger.value) }
            .clickable(null, null, onClickLabel = "Close", role = Role.Button) { view.closeBig() }.semantics { paneTitle = "Picture" },
        Alignment.Center,
    ) {
        val wide = min((maxWidth - 32.dp) / 1.dp, (maxHeight - below * 2) * shot.ratio / 1.dp).dp
        val high = wide / shot.ratio
        val screen = Size(constraints.maxWidth, constraints.maxHeight)
        val size = with(LocalDensity.current) { androidx.compose.ui.geometry.Size(wide.toPx(), high.toPx()) }
        // No further than its edge.
        fun within(to: Offset, zoom: Float): Offset {
            val x = max(0f, (size.width * zoom - screen.width) / 2)
            val y = max(0f, (size.height * zoom - screen.height) / 2)
            return Offset(to.x.coerceIn(-x, x), to.y.coerceIn(-y, y))
        }
        fun zoomTo(new: Float, to: Offset) {
            val old = zoom
            val start = moved
            val end = within(to, new)
            zooming?.cancel()
            zooming = scope.launch {
                animate(0f, 1f, animationSpec = tween(260, easing = CubicBezierEasing(.2f, .8f, .2f, 1f))) { part, _ ->
                    zoom = old + (new - old) * part
                    moved = start + (end - start) * part
                }
            }
        }
        Box(
            Modifier.size(wide, high).graphicsLayer {
                val open = view.bigger.value
                val start = from.width / size.width
                scaleX = (start + (1 - start) * open) * (1 + (zoom - 1) * open)
                scaleY = scaleX
                translationX = (from.center.x - screen.width / 2f) * (1 - open) + moved.x * open
                translationY = (from.center.y - screen.height / 2f) * (1 - open) + moved.y * open
                // Less round when it is big. That goes along with how big it is, or the corners jump at the end.
                shape = RoundedCornerShape(size.minDimension * (ROUNDED + (3 - ROUNDED) * open.coerceIn(0f, 1f)) / 100)
                clip = true
            }.pointerInput(name) {
                detectTapGestures(onDoubleTap = { at -> if (zoom > 1.05f) zoomTo(1f, Offset.Zero) else zoomTo(TWICE, (size.center - at) * (TWICE - 1)) }) { }
            }.pointerInput(name) {
                detectTransformGestures { at, by, times, _ ->
                    zooming?.cancel()
                    val new = (zoom * times).coerceIn(1f, 6f)
                    // What is between the fingers stays there. All of this is measured on the picture, so it grows along.
                    moved = within(moved + (at - size.center) * (zoom - new) + by * zoom, new)
                    zoom = new
                }
            }.semantics { contentDescription = "Picture" },
        ) {
            first?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
            whole?.let { Image(it, null, Modifier.fillMaxSize().graphicsLayer { alpha = if (i.hidden) clear * view.bigger.value else clear }, contentScale = ContentScale.FillBounds) }
        }
        // They come just after the picture and are gone before it, and they are not in the way while you look closely.
        val alone by animateFloatAsState(if (zoom > 1.05f) 0f else 1f, tween(120))
        if (alone > 0f) FlowRow(
            Modifier.align(Alignment.TopCenter).offset(y = (maxHeight + high) / 2 + 20.dp).fillMaxWidth().padding(horizontal = 12.dp).graphicsLayer {
                val part = ((view.bigger.value - .6f) / .4f).coerceIn(0f, 1f)
                alpha = part * alone
                translationY = (1 - part) * 12.dp.toPx()
            },
            Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Arrangement.spacedBy(8.dp),
        ) {
            PictureButton(if (i.hidden) "Unblur" else "Blur", if (i.hidden) Marks.EYE else HomeHand.EYE_OFF) { hand.hide(i.id, !i.hidden) }
            PictureButton("Change", HomeHand.PEN) { hand.changePicture(i.id) }
            PictureButton("Remove", HomeHand.BIN) { hand.removePicture(i) }
        }
    }
}

/** How much bigger a double tap makes it. */
private const val TWICE = 2.5f

/** Looks like Screenshot and Clear all in recent apps, so see-through. */
@Composable
private fun PictureButton(name: String, drawing: String, press: () -> Unit) {
    val dark = LocalKit.current.dark
    val c = LocalContext.current
    val back = Color(GoogleLook.back(c, dark))
    val words = Color(GoogleLook.words(c, dark))
    val letters = remember { FontFamily(GoogleLook.letters(c)) }
    Row(
        Modifier.heightIn(min = 48.dp).clip(CircleShape).background(back).clickable(role = Role.Button, onClick = press).padding(horizontal = 16.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Drawing(drawing, words, 1.8f, Modifier.size(20.dp))
        BasicText(name, style = TextStyle(words, 14.sp, fontFamily = letters))
    }
}
