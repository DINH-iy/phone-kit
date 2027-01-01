package nl.phonekit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.zIndex
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * The pages as small cards: swipe through them, hold one to move it, add one, delete one, choose the main page.
 * The page in your hand goes past the ones beside it while you hold it at a side, one after the other.
 * It opens when you hold an empty spot.
 */
@Composable
fun PageCards(act: HomeActivity, state: HomeState, view: HomeView, places: Places) {
    val desk = state.desk ?: return
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(220)) }
    // Which card is in the middle. One further than the last page is the card to add one, one before the first is Google Discover.
    val at = remember { Animatable(view.at.roundToInt().toFloat()) }
    /** The page in your hand, and how far it is from the middle of the screen, in cards. */
    var carried by remember { mutableStateOf<String?>(null) }
    val pull = remember { Animatable(0f) }
    /** The side it is held at: -1 is left, 1 is right. */
    var side by remember { mutableIntStateOf(0) }
    val landing = remember { arrayOfNulls<Job>(1) }
    val touch = LocalHapticFeedback.current
    val now by rememberUpdatedState(desk)
    val wide = CARD * places.width
    val step = wide + 19.dp
    val high = CARD * places.height
    val middle by remember { derivedStateOf { at.value.roundToInt() } }

    fun go(to: Int, speed: Float = 0f) = view.scope.launch {
        at.animateTo(to.coerceIn(-1, now.pages.size).toFloat(), spring(Spring.DampingRatioNoBouncy, 420f, .0005f), speed)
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

    /** The page in your hand changes places with the one beside it. False when there is none. */
    fun pass(way: Int): Boolean {
        val old = state.desk ?: return false
        val i = old.pages.indexOfFirst { it.id == carried }
        val other = old.pages.getOrNull(i + way)
        if (i < 0 || other == null) return false
        state.change(old.copy(pages = old.pages.toMutableList().also { it[i + way] = it[i]; it[i] = other }))
        // The home screen behind this stays on the page it was on.
        when (view.at.roundToInt()) {
            i -> view.jump(i + way)
            i + way -> view.jump(i)
        }
        touch.performHapticFeedback(HapticFeedbackType.SegmentTick)
        go(i + way)
        return true
    }

    LaunchedEffect(Unit) {
        snapshotFlow { side }.collectLatest { way ->
            var wait = 800L
            while (way != 0 && pass(way)) {
                delay(wait)
                wait = 600
            }
        }
    }

    /** You let go: it goes to its place in the row. */
    fun land() {
        side = 0
        landing[0] = view.scope.launch {
            val row = go(state.desk?.pages?.indexOfFirst { it.id == carried } ?: 0)
            pull.animateTo(0f, spring(stiffness = 600f))
            row.join()
            carried = null
        }
    }

    fun makeMain(p: DeskPage) {
        val old = now
        val new = old.main(p.id)
        state.change(new)
        if (new.items != old.items) view.say("Picture made smaller for the main page") { state.change(old) }
    }

    fun delete(p: DeskPage) {
        val old = now
        if (p.id == old.home) return // It has no bin.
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
                    /** The card under your finger. */
                    val under = (from + (down.position.x - size.width / 2) / step.toPx()).roundToInt()
                    // A card can be moved when it is held.
                    var tapped = false
                    val held = withTimeoutOrNull(450) {
                        do {
                            val c = awaitPointerEvent().changes.find { it.id == down.id }
                            tapped = c == null || !c.pressed
                        } while (!tapped && (c!!.position - down.position).getDistance() <= slop)
                    } == null
                    if (tapped) return@awaitEachGesture
                    val lift = held && under in now.pages.indices
                    if (held && !lift) return@awaitEachGesture
                    landing[0]?.cancel()
                    carried = null
                    val base = under - at.value
                    if (lift) {
                        touch.performHapticFeedback(HapticFeedbackType.LongPress)
                        view.scope.launch { pull.snapTo(base) }
                        carried = now.pages[under].id
                    }
                    val began = currentEvent.changes.firstOrNull()?.position?.x ?: down.position.x
                    var x = began
                    var time = 0L
                    try { while (true) {
                        val c = awaitPointerEvent().changes.find { it.id == down.id } ?: break
                        c.consume()
                        x = c.position.x
                        time = c.uptimeMillis - down.uptimeMillis
                        val by = (x - began) / step.toPx()
                        view.scope.launch { if (lift) pull.snapTo(base + by) else at.snapTo((from - by).coerceIn(-1.2f, now.pages.size + .2f)) }
                        // Far enough from where you picked it up, or at the edge of the screen: there may be no room to go further.
                        fun over(way: Int) = way * by > (if (side == way) .2f else .3f) ||
                            way * (x - began) > slop && (if (way > 0) size.width - x else x) < EDGE.toPx()
                        if (lift) side = if (over(1)) 1 else if (over(-1)) -1 else 0
                        if (!c.pressed) break
                    } } finally { if (lift) land() }
                    val by = (x - began) / step.toPx()
                    if (!lift) go(if (abs(by) > .35f || abs(by) > .06f && time < 300) i - (if (by > 0) 1 else -1) else i)
                }
            }
        ) {
            if (middle <= 1) Box(
                Modifier.offset((places.width - wide) / 2, 62.dp).size(wide, high + 59.dp).graphicsLayer { translationX = (-1 - at.value) * step.toPx() }
            ) { DiscoverCard(view.discover, wide, high - 88.dp, middle == -1) { go(-1) } }
            for (i in 0..desk.pages.size) if (abs(i - middle) <= 2) key(desk.pages.getOrNull(i)?.id ?: "new") {
                val p = desk.pages.getOrNull(i)
                val mine = p != null && p.id == carried
                val mid = if (carried == null) i == middle else mine
                val up by animateFloatAsState(if (mine) 1f else 0f, tween(160))
                // When the order changes, a card glides to its new place.
                val place = remember { Animatable(i.toFloat()) }
                LaunchedEffect(i) { place.animateTo(i.toFloat(), spring(Spring.DampingRatioNoBouncy, 420f, .0005f)) }
                Box(
                    Modifier.zIndex(if (mine) 1f else 0f).offset((places.width - wide) / 2, 62.dp).size(wide, high + 59.dp).graphicsLayer {
                        translationX = (if (mine) pull.value else place.value - at.value) * step.toPx()
                        scaleX = 1 - .05f * up
                        scaleY = scaleX
                    }
                ) {
                    val main = p != null && p.id == desk.home
                    if (p != null && mid) Box(
                        Modifier.align(Alignment.TopCenter).size(48.dp).clickable(role = Role.Button) { makeMain(p) }
                            .semantics { contentDescription = "Make this the main page"; selected = main },
                        Alignment.Center,
                    ) { Drawing(HOUSE, Color(if (main) LocalKit.current.theme else 0xFFFFFFFF.toInt()), 1.8f, Modifier.size(28.dp), filled = main) }
                    Card(p, i, act, state, desk, view, places, wide, high, up, { if (mid) if (p != null) open(i) else {
                        state.change(now.copy(pages = now.pages + DeskPage(Desk.newId("p"))))
                    } else go(i) }) { if (mid) p?.let(::delete) else go(i) }
                }
            }
        }
        PageDots(
            desk,
            Modifier.offset(y = places.height - 175.dp).fillMaxWidth().height(16.dp).semantics { contentDescription = if (middle < 0) "Google Discover" else if (middle < desk.pages.size) "Page ${middle + 1} of ${desk.pages.size}" else "Add page" },
            add = true, lead = true,
        ) { at.value }
        Row(Modifier.offset(10.dp, places.height - 137.dp).width(places.width - 20.dp)) {
            for ((name, drawing, press) in listOf<Triple<String, String, () -> Unit>>(
                Triple("Wallpaper", WALL) { act.openWallpapers() },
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

/** This close to the side of the screen the page in your hand goes on to the next place. */
private val EDGE = 48.dp

@Composable
private fun Card(
    p: DeskPage?, i: Int, act: HomeActivity, state: HomeState, desk: Desk, view: HomeView, places: Places,
    wide: androidx.compose.ui.unit.Dp, high: androidx.compose.ui.unit.Dp, /** 1 when it is in your hand. Then what is under it hardly shines through. */ up: Float,
    open: () -> Unit, delete: () -> Unit,
) = Box(
    Modifier.offset(y = 59.dp).size(wide, high - 88.dp).clip(RoundedCornerShape(28.dp)).background(Color(LocalKit.current.card).copy(alpha = .88f * up)).background(Color.White.copy(alpha = if (LocalKit.current.dark) .14f else .3f))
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
        // A tap on a widget is a tap on the page.
        Box(Modifier.matchParentSize().clickable(null, null, onClick = open).clearAndSetSemantics { })
        // The main page can't be deleted, so it has no bin.
        AnimatedVisibility(p.id != desk.home, Modifier.fillMaxWidth(), fadeIn(tween(200)), fadeOut(tween(200))) {
            Box(Modifier.fillMaxWidth()) {
                Box(Modifier.offset(20.dp, 60.dp).size(wide - 40.dp, 1.dp).background(Color(0x59FFFFFF)))
                Box(
                    Modifier.align(Alignment.TopCenter).offset(y = 6.dp).size(48.dp).clickable(role = Role.Button, onClick = delete).semantics { contentDescription = "Delete this page" },
                    Alignment.Center,
                ) { Drawing(BIN, Color.White, 1.8f, Modifier.size(28.dp)) }
            }
        }
    }
}

private const val HOUSE = "M4.5 11.2L12 4.5l7.5 6.7v6.3a2 2 0 0 1-2 2h-11a2 2 0 0 1-2-2z"
private const val BIN = "M4.5 6.5h15M9.5 6.5V4.5h5v2M6.5 6.5l.9 12a1.5 1.5 0 0 0 1.5 1.4h6.2a1.5 1.5 0 0 0 1.5-1.4l.9-12M10.5 11v4.5M13.5 11v4.5"
const val WALL = "M4 6.500A2.500 2.500 0 0 1 6.500 4h11A2.500 2.500 0 0 1 20 6.500v11a2.500 2.500 0 0 1-2.500 2.500h-11A2.500 2.500 0 0 1 4 17.500zM4.500 17l5-5 3.500 3.500 2-2 4.500 4.500M15.500 8.500h.01"
private const val PARTS = "M4.500 4.500h6v6h-6zM4.500 13.500h6v6h-6zM13.500 13.500h6v6h-6zM16.500 4v7M13 7.500h7"
private const val KNOBS = "M4 8h8.800M17.600 8H20M15.200 5.600a2.400 2.400 0 1 0 0 4.800a2.400 2.400 0 0 0 0-4.800zM4 16h2.400M11.200 16H20M8.800 13.600a2.400 2.400 0 1 0 0 4.800a2.400 2.400 0 0 0 0-4.800z"
