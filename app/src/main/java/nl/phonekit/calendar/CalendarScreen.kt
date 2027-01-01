package nl.phonekit

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle as Names
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun CalendarScreen(view: CalendarView) {
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    SideEffect { view.moves = scope }
    val slide = remember { Animatable(0f) }
    LaunchedEffect(view.menu) { slide.animateTo(if (view.menu) 1f else 0f, tween(300)) }
    val menuThere by remember { derivedStateOf { view.menu || slide.value > 0f } }
    val page = view.pages.lastOrNull()
    BackHandler(view.menu || page != null || view.question != null || view.colouring != null) { view.back() }
    BoxWithConstraints(Modifier.fillMaxSize().background(kit.paper)) {
        val menu = min(348.dp, maxWidth * .84f)
        val wide = maxWidth > maxHeight
        val covered = page != null || view.menu || view.question != null
        Column(
            Modifier.fillMaxSize().graphicsLayer { translationX = slide.value * menu.toPx() }.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
                .then(if (covered) Modifier.clearAndSetSemantics { } else Modifier),
        ) {
            if (!CalendarBox.allowed) NoCalendar(view) else when (view.span) {
                Span.YEAR -> YearLook(view, wide)
                Span.MONTH -> MonthLook(view, wide)
                Span.WEEK -> HoursLook(view, 7)
                Span.DAY -> HoursLook(view, 1)
                Span.SCHEDULE -> ScheduleLook(view)
            }
            if (CalendarBox.allowed && view.span != Span.YEAR && !(wide && view.span == Span.MONTH)) AddBar(view)
        }
        if (menuThere) CalendarMenu(view, menu, slide)
        view.colouring?.let { CalendarColour(it) { view.colouring = null } }
        Box(if (view.question != null) Modifier.clearAndSetSemantics { } else Modifier) {
            AnimatedContent(
                page,
                transitionSpec = {
                    (fadeIn(tween(180)) + slideInVertically(tween(220)) { if (targetState == null) 0 else it / 14 }) togetherWith
                        (fadeOut(tween(160)) + slideOutVertically(tween(200)) { if (targetState == null) it / 14 else 0 })
                },
            ) { p -> if (p != null) CalendarPages(view, p) }
        }
        view.question?.let { Question(it) { view.question = null } }
        AnimatedVisibility(view.message.isNotEmpty(), Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            val last = remember { view.message }
            Box(Modifier.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.ime)).padding(24.dp, 0.dp, 24.dp, 88.dp)) {
                Words(
                    view.message.ifEmpty { last }, 15, 20, 500,
                    Modifier.clip(RoundedCornerShape(24.dp)).background(Color(kit.control)).semantics { liveRegion = LiveRegionMode.Polite }.padding(20.dp, 14.dp),
                )
            }
        }
    }
}

// ---- Small parts ----

/** One line, and as long as it fits. In a very narrow place it is just [cut] off, without the dots. */
@Composable
fun Line(text: String, size: Int, weight: Int, modifier: Modifier = Modifier, color: Color = Color(LocalKit.current.text), align: TextAlign = TextAlign.Start, lines: Int = 1, cut: Boolean = false) = BasicText(
    text, modifier, TextStyle(color, size.sp, FontWeight(weight), fontFamily = figtree, lineHeight = (size * 1.3f).sp, textAlign = align),
    overflow = if (cut) TextOverflow.Clip else TextOverflow.Ellipsis, maxLines = lines,
)

/** A small drawing to tap. */
@Composable
fun Tap(mark: String, label: String, modifier: Modifier = Modifier, color: Color = Color(LocalKit.current.text), press: () -> Unit) = Box(
    modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = press).semantics { contentDescription = label }, Alignment.Center,
) { Drawing(mark, color, 1.8f, Modifier.size(24.dp)) }

/** The number of today in a small square. */
@Composable
fun TodayButton(modifier: Modifier = Modifier, press: () -> Unit) {
    val kit = LocalKit.current
    val now = LocalDensity.current
    Box(modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = press).semantics { contentDescription = "Today" }, Alignment.Center) {
        Box(Modifier.size(23.dp).border(1.8.dp, Color(kit.text), RoundedCornerShape(6.5.dp)), Alignment.Center) {
            CompositionLocalProvider(LocalDensity provides Density(now.density, now.fontScale.coerceAtMost(1.1f))) {
                Words("${CalendarBox.today.dayOfMonth}", 11, 14, 600, Modifier.clearAndSetSemantics { }, align = TextAlign.Center)
            }
        }
    }
}

