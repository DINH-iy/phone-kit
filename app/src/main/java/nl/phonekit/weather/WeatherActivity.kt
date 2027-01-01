package nl.phonekit

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color.TRANSPARENT
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Date
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** All about the weather. It is an app of its own in the list of apps, and it opens from the weather on the home screen, see [open]. */
class WeatherActivity : ComponentActivity() {
    private lateinit var view: WeatherView
    private var kit by mutableStateOf<Kit?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(TRANSPARENT), SystemBarStyle.dark(TRANSPARENT))
        window.isNavigationBarContrastEnforced = false
        WeatherBox.load(this)
        kit = Kit(this)
        view = WeatherView(applicationContext, lifecycleScope)
        if (savedInstanceState == null) arrive(intent)
        setContent { kit?.let { KitTheme(it) { WeatherScreen(view) } } }
    }

    override fun onStart() {
        super.onStart()
        view.seen()
    }

    /** Opened again from somewhere else. */
    /** What was asked here is also news for the widgets. */
    override fun onStop() {
        super.onStop()
        Out.again(this, listOf(Own.WEATHER, Own.FORECAST, Own.RAIN))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        view.opened++
        arrive(intent)
    }

    private fun arrive(i: Intent) {
        view.show(view.spots.find { it.id == i.getStringExtra(SPOT) })
        view.day = dayOf(i)
    }

    private fun dayOf(i: Intent) = i.getStringExtra(DAY)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        kit = Kit(this)
    }

    companion object {
        private const val DAY = "day"
        private const val SPOT = "spot"

        fun intent(c: Context, day: LocalDate? = null): Intent = Intent(c, WeatherActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(DAY, day?.toString())

        /** It grows out of the place on the screen where you tapped. With a [day] that one is open. [spot] is a place you added, and null is where you are. */
        fun open(from: View, at: Rect, day: LocalDate? = null, spot: String? = null) = from.context.startActivity(
            intent(from.context, day).putExtra(SPOT, spot),
            ActivityOptions.makeScaleUpAnimation(from, at.left.toInt(), at.top.toInt(), at.width.toInt(), at.height.toInt()).toBundle(),
        )
    }
}

/** What is over the weather. */
enum class Over { NOTHING, MENU, SEARCH, MANAGE }

/** What the weather screen shows: the weather where you are, or at a place you added. */
class WeatherView(private val c: Context, private val scope: CoroutineScope, /** Also the air and the rain on the map. */ private val extras: Boolean = true) {
    var spots by mutableStateOf(WeatherKept.spots(c))
        private set
    /** The place on the screen. Null is where you are. */
    var spot by mutableStateOf<WeatherSpot?>(null)
        private set
    private var there by mutableStateOf<Report?>(null)
    val report get() = if (spot == null) WeatherBox.report else there
    var air by mutableStateOf<Air?>(null)
        private set
    var rain by mutableStateOf<Bitmap?>(null)
        private set

    /** It is being asked while you wait for it: you pulled, or there is nothing yet. */
    var busy by mutableStateOf(true)
        private set
    var failed by mutableStateOf(false)
        private set
    var clock24 by mutableStateOf(true)
        private set
    /** When the screen last came into view, or got new weather. */
    var time by mutableLongStateOf(0L)
        private set
    var over by mutableStateOf(Over.NOTHING)
    /** The day it starts on. Null is today. */
    var day by mutableStateOf<LocalDate?>(null)
    /** Goes up each time you come from the home screen: then it starts at the top. */
    var opened by mutableIntStateOf(0)
    private var job: Job? = null
    private var spotsAsked = 0L

    fun seen() {
        clock24 = DateFormat.is24HourFormat(c)
        ask(WeatherBox.QUARTER)
    }

    fun show(s: WeatherSpot?) {
        over = Over.NOTHING
        day = null
        if (s?.id == spot?.id) return
        spot = s
        there = null
        air = null
        rain = null
        ask(WeatherBox.QUARTER)
    }

