package nl.phonekit

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.view.RoundedRectBlurRegion
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.compose.ui.viewinterop.AndroidView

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
    val back = LocalKit.current.smallFolder
    return {
        drawRoundRect(back, cornerRadius = CornerRadius(20.dp.toPx()))
        state.minis(f.id)?.picture?.let { drawImage(it) }
    }
}

/** An open folder. It grows out of the small folder, over the blurred wallpaper. */
@Composable
fun OpenFolder(state: HomeState, desk: Desk, f: Folder, view: HomeView, places: Places, start: (HomeApp, Rect) -> Unit) {
    val kit = LocalKit.current
    val text = Color(kit.text)
    val left = places.folder.left
    val top = places.folder.top
    val width = places.folder.width
    val height = places.folder.height
    val density = LocalDensity.current
    val from = remember(f.id, places) {
        with(density) { TransformOrigin((view.origin.x - left.toPx()) / width.toPx(), (view.origin.y - top.toPx()) / height.toPx()) }
    }
    LaunchedEffect(f.id) { view.growFolder() }

    Box(
        Modifier.fillMaxSize().drawBehind { drawRect(kit.veil, alpha = view.grow.value) }
            .clickable(null, null, role = Role.Button) { view.closeFolder() }.semantics { contentDescription = "Close folder" }
    )
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = view.grow.value }) {
        Words(f.name, 34, 42, 400, Modifier.offset(left, places.y(146)).width(width).semantics { heading() }, align = TextAlign.Center)
        Row(Modifier.offset(y = places.y(262)).fillMaxWidth().padding(end = 20.dp), Arrangement.spacedBy(4.dp, Alignment.End)) {
            if (view.adding) SmallButton("Done adding", "M5 12.5l4.5 4.5L19 7.5") { view.adding = false }
            else SmallButton("Add apps", "M12 4.5v15M4.5 12h15") { view.adding = true }
        }
    }
    val shown = if (!view.adding) f.apps.mapNotNull(state.apps::get) else remember(f, state.apps) {
        val inside = f.apps.toSet()
        state.apps.values.filter { it.app.key !in inside }
    }
    LazyVerticalGrid(
        GridCells.Fixed(4),
        Modifier.offset(left, top).size(width, height).graphicsLayer {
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
            AppButton(a, Modifier.fillMaxWidth().height(Places.CELL), Label.FOLDER) { app, at ->
                if (view.adding) {
                    state.change(desk.intoFolder(app.app.key, f.id))
                    view.say("${app.app.label} added")
                } else start(app, at)
            }
        }
    }
}

@Composable
fun SmallButton(name: String, drawing: String, press: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = press).semantics { contentDescription = name },
    Alignment.Center,
) { Drawing(drawing, Color(LocalKit.current.text), 2f, Modifier.size(26.dp)) }

/**
 * Lets Android blur the wallpaper while a folder or the list of apps is open. The app itself never sees the wallpaper. Android only
 * does this again when something on the screen changes, so an open folder that doesn't move costs nothing.
 */
@Composable
fun BlurredWallpaper(view: HomeView) = AndroidView({ BlurView(it) }, Modifier.fillMaxSize()) { it.show(maxOf(view.grow.value, view.all.value)) }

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
        val all = RectF(0f, 0f, width.toFloat(), height.toFloat())
        setBlurRegions(if (strength == 0f) emptyList() else listOf(RoundedRectBlurRegion(all, FloatArray(8), strength, RADIUS)))
    }

    private companion object {
        const val RADIUS = 70f
    }
}
