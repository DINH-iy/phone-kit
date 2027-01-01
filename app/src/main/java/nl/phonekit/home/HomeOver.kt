package nl.phonekit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** What stands next to something you hold: its shortcuts, change, remove. */
@Composable
fun HoldMenu(hand: HomeHand, places: Places) {
    val menu = hand.menu ?: return
    val kit = LocalKit.current
    val density = LocalDensity.current
    val near = with(density) { menu.near.run { androidx.compose.ui.unit.DpRect(left.toDp(), top.toDp(), right.toDp(), bottom.toDp()) } }
    // Wider for large text, so everything stays on one line.
    val wide = (WIDTH * density.fontScale).coerceIn(WIDTH, places.width - 24.dp)
    val height = ROW * menu.rows.size + 16.dp
    // Under an icon is its name, mostly on one or two lines.
    val under = near.bottom + if (near.bottom - near.top < 70.dp) 45.dp else 28.dp
    val below = under + height < places.height - 60.dp
    val top = if (below) under else (near.top - 12.dp - height).coerceAtLeast(56.dp)
    val left = ((near.left + near.right) / 2 - wide / 2).coerceIn(12.dp, places.width - wide - 12.dp)
    val grow = remember(menu) { Animatable(0f) }
    LaunchedEffect(menu) { grow.animateTo(1f, tween(140)) }
    Box(Modifier.fillMaxSize().clickable(null, null, role = Role.Button) { hand.closeMenu() }.semantics { contentDescription = "Close menu" })
    Column(
        Modifier.offset(left, top).width(wide).graphicsLayer {
            transformOrigin = TransformOrigin(.5f, if (below) 0f else 1f)
            alpha = grow.value
            scaleX = .85f + .15f * grow.value
            scaleY = scaleX
        }.clip(RoundedCornerShape(26.dp)).background(Color(kit.card)).padding(vertical = 8.dp).semantics { paneTitle = "Options" }
    ) {
        for (r in menu.rows) Row(
            Modifier.fillMaxWidth().height(ROW).clickable(role = Role.Button) {
                hand.closeMenu()
                r.press()
            }.padding(horizontal = 18.dp),
            Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
            if (r.picture != null) Image(r.picture, null, Modifier.size(24.dp)) else Drawing(r.drawing.ifEmpty { "M12 12h.01" }, Color(kit.text), 1.8f, Modifier.size(24.dp))
            Words(r.name, 16, 22, 500)
        }
    }
}

private val ROW = 50.dp
private val WIDTH = 230.dp

/** The things to drop on at the top, and what you drag itself. */
@Composable
fun Dragged(act: HomeActivity, state: HomeState, desk: Desk, view: HomeView, places: Places, hand: HomeHand) {
    val h = hand.held ?: return
    val kit = LocalKit.current
    Row(Modifier.offset(y = 46.dp).fillMaxWidth().padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) {
        for (b in hand.bins) Box(
            Modifier.weight(1f).height(48.dp).clip(CircleShape).background(Color(if (hand.bin == b) kit.accent else kit.tile)), Alignment.Center,
        ) { Words(b.label, 16, 22, 600, color = Color(if (hand.bin == b) kit.onAccent else kit.text)) }
    }
    val size = with(LocalDensity.current) { androidx.compose.ui.unit.DpSize(h.size.width.toDp(), h.size.height.toDp()) }
    val lift = remember(h) { Animatable(1f) }
    LaunchedEffect(h) { lift.animateTo(1.12f, tween(120)) }
    val tile = Color(kit.tile)
    val under = Modifier.offset { hand.at.value.run { IntOffset(x.roundToInt(), y.roundToInt()) } }.size(size).graphicsLayer {
        val by = if (h.item.isApp || h.item.isFolder) lift.value else 1f
        scaleX = by
        scaleY = by
        alpha = if (hand.bin != null) .6f else .95f
    }
    when {
        h.item.isFolder -> desk.folder(h.item.folder)?.let { f -> FolderPicture(f, state, under) }
        h.item.isWidget -> h.picture?.let { Image(it, null, under) }
        h.item.isApp -> state.apps[h.item.what]?.let { a -> Box(under.drawBehind { drawIcon(a.icon, tile) }) }
        else -> OwnWidget(h.item, act, state, view, places, under)
    }
}

