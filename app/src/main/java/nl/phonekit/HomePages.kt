package nl.phonekit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.times
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * The pages as small cards: swipe through them, hold one to move it, add one, delete one, choose the main page.
 * It opens when you hold an empty spot.
 */
@Composable
fun PageCards(act: HomeActivity, state: HomeState, view: HomeView, places: Places) {
    val desk = state.desk ?: return
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(220)) }
    // Which card is in the middle. One further than the last page is the card to add one.
    val at = remember { Animatable(view.at.roundToInt().toFloat()) }
    var carried by remember { mutableStateOf(false) }
    val pull = remember { Animatable(0f) }
    val touch = LocalHapticFeedback.current
    val now by rememberUpdatedState(desk)
    val wide = CARD * places.width
    val step = wide + 19.dp
    val high = CARD * places.height
    val middle by remember { derivedStateOf { at.value.roundToInt() } }

    fun go(to: Int, speed: Float = 0f) = view.scope.launch {
        at.animateTo(to.coerceIn(0, now.pages.size).toFloat(), spring(Spring.DampingRatioNoBouncy, 420f, .0005f), speed)
    }

    fun open(i: Int) {
        view.jump(i)
        view.doneEditing()
    }

    /** What you choose goes on the page in the middle. */
    fun pick(what: Pick) {
        view.jump(at.value.roundToInt())
        view.picking = what
    }

    fun move(way: Int) {
        val i = at.value.roundToInt()
        val pages = now.pages.toMutableList()
        val other = pages.getOrNull(i + way) ?: return
        pages[i + way] = pages[i].also { pages[i] = other }
        state.change(now.copy(pages = pages))
        view.scope.launch { at.snapTo(i + way.toFloat()) }
    }

    fun makeMain(p: DeskPage) {
        val old = now
        val new = old.main(p.id)
        state.change(new)
        if (new.items != old.items) view.say("Picture made smaller for the main page") { state.change(old) }
    }

    fun delete(p: DeskPage) {
        val old = now
        if (p.id == old.home) return view.say("This is your main page")
        val i = old.pages.indexOf(p)
        val gone = old.on(p.id)
        state.change(gone.fold(old) { d, i -> d.remove(i) }.let { it.copy(pages = it.pages - p) })
        go(i.coerceAtMost(old.pages.size - 2))
        view.say(if (gone.isEmpty()) "Page deleted" else "Page and what was on it deleted") { state.change(old) }
    }

    Box(Modifier.fillMaxSize().graphicsLayer { alpha = appear.value }.background(Color(0x66000000))) {
        Box(
            Modifier.fillMaxWidth().height(places.height - 145.dp).pointerInput(wide) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val slop = viewConfiguration.touchSlop
                    val from = at.value
                    val i = from.roundToInt()
                    // A card can be moved when it is held in the middle.
                    var tapped = false
                    val held = withTimeoutOrNull(450) {
                        do {
                            val c = awaitPointerEvent().changes.find { it.id == down.id }
                            tapped = c == null || !c.pressed
                        } while (!tapped && (c!!.position - down.position).getDistance() <= slop)
                    } == null
                    if (tapped) return@awaitEachGesture
                    val lift = held && i in now.pages.indices
                    if (held && !lift) return@awaitEachGesture
                    if (lift) {
                        touch.performHapticFeedback(HapticFeedbackType.LongPress)
                        carried = true
                    }
                    val began = currentEvent.changes.firstOrNull()?.position?.x ?: down.position.x
                    var x = began
                    var time = 0L
                    while (true) {
                        val c = awaitPointerEvent().changes.find { it.id == down.id } ?: break
                        c.consume()
                        x = c.position.x
                        time = c.uptimeMillis - down.uptimeMillis
                        val by = (x - began) / step.toPx()
                        view.scope.launch { if (lift) pull.snapTo(by) else at.snapTo((from - by).coerceIn(-.2f, now.pages.size + .2f)) }
                        if (!c.pressed) break
                    }
                    val by = (x - began) / step.toPx()
                    if (lift) {
                        carried = false
                        if (abs(by) > .35f) move(if (by > 0) 1 else -1)
                        view.scope.launch { pull.animateTo(0f, spring(stiffness = 600f)) }
                    } else go(if (abs(by) > .35f || abs(by) > .06f && time < 300) i - (if (by > 0) 1 else -1) else i)
                }
            }
        ) {
            for (i in 0..desk.pages.size) if (abs(i - middle) <= 2) key(desk.pages.getOrNull(i)?.id ?: "new") {
                val p = desk.pages.getOrNull(i)
                val mid = i == middle
                Box(
                    Modifier.offset((places.width - wide) / 2, 62.dp).size(wide, high + 59.dp).graphicsLayer {
                        translationX = (i - at.value + if (carried && mid || pull.value != 0f && mid) pull.value else 0f) * step.toPx()
                        if (carried && mid) scaleX = 1.03f
                        scaleY = scaleX
                    }
                ) {
                    val main = p != null && p.id == desk.home
                    if (p != null && mid) Box(
                        Modifier.align(Alignment.TopCenter).size(48.dp).clickable(role = Role.Button) { makeMain(p) }
                            .semantics { contentDescription = "Make this the main page"; selected = main },
                        Alignment.Center,
                    ) { Drawing(HOUSE, Color(if (main) LocalKit.current.theme else 0xFFFFFFFF.toInt()), 1.8f, Modifier.size(28.dp), filled = main) }
                    Card(p, i, act, state, desk, view, places, wide, high, { if (mid) if (p != null) open(i) else {
                        state.change(now.copy(pages = now.pages + DeskPage(Desk.newId("p"))))
                    } else go(i) }) { if (mid) p?.let(::delete) else go(i) }
                }
            }
        }
        Row(
            Modifier.offset(y = places.height - 175.dp).fillMaxWidth().height(16.dp).semantics { contentDescription = if (middle < desk.pages.size) "Page ${middle + 1} of ${desk.pages.size}" else "Add page" },
            Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
        ) { for (i in desk.pages.indices) PageDot(i == middle) }
        Row(Modifier.offset(10.dp, places.height - 137.dp).width(places.width - 20.dp)) {
            for ((name, drawing, press) in listOf<Triple<String, String, () -> Unit>>(
                Triple("Wallpaper", WALL) { act.openWallpapers() },
                Triple("Themes", DROP) { act.openWallpapers() },
                Triple("Widgets", PARTS) { pick(Pick.WIDGETS) },
                Triple("Apps", Pane.APPS.drawing) { pick(Pick.APPS) },
                Triple("Settings", KNOBS) { act.openSettings() },
            )) Column(
                Modifier.weight(1f).height(76.dp).clickable(null, null, role = Role.Button, onClick = press),
                Arrangement.spacedBy(9.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
            ) {
                Drawing(drawing, Color.White, 1.7f, Modifier.size(28.dp))
                WallWords(name, 14, 18, 500)
            }
        }
    }
}

