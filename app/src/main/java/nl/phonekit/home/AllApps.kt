package nl.phonekit

import android.graphics.Rect
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * Every app on the phone, by name, below two rows with the ones you use. Swipe up to open it, pull it down to close it.
 * It is made once, a moment after the home screen, so it opens smoothly. While it is away it isn't on the screen and
 * costs nothing.
 */
@Composable
fun AllApps(state: HomeState, view: HomeView, hand: HomeHand, places: Places, start: (HomeApp, Rect) -> Unit) {
    var warm by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(1500)
        warm = true
    }
    if (!warm && !view.allOpen && view.all.value == 0f) return
    val kit = LocalKit.current
    val list = rememberLazyGridState()
    val height = LocalWindowInfo.current.containerSize.height
    LaunchedEffect(view.allOpen, state.rows) { if (!view.allOpen) list.scrollToItem(0) }
    val field = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(view.typing) {
        if (!view.typing) return@LaunchedEffect
        snapshotFlow { view.all.value > 0f }.first { it } // Before that the field isn't on the screen.
        withFrameNanos { }
        field.requestFocus()
        withFrameNanos { }
        keyboard?.show()
        view.typing = false // Only now: this starts the effect again.
    }
    val pull = remember(height) { Pull(view, height) }
    SideEffect {
        view.peekAll = {
            val seen = list.layoutInfo
            "$pull, list at ${list.firstVisibleItemIndex}+${list.firstVisibleItemScrollOffset} of ${seen.totalItemsCount}, seen ${seen.visibleItemsInfo.size} in ${seen.viewportSize}, " +
                "scrolling ${list.isScrollInProgress}, up ${list.canScrollForward}, down ${list.canScrollBackward}"
        }
    }
    val query = if (view.allOpen) view.query.trim().lowercase() else ""
    val shown = remember(state.apps, query) { state.find(query) }
    val recent = remember(state.apps, state.rows) { state.rows.recent.mapNotNull(state.apps::get) }
    val favourites = remember(state.apps, state.rows) { state.rows.favourites.mapNotNull(state.apps::get) }
    // Otherwise the list stays at the app that was at the top before.
    DisposableEffect(query) {
        list.requestScrollToItem(0)
        onDispose { }
    }
    Box(
        Modifier.fillMaxSize().layout { inside, room ->
            val all = inside.measure(room)
            layout(all.width, all.height) { if (view.all.value > 0f) all.place(0, 0) }
        }.graphicsLayer { alpha = view.all.value }.background(kit.veil).then(if (view.picking != null) Modifier.clearAndSetSemantics { } else Modifier)
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer { translationY = (1f - view.all.value) * 160.dp.toPx() }) {
            SearchField(view, Modifier.offset(20.dp, TOP).size(places.width - 40.dp, 52.dp), field)
            CompositionLocalProvider(LocalMarks provides hand.inList) {
                LazyVerticalGrid(
                    GridCells.Fixed(Desk.COLUMNS), Modifier.padding(top = TOP + 64.dp).fillMaxSize().nestedScroll(pull), list,
                    PaddingValues(12.dp, 12.dp, 12.dp, 72.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    val cell = Modifier.fillMaxWidth().heightIn(min = Places.CELL)
                    if (query.isEmpty()) {
                        fun row(apps: List<HomeApp>, why: String) = items(apps, key = { HomeHand.TOP + it.app.key }) {
                            AppButton(it, cell.semantics { stateDescription = why }, Label.WALL, HomeHand.TOP + it.app.key, start)
                        }
                        row(recent, "Recent")
                        // The favourites always start on a row of their own.
                        if (recent.size in 1..<Desk.COLUMNS) item("gap", { GridItemSpan(Desk.COLUMNS - recent.size) }) { }
                        row(favourites, "Favourite")
                        if (favourites.size < Desk.COLUMNS) item("choose") {
                            PlusButton("Favourites", "Choose favourites", cell) { view.stopTyping(); view.picking = Pick.FAVOURITES }
                        }
                        item("line", { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.padding(horizontal = 8.dp).height(1.dp).background(Color(kit.border)).semantics {
                                heading()
                                contentDescription = "All apps"
                            })
                        }
                    }
                    items(shown, key = { it.app.key }) { AppButton(it, cell, Label.WALL, start = start) }
                }
            }
        }
    }
}

/** An empty place to put something in. */
@Composable
private fun PlusButton(name: String, spoken: String, modifier: Modifier, press: () -> Unit) = Column(
    modifier.clickable(null, null, role = Role.Button, onClick = press).semantics { contentDescription = spoken },
    Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally,
) {
    Box(Modifier.size(HomeState.ICON.dp).background(Color(0x33FFFFFF), RoundedCornerShape(20.dp)), Alignment.Center) {
        Drawing("M12 6v12M6 12h12", Color.White, 1.8f, Modifier.size(26.dp))
    }
    WallWords(name, 13, 17, 500, Modifier.clearAndSetSemantics { })
}

private val TOP = 60.dp

/** At the top of the list, pulling further down pulls the whole list away. */
private class Pull(private val view: HomeView, private val height: Int) : NestedScrollConnection {
    private var pulled = false

    /** For [HomeActivity.dump]: how often the list was asked to move, and what was left of the last time. */
    private var asked = 0
    private var left = Offset.Zero
    override fun toString() = "pulled $pulled, asked $asked, left $left"

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        asked++
        if (!pulled || available.y >= 0 || view.all.value >= 1f) return Offset.Zero
        view.dragAll(-available.y / (height * .45f))
        return available
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        left = available
        if (available.y <= 0 || source != NestedScrollSource.UserInput) return Offset.Zero
        pulled = true
        view.dragAll(-available.y / (height * .45f))
        return available
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (!pulled) return Velocity.Zero
        pulled = false
        view.letGoAll(-available.y / (height * .45f))
        return available
    }
}