/** The top of the calendar. The name of the month is in here when there is little room under it. */
@Composable
fun CalendarTop(view: CalendarView, title: String = "") = Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 10.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    Tap(Marks.MENU, "Menu") { view.menu = true }
    Line(title, 20, 600, Modifier.weight(1f).semantics { if (title.isNotEmpty()) heading() }, align = TextAlign.Center)
    if (CalendarBox.allowed) {
        Tap(GLASS, "Search") { view.open(CalendarPage.Search) }
        TodayButton { view.today() }
    }
}

fun YearMonth.title(): String = month.getDisplayName(Names.SHORT, Locale.ENGLISH).uppercase() + if (year == CalendarBox.today.year) "" else " $year"

@Composable
fun BigTitle(text: String, modifier: Modifier = Modifier) = Line(text, 27, 600, modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp).semantics { heading() }, align = TextAlign.Center)

@Composable
fun AddBar(view: CalendarView, modifier: Modifier = Modifier) {
    val kit = LocalKit.current
    Row(modifier.fillMaxWidth().padding(20.dp, 8.dp, 20.dp, 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Box(
            Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape).border(1.dp, kit.hair, CircleShape).background(Color(kit.screen)).clickable(role = Role.Button) { view.add() }.padding(horizontal = 18.dp),
            Alignment.CenterStart,
        ) { Line("Add event on ${view.day.dayMonth()}", 15, 400, color = Color(kit.quiet)) }
        Box(
            Modifier.size(54.dp).clip(CircleShape).background(Color(kit.card)).clickable(role = Role.Button) { view.add() }.semantics { contentDescription = "Add event" },
            Alignment.Center,
        ) { Drawing(CROSSED, Color(kit.accent), 2.2f, Modifier.size(26.dp)) }
    }
}

const val CROSSED = "M12 4.500v15M4.500 12h15"
const val TICKED = "M5 12.500l4.500 4.500L19 7.500"

/**
 * Swiping left and right. [page] is where it has to be; when a finger turns it, [turned] gets the new one. [passing]
 * already hears it halfway.
 */
@Composable
fun Turn(count: Int, page: Int, modifier: Modifier = Modifier, passing: (Int) -> Unit = {}, turned: (Int) -> Unit, content: @Composable (Int) -> Unit) {
    val state = rememberPagerState(page.coerceIn(0, count - 1)) { count }
    val to by rememberUpdatedState(page)
    val tell by rememberUpdatedState(turned)
    val pass by rememberUpdatedState(passing)
    LaunchedEffect(page) { if (state.settledPage != page || state.currentPage != page) state.animateScrollToPage(page.coerceIn(0, count - 1)) }
    LaunchedEffect(state) { snapshotFlow { state.settledPage to state.isScrollInProgress }.collect { (at, moving) -> if (!moving && at != to) tell(at) } }
    LaunchedEffect(state) { snapshotFlow { state.currentPage }.collect { pass(it) } }
    HorizontalPager(state, modifier, beyondViewportPageCount = 1) { content(it) }
}

// ---- Month ----

@Composable
private fun ColumnScope.MonthLook(view: CalendarView, wide: Boolean) {
    val now = YearMonth.from(view.day)
    var shown by remember { mutableStateOf(now) }
    val turning = @Composable { modifier: Modifier, grid: @Composable (YearMonth) -> Unit ->
        Turn(MONTHS, ChronoUnit.MONTHS.between(FIRST_MONTH, now).toInt(), modifier, { shown = FIRST_MONTH.plusMonths(it.toLong()) }, {
            val m = FIRST_MONTH.plusMonths(it.toLong())
            view.day = if (YearMonth.from(CalendarBox.today) == m) CalendarBox.today else m.atDay(1)
        }) { grid(FIRST_MONTH.plusMonths(it.toLong())) }
    }
    val sunday = CalendarBox.choices.sundayFirst
    if (wide) {
        CalendarTop(view, shown.title())
        Row(Modifier.weight(1f)) {
            Column(Modifier.weight(1.25f)) {
                BoxWithConstraints { WeekLetters(Columns(maxWidth, CalendarBox.choices.numbers)) }
                BoxWithConstraints(Modifier.weight(1f)) {
                    val high = maxHeight
                    // Where even one name doesn't fit there are bars.
                    turning(Modifier.fillMaxSize()) { m -> MonthGrid(m, high / m.weeks(sunday), high, view.day.takeIf { YearMonth.from(it) == m }, { if (high / m.weeks(sunday) > 46.dp) 1f else 0f }, Modifier.fillMaxSize()) { view.day = it } }
                }
            }
            Column(Modifier.weight(1f)) {
                DayList(view, Modifier.weight(1f))
                AddBar(view)
            }
        }
        return
    }
    CalendarTop(view)
    val open by remember { derivedStateOf { view.whole.targetValue > .5f } }
    BigTitle(shown.title(), Modifier.semantics {
        customActions = listOf(CustomAccessibilityAction(if (open) "Show the list of the day" else "Show the whole month") { view.slide(!open); true })
    })
    BoxWithConstraints { WeekLetters(Columns(maxWidth, CalendarBox.choices.numbers), Modifier.padding(bottom = 6.dp)) }
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
        val high = maxHeight
        fun thin(m: YearMonth) = min(if (m.weeks(sunday) > 5) 47.dp else 54.dp, high * .7f / m.weeks(sunday))
        val small by animateDpAsState(thin(shown) * shown.weeks(sunday) + 8.dp)
        val way = with(LocalDensity.current) { (high - thin(shown) * shown.weeks(sunday) - 8.dp).toPx() }
        val drag = rememberDraggableState { view.pull(it / way) }
        val pull = remember(way) { PullMonth(view, way) }
        Box(Modifier.fillMaxSize().draggable(drag, Orientation.Vertical, onDragStopped = { view.letGo(it / way) }).nestedScroll(pull)) {
            turning(Modifier.fillMaxSize()) { m -> MonthGrid(m, thin(m), high, view.day.takeIf { YearMonth.from(it) == m }, { view.whole.value }, Modifier.fillMaxSize(), view::press) }
            val list by remember { derivedStateOf { view.whole.value < 1f } }
            if (list) DayList(
                view, Modifier.offset { IntOffset(0, (small.toPx() + (high - small).toPx() * view.whole.value).roundToInt()) }.fillMaxWidth().height(high - small).background(LocalKit.current.paper),
            )
        }
    }
}

