package nl.phonekit

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun Modifier.page() = fillMaxSize().background(Color(LocalKit.current.screen))
    .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))

@Composable
fun SetupScreen(access: Boolean, onTop: Boolean, allowAccess: () -> Unit, allowOnTop: () -> Unit, next: () -> Unit) {
    val kit = LocalKit.current
    Column(Modifier.page().padding(horizontal = 20.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Words("Set up " + stringResource(R.string.app_name), 28, 40, 500, Modifier.padding(4.dp, 8.dp, 0.dp, 24.dp).semantics { heading() })
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HomeAppPermission()
                Permission(
                    "Accessibility", "Lets the bottom lines go back, home and to recent apps.",
                    "M3 12h2.8M10.6 12h2.8M18.2 12h2.8", access, allowAccess,
                )
                Permission(
                    "Show on top of apps", "Keeps the bottom lines and Edge Panel within reach in every app.",
                    "M7.5 4H16.5A3.5 3.5 0 0 1 20 7.5V16.5A3.5 3.5 0 0 1 16.5 20H7.5A3.5 3.5 0 0 1 4 16.5V7.5A3.5 3.5 0 0 1 7.5 4ZM14.5 4v16",
                    onTop, allowOnTop,
                )
                PlacePermission()
            }
        }
        RoundButton("Continue", next, Modifier.padding(vertical = 15.dp).fillMaxWidth().height(56.dp), kit.control, kit.text, 17)
    }
}

@Composable
fun Permission(name: String, why: String, drawing: String, allowed: Boolean, allow: () -> Unit, undo: (() -> Unit)? = null) {
    val kit = LocalKit.current
    Card(Modifier.heightIn(min = 144.dp), PaddingValues(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(16.dp)).background(Color(kit.tile)), Alignment.Center) {
                Drawing(drawing, Color(kit.icon), 1.7f, Modifier.size(24.dp))
            }
            Column {
                Words(name, 17, 22, 600, Modifier.semantics { heading() })
                Words(why, 15, 21, 400, Modifier.padding(top = 2.dp, bottom = 8.dp), Color(kit.quiet))
                if (allowed) Row(Modifier.height(48.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Drawing("M5 12.5l4.5 4.5L19 7.5", Color(kit.accent), 2f, Modifier.size(22.dp))
                    Words("Allowed", 16, 22, 600, color = Color(kit.accent))
                    if (undo != null) RoundButton(
                        "Change back", undo, Modifier.padding(start = 8.dp).size(130.dp, 48.dp), kit.control, kit.text, 16, "Change back $name",
                    )
                } else RoundButton("Allow", allow, Modifier.size(89.dp, 48.dp), kit.accent, kit.onAccent, 16, "Allow $name")
            }
        }
    }
}

/** The top of a settings page. */
@Composable
fun Title(name: String, back: () -> Unit, gap: Int = 12) = Row(Modifier.padding(start = 10.dp, bottom = gap.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = back).semantics { contentDescription = "Back" },
        Alignment.Center,
    ) { Drawing("M14.5 5.5L8 12l6.5 6.5", Color(LocalKit.current.text), 2f, Modifier.size(26.dp)) }
    Words(name, 24, 48, 500, Modifier.padding(start = 4.dp).semantics { heading() })
}

@Composable
fun ButtonsScreen(clearAll: Boolean, setClearAll: (Boolean) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val kit = LocalKit.current
    var look by remember { mutableStateOf(Store.load(context)) }
    var pictures by remember { mutableStateOf(Store.pictures(context)) }
    val set = { l: Look -> look = l; Store.save(context, l) }

    Column(Modifier.page().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Title("Bottom buttons", back)
        Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) {
            Preview(look, pictures)
            Row(Modifier.selectableGroup(), Arrangement.spacedBy(8.dp)) {
                Style.entries.forEach { s ->
                    StyleButton(s, look.style == s, Modifier.weight(1f)) { set(look.copy(style = s)) }
                }
            }
            if (look.style == Style.OWN) Pictures(look, pictures) { pictures = Store.pictures(context) }
            else Card {
                Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.SpaceBetween) {
                    Tint.entries.forEach { t -> TintButton(t, look.tint == t) { set(look.copy(tint = t)) } }
                }
            }
            Card {
                if (look.style == Style.LINES) {
                    SliderRow("Length", look.length, 40..110) { set(look.copy(length = it)) }
                    SliderRow("Thickness", look.thickness, 2..8) { set(look.copy(thickness = it)) }
                } else SliderRow("Size", look.size, 16..36) { set(look.copy(size = it)) }
                SliderRow("Opacity", look.opacity, 10..100) { set(look.copy(opacity = it)) }
            }
            Card {
                SwitchRow("Swap recents and back", look.swap) { set(look.copy(swap = it)) }
                SwitchRow("Glow", look.glow) { set(look.copy(glow = it)) }
                SwitchRow("Vibration", look.buzz) { set(look.copy(buzz = it)) }
                SwitchRow("Clear all in recent apps", clearAll, setClearAll)
            }
        }
    }
}