    /** First shows what was kept, and asks for what is [older] than this many milliseconds. */
    fun ask(older: Long) {
        job?.cancel()
        val s = spot
        time = System.currentTimeMillis()
        failed = false
        job = scope.launch {
            busy = older == 0L || report == null
            if (s != null && there == null) there = withContext(Dispatchers.IO) {
                WeatherKept.get(c, "${s.id}.weather")?.let { runCatching { WeatherBox.read(JSONObject(String(it))) }.getOrNull() }?.takeIf { it.today() != null }
            }
            report?.let { more(it, null) }
            if (s == null) WeatherBox.renew(c, older)?.join()
            else if (System.currentTimeMillis() - (there?.asked ?: 0) >= older) withContext(Dispatchers.IO) {
                runCatching { WeatherBox.of(s.name, s.lat, s.lon).also { WeatherKept.put(c, "${s.id}.weather", it.toString().toByteArray()) } }.getOrNull()
            }?.let { there = WeatherBox.read(it) }
            time = System.currentTimeMillis()
            busy = false
            val r = report
            failed = r == null || time - r.asked >= older.coerceAtLeast(60_000)
            if (r == null) return@launch
            if (s != null) r.current().let { now -> keep(spots.map { if (it.id == s.id) it.copy(degrees = now.degrees, sky = now.sky, light = now.light) else it }) }
            if (!failed) more(r, older)
        }
    }

    /** The air and the rain on the map. With no [older] only what is kept. */
    private suspend fun more(r: Report, older: Long?) = coroutineScope {
        if (!extras) return@coroutineScope
        launch { withContext(Dispatchers.IO) { WeatherKept.air(c, r, older) }?.let { air = it } }
        launch { withContext(Dispatchers.IO) { WeatherMap.rain(c, r, older) }.let { if (it != null || older != null) rain = it } }
        // A tap on the map there opens the big one.
        if (older != null && RainBox.onMap(r.lat, r.lon)) launch(Dispatchers.IO) { RainPictures.warm(c) }
    }

    fun openMenu() {
        over = Over.MENU
        if (spots.isEmpty() || System.currentTimeMillis() - spotsAsked < WeatherBox.QUARTER) return
        scope.launch {
            val ask = spots
            val new = withContext(Dispatchers.IO) { runCatching { WeatherKept.now(ask) }.getOrNull() } ?: return@launch
            spotsAsked = System.currentTimeMillis()
            keep(spots.map { s -> new.find { it.id == s.id } ?: s })
        }
    }

    fun add(s: WeatherSpot) {
        val old = spots.find { it.id == s.id }
        if (old == null) keep(spots + s)
        show(old ?: s)
    }

    fun remove(s: WeatherSpot) {
        keep(spots.filter { it.id != s.id })
        if (spot?.id == s.id) show(null).also { over = Over.MANAGE }
    }

    fun move(from: Int, to: Int) {
        if (to in spots.indices) keep(spots.toMutableList().apply { add(to, removeAt(from)) })
    }

    private fun keep(new: List<WeatherSpot>) {
        if (new == spots) return
        spots = new
        WeatherKept.save(c, new)
    }
}

/** At the top and at the bottom. White stays readable on all of them. */
private fun sky(h: Hour?): Pair<Color, Color> = if (h == null || h.light) when (h?.sky?.base) {
    Sky.RAIN -> Color(0xFF4F88CB) to Color(0xFF769EC0)
    Sky.CLOUDY -> Color(0xFF5494DB) to Color(0xFF7CABCF)
    Sky.SNOW -> Color(0xFF6794C4) to Color(0xFF8FA9BE)
    Sky.FOG -> Color(0xFF6488AC) to Color(0xFF8A9EAF)
    Sky.THUNDER -> Color(0xFF465C82) to Color(0xFF667A94)
    else -> Color(0xFF5599E4) to Color(0xFF7EB0D3)
} else when (h.sky.base) {
    Sky.RAIN -> Color(0xFF26334B) to Color(0xFF485A74)
    Sky.CLOUDY -> Color(0xFF243351) to Color(0xFF465978)
    Sky.SNOW -> Color(0xFF2D3D5C) to Color(0xFF596B87)
    Sky.FOG -> Color(0xFF303D51) to Color(0xFF566478)
    Sky.THUNDER -> Color(0xFF1D2438) to Color(0xFF3A4560)
    else -> Color(0xFF1B2D57) to Color(0xFF425A8C)
}