const val MONTHS = 131 * 12

/** At the top of the list, pulling further opens the whole month. */
private class PullMonth(private val view: CalendarView, private val way: Float) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (available.y >= 0 || view.whole.value == 0f || source != NestedScrollSource.UserInput) return Offset.Zero
        view.pull(available.y / way)
        return Offset(0f, available.y)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (available.y <= 0 || source != NestedScrollSource.UserInput) return Offset.Zero
        view.pull(available.y / way)
        return Offset(0f, available.y)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (view.whole.value == 0f || view.whole.value == 1f) return Velocity.Zero
        view.letGo(available.y / way)
        return available
    }
}

/** The day you are on, under the month. Swiping goes to the next or the previous day. */
@Composable
private fun DayList(view: CalendarView, modifier: Modifier) {
    val kit = LocalKit.current
    val far = with(LocalDensity.current) { 56.dp.toPx() }
    val by = remember { floatArrayOf(0f) }
    val drag = rememberDraggableState { by[0] += it }
    Column(modifier.draggable(drag, Orientation.Horizontal, onDragStarted = { by[0] = 0f }, onDragStopped = { speed ->
        val go = if (abs(speed) > 900) speed else if (abs(by[0]) > far) by[0] else 0f
        if (go != 0f) view.day = view.day.plusDays(if (go < 0) 1 else -1)
    })) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(kit.hair))
        AnimatedContent(
            view.day, Modifier.clipToBounds(),
            transitionSpec = {
                val side = if (targetState > initialState) 1 else -1
                (fadeIn(tween(160)) + slideInHorizontally(tween(200)) { side * it / 6 }) togetherWith (fadeOut(tween(90)) + slideOutHorizontally(tween(200)) { -side * it / 6 })
            },
        ) { d ->
            val version = CalendarBox.version
            LaunchedEffect(d) { CalendarBox.need(YearMonth.from(d)) }
            val all = remember(d, version) { CalendarBox.on(d) }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
                DayHead(d)
                for (h in all) EventRow(h) { view.open(h) }
                if (all.isEmpty()) NothingYet(view)
            }
        }
    }
}

/** 31 Dec, and the weather of that day when Phone Kit knows it. */
@Composable
private fun DayHead(d: LocalDate) {
    val kit = LocalKit.current
    val quiet = Color(kit.quiet)
    val report = if (CalendarBox.choices.weather) WeatherBox.report else null
    val today = d == CalendarBox.today
    val now = if (today) report?.current() else null
    val then = report?.days?.find { it.date == d && !d.isBefore(CalendarBox.today) }
    val degrees = now?.degrees ?: then?.high
    val sky = now?.sky ?: then?.sky
    val spoken = d.whole() + if (degrees != null && sky != null) ", ${if (today) "" else "high "}$degrees degrees, ${sky.label}" else ""
    Row(Modifier.padding(top = 14.dp, bottom = 8.dp).clearAndSetSemantics { contentDescription = spoken; heading() }, verticalAlignment = Alignment.CenterVertically) {
        Words(d.withDay(), 14, 20, 500, color = quiet)
        if (degrees != null && sky != null) {
            Box(Modifier.padding(horizontal = 12.dp).size(1.dp, 16.dp).background(kit.hair))
            Words("$degrees°", 14, 20, 500, color = quiet)
            SkyDrawing(sky, now?.light != false, kit.cloud, 20.dp, false, Modifier.padding(start = 8.dp), pale = !kit.dark)
        }
    }
}

