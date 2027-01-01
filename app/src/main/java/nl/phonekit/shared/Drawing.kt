package nl.phonekit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

// The app Parking for the family uses this too, see parking-app.

@OptIn(ExperimentalTextApi::class)
val figtree = FontFamily(listOf(400, 500, 600).map {
    Font(R.font.figtree, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
})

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
