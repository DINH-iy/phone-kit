package nl.phonekit

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Android's widgets on our home screen. */
object Widgets {
    /** Widgets only do something while the home screen is seen. */
    fun seen(c: Context, now: Boolean) {}

    /** How it looks right now, to draw under your finger while you move it. */
    fun picture(id: Int): androidx.compose.ui.graphics.ImageBitmap? = null

    /** True when a swipe up or down is for the widget itself. */
    fun scrolls(id: Int) = false
    fun canConfigure(c: Context, id: Int) = false
    fun configure(act: HomeActivity, id: Int) {}

    /** Widgets with another number are left over and go away. */
    fun keepOnly(c: Context, ids: Set<Int>) {}

    /** The widget was taken off the home screen. */
    fun delete(c: Context, id: Int) {}

    /** How many columns and rows a widget may have. */
    fun columns(c: Context, id: Int): IntRange = 1..Desk.COLUMNS
    fun rows(c: Context, id: Int): IntRange = 1..Desk.ROWS
}

/** One widget. It never handles holding or swiping sideways: the page does that. */
@Composable
fun WidgetBox(id: Int, modifier: Modifier) {
    Box(modifier)
}