/** Everything stands before this. */
@Composable
fun Modifier.backdrop(h: Hour?): Modifier {
    val top by animateColorAsState(sky(h).first, tween(500))
    val bottom by animateColorAsState(sky(h).second, tween(500))
    return drawBehind { drawRect(Brush.linearGradient(listOf(top, bottom), Offset.Zero, Offset(size.width * .45f, size.height))) }
}

/** The days you can look at, from yesterday on, and how each of them mostly is. Today is as it is now. */
private class SkyWeek(val days: List<Day>, val like: List<Hour>, val now: Hour?, val today: Int) {
    fun sky(page: Int) = if (page == today) now else like.getOrNull(page)
}

private fun Report.toWeek(now: Hour): SkyWeek {
    val today = localTime().toLocalDate()
    val days = week(today).filter { hoursOf(it.date).isNotEmpty() }
    return SkyWeek(days, days.map { WeatherTalk.typical(it, hoursOf(it.date)) }, now, days.indexOfFirst { it.date == today }.coerceAtLeast(0))
}

@Composable
private fun WeatherScreen(view: WeatherView) {
    val r = view.report
    val now = remember(r, view.time) { r?.current() }
    val week = remember(r, now) { if (r == null || now == null) NO_DAYS else r.toWeek(now) }
    val slide = remember { Animatable(0f) }
    LaunchedEffect(view.over) { slide.animateTo(if (view.over == Over.MENU) 1f else 0f, tween(300)) }
    // Another place, or tapped again on the home screen: then it starts again.
    val pages by rememberUpdatedState(week.days.size)
    val pager = remember(view.spot?.id, view.opened, week.days.isEmpty()) {
        PagerState(week.days.indexOfFirst { it.date == view.day }.takeIf { it >= 0 } ?: week.today) { pages }
    }
    val scrolls = remember(pager) { List(MOST_DAYS) { ScrollState(0) } }
    // A day that you leave starts at the top the next time.
    LaunchedEffect(pager, scrolls) {
        snapshotFlow { pager.settledPage }.collect { at -> scrolls.forEachIndexed { i, s -> if (i != at) s.scrollTo(0) } }
    }
    val scope = rememberCoroutineScope()
    val go = { page: Int -> if (page in week.days.indices) scope.launch { pager.animateScrollToPage(page, animationSpec = tween(380, easing = SETTLE)) }; Unit }
    BackHandler(view.over != Over.NOTHING || week.days.isNotEmpty() && pager.currentPage != week.today) {
        when (view.over) {
            Over.NOTHING -> go(week.today)
            Over.MENU -> view.over = Over.NOTHING
            else -> view.over = Over.MENU
        }
    }
    val look = week.sky(pager.currentPage) ?: now
    val away = with(LocalDensity.current) { FADED.toPx() }
    val scroll = scrolls[pager.currentPage.coerceIn(scrolls.indices)]
    val awake by remember(scroll, away) { derivedStateOf { scroll.value < away } }
    BoxWithConstraints(Modifier.fillMaxSize().backdrop(look), Alignment.TopCenter) {
        if (view.over == Over.SEARCH) return@BoxWithConstraints FindPlace(view)
        if (view.over == Over.MANAGE) return@BoxWithConstraints ManagePlaces(view)
        val menu = min(353f, maxWidth.value * .86f).dp
        val hidden = if (view.over == Over.MENU) Modifier.clearAndSetSemantics { } else Modifier
        if (look != null) {
            val sun = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 202.dp
            Crossfade(look.sky to look.light, animationSpec = tween(500)) { (sky, light) ->
                MovingSky(sky, light, sun, awake, Modifier.fillMaxWidth().height(520.dp).fades { scroll.value / away })
            }
        }
        Column(
            Modifier.widthIn(max = 600.dp).fillMaxSize().graphicsLayer { translationX = slide.value * menu.toPx() }
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)).then(hidden),
        ) {
            Row(Modifier.fillMaxWidth().padding(13.dp, 22.dp, 18.dp, 8.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Press(Marks.MENU, "Places") { view.openMenu() }
                Say(r?.place ?: view.spot?.name.orEmpty(), 22f, 600, Modifier.weight(1f).padding(start = 12.dp, end = 8.dp).semantics { heading() }, lines = 1)
                if (view.spot == null) Pin(shadow = false, modifier = Modifier.semantics { contentDescription = "Where you are" })
            }
            if (r == null || now == null || week.days.isEmpty()) NoWeatherYet(view) else {
                Tabs(week.days, week.like, pager, week.days[week.today].date, go)
                Days(view, r, now, week, pager, scrolls, awake, go)
            }
        }
        if (slide.value > 0f || view.over == Over.MENU) PlacesMenu(view, menu, slide)
    }
}

