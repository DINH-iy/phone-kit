package nl.phonekit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
    /** Its file is gone or can't be read. */
    var broken by mutableStateOf(false)
    var size: Size? = null
}

/**
 * The pictures in the picture widgets. Each widget has a small copy of its own, so the photo itself is never needed
 * again. In memory there is only the part you see, as big as the widget is now. It stays there, so nothing is read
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
                shot.picture = now?.asImageBitmap()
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

    /** Slow. The middle of the picture, just big enough to fill [size]. A small picture isn't made bigger here. */
    private fun open(f: File, size: Size): Bitmap? = runCatching {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, info, _ ->
            val fill = max(size.width / info.size.width.toFloat(), size.height / info.size.height.toFloat())
            val by = min(1f, fill)
            val w = max(1, (info.size.width * by).roundToInt())
            val h = max(1, (info.size.height * by).roundToInt())
            val wide = (size.width * by / fill).roundToInt().coerceIn(1, w)
            val high = (size.height * by / fill).roundToInt().coerceIn(1, h)
            d.setTargetSize(w, h)
            d.crop = Rect(0, 0, wide, high).apply { offset((w - wide) / 2, (h - high) / 2) }
        }
    }.getOrNull()

    private companion object {
        /** How many times the biggest widget a picture may be, in points. Enough for any photo and for a wide screenshot. */
        const val MOST = 3f
    }
}

/** A picture you chose. Without one, a tap on it lets you choose. [live] is false when it is only there to look at. */
@Composable
fun PictureWidget(i: Item, shot: Shot?, modifier: Modifier, live: Boolean) {
    val kit = LocalKit.current
    val hand = LocalHand.current
    // One column is as wide as an app icon, so it gets the same corners.
    val at = modifier.clip(RoundedCornerShape(if (i.w == 1) 20.dp else 28.dp))
    val picture = shot?.picture
    if (picture != null) return Image(picture, "Picture", at, contentScale = ContentScale.Crop)
    val empty = shot?.broken == true
    val tap = if (empty && live) Modifier.clickable(role = Role.Button) { hand.changePicture(i.id) } else Modifier
    Box(at.background(kit.field).then(tap).semantics { contentDescription = if (empty) "Choose a picture" else "Picture" }, Alignment.Center) {
        if (empty) Drawing("M12 5v14M5 12h14", Color(kit.text), 2f, Modifier.size(30.dp))
    }
}