@Composable
private fun Preview(look: Look, pictures: Map<Key, android.graphics.Bitmap>) {
    val kit = LocalKit.current
    Box(Modifier.fillMaxWidth().height(116.dp).clip(RoundedCornerShape(28.dp)).semantics { contentDescription = "Preview" }) {
        Image(painterResource(R.drawable.preview), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Canvas(Modifier.fillMaxWidth().height(48.dp).align(Alignment.BottomCenter)) {
            val painter = KeyPainter(density)
            drawIntoCanvas { c ->
                look.order.forEachIndexed { i, k ->
                    painter.draw(
                        c.nativeCanvas, size.width * KeyPainter.along(i, look),
                        size.height - KeyPainter.fromEdge(look, size.height / density) * density, k, look,
                        kit.tint(look.tint, android.graphics.Color.WHITE), pictures[k], push = 0f, upright = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun StyleButton(s: Style, on: Boolean, modifier: Modifier, pick: () -> Unit) {
    val kit = LocalKit.current
    val color = Color(if (on) kit.onAccent else kit.text)
    val shapes = "M5 6h10v10H5zM30 5.5a5.5 5.5 0 1 0 0 11a5.5 5.5 0 0 0 0-11zM54 5.5v11L45 11z"
    val path = when (s) {
        Style.LINES -> "M4 11H16M24 11H36M44 11H56"
        Style.OWN -> "M21 3h18v16H21zM22 16l6-6 4 4 2-2 4 4"
        else -> shapes
    }
    Column(
        modifier.heightIn(min = 84.dp).clip(RoundedCornerShape(24.dp)).background(Color(if (on) kit.accent else kit.card))
            .selectable(on, role = Role.RadioButton, onClick = pick),
        Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        Drawing(path, color, 2f, Modifier.size(60.dp, 22.dp), gridW = 60f, filled = s == Style.SOLID)
        Words(s.label, 14, 18, 600, color = color)
    }
}

@Composable
private fun TintButton(t: Tint, on: Boolean, pick: () -> Unit) {
    val kit = LocalKit.current
    val fill = if (t == Tint.AUTO) Brush.linearGradient(0f to Color.White, .5f to Color.White, .5f to Color(0xFF10202F), 1f to Color(0xFF10202F))
    else Color(kit.tint(t, 0)).let { Brush.linearGradient(listOf(it, it)) }
    Box(
        Modifier.size(48.dp).clip(CircleShape).selectable(on, role = Role.RadioButton, onClick = pick)
            .semantics { contentDescription = t.label },
        Alignment.Center,
    ) {
        Box(
            Modifier.size(32.dp).clip(CircleShape).background(fill)
                .border(if (on) 4.dp else 1.dp, Color(if (on) kit.accent else kit.border), CircleShape)
        )
    }
}

@Composable
private fun Pictures(look: Look, pictures: Map<Key, android.graphics.Bitmap>, changed: () -> Unit) {
    val context = LocalContext.current
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    var target by rememberSaveable { mutableStateOf(Key.HOME) }
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri: Uri? ->
        if (uri != null) scope.launch {
            // A file that turns out not to be a readable picture is simply not used.
            withContext(Dispatchers.IO) { runCatching { Store.savePicture(context, target, uri) } }
            changed()
        }
    }
    Card {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            look.order.forEach { k ->
                Row(
                    Modifier.height(48.dp).clip(CircleShape)
                        .clickable(role = Role.Button) {
                            target = k
                            picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                        }
                        .semantics { contentDescription = "Picture for" }
                        .padding(start = 4.dp, end = 12.dp),
                    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(Color(kit.control)), Alignment.Center) {
                        val p = pictures[k]
                        if (p != null) Image(p.asImageBitmap(), null, Modifier.size(28.dp))
                        else Drawing("M12 6v12M6 12h12", Color(kit.text), 2f, Modifier.size(18.dp))
                    }
                    Words(k.label, 14, 18, 600)
                }
            }
        }
    }
}