private val NO_DAYS = SkyWeek(emptyList(), emptyList(), null, 0)

/** Yesterday, today and the six days after it. */
private const val MOST_DAYS = 8

/** A small drawing to tap. */
@Composable
fun Press(mark: String, label: String, press: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = press).semantics { contentDescription = label }, Alignment.Center,
) { Drawing(mark, Color.White, 1.9f, Modifier.size(24.dp)) }

@Composable
private fun NoWeatherYet(view: WeatherView) = Box(Modifier.fillMaxSize(), Alignment.Center) {
    if (view.busy) Turning() else Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Say("No weather. Is there internet?", 16f, 500, Modifier.padding(24.dp, 0.dp, 24.dp, 14.dp), align = TextAlign.Center)
        WideButton("Try again") { view.ask(0) }
    }
}

@Composable
fun WideButton(label: String, modifier: Modifier = Modifier, press: () -> Unit) = Box(
    modifier.widthIn(min = 140.dp).heightIn(min = 48.dp).clip(CircleShape).background(Color(0x33FFFFFF)).clickable(role = Role.Button, onClick = press)
        .padding(horizontal = 20.dp, vertical = 8.dp),
    Alignment.Center,
) { Say(label, 15.5f, 600, align = TextAlign.Center) }

/** Pulling the weather down asks for new weather. */
private class PullDown(private val far: Float, private val go: () -> Unit) : NestedScrollConnection {
    var by by mutableFloatStateOf(0f)
        private set
    val part get() = (by / far).coerceIn(0f, 1f)

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (by <= 0 || available.y >= 0) return Offset.Zero
        val back = max(available.y, -2 * by)
        by += back / 2
        return Offset(0f, back)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (available.y <= 0 || source != NestedScrollSource.UserInput) return Offset.Zero
        by = min(by + available.y / 2, far * 1.4f)
        return Offset(0f, available.y)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (by <= 0) return Velocity.Zero
        if (by >= far) go()
        animate(by, 0f, animationSpec = tween(250)) { v, _ -> by = v }
        return available
    }
}

