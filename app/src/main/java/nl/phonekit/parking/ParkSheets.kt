@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package nl.phonekit

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A panel from the bottom, over the rest. */
@Composable
fun ParkSheet(title: String, v: ParkView, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet({ v.over = ParkOver.NOTHING }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 20.dp), Arrangement.spacedBy(12.dp)) {
        Txt(title, 24f, 500, Modifier.semantics { heading() })
        content()
    }
}

private val STAYS = listOf(30, 60, 90, 120, 150, 180, 240, 300, 360, 480, 600, 720, 1440, 2880, 4320, 5760, 7200, 10080)

@Composable
fun TimeSheet(v: ParkView) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf(say("Only prices") to true, say("Arrive and leave") to false).forEachIndexed { i, (name, peek) ->
            SegmentedButton(v.peek == peek, { v.peek(peek) }, SegmentedButtonDefaults.itemShape(i, 2), Modifier.heightIn(min = 48.dp), icon = {}) { Txt(name, 15f, 500, lines = 1) }
        }
    }
    if (v.peek) {
        DayAndTime(say("Prices at"), v.come, v.now, v.later != null, { PickChip(say("Now"), v.later == null) { v.arrive(null) } }, true) { t -> v.arrive(t.takeIf { it.isAfter(v.now) }) }
        Txt(say("What an hour costs then."), 14f, 400, quiet = true)
        return
    }
    Txt(say("Arrive"), 16f, 400)
    DayAndTime(say("Arrive at"), v.come, v.now, v.later != null, { PickChip(say("Now"), v.later == null) { v.arrive(null) } }) { t -> v.arrive(t.takeIf { it.isAfter(v.now) }) }
    Txt(say("Leave"), 16f, 400, Modifier.padding(top = 4.dp))
    DayAndTime(say("Leave at"), v.come.plusMinutes(v.stay.toLong()), v.come, v.until != null, set = v::leave)
    val stay = STAYS.indices.minBy { abs(STAYS[it] - v.stay) }
    Spacer(Modifier.height(4.dp))
    SlideLine(say("Park for"), lasts(v.stay), STAYS.size, stay) { v.stay = STAYS[it] }
}

/** A day and a time to choose, not before [least]. With [on] they are chosen now. With [both] the time comes right after the day. */
@Composable
fun DayAndTime(title: String, at: LocalDateTime, least: LocalDateTime, on: Boolean, first: @Composable () -> Unit = {}, both: Boolean = false, set: (LocalDateTime) -> Unit) {
    val clock24 = DateFormat.is24HourFormat(LocalContext.current)
    var pick by remember { mutableIntStateOf(0) }
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        first()
        PickChip(day(at.toLocalDate()), on) { pick = 1 }
        PickChip(at.exact(clock24), on) { pick = 2 }
    }
    if (pick == 1) {
        val from = least.toLocalDate()
        val days = rememberDatePickerState(at.toLocalDate().toEpochDay() * 86_400_000, selectableDates = object : SelectableDates {
            // Prices for later than that say little.
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis / 86_400_000 in from.toEpochDay()..from.toEpochDay() + 31
            override fun isSelectableYear(year: Int) = year in from.year..from.year + 1
        })
        DatePickerDialog({ pick = 0 }, { TextButton({ days.selectedDateMillis?.let { set(LocalDate.ofEpochDay(it / 86_400_000).atTime(at.toLocalTime())) }; pick = if (both) 2 else 0 }) { Text(if (both) say("Next") else say("OK")) } }, dismissButton = { TextButton({ pick = 0 }) { Text(say("Cancel")) } }) { DatePicker(days) }
    }
    if (pick == 2) {
        val clock = rememberTimePickerState(at.hour, at.minute, clock24)
        TimePickerDialog(
            onDismissRequest = { pick = 0 }, title = { Txt(title, 14f, 500, Modifier.padding(bottom = 16.dp), quiet = true) }, dismissButton = { TextButton({ pick = 0 }) { Text(say("Cancel")) } },
            confirmButton = {
                TextButton({
                    val t = at.toLocalDate().atTime(LocalTime.of(clock.hour, clock.minute))
                    // A time that is over already is for the next day.
                    set(if (t.isBefore(least)) t.plusDays(1) else t)
                    pick = 0
                }) { Text(say("OK")) }
            },
        ) { TimePicker(clock) }
    }
}

@Composable
private fun PickChip(label: String, on: Boolean, press: () -> Unit) = FilterChip(on, press, { Txt(label, 15f, 500, Modifier.padding(vertical = 8.dp), lines = 1) })