/** How big a card is, compared with the page. */
private const val CARD = .757f

@Composable
private fun Card(
    p: DeskPage?, i: Int, act: HomeActivity, state: HomeState, desk: Desk, view: HomeView, places: Places,
    wide: androidx.compose.ui.unit.Dp, high: androidx.compose.ui.unit.Dp, open: () -> Unit, delete: () -> Unit,
) = Box(
    Modifier.offset(y = 59.dp).size(wide, high - 88.dp).clip(RoundedCornerShape(28.dp)).background(Color.White.copy(alpha = if (LocalKit.current.dark) .14f else .3f))
        .clickable(null, null, role = Role.Button, onClick = open)
        .semantics { contentDescription = if (p == null) "Add page" else "Page ${i + 1}" },
) {
    if (p == null) Drawing("M12 3.5v17M3.5 12h17", Color.White, 1.4f, Modifier.align(Alignment.Center).size(40.dp)) else {
        Box(
            Modifier.layout { page, _ ->
                val all = page.measure(Constraints.fixed(places.width.roundToPx(), places.height.roundToPx()))
                layout(wide.roundToPx(), (high - 88.dp).roundToPx()) {
                    all.placeWithLayer(0, 14.dp.roundToPx()) {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = CARD
                        scaleY = CARD
                    }
                }
            }.clearAndSetSemantics { }
        ) { StillPage(p, act, state, desk, view, places) }
        Box(Modifier.offset(20.dp, 60.dp).size(wide - 40.dp, 1.dp).background(Color(0x59FFFFFF)))
        Box(
            Modifier.align(Alignment.TopCenter).offset(y = 6.dp).size(48.dp).clickable(role = Role.Button, onClick = delete).semantics { contentDescription = "Delete this page" },
            Alignment.Center,
        ) { Drawing(BIN, Color.White, 1.8f, Modifier.size(28.dp)) }
    }
}

private const val HOUSE = "M4.5 11.2L12 4.5l7.5 6.7v6.3a2 2 0 0 1-2 2h-11a2 2 0 0 1-2-2z"
private const val BIN = "M4.5 6.5h15M9.5 6.5V4.5h5v2M6.5 6.5l.9 12a1.5 1.5 0 0 0 1.5 1.4h6.2a1.5 1.5 0 0 0 1.5-1.4l.9-12M10.5 11v4.5M13.5 11v4.5"
const val WALL = "M4 6.500A2.500 2.500 0 0 1 6.500 4h11A2.500 2.500 0 0 1 20 6.500v11a2.500 2.500 0 0 1-2.500 2.500h-11A2.500 2.500 0 0 1 4 17.500zM4.500 17l5-5 3.500 3.500 2-2 4.500 4.500M15.500 8.500h.01"
private const val DROP = "M12 3.500c4 4.700 6.200 7.600 6.200 10.600a6.200 6.200 0 0 1-12.400 0c0-3 2.200-5.900 6.200-10.600zM9 14.500a3 3 0 0 0 3 3"
private const val PARTS = "M4.500 4.500h6v6h-6zM4.500 13.500h6v6h-6zM13.500 13.500h6v6h-6zM16.500 4v7M13 7.500h7"
private const val KNOBS = "M4 8h8.800M17.600 8H20M15.200 5.600a2.400 2.400 0 1 0 0 4.800a2.400 2.400 0 0 0 0-4.800zM4 16h2.400M11.200 16H20M8.800 13.600a2.400 2.400 0 1 0 0 4.800a2.400 2.400 0 0 0 0-4.800z"
