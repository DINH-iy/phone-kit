package nl.phonekit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import java.time.LocalDate
import java.time.YearMonth

/** The wallpaper shines through more than with the other cards, like on the pictures it was made after. */
val Kit.glass get() = Color(if (dark) 0xC41A1A1C else 0xD9F6F6F6)

/** A month on the home screen, [first] to begin with. Without [live] it is only there to look at. */
@Composable
fun CalendarWidget(modifier: Modifier, card: RoundedCornerShape, back: Color, live: Boolean, first: YearMonth? = null) {
    val c = LocalContext.current
    remember { CalendarBox.load(c) }
    var month by remember { mutableStateOf(first ?: YearMonth.from(CalendarBox.today)) }
    if (live) LifecycleStartEffect(Unit) {
        CalendarBox.watch()
        // Coming back it is about now again.
        month = YearMonth.from(CalendarBox.today)
        onStopOrDispose { CalendarBox.leave() }
    }
    val kit = LocalKit.current
    val screen = LocalView.current
    val here = remember { arrayOf(Rect.Zero) }
    fun open(d: LocalDate, new: Boolean = false) = CalendarActivity.open(screen, here[0], d, new)
    val today = CalendarBox.today
    val at = modifier.onGloballyPositioned { here[0] = it.boundsInWindow() }.clip(card).background(back)
    if (!CalendarBox.allowed) return Box(
        at.then(if (live) Modifier.clickable(null, null, role = Role.Button) { open(today) } else Modifier).padding(20.dp), Alignment.Center,
    ) { Words("Tap to see your calendar", 15, 20, 500, align = TextAlign.Center) }
    val now = LocalDensity.current
    BoxWithConstraints(at) {
        val low = maxHeight < 300.dp
        val narrow = maxWidth < 250.dp
        CompositionLocalProvider(LocalDensity provides Density(now.density, now.fontScale.coerceAtMost(1.2f))) {
            Column(Modifier.fillMaxSize().padding(start = 6.dp, end = 4.dp, bottom = if (low) 4.dp else 10.dp)) {
                val size = if (low || narrow) 40.dp else 48.dp
                Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 4.dp, top = if (low) 0.dp else 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Press(size, "M14.500 6l-6 6l6 6", "Previous month", Spots.BACK, live) { month = month.minusMonths(1) }
                    val title = month.title()
                    Line(
                        if (narrow) title.substringBefore(' ') else title, 15, 600,
                        (if (live) Modifier.clickable(null, null, onClickLabel = "Open the calendar", role = Role.Button) { open(if (YearMonth.from(today) == month) today else month.atDay(1)) } else Modifier)
                            // As wide as the longest one, so the arrows stay under your finger.
                            .semantics { liveRegion = LiveRegionMode.Polite }.widthIn(min = (if (narrow) 38.dp else 80.dp) * LocalDensity.current.fontScale)
                            .padding(horizontal = 2.dp, vertical = 10.dp).wrapContentWidth(),
                    )
                    Press(size, "M9.500 6l6 6l-6 6", "Next month", Spots.NEXT, live) { month = month.plusMonths(1) }
                    Spacer(Modifier.weight(1f))
                    Press(size, CROSSED, "Add event", Spots.ADD, live) { open(if (YearMonth.from(today) == month) today else month.atDay(1), new = true) }
                    Box(Modifier.size(size).spot(Spots.NOW), Alignment.Center) { if (live) TodayButton { month = YearMonth.from(CalendarBox.today) } else TodayButton { } }
                }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val columns = Columns(maxWidth, CalendarBox.choices.numbers)
                    Column {
                        WeekLetters(columns, Modifier.padding(bottom = 3.dp), 11)
                        BoxWithConstraints(Modifier.weight(1f)) {
                            val weeks = month.weeks(CalendarBox.choices.sundayFirst)
                            val high = maxHeight
                            // Names only where at least two fit. The same for every month, so the look doesn't jump.
                            val names = if (high / 5 >= 58.dp * LocalDensity.current.fontScale) 1f else 0f
                            MonthGrid(month, high / weeks, high, null, { names }, Modifier.fillMaxSize()) { if (live) open(it) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Press(size: Dp, mark: String, label: String, spot: String, live: Boolean, press: () -> Unit) = Box(
    Modifier.size(size).spot(spot).then(if (live) Modifier.clickable(null, null, role = Role.Button, onClick = press) else Modifier).semantics { contentDescription = label }, Alignment.Center,
) { Drawing(mark, Color(LocalKit.current.text), 2f, Modifier.size(22.dp)) }