/** An event in a list. */
@Composable
fun EventRow(h: Happening, modifier: Modifier = Modifier, press: () -> Unit) {
    val kit = LocalKit.current
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = press).heightIn(min = 60.dp).padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(5.dp, 34.dp).clip(CircleShape).background(Color(h.colour)))
        Column(Modifier.padding(start = 14.dp)) {
            Line(h.title, 17, 500, lines = 2)
            Line(h.time(CalendarBox.clock24) + if (h.place.isEmpty()) "" else "  " + h.place.replace('\n', ' '), 13, 400, color = Color(kit.quiet), lines = 2)
        }
    }
}

@Composable
private fun NothingYet(view: CalendarView) {
    val kit = LocalKit.current
    if (CalendarBox.calendars?.isEmpty() != true) return Words("No events", 15, 21, 400, Modifier.padding(8.dp, 8.dp), Color(kit.quiet))
    Words("There are no calendars on this phone yet.", 15, 21, 400, Modifier.padding(8.dp, 8.dp), Color(kit.quiet))
    RoundButton("Add account", { view.open(CalendarPage.Accounts) }, Modifier.padding(8.dp, 8.dp).fillMaxWidth().height(52.dp), kit.accent, kit.onAccent, 16)
}

// ---- Permission ----

/** Asks to read and write the calendar. True when you tapped a button for it. */
@Composable
fun askForCalendar(): (Boolean) -> Unit {
    val c = LocalContext.current
    val asked = remember { longArrayOf(0) }
    var tapped by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        CalendarBox.asked()
        // After saying no twice Android doesn't ask any more. Then only the settings can change it.
        if (tapped && !CalendarBox.allowed && SystemClock.uptimeMillis() - asked[0] < 400) c.settingsOf(c.packageName)
    }
    return { tap ->
        tapped = tap
        asked[0] = SystemClock.uptimeMillis()
        ask.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
    }
}

fun Context.settingsOf(app: String) {
    runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$app"))) }
}

@Composable
private fun ColumnScope.NoCalendar(view: CalendarView) {
    val kit = LocalKit.current
    val ask = askForCalendar()
    // It is the only thing this screen needs, so it is asked right away.
    LaunchedEffect(Unit) { ask(false) }
    CalendarTop(view)
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Drawing(Span.MONTH.mark, Color(kit.icon), 1.6f, Modifier.size(64.dp))
        Words("Your calendar", 22, 30, 600, Modifier.padding(top = 20.dp).semantics { heading() }, align = TextAlign.Center)
        Words("Allow this app to show and change the events on this phone.", 16, 23, 400, Modifier.padding(top = 6.dp, bottom = 24.dp), Color(kit.quiet), TextAlign.Center)
        RoundButton("Allow", { ask(true) }, Modifier.widthIn(max = 320.dp).fillMaxWidth().height(56.dp), kit.accent, kit.onAccent, 17)
    }
}

// ---- Questions ----

/** A question at the bottom of the screen. A tap next to it changes nothing. */
@Composable
private fun Question(q: Asking, close: () -> Unit) {
    val kit = LocalKit.current
    Box(Modifier.fillMaxSize().background(Color(0x99000000)).clickable(null, null, onClickLabel = "Close", onClick = close).semantics { contentDescription = "Close" }, Alignment.BottomCenter) {
        Column(
            Modifier.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)).padding(16.dp).widthIn(max = 480.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp))
                .background(Color(kit.card)).clickable(null, null) { }.verticalScroll(rememberScrollState()).padding(vertical = 14.dp),
        ) {
            Words(q.title, 18, 25, 600, Modifier.padding(24.dp, 8.dp, 24.dp, 10.dp).semantics { heading(); liveRegion = LiveRegionMode.Polite })
            q.options.forEachIndexed { i, (label, press) ->
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { close(); press() }.heightIn(min = 52.dp).padding(24.dp, 8.dp),
                    Arrangement.SpaceBetween, Alignment.CenterVertically,
                ) {
                    Words(label, 16, 22, if (i == q.chosen) 600 else 500, Modifier.weight(1f), Color(if (i == q.chosen) kit.accent else kit.text))
                    if (i == q.chosen) Drawing(TICKED, Color(kit.accent), 2.2f, Modifier.size(22.dp).semantics { contentDescription = "Chosen" })
                }
            }
        }
    }
}

