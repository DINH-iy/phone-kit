package nl.phonekit

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.horizontalScrollAxisRange
import androidx.compose.ui.semantics.pageLeft
import androidx.compose.ui.semantics.pageRight
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.semantics
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/** Milliseconds before holding counts. Together a bit more than Android's own, so it doesn't happen by accident. */
private const val HOLD = 500L

/** When the phone is busy, the finger can already be gone while we haven't heard it yet. */
private const val LATE = 40L

/** How much of the screen height the finger has to go for the whole list of apps. */
private const val UP = .45f

/** Two fingers have to come this much closer together, compared with where they started, to open the small pages. */
private const val PINCH = .8f

private enum class Way { NONE, SIDE, UP }

/**
 * All swiping and holding on the home screen, in one place. Sideways goes one page at a time and follows the finger,
 * up opens all apps, holding picks something up, two fingers towards each other make the pages small. Tapping is for the
 * buttons themselves.
 */
@Composable
fun Modifier.touches(view: HomeView, hand: HomeHand, count: Int): Modifier {
    val size = LocalWindowInfo.current.containerSize
    val touch = LocalHapticFeedback.current
    return pinches(view, hand).pointerInput(size) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (hand.busy || view.editing || view.picking != null || view.painting || view.big != null) return@awaitEachGesture
            val pages = !view.covered && view.query.isEmpty()
            val speed = VelocityTracker().apply { addPointerInputChange(down) }
            val slop = viewConfiguration.touchSlop
            var last = down.position

            suspend fun AwaitPointerEventScope.look(): Way {
                while (true) {
                    val c = awaitPointerEvent().changes.find { it.id == down.id } ?: return Way.NONE
                    // Something on the page needs this swipe itself. (Every button takes the first touch, that's fine.)
                    if (c.isConsumed && c.previousPressed) return Way.NONE
                    val moved = c.position - down.position
                    val way = when {
                        moved.getDistance() < slop -> null
                        !pages -> Way.NONE
                        abs(moved.x) > abs(moved.y) -> Way.SIDE
                        moved.y < 0 && !hand.scrolls(down.position) -> Way.UP
                        else -> Way.NONE
                    }
                    if (way == Way.SIDE || way == Way.UP) {
                        view.stopTyping()
                        if (way == Way.SIDE) view.grab()
                        last += if (way == Way.SIDE) moved.copy(sign(moved.x) * slop, 0f) else moved.copy(0f, -slop)
                        follow(c, way, view, last, size.width, size.height)
                        last = c.position
                    }
                    speed.addPointerInputChange(c)
                    // Also when the finger goes up: on a busy phone the last part of a quick swipe can arrive only then.
                    if (way != null) return if (c.pressed) way else Way.NONE.also { end(way, view, speed, size.width, size.height, c.uptimeMillis - down.uptimeMillis) }
                    if (!c.pressed) return Way.NONE
                }
            }

            // Touching a page that still moves stops it. The dock doesn't move along, so there a tap is just a tap.
            val stops = pages && view.isMoving && down.position.y < hand.dockTop
            if (stops) {
                down.consume()
                view.grab()
            }
            val way = if (stops) Way.SIDE else withTimeoutOrNull(HOLD) { look() } ?: withTimeoutOrNull(LATE) { look() }
            if (way == null) {
                if (hand.hold(down.position)) {
                    touch.performHapticFeedback(HapticFeedbackType.LongPress)
                    carry(down.id, down.position, slop, hand)
                }
                return@awaitEachGesture
            }
            if (way == Way.NONE) return@awaitEachGesture
            var time: Long
            do {
                val c = awaitPointerEvent().changes.find { it.id == down.id } ?: break
                if (view.pinching) {
                    // The first finger had already moved a little. That goes back.
                    if (way == Way.SIDE) view.letGo(0f, 1000) else view.letGoAll(0f)
                    break
                }
                speed.addPointerInputChange(c)
                follow(c, way, view, last, size.width, size.height)
                last = c.position
                time = c.uptimeMillis - down.uptimeMillis
                if (!c.pressed) end(way, view, speed, size.width, size.height, time)
            } while (c.pressed)
        }
    }.semantics {
        horizontalScrollAxisRange = ScrollAxisRange({ view.at }, { count - 1f })
        scrollBy { x, _ -> view.go(view.at.roundToInt() + sign(x).toInt()); true }
        pageLeft { if (view.at.roundToInt() == 0 && view.discover.on) view.discover.open() else view.go(view.at.roundToInt() - 1); true }
        pageRight { view.go(view.at.roundToInt() + 1); true }
        customActions = listOf(
            CustomAccessibilityAction("All apps") { view.openAll(); true },
            CustomAccessibilityAction("Change pages") { view.edit(); true },
        )
    }
}

/** It hears every touch before the rest does, so nothing below it also does something with a second finger. */
private fun Modifier.pinches(view: HomeView, hand: HomeHand) = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var start = 0f
        try {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val on = e.changes.filter { it.pressed }
                if (on.isEmpty()) {
                    if (view.pinching) e.changes.forEach { it.consume() }
                    break
                }
                if (!view.pinching) {
                    if (on.size < 2 || hand.busy || view.covered || view.editing || view.painting || view.query.isNotEmpty()) continue
                    view.pinching = true
                    start = (on[0].position - on[1].position).getDistance()
                }
                e.changes.forEach { it.consume() }
                if (on.size < 2 || view.editing) continue
                val now = (on[0].position - on[1].position).getDistance()
                if (now < start * PINCH && start - now > viewConfiguration.touchSlop * 2) {
                    view.stopTyping()
                    view.edit()
                }
            }
        } finally {
            view.pinching = false
        }
    }
}

private fun follow(c: PointerInputChange, way: Way, view: HomeView, last: androidx.compose.ui.geometry.Offset, width: Int, height: Int) {
    if (way == Way.SIDE) view.drag((last.x - c.position.x) / width) else view.dragAll((last.y - c.position.y) / (height * UP))
    c.consume()
}

private fun end(way: Way, view: HomeView, speed: VelocityTracker, width: Int, height: Int, time: Long) {
    val v = speed.calculateVelocity()
    if (way == Way.SIDE) view.letGo(-v.x / width, time) else view.letGoAll(-v.y / (height * UP))
}

/** From here on the finger is ours: the buttons below it don't hear anything any more. */
private suspend fun AwaitPointerEventScope.carry(id: PointerId, from: androidx.compose.ui.geometry.Offset, slop: Float, hand: HomeHand) {
    var moving = false
    while (true) {
        val e = awaitPointerEvent(PointerEventPass.Initial)
        val c = e.changes.find { it.id == id }
        // Android ends a touch that it takes away from us with one that is already used.
        val taken = c == null || c.isConsumed
        e.changes.forEach { it.consume() }
        if (c == null || !c.pressed) {
            if (moving) hand.drop(cancelled = taken)
            return
        }
        if (!moving && (c.position - from).getDistance() > slop * 1.5f) {
            moving = true
            hand.lift(c.position)
        } else if (moving) hand.move(c.position)
    }
}
