package nl.phonekit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned

/** Where the buttons are in the picture of a widget, see [Out]. */
class Spots {
    val at = LinkedHashMap<String, Rect>()

    companion object {
        const val RENEW = "renew"
        const val BACK = "back"
        const val NEXT = "next"
        const val NOW = "now"
        const val ADD = "add"
        /** With the date after it. */
        const val DAY = "day "
    }
}

/** Only there while a picture is made. */
val LocalSpots = staticCompositionLocalOf<Spots?> { null }

@Composable
fun Modifier.spot(name: String): Modifier {
    val all = LocalSpots.current ?: return this
    return onGloballyPositioned { all.at[name] = it.boundsInRoot() }
}
