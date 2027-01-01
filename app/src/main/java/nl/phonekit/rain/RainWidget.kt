package nl.phonekit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch

/** What is known about the rain at the place of [r]. It is asked again when this comes into view, unless it isn't [live]. Also gives the time of that. */
@Composable
fun rainAt(r: Report, live: Boolean = true): Pair<RainSoon?, Long> {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(r.lat, r.lon, live) {
        now = System.currentTimeMillis()
        val job = if (live) scope.launch { RainBox.ask(r.lat, r.lon, RainBox.FIVE); now = System.currentTimeMillis() } else null
        onPauseOrDispose { job?.cancel() }
    }
    return RainBox.of(r)?.takeIf { it.fresh(now) } to now
}

/** The rain of the next two hours on the home screen. */
@Composable
fun RainWidget(r: Report, clock24: Boolean, modifier: Modifier, live: Boolean) {
    val kit = LocalKit.current
    val (soon, now) = rainAt(r, live)
    val words = soon?.let { RainTalk.words(it.line, now, RainTalk.snow(r, now)) { t -> clockOf(t, r.offset, clock24) } } ?: "Rain"
    Column(modifier.padding(16.dp, 11.dp, 16.dp, 12.dp).clearAndSetSemantics { contentDescription = "$words, ${r.place}" }, Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Drawing(Marks.DROP, if (kit.dark) Color(0xFF55A5FF) else RAIN, 2f, Modifier.size(18.dp), filled = true)
            BasicText(
                words, Modifier.weight(1f).padding(start = 8.dp), TextStyle(Color(kit.text), 15.sp, FontWeight(600), fontFamily = figtree),
                overflow = TextOverflow.Ellipsis, maxLines = 1,
            )
        }
        if (soon != null) BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val g = RainGraphic(soon.line, now, soon.line.end, r.offset, clock24) { RainTalk.snow(r, it) }
            if (maxHeight > 26.dp) RainGraph(g, Modifier.fillMaxSize(), Color(kit.quiet), Color(kit.border), 11f, maxHeight > 88.dp, words)
        }
    }
}

/** The same on the weather screen. A tap opens all of it. */
@Composable
fun RainSoonCard(r: Report, clock24: Boolean, spot: String?) {
    val (soon, now) = rainAt(r)
    if (soon == null) return
    val from = LocalView.current
    val here = remember { arrayOf(Rect.Zero) }
    val words = RainTalk.words(soon.line, now, RainTalk.snow(r, now)) { clockOf(it, r.offset, clock24) }
    Column(
        Modifier.fillMaxWidth().rises().clip(RoundedCornerShape(26.dp)).background(Color(0x1C00102E)).onGloballyPositioned { here[0] = it.boundsInWindow() }
            .clickable(role = Role.Button, onClickLabel = "Open the rain") { RainActivity.open(from, here[0], false, spot) }
            .semantics(true) { contentDescription = words }.padding(25.dp, 15.dp, 25.dp, 18.dp),
        Arrangement.spacedBy(10.dp),
    ) {
        Say(words, 15f, 600)
        // Without rain the words say it all.
        if (RainTalk.next(soon.line, now) != null) RainGraph(
            RainGraphic(soon.line, now, soon.line.end, r.offset, clock24) { RainTalk.snow(r, it) }, Modifier.fillMaxWidth().height(96.dp), Color(0xDDFFFFFF), Color(0x40FFFFFF), 11.5f, true, words, Water.CLEAR,
        )
    }
}
