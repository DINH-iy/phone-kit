package nl.phonekit

import android.animation.ValueAnimator
import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlin.math.ceil

/** Colours from the design that only the home screen uses, next to the ones in [Kit]. */
val Kit.field get() = Color(if (dark) 0xED1E1E1E else 0xF2F3F3F3)
val Kit.folder get() = Color(if (dark) 0x9E181818 else 0xBDE8E8E8)
val Kit.veil get() = Color(if (dark) 0x73141414 else 0x9EDEDEDE)
val Kit.cloud get() = Color(if (dark) 0xFFF2F2F2 else 0xFF959595)

/** The name of an app or folder, on a screen of our own. */
@Composable
fun NameWords(text: String, modifier: Modifier = Modifier) = IconName(
    text, TextStyle(Color(LocalKit.current.text), 13.sp, FontWeight(500), fontFamily = figtree, lineHeight = 17.sp, textAlign = TextAlign.Center), 3, modifier,
)

/**
 * The name under an icon, on two lines when it needs them, or else on three, but never more than [lines]. All names have
 * the same size. Only when one word is wider than the place, its letters stand a bit narrower. It may stick out below
 * the place of the icon.
 */
@Composable
fun IconName(text: String, style: TextStyle, lines: Int, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer(NARROW.size + 2)
    val drawn = remember { mutableStateOf<TextLayoutResult?>(null) }
    Layout({}, modifier.padding(horizontal = 2.dp).wrapContentHeight(Alignment.Top, unbounded = true).drawBehind { drawn.value?.let { drawText(it) } }) { _, room ->
        fun fit(most: Int, wide: Float) = measurer.measure(
            text, if (wide == 1f) style else style.copy(textGeometricTransform = TextGeometricTransform(wide)), TextOverflow.Ellipsis, maxLines = most,
            constraints = Constraints(maxWidth = room.maxWidth),
        )
        fun TextLayoutResult.whole() = !hasVisualOverflow && (0 until lineCount - 1).none {
            val end = getLineEnd(it)
            text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit()
        }
        val words = if (lines == 1) fit(1, 1f) else fit(2, 1f).takeIf { it.whole() }
            ?: NARROW.firstNotNullOfOrNull { wide -> fit(lines, wide).takeIf { it.whole() } } ?: fit(lines, 1f)
        drawn.value = words
        layout(words.size.width, words.size.height) {}
    }
}

private val NARROW = listOf(1f, .95f, .9f, .85f)

/** White text straight on the wallpaper. The dark edge keeps it readable on any picture. */
@Composable
fun WallWords(
    text: String, size: Int, line: Int, weight: Int, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Start,
) = BasicText(text, modifier, wallStyle(size, line, weight, align), overflow = TextOverflow.Ellipsis, maxLines = 1)

@Composable
fun wallStyle(size: Int, line: Int, weight: Int, align: TextAlign): TextStyle {
    val dp = LocalDensity.current.density
    return remember(size, line, weight, align, dp) {
        TextStyle(
            Color.White, size.sp, FontWeight(weight), fontFamily = figtree, lineHeight = line.sp, textAlign = align,
            shadow = Shadow(SHADOW, Offset(0f, dp), 2.5f * dp),
        )
    }
}

private val SHADOW = Color(0xBF000000)

private val pin = listOf(Stroke("M7 15.5C3.2 11.6 1.5 9 1.5 6.3a5.5 5.5 0 0 1 11 0C12.5 9 10.8 11.6 7 15.5zM7 4.2a2 2 0 1 0 0 4a2 2 0 0 0 0-4z"))

@Composable
fun Pin(modifier: Modifier, shadow: Boolean = true) = Shapes(pin, 14f, { Color.White }, shadow, modifier.size(14.dp, 16.dp))

/** For the button that asks for new weather. */
class Renewing(val busy: Boolean, val press: () -> Unit)

