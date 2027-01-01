package nl.phonekit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Phone Kit's own widgets. You hold, move, resize and remove them like any other. [w] and [h] are how big a new one is,
 * [columns] and [rows] what it can be made.
 */
enum class Own(val what: String, val label: String, val w: Int, val h: Int, val columns: IntRange, val rows: IntRange) {
    SEARCH("!search", "Search", 5, 1, 2..5, 1..1),
    WEATHER("!weather", "Weather", 4, 1, 2..5, 1..2),
    FORECAST("!forecast", "Weather forecast", 5, 3, 3..5, 1..5),
    PICTURE("!picture", "Picture", 2, 2, 1..5, 1..5),
    CALENDAR("!calendar", "Calendar", 5, 5, 3..5, 2..5),
    RAIN("!rain", "Rain", 5, 2, 3..5, 1..4),
    DEVICE("!device", "Device care", 5, 2, 2..5, 1..4);

    /** The background, for the ones where you can choose how solid it is. */
    val back get() = when (this) {
        WEATHER -> Back.SHADE
        FORECAST, RAIN, DEVICE -> Back.FIELD
        CALENDAR -> Back.GLASS
        else -> null
    }

    /** [picture] is the name of its file, only for a picture widget. */
    fun item(page: String = "", x: Int = 0, y: Int = 0, picture: String? = null) =
        Item(if (picture == null) what else "$what/$picture", page, x, y, w, h)
}

/** What is behind a widget when you haven't changed that. */
enum class Back(private val colour: (Kit) -> Color) {
    SHADE({ WHITE_ON }), FIELD({ it.field }), GLASS({ it.glass });

    fun of(kit: Kit, percent: Int?) = colour(kit).let { if (percent == null) it else it.copy(alpha = percent / 100f) }
    fun percent(c: android.content.Context) = (colour(Kit(c)).alpha * 100).roundToInt()
}

/** One of our own widgets on a page. Without [live] it is only there to look at. */
@Composable
fun OwnWidget(i: Item, act: HomeActivity, state: HomeState, view: HomeView, places: Places, modifier: Modifier, live: Boolean = false) {
    val own = i.own ?: return
    val hand = LocalHand.current
    val hold = if (!live) Modifier else Modifier.semantics { onLongClick("Options") { hand.options(i.id); true } }
    val look = hand.tinting?.takeIf { it.id == i.id } ?: i
    val back = own.back?.of(LocalKit.current, look.solid) ?: Color.Transparent
    val card = RoundedCornerShape((look.round ?: ROUND).dp)
    val at = modifier.then(hold).padding(horizontal = Widgets.side(places))
    if (own == Own.SEARCH) Box(at, Alignment.Center) { SearchPill(Modifier.fillMaxWidth()) { view.openAll(typing = true) } }
    else if (own == Own.PICTURE) PictureWidget(i, i.picture?.let(state.pictures::get), at, live)
    else if (own == Own.CALENDAR) CalendarWidget(at, card, back, live)
    else if (own == Own.DEVICE) LiveDevice(i, act, state, view, at, card, back, live)
    else {
        val report = WeatherBox.report
        if (report == null || !view.weatherOn) return NoWeather(own, card, back, act, view, at)
        val screen = LocalView.current
        val here = remember { arrayOf(Rect.Zero) }
        val tap = at.onGloballyPositioned { here[0] = it.boundsInWindow() }
            .clickable(null, null, onClickLabel = "Open the weather", role = Role.Button) { WeatherActivity.open(screen, here[0]) }
        val renew = Renewing(view.asking) { if (live) view.newWeather(act) }
        if (own == Own.RAIN) return RainWidget(
            report, view.clock24,
            at.onGloballyPositioned { here[0] = it.boundsInWindow() }.clip(card).background(back)
                .clickable(null, null, onClickLabel = "Open the rain", role = Role.Button) { RainActivity.open(screen, here[0]) },
            live,
        )
        val alive = live && inView(i, act, state, view)
        key(view.quarter) {
            if (own == Own.FORECAST) WeatherCard(
                report, view.clock24, tap.clip(card).background(back), renew, alive,
            ) { WeatherActivity.open(screen, here[0], it) }
            else BoxWithConstraints(
                tap.clip(card).background(back).semantics { contentDescription = "Weather, ${report.place}, ${report.current().degrees} degrees" }, Alignment.Center,
            ) {
                // With more room everything gets bigger, with less there are fewer days.
                val by = min(maxWidth / 290.dp, maxHeight / Places.CELL).coerceIn(1f, 1.8f)
                val wide = maxWidth - 16.dp
                val now = LocalDensity.current
                // Big letters only as far as they fit in the height. They also leave room for fewer days.
                val text = min(now.fontScale, (maxHeight / by - 8.dp) / 66.dp)
                val days = ((wide / by - 145.dp * text) / (42.dp * text)).toInt().coerceIn(0, 3)
                CompositionLocalProvider(LocalDensity provides Density(now.density * by, text)) {
                    WeatherNow(report, days, alive)
                    RenewButton(renew, Color.White, true, Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 12.dp).size(24.dp, 20.dp))
                }
            }
        }
    }
}

