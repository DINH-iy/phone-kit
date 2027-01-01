@file:OptIn(ExperimentalMaterial3Api::class)

package nl.phonekit

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** How far the panel is pulled up: LOW is only the bar to pull at. */
enum class PanelAt { LOW, MIDDLE, HIGH }

/** How much of the panel can be seen now, in pixels, and how it moves. */
private class PanelPull(private val scope: CoroutineScope, first: Float) {
    var tall by mutableFloatStateOf(first)
    var stops = listOf(first)
    /** Which one of [stops] it belongs at now. */
    var at = 0
    /** Where it came to rest. */
    var rest: (Int) -> Unit = {}
    private var job: Job? = null

    /** Follows a finger that goes [down]. Returns how much of that was used. */
    fun move(down: Float): Float {
        job?.cancel()
        val new = (tall - down).coerceIn(stops.first(), stops.last())
        return (tall - new).also { tall = new }
    }

    fun go(i: Int, speed: Float = 0f) {
        job?.cancel()
        job = scope.launch { animate(tall, stops[i], speed, spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)) { v, _ -> tall = v } }
    }

    /** A flick goes to the next stop in that direction, otherwise it is the nearest one. [speed] is downwards. */
    fun drop(speed: Float, flick: Float) {
        val i = when {
            speed < -flick -> stops.indexOfFirst { it > tall + 1 }.takeIf { it >= 0 } ?: stops.lastIndex
            speed > flick -> stops.indexOfLast { it < tall - 1 }.coerceAtLeast(0)
            else -> stops.indices.minBy { abs(stops[it] - tall) }
        }
        rest(i)
        go(i, -speed)
    }

    val resting get() = abs(stops[at] - tall) < 1
}

/** A panel from the bottom with three stops, so the map behind it can be big. [over] floats above the panel, but not higher than the middle stop. [under] is the
 * space for the buttons of the phone: at the lowest stop that stays empty. */
@Composable
fun PullPanel(at: PanelAt, under: Dp, low: Dp, middle: Dp, high: Dp, change: (PanelAt) -> Unit, over: @Composable BoxScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) = Box(Modifier.fillMaxSize()) {
    val scope = rememberCoroutineScope()
    val dp = LocalDensity.current
    val stops = with(dp) { listOf(low.toPx(), middle.toPx(), high.toPx()) }
    val flick = with(dp) { 300.dp.toPx() }
    val pull = remember { PanelPull(scope, stops[at.ordinal]) }
    pull.stops = stops
    pull.at = at.ordinal
    pull.rest = { change(PanelAt.entries[it]) }
    LaunchedEffect(at, stops) { pull.go(at.ordinal) }
    // First the panel goes up, then the list in it scrolls. And down the other way around.
    val scroll = remember(flick) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource) =
                if (available.y < 0 && source == NestedScrollSource.UserInput) Offset(0f, pull.move(available.y)) else Offset.Zero

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
                if (available.y > 0 && source == NestedScrollSource.UserInput) Offset(0f, pull.move(available.y)) else Offset.Zero

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pull.resting) return Velocity.Zero
                pull.drop(available.y, flick)
                return available
            }
        }
    }
    Box(Modifier.fillMaxSize().offset { IntOffset(0, -minOf(pull.tall, pull.stops[1]).roundToInt()) }, content = over)
    Surface(
        Modifier.align(Alignment.BottomCenter).widthIn(max = 640.dp).fillMaxWidth().height(high).offset { IntOffset(0, (pull.stops.last() - pull.tall).roundToInt()) }
            .nestedScroll(scroll).draggable(rememberDraggableState { pull.move(it) }, Orientation.Vertical, onDragStopped = { pull.drop(it, flick) }),
        RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 2.dp,
    ) {
        Column {
            val next = if (at == PanelAt.MIDDLE) PanelAt.HIGH else PanelAt.MIDDLE
            Box(
                Modifier.fillMaxWidth().clickable(null, null) { change(next) }.semantics {
                    contentDescription = if (at == PanelAt.HIGH) say("Smaller list") else say("Bigger list")
                    if (at == PanelAt.MIDDLE) customActions = listOf(CustomAccessibilityAction(say("Bigger map")) { change(PanelAt.LOW); true })
                }, Alignment.Center,
            ) { BottomSheetDefaults.DragHandle() }
            Column(Modifier.offset { IntOffset(0, (under.toPx() * (1 - (pull.tall - pull.stops[0]) / (pull.stops[1] - pull.stops[0]).coerceAtLeast(1f)).coerceIn(0f, 1f)).roundToInt()) }, content = content)
        }
    }
}
