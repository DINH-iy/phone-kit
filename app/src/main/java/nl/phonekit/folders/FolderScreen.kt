package nl.phonekit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What all closed folders look like, except the ones with a colour of their own. */
@Composable
fun FolderScreen(back: () -> Unit) {
    val context = LocalContext.current
    val kit = LocalKit.current
    val look = FolderStore.load(context)
    val set = { l: FolderLook -> FolderStore.save(context, l) }
    var more by rememberSaveable { mutableStateOf(false) }
    // What you chose here is among the recent colours the next time.
    DisposableEffect(Unit) {
        val first = look.own
        onDispose { FolderStore.load(context).own?.takeIf { it != first }?.let(context::keepColour) }
    }

    Column(Modifier.page().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Title("Folders", back)
        Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) {
            Example(look)
            Card(Modifier.heightIn(min = 68.dp), PaddingValues(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Words("Apps shown", 16, 22, 500)
                    Row(
                        Modifier.clip(CircleShape).background(Color(kit.control)).padding(4.dp).selectableGroup(),
                        Arrangement.spacedBy(4.dp),
                    ) { for (n in 2..4) Segment("$n×$n", look.grid == n) { set(look.copy(grid = n)) } }
                }
            }
            Card(inside = PaddingValues(16.dp, 8.dp)) {
                Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.SpaceBetween) {
                    ColourButton("Grey", FolderLook.grey(kit), look.own == null && look.shade == null) { set(look.copy(shade = null, own = null)) }
                    (Shade.entries - Shade.THEME - Shade.AUTO).forEach { s ->
                        ColourButton(s.label, s.color(context, kit, light = true), look.own == null && look.shade == s) { set(look.copy(shade = s, own = null)) }
                    }
                    MoreColours(32.dp, if (look.own != null) 4.dp else 1.dp) { more = !more }
                }
                ForAll()
            }
            AnimatedVisibility(more) {
                Card(inside = PaddingValues(0.dp, 16.dp)) {
                    Column(Modifier.align(Alignment.CenterHorizontally).width(SEVEN), Arrangement.spacedBy(8.dp)) {
                        val now = remember(kit) { derivedStateOf { FolderStore.load(context).colour(context, kit).opacity(100) } }
                        val pick = { new: Int -> FolderStore.save(context, FolderStore.load(context).copy(own = new.opacity(100))) }
                        ColourChoice(now, pick)
                        RecentColours(now, pick)
                    }
                }
            }
            Card {
                SliderRow("Opacity", look.opacity(kit), 0..100) { set(look.copy(opacity = it)) }
                SliderRow("Roundness", look.round, 5..50) { set(look.copy(round = it)) }
            }
        }
    }
}

/** Folders with a colour of their own get the one of this page too. */
@Composable
private fun ForAll() {
    val state = HomeState.get(LocalContext.current)
    val desk = state.desk ?: return
    // What they had, for Undo.
    var before by remember { mutableStateOf(emptyMap<String, Int>()) }
    val own = desk.folders.filter { it.colour != null }
    val kit = LocalKit.current
    if (own.isEmpty() && before.isEmpty()) return Box(Modifier.fillMaxWidth().height(48.dp), Alignment.Center) { Words("All folders have this colour", 15, 20, 500, color = Color(kit.quiet)) }
    PlainButton(if (own.isNotEmpty()) "Use for all folders" else "Undo", kit.accent, Modifier.fillMaxWidth()) {
        if (own.isNotEmpty()) {
            before = own.associate { it.id to it.colour!! }
            state.change(desk.copy(folders = desk.folders.map { it.copy(colour = null) }))
        } else {
            state.change(desk.copy(folders = desk.folders.map { f -> f.copy(colour = before[f.id] ?: f.colour) }))
            before = emptyMap()
        }
    }
}

/** Your fullest folder. When that isn't full enough to show the difference, one with the apps on this phone. */
@Composable
private fun Example(look: FolderLook) {
    val context = LocalContext.current
    val example by produceState<Pair<String, List<App>>?>(null) {
        value = withContext(Dispatchers.IO) {
            val apps = Apps.all(context)
            val yours = DeskFile.load(context)?.folders.orEmpty().map { f -> f.name to f.apps.mapNotNull { key -> apps.find { it.key == key } } }
            yours.maxByOrNull { it.second.size }?.takeIf { it.second.size >= 9 } ?: ("Folder" to apps)
        }
    }
    Box(
        Modifier.fillMaxWidth().height(224.dp).clip(RoundedCornerShape(28.dp)).semantics { contentDescription = "Preview" },
        Alignment.TopCenter,
    ) {
        Image(painterResource(R.drawable.preview_folder), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        example?.let { (name, apps) ->
            val kit = LocalKit.current
            BigFolder(apps, { look.colour(context, kit) }, 108.dp, Modifier.padding(top = 28.dp))
            WallWords(name, 25, 32, 500, Modifier.padding(horizontal = 20.dp).padding(top = 152.dp).clearAndSetSemantics { }, TextAlign.Center)
        }
    }
}