/** Its page is on the screen, with nothing over it. */
@Composable
private fun inView(i: Item, act: HomeActivity, state: HomeState, view: HomeView): Boolean {
    val front = act.lifecycle.currentStateFlow.collectAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    val here by remember(i.page) { derivedStateOf { !view.covered && !view.editing && view.discover.over < 1f && state.shown?.pages?.getOrNull(view.at.roundToInt())?.id == i.page } }
    return front && here
}

/** It only measures while you can see it. */
@Composable
private fun LiveDevice(i: Item, act: HomeActivity, state: HomeState, view: HomeView, at: Modifier, card: RoundedCornerShape, back: Color, live: Boolean) {
    val screen = LocalView.current
    val here = remember { arrayOf(Rect.Zero) }
    val seen = live && inView(i, act, state, view)
    LaunchedEffect(seen) { if (seen) DeviceBox.watch(act, 5000) }
    DeviceWidget(
        at.onGloballyPositioned { here[0] = it.boundsInWindow() }.clip(card).background(back)
            .clickable(null, null, onClickLabel = "Open device care", role = Role.Button) { DeviceActivity.open(screen, here[0]) },
    )
}

/** How round the corners of a widget are when you haven't changed that, in dp. */
const val ROUND = 28

/** Behind white words on the wallpaper, so they can be read on any picture. */
private val WHITE_ON = Color(0x99141414)

/** Says what is missing. A tap on it solves that, if you can. */
@Composable
private fun NoWeather(own: Own, card: RoundedCornerShape, back: Color, act: HomeActivity, view: HomeView, modifier: Modifier) {
    val ask = askForPlace()
    val (words, press) = when {
        !view.weatherOn -> "Weather is off" to act::openSettings
        !view.weatherAllowed -> "Tap to allow location for weather" to ask
        WeatherBox.failed -> "No weather yet. Tap to try again" to { view.newWeather(act) }
        else -> "No weather yet" to null
    }
    val tap = if (press == null) Modifier else Modifier.clickable(null, null, role = Role.Button) { press() }
    Box(modifier.clip(card).background(back).then(tap).padding(horizontal = 12.dp), Alignment.Center) {
        if (own != Own.WEATHER) Words(words, 15, 20, 500, align = TextAlign.Center) else WallWords(words, 15, 20, 500)
    }
}

/** It looks like the search field, but typing is done in the list of all apps. */
@Composable
fun SearchPill(modifier: Modifier, press: () -> Unit) = Row(
    modifier.height(52.dp).clip(RoundedCornerShape(26.dp)).background(LocalKit.current.field)
        .clickable(role = Role.Button, onClick = press).semantics { contentDescription = "Search apps" }.padding(horizontal = 18.dp),
    Arrangement.Start, Alignment.CenterVertically,
) { Drawing(GLASS, Color(LocalKit.current.text), 2f, Modifier.size(22.dp)) }

const val GLASS = "M10.5 4a6.5 6.5 0 1 0 0 13a6.5 6.5 0 0 0 0-13zM15.3 15.3L20 20"
