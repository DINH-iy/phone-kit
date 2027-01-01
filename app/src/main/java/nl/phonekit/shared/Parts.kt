package nl.phonekit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

val LocalKit = staticCompositionLocalOf<Kit> { error("no theme") }

@Composable
fun KitTheme(kit: Kit, content: @Composable () -> Unit) = CompositionLocalProvider(LocalKit provides kit, content = content)

@OptIn(ExperimentalTextApi::class)
val figtree = FontFamily(listOf(400, 500, 600).map {
    Font(R.font.figtree, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
})

@Composable
fun Words(
    text: String, size: Int, line: Int, weight: Int, modifier: Modifier = Modifier,
    color: Color = Color(LocalKit.current.text), align: TextAlign = TextAlign.Start,
) = BasicText(
    text, modifier,
    TextStyle(color, size.sp, FontWeight(weight), fontFamily = figtree, lineHeight = line.sp, textAlign = align),
)

/** A line drawing from the design, on a 24 x 24 grid unless told otherwise. */
@Composable
fun Drawing(
    path: String, color: Color, width: Float, modifier: Modifier,
    gridW: Float = 24f, filled: Boolean = false,
) {
    val p = remember(path) { PathParser().parsePathString(path).toPath() }
    Canvas(modifier) {
        scale(size.width / gridW, Offset.Zero) {
            if (filled) drawPath(p, color, style = Fill)
            drawPath(p, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, inside: PaddingValues = PaddingValues(16.dp, 6.dp), content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Color(LocalKit.current.card)).padding(inside), content = content)

@Composable
fun SwitchRow(label: String, on: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(on, role = Role.Switch, onValueChange = change),
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        Words(label, 16, 22, 500, Modifier.weight(1f))
        Toggle(on)
    }
}

/** Only the picture of a switch. */
@Composable
fun Toggle(on: Boolean) {
    val kit = LocalKit.current
    Box(Modifier.size(48.dp, 28.dp).clip(CircleShape).background(Color(if (on) kit.accent else kit.control))) {
        Box(
            Modifier.padding(start = if (on) 24.dp else 4.dp, top = 4.dp).size(20.dp).clip(CircleShape)
                .background(Color(if (on) kit.onAccent else kit.quiet))
        )
    }
}

/** A [plain] one shows no number. */
@Composable
fun SliderRow(label: String, value: Int, range: IntRange, plain: Boolean = false, wide: Dp = 96.dp, change: (Int) -> Unit) {
    val kit = LocalKit.current
    val send by rememberUpdatedState(change)
    val set = { v: Int -> send(v.coerceIn(range)) }
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Words(label, 16, 22, 500, (if (plain) Modifier.padding(end = 12.dp) else Modifier.width(wide)).clearAndSetSemantics { })
        Canvas(
            Modifier.weight(1f).height(48.dp)
                .semantics {
                    contentDescription = label
                    stateDescription = value.toString()
                    progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), range.first.toFloat()..range.last.toFloat())
                    setProgress { set(it.roundToInt()); true }
                }
                .pointerInput(range) {
                    val knob = 8.dp.toPx()
                    fun at(x: Float) =
                        range.first + ((x - knob) / (size.width - 2 * knob) * (range.last - range.first)).roundToInt()
                    // Up and down still scrolls the page; only a tap or a sideways drag moves the slider.
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { c, _ -> c.consume(); set(at(c.position.x)) }
                        if (drag != null) horizontalDrag(drag.id) { it.consume(); set(at(it.position.x)) }
                        else currentEvent.changes.find { it.id == down.id }
                            ?.takeIf { !it.pressed && !it.isConsumed }?.let { set(at(it.position.x)) }
                    }
                }
        ) {
            val knob = 8.dp.toPx()
            val bar = 8.dp.toPx()
            val y = center.y
            val x = knob + (size.width - 2 * knob) * (value - range.first) / (range.last - range.first)
            val round = CornerRadius(bar / 2)
            drawRoundRect(Color(kit.control), Offset(0f, y - bar / 2), Size(size.width, bar), round)
            drawRoundRect(Color(kit.accent), Offset(0f, y - bar / 2), Size(x, bar), round)
            drawCircle(Color(kit.accent), knob, Offset(x, y))
        }
        if (!plain) Words(value.toString(), 15, 20, 400, Modifier.width(50.dp).clearAndSetSemantics { }, Color(kit.quiet), TextAlign.End)
    }
}

@Composable
fun RoundButton(label: String, onClick: () -> Unit, modifier: Modifier, back: Int, front: Int, size: Int, spoken: String = label) =
    Box(
        modifier.clip(CircleShape).background(Color(back)).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = spoken },
        Alignment.Center,
    ) { Words(label, size, 22, 600, Modifier.clearAndSetSemantics { }, Color(front)) }
