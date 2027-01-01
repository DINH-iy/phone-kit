@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package nl.phonekit

import android.graphics.Typeface
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Parking looks like the apps of the Pixel itself: the colours of the wallpaper, Google's own letters and its own parts.

/** The letters of the Pixel. Another phone doesn't have them. */
val pixelFace: FontFamily by lazy {
    val name = listOf("google-sans-flex", "google-sans-text").find { Typeface.create(it, Typeface.NORMAL) != Typeface.DEFAULT }
    if (name == null) figtree else FontFamily(listOf(400, 500, 600, 700).map { Font(DeviceFontFamilyName(name), FontWeight(it)) })
}

@Composable
fun ParkTheme(content: @Composable () -> Unit) {
    val c = LocalContext.current
    // Other colours or another font size: look again.
    LocalConfiguration.current
    val letters = remember {
        fun TextStyle.own() = copy(fontFamily = pixelFace)
        Typography().run {
            Typography(
                displayLarge.own(), displayMedium.own(), displaySmall.own(), headlineLarge.own(), headlineMedium.own(), headlineSmall.own(), titleLarge.own(), titleMedium.own(), titleSmall.own(),
                bodyLarge.own(), bodyMedium.own(), bodySmall.own(), labelLarge.own(), labelMedium.own(), labelSmall.own(),
            )
        }
    }
    MaterialExpressiveTheme(colorScheme = if (Build.VERSION.SDK_INT >= 31) dynamicDarkColorScheme(c) else darkColorScheme(), typography = letters) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface, content = content)
    }
}

@Composable
fun Txt(text: String, size: Float, weight: Int = 400, modifier: Modifier = Modifier, quiet: Boolean = false, lines: Int = Int.MAX_VALUE, color: Color = Color.Unspecified, align: TextAlign = TextAlign.Start) {
    val on = LocalContentColor.current
    Text(
        text, modifier, if (color != Color.Unspecified) color else if (!quiet) on else if (on == MaterialTheme.colorScheme.onSurface) MaterialTheme.colorScheme.onSurfaceVariant else on.copy(alpha = .78f),
        style = TextStyle(fontSize = size.sp, lineHeight = (size * 1.32f).sp, fontWeight = FontWeight(weight), fontFamily = pixelFace, textAlign = align), maxLines = lines, overflow = TextOverflow.Ellipsis,
    )
}

object ParkMarks {
    const val WALK = "M13 3.200a1.400 1.400 0 1 0 .01 0M9 21l2.500-6.500M14.500 21v-4.500L11.500 13.500 12.500 8l-3.500 1.800V13M12.500 8l2 3 3 1"
    const val TRANSIT = "M7.500 3.500h9a2.500 2.500 0 0 1 2.500 2.500v9a2.500 2.500 0 0 1-2.500 2.500h-9A2.500 2.500 0 0 1 5 15V6a2.500 2.500 0 0 1 2.500-2.500zM5 11h14M8.500 17.500l-2 3M15.500 17.500l2 3M8.500 14.200h.01M15.500 14.200h.01"
    const val PEOPLE = "M8.500 7.500a3.500 3.500 0 1 0 7 0a3.500 3.500 0 1 0-7 0zM5 20a7 7 0 0 1 14 0"
    const val CLOCK = "M3.500 12a8.500 8.500 0 1 0 17 0a8.500 8.500 0 1 0-17 0zM12 7v5l3.500 2"
    const val EURO = "M17.500 6.500a7 7 0 1 0 0 11M4 10.500h9M4 13.800h8"
    const val AIM = "M5.500 12a6.500 6.500 0 1 0 13 0a6.500 6.500 0 1 0-13 0zM12 2.500v3M12 18.500v3M2.500 12h3M18.500 12h3"
    const val SAVE = "M7 4h10a1.500 1.500 0 0 1 1.500 1.500V20L12 15.500 5.500 20V5.500A1.500 1.500 0 0 1 7 4z"
    const val STAR = "M12 4l2.400 5.100 5.600.7-4.100 3.800 1.100 5.500L12 16.400l-5 2.700 1.100-5.500L4 9.800l5.600-.7z"
    /** A finger on the glass, and one that stays there. */
    const val TAP = "M9 14V6.500a1.500 1.500 0 0 1 3 0V11.500l4.800 1a2 2 0 0 1 1.600 2.300l-.7 3.700a2.500 2.500 0 0 1-2.500 2h-3.300a3 3 0 0 1-2.300-1L5.800 15.700a1.400 1.400 0 0 1 2-2zM6.300 8.500a4.500 4.500 0 1 1 8.400 0"
    const val PLACE = "M12 21c-4.500-4.600-6.800-7.900-6.800-11a6.800 6.800 0 0 1 13.600 0c0 3.100-2.300 6.400-6.800 11zM9.600 10a2.400 2.400 0 1 0 4.800 0a2.400 2.400 0 1 0-4.800 0z"
    const val COPY = "M9 9h10v11H9zM5 15V4h10"
}

@Composable
fun ParkMark(path: String, size: Int = 20, color: Color = LocalContentColor.current, filled: Boolean = false) = Drawing(path, color, 1.9f, Modifier.size(size.dp), filled = filled)

/** A number with a drawing instead of a word. [says] is for who can't see it. */
@Composable
fun Small(mark: String, text: String, says: String, size: Float = 14f) = Row(Modifier.clearAndSetSemantics { contentDescription = says }, Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
    val on = if (LocalContentColor.current == MaterialTheme.colorScheme.onSurface) MaterialTheme.colorScheme.onSurfaceVariant else LocalContentColor.current.copy(alpha = .8f)
    ParkMark(mark, (size * 1.2f).toInt(), on)
    Txt(text, size, 500, color = on, lines = 1)
}

/** The biggest button is [main]. */
@Composable
fun ParkButton(label: String, modifier: Modifier = Modifier, main: Boolean = false, press: () -> Unit) = Button(
    press, ButtonDefaults.shapes(), modifier.heightIn(min = 48.dp), colors = if (main) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors(),
) { Txt(label, 15f, 500, lines = 1) }

@Composable
fun MarkButton(mark: String, label: String, modifier: Modifier = Modifier, press: () -> Unit) = IconButton(press, modifier.semantics { contentDescription = label }) { ParkMark(mark, 22) }

/** The shape of one of [all] in a list: together they are one rounded block, as in the settings of the phone. */
fun piece(i: Int, all: Int): Shape {
    val top = if (i == 0) 24.dp else 6.dp
    val low = if (i == all - 1) 24.dp else 6.dp
    return RoundedCornerShape(top, top, low, low)
}

@Composable
fun ParkCard(modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(24.dp), color: Color = MaterialTheme.colorScheme.surfaceContainerHigh, content: @Composable ColumnScope.() -> Unit) =
    Surface(modifier.fillMaxWidth(), shape, color) { Column(Modifier.padding(16.dp, 14.dp), Arrangement.spacedBy(10.dp), content = content) }

/** A choice from a list, with a slider. */
@Composable
fun SlideLine(label: String, value: String, all: Int, at: Int, change: (Int) -> Unit) = Column(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Txt(label, 16f, 400, Modifier.weight(1f))
        Txt(value, 16f, 600)
    }
    Slider(at.toFloat(), { change((it + .5f).toInt()) }, Modifier.semantics { contentDescription = "$label, $value" }, valueRange = 0f..(all - 1f), steps = all - 2)
}

@Composable
fun SwitchLine(label: String, on: Boolean, change: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
    Txt(label, 16f, 400, Modifier.weight(1f).padding(end = 12.dp))
    Switch(on, change, Modifier.semantics { contentDescription = label })
}
