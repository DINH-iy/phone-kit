package nl.phonekit

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** All apps, with a tick on those that are on the home screen. A tap puts one on the page you were looking at, or takes it off. */
@Composable
fun AppPicker(state: HomeState, view: HomeView, close: () -> Unit) {
    val desk = state.desk ?: return
    val there = remember(desk) { desk.placed() }

    fun turn(a: App) {
        val page = desk.pages.getOrNull(view.at.roundToInt())?.id ?: desk.home
        val on = a.key in there
        state.change(if (on) desk.without(a.key) else desk.add(Item(a.key, page, 0, 0)))
        if (on) view.say("${a.label} removed") { state.change(desk) } else view.say("${a.label} added")
    }

    Picker("Apps", state, close) { a -> Tick(a, a.app.key in there) { turn(a.app) } }
}

/** All apps, with a number on your favourites: their place in the row above the list of all apps. */
@Composable
fun FavouritePicker(state: HomeState, view: HomeView, close: () -> Unit) {
    val chosen = state.rows.favourites
    Picker("Favourites", state, close) { a ->
        val at = chosen.indexOf(a.app.key)
        Tick(a, at >= 0, "${at + 1}") {
            if (!state.favour(a.app.key)) view.fullRow()
        }
    }
}

fun HomeView.fullRow() = say("There is room for ${Desk.COLUMNS}. Tap one of them to take it out.")

@Composable
private fun Picker(title: String, state: HomeState, close: () -> Unit, app: @Composable (HomeApp) -> Unit) {
    var query by remember { mutableStateOf("") }
    val shown = remember(state.apps, query) { state.find(query.trim().lowercase()) }
    BackHandler(onBack = close)
    // The home screen is still there underneath, but it may not feel this finger.
    Column(Modifier.pointerInput(Unit) { }.page().imePadding()) {
        Title(title, close)
        SearchList(query, "Search apps") { query = it }
        LazyVerticalGrid(
            GridCells.Fixed(Desk.COLUMNS), Modifier.fillMaxSize(),
            contentPadding = PaddingValues(12.dp, 24.dp, 12.dp, 72.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
        ) { items(shown, key = { it.app.key }) { app(it) } }
    }
}

/** An app with a tick when it is [on], or with a [number] instead of the tick. */
@Composable
private fun Tick(a: HomeApp, on: Boolean, number: String? = null, turn: () -> Unit) {
    val kit = LocalKit.current
    Column(
        Modifier.fillMaxWidth().heightIn(min = Places.CELL).toggleable(on, null, null, role = Role.Checkbox) { turn() }
            .semantics { contentDescription = a.app.label },
        Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(HomeState.ICON.dp).drawBehind { drawIcon(a.icon, Color(kit.tile)) }) {
            if (on) Box(
                Modifier.align(Alignment.TopEnd).offset(7.dp, (-7).dp).size(24.dp).background(Color(kit.screen), CircleShape),
                Alignment.Center,
            ) {
                Box(Modifier.size(20.dp).background(Color(kit.accent), CircleShape), Alignment.Center) {
                    if (number == null) Drawing("M6.500 12.500l3.800 3.800L17.500 8.500", Color(kit.onAccent), 2.8f, Modifier.size(16.dp))
                    else Words(number, 12, 14, 700, color = Color(kit.onAccent))
                }
            }
        }
        NameWords(a.app.label)
    }
}
