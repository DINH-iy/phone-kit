package nl.phonekit

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A panel from the bottom, over the rest. */
@Composable
fun BoxScope.ParkSheet(title: String, v: ParkView, content: @Composable ColumnScope.() -> Unit) {
    val close = { v.over = ParkOver.NOTHING }
    Box(Modifier.fillMaxSize().background(Color(0x99000000)).clickable(null, null, onClickLabel = "Close", onClick = close))
    Column(
        Modifier.align(Alignment.BottomCenter).widthIn(max = 600.dp).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Color(0xFF222832))
            .clickable(null, null) { }.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom)).verticalScroll(rememberScrollState()).padding(20.dp, 16.dp),
        Arrangement.spacedBy(6.dp),
    ) {
        Say(title, 20f, 600, Modifier.padding(bottom = 4.dp).semantics { heading() })
        content()
        ParkButton("Done", Modifier.fillMaxWidth().padding(top = 8.dp), Color(0xFF2F6FE4), close)
    }
}

/** A minus and a plus around a value. */
@Composable
private fun Steps(label: String, value: String, less: (() -> Unit)?, more: (() -> Unit)?) = Row(Modifier.fillMaxWidth().heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
    Say(label, 16f, 500, Modifier.weight(1f).padding(end = 8.dp))
    Step("M6 12h12", "$label, less", less)
    Say(value, 16f, 600, Modifier.width(104.dp), align = TextAlign.Center)
    Step("M6 12h12M12 6v12", "$label, more", more)
}

@Composable
private fun Step(mark: String, label: String, go: (() -> Unit)?) = Box(
    Modifier.size(48.dp).clip(CircleShape).background(Color(if (go != null) 0xFF38414F else 0xFF2A303B)).clickable(go != null, role = Role.Button) { go?.invoke() }.semantics { contentDescription = label }, Alignment.Center,
) { Drawing(mark, Color.White.copy(alpha = if (go != null) 1f else .3f), 2f, Modifier.size(22.dp)) }

@Composable
fun TimeSheet(v: ParkView) {
    val clock24 = DateFormat.is24HourFormat(LocalContext.current)
    val now = v.now
    // The first tap goes to the next quarter.
    fun set(t: LocalDateTime) { v.later = if (t.isBefore(now)) null else t }
    val at = v.come
    fun quarter(by: Int): LocalDateTime = at.truncatedTo(ChronoUnit.HOURS).plusMinutes((if (by > 0) at.minute / 15 + 1 else (at.minute + 14) / 15 - 1) * 15L)
    Steps("Day", day(at.toLocalDate()), if (v.later != null && at.toLocalDate().isAfter(now.toLocalDate())) ({ set(at.minusDays(1)) }) else null) { set(at.plusDays(1)) }
    Steps("Arrive at", if (v.later == null) "Now" else at.exact(clock24), if (v.later != null) ({ set(at.minusHours(1)) }) else null) { set(at.plusHours(1)) }
    Steps("Minutes", ":%02d".format(at.minute), if (v.later != null) ({ set(quarter(-1)) }) else null) { set(quarter(1)) }
    val step = if (v.stay < 240) 30 else if (v.stay < 1440) 60 else 1440
    val down = if (v.stay <= 240) 30 else if (v.stay <= 1440) 60 else 1440
    Steps("Park for", if (v.stay > 1440) "${v.stay / 1440} days" else long(v.stay), if (v.stay > 30) ({ v.stay -= down }) else null, if (v.stay < 7 * 1440) ({ v.stay += step }) else null)
    if (v.later != null) ParkButton("From now", Modifier.fillMaxWidth()) { v.later = null }
}

