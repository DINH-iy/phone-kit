package nl.phonekit

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Android's widgets on our home screen. */
object Widgets {
    /** Widgets only do something while the home screen is seen. */
    fun seen(c: Context, now: Boolean) {}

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
