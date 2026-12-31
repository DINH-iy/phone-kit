package nl.phonekit

import android.content.SharedPreferences
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.phonekit.EdgeStore.pixelsPerCm
import kotlin.math.roundToInt

/** The settings of the side panel. */
@Composable
fun EdgePanelScreen(back: () -> Unit) {
    val context = LocalContext.current
    val kit = LocalKit.current
    var look by remember { mutableStateOf(EdgeStore.load(context)) }
    val set = { l: EdgeLook -> look = l; EdgeStore.save(context, l) }

    // The bar can also be moved by hand while this page is open.
    DisposableEffect(Unit) {
        val moved = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> look = EdgeStore.load(context) }
        EdgeStore.prefs(context).registerOnSharedPreferenceChangeListener(moved)
        onDispose { EdgeStore.prefs(context).unregisterOnSharedPreferenceChangeListener(moved) }
    }

    Column(Modifier.page().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Title("Edge Panel", back, gap = 8)
        Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
            Preview(look)
            Card(Modifier.heightIn(min = 64.dp), PaddingValues(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Words("Side", 16, 22, 500)
                    Row(
                        Modifier.clip(CircleShape).background(Color(kit.control)).padding(4.dp).selectableGroup(),
                        Arrangement.spacedBy(4.dp),
                    ) {
                        Segment("Left", !look.right) { set(look.copy(right = false)) }
                        Segment("Right", look.right) { set(look.copy(right = true)) }
                    }
                }
            }
            Card(inside = PaddingValues(16.dp, 4.dp)) {
                SwitchRow("Show the bar", look.shown) { set(look.copy(shown = it)) }
                SwitchRow("Vibration", look.buzz) { set(look.copy(buzz = it)) }
            }
            Card {
                Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.SpaceBetween) {
                    Shade.entries.forEach { s ->
                        val fill = if (s == Shade.THEME) kit.accent else s.color(context, kit, light = true)
                        // Automatic is half white and half dark, as with the bottom buttons.
                        val other = if (s == Shade.AUTO) 0xFF10202F.toInt() else fill
                        ColourButton(s.label, fill, look.shade == s, other = other) { set(look.copy(shade = s)) }
                    }
                }
            }
            Card(inside = PaddingValues(16.dp, 2.dp)) {
                SliderRow("Height", look.height, 0..100) { set(look.copy(height = it)) }
                SliderRow("Length", look.length, 48..180) { set(look.copy(length = it)) }
                SliderRow("Opacity", look.opacity, 30..100) { set(look.copy(opacity = it)) }
            }
            Card(inside = PaddingValues(16.dp, 4.dp)) {
                Tool.entries.forEach { t ->
                    SwitchRow(t.label, t in look.tools) { on ->
                        val tools = if (on) look.tools + t else look.tools - t
                        if (tools.isEmpty()) Toast.makeText(context, "Keep at least one tool", Toast.LENGTH_SHORT).show()
                        else set(look.copy(tools = tools))
                    }
                }
            }
            EdgePanel.current?.let { panel ->
                RoundButton("Choose apps", { panel.choose(Pane.APPS) }, Modifier.fillMaxWidth().height(56.dp), kit.control, kit.text, 17)
                RoundButton("Choose contacts", { panel.choose(Pane.PEOPLE) }, Modifier.fillMaxWidth().height(56.dp), kit.control, kit.text, 17)
                RoundButton("Choose quick buttons", { panel.choose(Pane.QUICK) }, Modifier.fillMaxWidth().height(56.dp), kit.control, kit.text, 17)
            }
        }
    }
}

@Composable
private fun Preview(look: EdgeLook) {
    val context = LocalContext.current
    val kit = LocalKit.current
    Box(Modifier.fillMaxWidth().height(112.dp).clip(RoundedCornerShape(28.dp)).semantics { contentDescription = "Preview" }) {
        Image(painterResource(R.drawable.preview), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        val top = 8 + look.height / 100f * (96 - look.length * .5f)
        if (look.shown) Box(
            Modifier.align(if (look.right) Alignment.TopEnd else Alignment.TopStart).padding(horizontal = 3.dp)
                .offset(y = top.dp).size(2.dp, (look.length * .5f).dp).clip(RoundedCornerShape(1.dp))
                .background(Color(Kit.fade(look.shade.color(context, kit, light = true), look.opacity / 100f)))
        )
    }
}

@Composable
fun Segment(label: String, on: Boolean, pick: () -> Unit) {
    val kit = LocalKit.current
    Box(
        Modifier.widthIn(min = 64.dp).height(48.dp).clip(CircleShape).background(if (on) Color(kit.accent) else Color.Transparent)
            .selectable(on, role = Role.RadioButton, onClick = pick).padding(horizontal = 14.dp),
        Alignment.Center,
    ) { Words(label, 15, 20, 600, color = Color(if (on) kit.onAccent else kit.text)) }
}

/** One of a row of colours. [ring] is how wide the edge is when it is chosen, [other] the colour of the second half. */
@Composable
fun ColourButton(name: String, fill: Int, on: Boolean, size: Dp = 32.dp, ring: Dp = 4.dp, other: Int = fill, pick: () -> Unit) {
    val kit = LocalKit.current
    Box(
        Modifier.size(48.dp).clip(CircleShape).selectable(on, role = Role.RadioButton, onClick = pick)
            .semantics { contentDescription = name },
        Alignment.Center,
    ) {
        Box(
            Modifier.size(size).clip(CircleShape)
                .background(Brush.linearGradient(0f to Color(fill), .5f to Color(fill), .5f to Color(other), 1f to Color(other)))
                .border(if (on) ring else 1.dp, Color(if (on) kit.text else kit.border), CircleShape)
        )
    }
}

/** Makes the ruler exact. Opens from the panel and goes back to it. */
class CalibrateActivity : ComponentActivity() {
    private var message: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        setContent {
            KitTheme(Kit(this)) {
                CalibrateScreen(
                    cancel = ::finish,
                    save = { cm ->
                        pixelsPerCm = cm
                        message = "Ruler calibrated"
                        finish()
                    },
                )
            }
        }
    }

    override fun finish() {
        super.finish()
        EdgePanel.current?.open(Pane.TOOLS, message)
    }
}