@Composable
fun CarSheet(v: ParkView) {
    val car = v.car
    val scope = rememberCoroutineScope()
    var plate by remember { mutableStateOf(car.plate) }
    var says by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val look = {
        if (plate.isNotBlank() && !busy) scope.launch {
            busy = true
            says = "Looking it up…"
            val found = runCatching { ParkBox.car(plate, v.car) }
            found.getOrNull()?.let { v.change(it); plate = it.plate }
            says = if (found.isFailure) "No internet. Try again later." else if (found.getOrNull() == null) "There is no car with that number plate." else null
            busy = false
        }
        Unit
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        BasicTextField(
            plate, { plate = it.uppercase().take(9) }, Modifier.weight(1f).semantics { contentDescription = "Number plate" }, singleLine = true,
            textStyle = TextStyle(Color(0xFF14181E), 22.sp, FontWeight(600), fontFamily = figtree, textAlign = TextAlign.Center), cursorBrush = SolidColor(Color(0xFF14181E)),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Search), keyboardActions = KeyboardActions { look() },
            decorationBox = { text ->
                Box(Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xFFFFCB3D)).heightIn(min = 52.dp).padding(horizontal = 12.dp), Alignment.Center) {
                    if (plate.isEmpty()) Words("Number plate", 17, 22, 500, color = Color(0x9914181E))
                    text()
                }
            },
        )
        ParkButton("Look up", press = look)
    }
    Say(says ?: car.name.ifEmpty { "With your number plate it can look up what your car uses. That goes to the RDW, and the rest stays on the phone." }, 14.5f, if (says == null && car.name.isNotEmpty()) 600 else 400,
        Modifier.semantics { liveRegion = LiveRegionMode.Polite }, quiet = says != null || car.name.isEmpty())
    val electric = car.fuel == ParkCar.ELECTRIC
    fun fuel(by: Int) = ParkCar.FUELS.let { it[(it.indexOf(car.fuel) + by + it.size) % it.size] }.let { f ->
        v.change(car.copy(fuel = f, uses = if ((f == ParkCar.ELECTRIC) == electric) car.uses else if (f == ParkCar.ELECTRIC) 18.0 else 6.5))
    }
    fun uses(by: Double) = v.change(car.copy(uses = ((car.uses + by) * 10).roundToInt() / 10.0))
    Steps("Drives on", car.fuel, { fuel(-1) }) { fuel(1) }
    Steps(if (electric) "kWh for 100 km" else "Litres for 100 km", "${car.uses}", if (car.uses > 1) ({ uses(-.5) }) else null) { uses(.5) }
    Steps("People", "${car.people}", if (car.people > 1) ({ v.change(car.copy(people = car.people - 1)) }) else null, if (car.people < 9) ({ v.change(car.copy(people = car.people + 1)) }) else null)
    Steps("Walk at most", "${car.walk} min", if (car.walk > 5) ({ v.change(car.copy(walk = car.walk - 5)) }) else null, if (car.walk < 40) ({ v.change(car.copy(walk = car.walk + 5)) }) else null)
    SwitchLine("I travel with an OV card", car.card) { v.change(car.copy(card = it)) }
    if (!car.card) Say("At a lot of P+R places the low price is not for people who travel with a bank card.", 13.5f, 400, quiet = true)
}

@Composable
private fun SwitchLine(label: String, on: Boolean, change: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 54.dp).clickable(role = Role.Switch) { change(!on) }.semantics { contentDescription = "$label, ${if (on) "on" else "off"}" }, verticalAlignment = Alignment.CenterVertically,
) {
    Say(label, 16f, 500, Modifier.weight(1f))
    Toggle(on)
}

/** Finds a street, town or postcode. */
@Composable
fun ParkSearch(v: ParkView) {
    val c = LocalContext.current
    var name by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<ParkPlace>?>(null) }
    var message by remember { mutableStateOf("Type a street, a town or a postcode.") }
    val field = remember { FocusRequester() }
    val before = remember { ParkBox.before(c) }
    LaunchedEffect(Unit) { field.requestFocus() }
    LaunchedEffect(name) {
        if (name.trim().length < 2) return@LaunchedEffect Unit.also { found = null; message = "Type a street, a town or a postcode." }
        delay(350) // Not for every letter.
        found = runCatching { ParkBox.find(name.trim()) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; message = "No internet. Try again later." }
            .onSuccess { message = "Nothing with that name." }.getOrNull()?.takeIf { it.isNotEmpty() }
    }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).union(WindowInsets.ime))) {
        Row(Modifier.fillMaxWidth().padding(8.dp, 8.dp, 12.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Press(Marks.BACK, "Back") { v.over = ParkOver.NOTHING }
            BasicTextField(
                name, { name = it }, Modifier.weight(1f).padding(start = 4.dp).focusRequester(field).semantics { contentDescription = "Where are you going?" },
                singleLine = true, textStyle = TextStyle(Color.White, 17.sp, fontFamily = figtree), cursorBrush = SolidColor(Color.White),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search), keyboardActions = KeyboardActions { found?.firstOrNull()?.let { ParkBox.keep(c, it); v.go(it) } },
                decorationBox = { text -> Box(Modifier.clip(CircleShape).background(Color(0xFF222832)).padding(horizontal = 20.dp).heightIn(min = 52.dp), Alignment.CenterStart) { text() } },
            )
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            val all = found ?: before.takeIf { name.isBlank() && it.isNotEmpty() }
            if (all == null) Say(message, 15f, 400, Modifier.padding(16.dp, 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, quiet = true)
            else for (p in all) Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button) { ParkBox.keep(c, p); v.go(p) }.heightIn(min = 54.dp).padding(16.dp, 8.dp), Alignment.CenterStart,
            ) { Say(p.name, 16f, 500) }
        }
    }
}