/** One page for every day. You go to another one by swiping, or with a tap on a day. */
@Composable
private fun ColumnScope.Days(
    view: WeatherView, r: Report, now: Hour, week: SkyWeek, pager: PagerState, scrolls: List<ScrollState>, awake: Boolean, go: (Int) -> Unit,
) {
    val far = with(LocalDensity.current) { 72.dp.toPx() }
    val pull = remember { PullDown(far) { view.ask(0) } }
    val t = remember(r, view.time) { r.localTime() }
    val open = { d: LocalDate -> go(week.days.indexOfFirst { it.date == d }) }
    Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().nestedScroll(pull)) {
        HorizontalPager(
            pager, Modifier.fillMaxSize().graphicsLayer { translationY = pull.by }, key = { week.days[it].date.toEpochDay() }, verticalAlignment = Alignment.Top,
        ) { page ->
            val moves = awake && pager.settledPage == page
            if (page == week.today) Today(view, r, now, t, scrolls[page], moves, open) else OneDay(r, week.days[page], week.like[page], t, view.clock24, scrolls[page], moves)
        }
        if (view.busy) Box(Modifier.fillMaxWidth().padding(top = 6.dp), Alignment.Center) { Turning() }
        else if (pull.by > 0) Box(Modifier.fillMaxWidth().padding(top = 6.dp).graphicsLayer { alpha = pull.part }, Alignment.Center) { Ring { pull.part * 300 } }
    }
}

@Composable
private fun Today(view: WeatherView, r: Report, now: Hour, t: LocalDateTime, scroll: ScrollState, awake: Boolean, open: (LocalDate) -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
        Now(
            r, now, awake,
            Modifier.graphicsLayer { alpha = 1 - (scroll.value / FADED.toPx()).coerceIn(0f, 1f) }
                .semantics { customActions = listOf(CustomAccessibilityAction("Update") { view.ask(0); true }) },
        )
        if (view.failed) Row(Modifier.fillMaxWidth().padding(28.dp, 0.dp, 20.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val c = androidx.compose.ui.platform.LocalContext.current
            Say("No new weather. This is from ${DateFormat.getTimeFormat(c).format(Date(r.asked))}.", 14f, 500, Modifier.weight(1f).padding(end = 10.dp))
            WideButton("Try again") { view.ask(0) }
        }
        WeatherCards(r, t, view.air, view.rain, view.clock24, view.spot?.id, open)
    }

/** The top: how it is now, with somebody who is dressed for it. Not [awake] nothing moves. */
@Composable
private fun Now(r: Report, now: Hour, awake: Boolean, modifier: Modifier) = Box(modifier.fillMaxWidth().heightIn(min = 252.dp)) {
    val today = r.today()
    val words = WeatherTalk.words(now)
    val short = Short(now.feels, today?.rain?.let { "$it%" }, now.wind)
    val spoken = "${now.degrees} degrees, $words" + today?.let { ", high ${it.high}, low ${it.low}" }.orEmpty() + short.spoken()
    Column(Modifier.padding(start = 32.dp, end = 128.dp).semantics(mergeDescendants = true) { }.clearAndSetSemantics { contentDescription = spoken }) {
        Say("${now.degrees}°", 92f, 400, Modifier.padding(top = 1.dp), lines = 1)
        Say(words, 21f, 600)
        Say(today?.let { "${it.high}° / ${it.low}°  " }.orEmpty() + now.feels?.let { "Feels like $it°" }.orEmpty(), 18.5f, 600, Modifier.padding(top = 9.dp))
        ShortLine(short, Modifier.padding(top = 10.dp, bottom = 26.dp))
    }
    Box(Modifier.align(Alignment.TopEnd).padding(end = 88.dp).size(56.dp), Alignment.Center) {
        if (now.light && now.sky == Sky.CLEAR) Sun(Modifier.size(56.dp)) else now.sky.Small(now.light, 48.dp)
    }
    Dressed(now, r.lat < 0, awake, 200.dp, Modifier.align(Alignment.TopEnd).padding(top = 37.dp, end = 13.dp))
}

/** Turns as long as it is there. */
@Composable
private fun Turning() {
    val turn by rememberInfiniteTransition().animateFloat(0f, 360f, infiniteRepeatable(tween(1000, easing = LinearEasing)))
    Ring { turn }
}

@Composable
private fun Ring(turn: () -> Float) = Canvas(Modifier.size(28.dp).padding(3.dp)) {
    drawArc(Color.White, turn(), 270f, false, style = Stroke(2.4f * density, cap = StrokeCap.Round))
}