/** How much money, walking and public transport it may be. */
@Composable
fun LimitSheet(v: ParkView) {
    val car = v.car
    // The last one is no limit.
    val money = listOf(100, 200, 300, 400, 500, 600, 750, 1000, 1250, 1500, 2000, 2500, 3000, 4000, 5000, 0)
    val rides = listOf(0, 10, 15, 20, 30, 45, 60, Int.MAX_VALUE)
    Steps(say("People"), "${car.people}", if (car.people > 1) ({ v.change(car.copy(people = car.people - 1)) }) else null, if (car.people < 9) ({ v.change(car.copy(people = car.people + 1)) }) else null)
    Txt(say("Tickets are counted for everyone."), 13.5f, 400, quiet = true)
    Txt(say("What counts more"), 16f, 400, Modifier.padding(top = 8.dp))
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        ParkCar.EASE.forEachIndexed { i, (name, _) ->
            SegmentedButton(i == car.ease, { v.change(car.copy(ease = i)) }, SegmentedButtonDefaults.itemShape(i, ParkCar.EASE.size), Modifier.heightIn(min = 48.dp), icon = {}) { Txt(say(name), 15f, 500, lines = 1) }
        }
    }
    Txt(say("An hour less on the way may cost €{euros}.", car.minute * 60 / 100), 13.5f, 400, quiet = true)
    Txt(say("At most"), 20f, 500, Modifier.padding(top = 8.dp).semantics { heading() })
    SlideLine(say("Parking and tickets"), if (car.spend == 0) say("Any price") else whole(euro(car.spend)), money.size, money.indexOf(car.spend).let { if (it < 0) money.lastIndex else it }) { v.change(car.copy(spend = money[it])) }
    SlideLine(say("Walking"), say("{n} min", car.walk), 8, (car.walk / 5 - 1).coerceIn(0, 7)) { v.change(car.copy(walk = (it + 1) * 5)) }
    SlideLine(say("Public transport"), when (car.ride) { 0 -> say("None"); Int.MAX_VALUE -> say("Any time"); else -> say("{n} min", car.ride) }, rides.size, rides.indexOf(car.ride).coerceAtLeast(0)) { v.change(car.copy(ride = rides[it])) }
}

/** A minus and a plus around a value. */
@Composable
private fun Steps(label: String, value: String, less: (() -> Unit)?, more: (() -> Unit)?) = Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
    Txt(label, 16f, 400, Modifier.weight(1f).padding(end = 8.dp))
    FilledTonalIconButton({ less?.invoke() }, Modifier.semantics { contentDescription = say("{what}, less", label) }, less != null) { ParkMark("M6 12h12") }
    Txt(value, 16f, 600, Modifier.width(64.dp), align = TextAlign.Center)
    FilledTonalIconButton({ more?.invoke() }, Modifier.semantics { contentDescription = say("{what}, more", label) }, more != null) { ParkMark("M6 12h12M12 6v12") }
}

/** Which car you take, and below it what the app knows about that one. */
@Composable
fun CarSheet(v: ParkView) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        if (v.cars.size > 1) v.cars.forEachIndexed { i, o -> PickChip(o.plate.ifEmpty { say("New car") }, i == v.which) { v.drive(i) } }
        if (v.cars.any { it.plate.isNotEmpty() } && v.cars.none { it.plate.isEmpty() }) PickChip(say("+ Car"), false) { v.addCar() }
    }
    key(v.which, v.cars.size) { OneCar(v) }
    if (v.cars.size > 1) ParkButton(say("Remove this car"), Modifier.fillMaxWidth()) { v.removeCar() }
    Languages()
    PARK_SOURCES?.let { Txt(say(it), 12f, 400, Modifier.fillMaxWidth().padding(top = 8.dp), quiet = true, align = TextAlign.Center) }
}

/** Only there when there is more than English. */
@Composable
private fun Languages() {
    if (!ParkWords.some) return
    val c = LocalContext.current
    val now = ParkWords.chosen(c)
    Txt(say("Language"), 16f, 400, Modifier.padding(top = 8.dp))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        for ((language, name) in listOf("" to say("Like the phone"), ParkWords.DUTCH to "Nederlands", ParkWords.ENGLISH to "English"))
            PickChip(name, language == now) { if (language != now) { ParkWords.choose(c, language); c.findActivity()?.recreate() } }
    }
}