/** It turns as long as it is being asked. It looks as big as its [modifier] says, but there is more room around it to touch. */
@Composable
fun RenewButton(renew: Renewing, colour: Color, shadow: Boolean, modifier: Modifier) {
    val turn = remember { Animatable(0f) }
    LaunchedEffect(renew.busy) {
        if (!ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        if (renew.busy) while (true) turn.animateTo(turn.value + 360, tween(900, easing = LinearEasing))
        // The round that it was in is finished.
        turn.animateTo(ceil(turn.value / 360) * 360, tween(500, easing = LinearOutSlowInEasing))
        turn.snapTo(0f)
    }
    Box(modifier, Alignment.Center) {
        Box(
            Modifier.requiredSize(44.dp).spot(Spots.RENEW).clickable(null, null, role = Role.Button, onClick = renew.press)
                .semantics { contentDescription = "Update the weather" },
            Alignment.Center,
        ) {
            // Without animations it gets faint instead.
            val faint = renew.busy && !ValueAnimator.areAnimatorsEnabled()
            Shapes(RENEW, 24f, { colour }, shadow, Modifier.size(19.dp).graphicsLayer { rotationZ = turn.value; alpha = if (faint) .4f else 1f })
        }
    }
}

private val RENEW = listOf(Stroke(Marks.RENEW, 2.2f))

/** The small weather, with this many of the coming [days]. */
@Composable
fun WeatherNow(r: Report, days: Int, /** The drawings move for a while. */ alive: Boolean = false) {
    val now = r.current()
    Column(Modifier, Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        // On both sides as much room as the button in the corner needs.
        Row(Modifier.padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically) {
            Pin(Modifier)
            WallWords(r.place, 16, 20, 500, Modifier.weight(1f, fill = false).padding(start = 5.dp).clearAndSetSemantics { })
        }
        Row(Modifier.clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically) {
            SkyDrawing(now.sky, now.light, Color.White, 44.dp, true, alive = alive)
            WallWords("${now.degrees}°", 42, 46, 400, Modifier.padding(start = 10.dp, end = if (days > 0) 18.dp else 0.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                r.nextDays(days).forEach { d ->
                    Column(Modifier.widthIn(min = 34.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
                        SkyDrawing(d.sky, true, Color.White, 30.dp, true, alive = alive)
                        WallWords(d.date.short(), 14, 17, 600)
                    }
                }
            }
        }
    }
}

/** The big weather: now, the next hours and the coming days, as much as there is room for. A tap on a day goes to [open]. */
@Composable
fun WeatherCard(r: Report, clock24: Boolean, modifier: Modifier, renew: Renewing? = null, alive: Boolean = false, open: ((LocalDate) -> Unit)? = null) {
    val kit = LocalKit.current
    val now = r.current()
    val quiet = Color(kit.quiet)
    BoxWithConstraints(modifier.padding(16.dp, 12.dp, 16.dp, 14.dp)) {
        // With big letters every line is higher.
        val text = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val hours = (maxWidth / (50.dp * text)).toInt().coerceIn(3, 6)
        val left = maxHeight - 42.dp * text - 10.dp
        val days = if (left < HOURS * text) 0 else ((left - HOURS * text - 8.dp) / (32.dp * text)).toInt().coerceIn(0, 6)
        val today = r.today()
        // Narrow, or with big letters, there isn't room for everything next to each other.
        val big = bigger()
        val names = maxWidth >= 120.dp + 45.dp * big
        val long = maxWidth >= 128.dp + 110.dp * big
        val chance = maxWidth >= 134.dp + 65.dp * big
        Column(Modifier.fillMaxSize(), Arrangement.spacedBy(10.dp)) {
            val spoken = "${r.place}, ${now.degrees} degrees, ${now.sky.label}" + today?.let { ", high ${it.high}, low ${it.low}" }.orEmpty()
            Row(
                Modifier.fillMaxWidth().padding(end = if (renew != null) 28.dp else 0.dp).clearAndSetSemantics { contentDescription = spoken },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SkyDrawing(now.sky, now.light, kit.cloud, 38.dp, false, pale = !kit.dark, alive = alive)
                Words("${now.degrees}°", 32, 38, 400, Modifier.padding(start = 10.dp))
                if (names) Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    BasicText(
                        r.place, Modifier, TextStyle(Color(kit.text), 14.sp, FontWeight(600), fontFamily = figtree, lineHeight = 18.sp),
                        overflow = TextOverflow.Ellipsis, maxLines = 1,
                    )
                    today?.let { Words("${it.high}° / ${it.low}°", 13, 18, 400, color = quiet) }
                }
            }
            if (left >= HOURS * text) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                r.nextHours(hours).forEach { h ->
                    val time = h.time.clock(clock24)
                    Column(
                        Modifier.widthIn(min = 44.dp).clearAndSetSemantics { contentDescription = "$time, ${h.degrees} degrees, ${h.sky.label}" },
                        Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally,
                    ) {
                        Words(time, 13, 16, 400, color = quiet)
                        SkyDrawing(h.sky, h.light, kit.cloud, 22.dp, false, pale = !kit.dark)
                        Words("${h.degrees}°", 14, 16, 600)
                    }
                }
            }
            if (days > 0) Column(Modifier.weight(1f)) {
                r.nextDays(days).forEach { d ->
                    val known = remember(r, d) { r.hoursOf(d.date).isNotEmpty() }
                    DayRow(d, Modifier.weight(1f), long, chance, if (known && open != null) ({ open(d.date) }) else null)
                }
            }
        }
        if (renew != null) RenewButton(renew, quiet, false, Modifier.align(Alignment.TopEnd).offset(x = 4.dp).size(24.dp))
    }
}

/** How high the row with the next hours is. */
private val HOURS = 58.dp

@Composable
private fun DayRow(d: Day, modifier: Modifier, long: Boolean, chance: Boolean, press: (() -> Unit)?) {
    val kit = LocalKit.current
    val quiet = Color(kit.quiet)
    val spoken = "${d.date.long()}, ${d.sky.label}, high ${d.high}, low ${d.low}" + d.rain?.let { ", $it percent chance of rain" }.orEmpty()
    val tap = if (press == null) Modifier else Modifier.clickable(null, null, onClickLabel = "Open this day", role = Role.Button, onClick = press)
    Box(modifier.fillMaxWidth().then(if (press == null) Modifier else Modifier.spot(Spots.DAY + d.date)).then(tap).semantics { contentDescription = spoken }, Alignment.Center) {
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically) {
            Words(if (long) d.date.long() else d.date.short(), 14, 24, 600, Modifier.weight(1f))
            if (d.rain != null && chance) {
                Drawing(Marks.DROP, quiet, 2f, Modifier.size(13.dp))
                Words("${d.rain}%", 13, 18, 400, Modifier.widthIn(min = 38.dp).padding(start = 3.dp), quiet)
            }
            SkyDrawing(d.sky, true, kit.cloud, 24.dp, false, Modifier.padding(start = 14.dp), pale = !kit.dark)
            Words("${d.high}°", 14, 18, 600, Modifier.widthIn(min = 42.dp), align = TextAlign.End)
            Words("${d.low}°", 14, 18, 400, Modifier.widthIn(min = 38.dp), quiet, TextAlign.End)
        }
    }
}
