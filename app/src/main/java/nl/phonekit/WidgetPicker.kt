package nl.phonekit

import androidx.compose.runtime.Composable

/** All widgets on this phone, by app. [add] gets the number Android gave the widget and how big it likes to be. */
@Composable
fun WidgetPicker(act: HomeActivity, places: Places, close: () -> Unit, add: (id: Int, w: Int, h: Int) -> Unit) {
}