private tailrec fun Context.findActivity(): Activity? = this as? Activity ?: (this as? ContextWrapper)?.baseContext?.findActivity()

@Composable
private fun OneCar(v: ParkView) {
    val car = v.car
    val scope = rememberCoroutineScope()
    var plate by remember { mutableStateOf(car.plate) }
    var says by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val look = {
        if (plate.isNotBlank() && !busy) scope.launch {
            busy = true
            says = say("Looking it up…")
            val found = runCatching { ParkBox.car(plate, v.car) }
            found.getOrNull()?.let { plate = it.plate; v.found(it) }
            says = if (found.isFailure) say("No internet. Try again later.") else if (found.getOrNull() == null) say("No car with that number plate.") else null
            busy = false
        }
        Unit
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        BasicTextField(
            plate, { plate = it.uppercase().take(9) }, Modifier.weight(1f).semantics { contentDescription = say("Number plate") }, singleLine = true,
            textStyle = TextStyle(Color(0xFF14181E), 22.sp, FontWeight(600), fontFamily = pixelFace, textAlign = TextAlign.Center), cursorBrush = SolidColor(Color(0xFF14181E)),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Search), keyboardActions = KeyboardActions { look() },
            decorationBox = { text ->
                Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xFFFFCB3D)).heightIn(min = 52.dp).padding(horizontal = 12.dp), Alignment.Center) {
                    if (plate.isEmpty()) Txt(say("Number plate"), 17f, 500, color = Color(0x9914181E))
                    text()
                }
            },
        )
        ParkButton(say("Look up"), main = true, press = look)
    }
    Txt(says ?: car.name.ifEmpty { say("Looked up at the RDW. The rest stays on the phone.") }, 14f, if (says == null && car.name.isNotEmpty()) 600 else 400, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, quiet = says != null || car.name.isEmpty())
    val electric = car.fuel == ParkCar.ELECTRIC
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        for (f in ParkCar.FUELS) PickChip(say(f), f == car.fuel) { v.change(car.copy(fuel = f, uses = if ((f == ParkCar.ELECTRIC) == electric) car.uses else if (f == ParkCar.ELECTRIC) 18.0 else 6.5)) }
    }
    fun uses(by: Double) = v.change(car.copy(uses = ((car.uses + by) * 10).roundToInt() / 10.0))
    Steps(if (electric) say("kWh per 100 km") else say("Litres per 100 km"), "%.1f".format(ParkWords.locale, car.uses), if (car.uses > 1) ({ uses(-.5) }) else null) { uses(.5) }
    SwitchLine(say("OV card"), car.card) { v.change(car.copy(card = it)) }
    if (!car.card) Txt(say("P+R is often only cheap with one."), 13.5f, 400, quiet = true)
}

/** What you call a favourite. */
@Composable
fun NameFavourite(v: ParkView, f: ParkFavourite) {
    // All of it is selected, so you can type another name at once.
    var name by remember(f) { mutableStateOf(TextFieldValue(f.name, TextRange(0, f.name.length))) }
    val field = remember { FocusRequester() }
    LaunchedEffect(f) { field.requestFocus() }
    AlertDialog(
        { v.naming = null }, { TextButton({ v.name(f, name.text) }) { Text(say("Save")) } }, dismissButton = { TextButton({ v.unstar(f) }) { Text(say("Remove")) } },
        title = { Txt(say("Favourite"), 22f, 500) },
        text = { OutlinedTextField(name, { if (it.text.length <= 60) name = it }, Modifier.focusRequester(field), label = { Text(say("Name")) }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { v.name(f, name.text) }) },
    )
}

private const val HINT = "A street, town, postcode, museum, station…"

private fun mark(s: ParkFound) = when (s) {
    ParkFound.FAVOURITE -> ParkMarks.STAR
    ParkFound.BEFORE -> ParkMarks.CLOCK
    ParkFound.TOWN -> "M4 20V9l5-4 5 4v11M14 12h6v8M3 20h18M7.500 11h3M7.500 15h3"
    ParkFound.STREET -> "M7 4L4 20M17 4l3 16M12 5v2.500M12 11v2.500M12 17v2.500"
    ParkFound.PLACE -> "M12 21c-4-5-6.500-8-6.500-11a6.500 6.500 0 0 1 13 0c0 3-2.500 6-6.500 11zM9.800 10a2.200 2.200 0 1 0 4.400 0a2.200 2.200 0 1 0-4.400 0z"
    ParkFound.GARAGE -> "M9 19V5h4.500a4 4 0 0 1 0 8H9"
}

