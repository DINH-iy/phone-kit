package nl.phonekit

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The card before the first page, like on the S22: it switches Google Discover on and off. */
@Composable
fun DiscoverCard(discover: Discover, wide: Dp, high: Dp, /** It is in the middle. Otherwise a tap only brings it there. */ mid: Boolean, come: () -> Unit) {
    val light = if (LocalKit.current.dark) .14f else .3f
    val shown by animateFloatAsState(if (discover.on) 1f else .4f, tween(200))
    val tap = if (mid) Modifier.toggleable(discover.on, null, null, role = Role.Switch, onValueChange = discover::switch).semantics { contentDescription = "Google Discover" }
    else Modifier.clickable(null, null, onClick = come).semantics { contentDescription = "Google Discover" }
    Column(
        Modifier.offset(y = 59.dp).size(wide, high).clip(RoundedCornerShape(28.dp)).background(Color.White.copy(alpha = light)).then(tap).padding(20.dp, 12.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(48.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            WallWords(if (discover.on) "On" else "Off", 17, 22, 500)
            Toggle(discover.on)
        }
        Column(Modifier.fillMaxWidth().height(wide * .78f).graphicsLayer { alpha = shown }.clip(RoundedCornerShape(20.dp)).background(Color(0xFFF7F7F7))) {
            Words("Google Discover", 17, 22, 600, Modifier.padding(20.dp, 18.dp, 20.dp, 10.dp), Color(0xFF1F1F1F))
            Canvas(Modifier.fillMaxSize()) { news() }
        }
        Box(Modifier.fillMaxWidth(), Alignment.Center) { WallWords("Swipe right on the first page to open it", 14, 19, 500) }
    }
}

private val GREY = Color(0xFFE8EAED)
private val GREEN = Color(0xFF34A853)
private val RED = Color(0xFFEA4335)
private val YELLOW = Color(0xFFFBBC04)
private val BLUE = Color(0xFF4285F4)
private val BLACK = Color(0xFF2B2C30)

/** Three cards with news: a plant, music and games, and shopping. On a grid that is 240 wide. */
private fun DrawScope.news() = clipRect { scale(size.width / 240, Offset.Zero) {
    newsCard(-58f, 14f, Color(0xFFE2F1E6)) { x, y ->
        for ((lean, tall) in listOf(-26f to 46f, -13f to 62f, 0f to 72f, 13f to 58f, 26f to 42f)) drawPath(Path().apply {
            moveTo(x + 72 + lean * .35f - 6, y + 84)
            quadraticTo(x + 72 + lean * .5f - 6, y + 84 - tall * .5f, x + 72 + lean, y + 84 - tall)
            quadraticTo(x + 72 + lean * .5f + 8, y + 84 - tall * .5f, x + 72 + lean * .35f + 6, y + 84)
        }, GREEN)
        drawRect(Color(0xFFC9CBD0), Offset(x + 52, y + 78), Size(40f, 12f))
    }
    newsCard(182f, 14f, Color(0xFFFEF3D9)) { x, y ->
        drawArc(Color(0xFFCFD1D6), 180f, 180f, false, Offset(x + 30, y + 14), Size(22f, 36f), style = Stroke(2.5f))
        drawRect(YELLOW, Offset(x + 18, y + 32), Size(60f, 58f))
        drawLine(Color.White, Offset(x + 18, y + 62), Offset(x + 78, y + 46), 4f)
        drawLine(GREEN, Offset(x + 18, y + 70), Offset(x + 78, y + 54), 3f)
    }
    newsCard(62f, 2f, Color(0xFFEFF1F3)) { x, y ->
        drawCircle(BLACK, 38f, Offset(x + 14, y + 74))
        drawCircle(GREY, 14f, Offset(x + 14, y + 74))
        drawCircle(BLACK, 2.5f, Offset(x + 14, y + 74))
        drawCircle(YELLOW, 4f, Offset(x + 74, y + 12), style = Stroke(2.2f))
        drawLine(BLUE, Offset(x + 52, y + 42), Offset(x + 62, y + 46), 2.4f, StrokeCap.Round)
        drawLine(BLUE, Offset(x + 59, y + 39), Offset(x + 55, y + 49), 2.4f, StrokeCap.Round)
        drawPath(Path().apply { moveTo(x + 58, y + 16); lineTo(x + 63, y + 22); lineTo(x + 58, y + 28); lineTo(x + 53, y + 22); close() }, RED, style = Stroke(2.2f))
        drawPath(Path().apply { moveTo(x + 76, y + 52); cubicTo(x + 64, y + 30, x + 76, y + 20, x + 82, y + 32); cubicTo(x + 88, y + 44, x + 98, y + 36, x + 91, y + 22) }, GREEN, style = Stroke(2.4f, cap = StrokeCap.Round))
        // The game controller.
        drawRoundRect(Color(0xFFD5D8DD), Offset(x + 58, y + 52), Size(40f, 24f), CornerRadius(12f))
        drawRoundRect(Color(0xFFD5D8DD), Offset(x + 58, y + 56), Size(13f, 32f), CornerRadius(6.5f))
        drawRoundRect(Color(0xFFD5D8DD), Offset(x + 85, y + 56), Size(13f, 32f), CornerRadius(6.5f))
        drawCircle(YELLOW, 2f, Offset(x + 88, y + 58))
        drawCircle(GREEN, 2f, Offset(x + 92, y + 63))
        drawCircle(RED, 2f, Offset(x + 84, y + 63))
    }
} }

/** A picture with lines of text under it. [what] draws the picture, from its top left. */
private fun DrawScope.newsCard(x: Float, y: Float, back: Color, what: DrawScope.(Float, Float) -> Unit) {
    drawRoundRect(Color(0x14000000), Offset(x - 1, y - 1), Size(118f, 190f), CornerRadius(13f))
    drawRoundRect(Color.White, Offset(x, y), Size(116f, 190f), CornerRadius(12f))
    drawRoundRect(back, Offset(x + 8, y + 9), Size(100f, 84f), CornerRadius(8f))
    clipRect(x + 8, y + 9, x + 108, y + 93) { what(x + 8, y + 9) }
    drawCircle(GREY, 8f, Offset(x + 17, y + 109))
    drawRect(GREY, Offset(x + 32, y + 101), Size(76f, 5f))
    drawRect(GREY, Offset(x + 32, y + 112), Size(46f, 5f))
}