/** A bank card has the same size everywhere: 85.6 x 54 mm. */
@Composable
private fun CalibrateScreen(cancel: () -> Unit, save: (Float) -> Unit) {
    val context = LocalContext.current
    val kit = LocalKit.current
    val plain = EdgeStore.plainCm(context)
    // In half percents of the size before calibration, from 90 to 108 percent.
    var step by rememberSaveable { mutableIntStateOf((context.pixelsPerCm / plain * 200).roundToInt().coerceIn(180, 216)) }
    val part = step / 200f

    Box(Modifier.page()) {
        Box(Modifier.fillMaxSize().padding(bottom = 178.dp, top = 58.dp), Alignment.Center) {
            Box(
                Modifier.requiredSize((340 * part).dp, (539.3f * part).dp).clip(RoundedCornerShape(20.dp))
                    .background(Color(kit.control)).border(2.5.dp, Color(kit.accent), RoundedCornerShape(20.dp)),
                Alignment.TopCenter,
            ) { Box(Modifier.padding(top = 64.dp).size(56.dp, 44.dp).border(2.dp, Color(kit.quiet), RoundedCornerShape(10.dp))) }
        }
        Words(
            "Match the outline to a bank card", 18, 24, 500,
            Modifier.fillMaxWidth().padding(20.dp, 10.dp).semantics { heading() }, align = TextAlign.Center,
        )
        Column(Modifier.align(Alignment.BottomCenter).padding(20.dp, 0.dp, 20.dp, 31.dp), Arrangement.spacedBy(28.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Step("Smaller", "M5 12h14") { step = maxOf(180, step - 1) }
                Slider("Outline size", step, 180..216, Modifier.weight(1f)) { step = it }
                Step("Larger", "M12 5v14M5 12h14") { step = minOf(216, step + 1) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RoundButton("Cancel", cancel, Modifier.weight(1f).height(56.dp), kit.control, kit.text, 17)
                RoundButton("Save", { save(plain * part) }, Modifier.weight(1f).height(56.dp), kit.accent, kit.onAccent, 17)
            }
        }
    }
}

@Composable
private fun Step(name: String, drawing: String, press: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = press).semantics { contentDescription = name },
    Alignment.Center,
) { Drawing(drawing, Color(LocalKit.current.text), 2f, Modifier.size(24.dp)) }

/** The bar of SliderRow, without the words next to it. */
@Composable
fun Slider(name: String, value: Int, range: IntRange, modifier: Modifier, change: (Int) -> Unit) {
    val kit = LocalKit.current
    Canvas(
        modifier.height(48.dp)
            .semantics {
                contentDescription = name
                progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), range.first.toFloat()..range.last.toFloat())
                setProgress { change(it.roundToInt().coerceIn(range)); true }
            }
            .pointerInput(range) {
                val knob = 8.dp.toPx()
                fun set(x: Float) = change(
                    (range.first + (x - knob) / (size.width - 2 * knob) * (range.last - range.first)).roundToInt().coerceIn(range)
                )
                awaitEachGesture {
                    val down = awaitFirstDown()
                    set(down.position.x)
                    drag(down.id) { it.consume(); set(it.position.x) }
                }
            }
    ) {
        val knob = 8.dp.toPx()
        val bar = 8.dp.toPx()
        val x = knob + (size.width - 2 * knob) * (value - range.first) / (range.last - range.first)
        val round = CornerRadius(bar / 2)
        drawRoundRect(Color(kit.control), Offset(0f, center.y - bar / 2), Size(size.width, bar), round)
        drawRoundRect(Color(kit.accent), Offset(0f, center.y - bar / 2), Size(x, bar), round)
        drawCircle(Color(kit.accent), knob, Offset(x, center.y))
    }
}