private fun far(metres: Double) = if (metres < 950) "${(metres / 50).roundToInt() * 50} m" else if (metres < 9500) "%.1f km".format(ParkWords.locale, metres / 1000) else "${(metres / 1000).roundToInt()} km"

/** Finds a place while you type. */
@Composable
fun ParkSearch(v: ParkView, title: String, pick: (ParkPlace) -> Unit) {
    val c = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    var name by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<ParkPlace>?>(null) }
    var message by remember { mutableStateOf(say(HINT)) }
    val field = remember { FocusRequester() }
    val favourites = v.favourites.map { it.place }
    val before = remember { ParkBox.before(c).filter { v.favourite(it) == null } }
    val go = { p: ParkPlace -> if (p.sort != ParkFound.FAVOURITE) ParkBox.keep(c, p); pick(p) }
    LaunchedEffect(Unit) { field.requestFocus() }
    LaunchedEffect(name) {
        val typed = name.trim()
        if (typed.length < 2) return@LaunchedEffect Unit.also { found = null; message = say(HINT) }
        delay(200) // Not for every letter.
        if (found == null) message = say("Looking…")
        val known = favourites.filter { ParkFind.fits(ParkFind.words(typed), it.name + " " + it.more) } + before.filter { ParkFind.fits(ParkFind.words(typed), it.name) }.take(2)
        var some = false
        fun show(new: List<ParkPlace>) {
            val all = known + new.filter { n -> known.none { it.name.equals(n.full, true) || it.more.equals(n.full, true) } }
            if (all.isNotEmpty()) { found = all; some = true }
        }
        show(emptyList())
        val asked = ParkBox.find(c, typed, v.me, ::show)
        if (!some) { found = null; message = if (asked) say("Nothing with that name.") else say("No internet. Try again later.") }
    }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).union(WindowInsets.ime))) {
        Surface(Modifier.fillMaxWidth().padding(16.dp, 8.dp), CircleShape, scheme.surfaceContainerHigh) {
            Row(Modifier.height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                MarkButton(Marks.BACK, say("Back")) { v.over = ParkOver.NOTHING }
                BasicTextField(
                    name, { name = it }, Modifier.weight(1f).padding(horizontal = 4.dp).focusRequester(field).semantics { contentDescription = title },
                    singleLine = true, textStyle = TextStyle(scheme.onSurface, 17.sp, fontFamily = pixelFace), cursorBrush = SolidColor(scheme.primary),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search), keyboardActions = KeyboardActions { found?.firstOrNull()?.let(go) },
                    decorationBox = { text -> Box(contentAlignment = Alignment.CenterStart) { if (name.isEmpty()) Txt(title, 17f, 400, quiet = true); text() } },
                )
                if (name.isNotEmpty()) MarkButton(Marks.CLOSE, say("Clear")) { name = "" }
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp, 4.dp), Arrangement.spacedBy(2.dp)) {
            val all = found ?: (favourites + before).takeIf { name.isBlank() && it.isNotEmpty() }
            if (all == null) Txt(message, 15f, 400, Modifier.padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite }, quiet = true)
            else all.forEachIndexed { i, p ->
                Surface({ go(p) }, Modifier.fillMaxWidth(), shape = piece(i, all.size), color = scheme.surfaceContainer) {
                    Row(Modifier.heightIn(min = 64.dp).padding(14.dp, 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                        val garage = p.sort == ParkFound.GARAGE || p.sort == ParkFound.FAVOURITE
                        Box(Modifier.size(40.dp).clip(CircleShape).background(if (garage) scheme.primaryContainer else scheme.surfaceContainerHighest), Alignment.Center) { ParkMark(mark(p.sort), 21, if (garage) scheme.onPrimaryContainer else scheme.onSurfaceVariant, p.sort == ParkFound.FAVOURITE) }
                        Column(Modifier.weight(1f)) {
                            val old = p.sort == ParkFound.BEFORE
                            Txt(if (old) p.name.substringBefore(", ") else if (p.sort == ParkFound.GARAGE) tidy(p.name) else p.name, 16f, 500, lines = 1)
                            val more = if (old) p.name.substringAfter(", ", "") else p.more
                            if (more.isNotEmpty()) Txt(more, 13.5f, 400, quiet = true, lines = 1)
                        }
                        v.me?.let { Txt(far(it.far(p.at)), 13.5f, 400, quiet = true, lines = 1) }
                    }
                }
            }
        }
    }
}