/** Where it lands when you let go. */
@Composable
fun Landing(i: Item, places: Places, top: androidx.compose.ui.unit.Dp) = Box(
    places.still(i, top).drawBehind {
        val icon = HomeState.ICON.dp.toPx()
        val whole = i.isWidget || i.isOwn
        val at = if (whole) Offset.Zero else Offset((size.width - icon) / 2, if (i.page == Desk.DOCK) (size.height - icon) / 2 else 0f)
        drawRoundRect(Color.White.copy(alpha = .22f), at, if (whole) size else androidx.compose.ui.geometry.Size(icon, icon), CornerRadius(20.dp.toPx()))
    }
)

/** The frame around a widget to give it another size. */
@Composable
fun Sizing(state: HomeState, hand: HomeHand, view: HomeView, places: Places) {
    val i = hand.sizing?.let { state.desk?.item(it) } ?: return
    val kit = LocalKit.current
    val now by rememberUpdatedState(i)
    Box(Modifier.fillMaxSize().clickable(null, null, role = Role.Button) { hand.doneSizing() }.semantics { contentDescription = "Done" })
    Box(places.still(i, places.top)) {
        Box(Modifier.fillMaxSize().border(2.dp, Color(kit.accent), RoundedCornerShape(24.dp)))
        for (side in Side.entries) if (if (side.dx != 0) hand.wider(i) else hand.higher(i)) {
            var start = i
            var gone = Offset.Zero
            Box(
                Modifier.align(side.at).offset(side.dx.dp * 24, side.dy.dp * 24).size(48.dp).pointerInput(side) {
                    detectDragGestures({ start = now; gone = Offset.Zero }) { c, by ->
                        c.consume()
                        gone += by
                        val x = (gone.x / places.column.toPx()).roundToInt()
                        val y = (gone.y / places.row.toPx()).roundToInt()
                        hand.size(
                            when (side) {
                                Side.LEFT -> start.copy(x = start.x + x, w = start.w - x)
                                Side.RIGHT -> start.copy(w = start.w + x)
                                Side.TOP -> start.copy(y = start.y + y, h = start.h - y)
                                Side.BOTTOM -> start.copy(h = start.h + y)
                            }
                        )
                    }
                }.semantics { contentDescription = "Resize ${side.name.lowercase()}" },
                Alignment.Center,
            ) { Box(Modifier.size(16.dp).clip(CircleShape).background(Color(kit.accent))) }
        }
    }
}

/** Sliders for how solid the background of a widget is and how round its corners. The widget shows it right away, so it stands where it doesn't cover that. */
@Composable
fun Tinting(state: HomeState, hand: HomeHand, places: Places) {
    val now = hand.tinting ?: return
    val i = state.desk?.item(now.id) ?: return
    val percent = now.solid ?: now.own?.back?.percent(LocalContext.current) ?: return
    val round = now.round ?: ROUND
    val kit = LocalKit.current
    Box(Modifier.fillMaxSize().clickable(null, null, role = Role.Button) { hand.doneTinting() }.semantics { contentDescription = "Done" })
    val low = i.y + i.h / 2f > Desk.ROWS / 2f
    Box(Modifier.fillMaxSize().padding(20.dp, 64.dp), if (low) Alignment.TopCenter else Alignment.BottomCenter) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Color(kit.card)).clickable(null, null) { }.padding(20.dp, 10.dp, 20.dp, 12.dp)
                .semantics { paneTitle = "Appearance" },
        ) {
            // Both as wide, also with big letters, so the sliders stand under each other.
            val wide = 96.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            SliderRow("Background", percent, 0..100, wide = wide, change = hand::tint)
            Ends("See-through", "Solid")
            SliderRow("Corners", round, 0..32, wide = wide, change = hand::round)
            Ends("Square", "Round")
        }
    }
}

/** Under a slider: what its ends are. */
@Composable
private fun Ends(from: String, to: String) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
    val quiet = Color(LocalKit.current.quiet)
    Words(from, 13, 18, 400, color = quiet)
    Words(to, 13, 18, 400, color = quiet)
}

private enum class Side(val at: Alignment, val dx: Int, val dy: Int) {
    LEFT(Alignment.CenterStart, -1, 0), RIGHT(Alignment.CenterEnd, 1, 0), TOP(Alignment.TopCenter, 0, -1), BOTTOM(Alignment.BottomCenter, 0, 1)
}
