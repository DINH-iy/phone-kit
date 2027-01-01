package nl.phonekit

import android.Manifest
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color.TRANSPARENT
import android.net.ConnectivityManager
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** When it is going to rain, as a graph and on a map. It is an app of its own in the list of apps. */
class RainActivity : ComponentActivity() {
    private lateinit var places: WeatherView
    private lateinit var view: RainView
    private var kit by mutableStateOf<Kit?>(null)

    private val askTell = registerForActivityResult(ActivityResultContracts.RequestPermission()) { yes -> if (yes) tell(true) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(TRANSPARENT), SystemBarStyle.dark(TRANSPARENT))
        window.isNavigationBarContrastEnforced = false
        WeatherBox.load(this)
        kit = Kit(this)
        places = WeatherView(applicationContext, lifecycleScope, extras = false)
        view = RainView(applicationContext, lifecycleScope)
        view.tell = RainWatch.on(this)
        RainWatch.keep(this)
        if (savedInstanceState == null) arrive(intent)
        setContent { kit?.let { KitTheme(it) { RainScreen(places, view, ::tell) } } }
        // One time, because this is what it is for. After that it is only behind the bell.
        val prefs = RainWatch.prefs(this)
        if (!prefs.getBoolean("asked", false)) {
            prefs.edit().putBoolean("asked", true).apply()
            askTell.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onStart() {
        super.onStart()
        places.seen()
        view.tell = RainWatch.on(this)
    }

    /** What was asked here is also news for the widgets. */
    override fun onStop() {
        super.onStop()
        Out.again(this, listOf(Own.WEATHER, Own.FORECAST, Own.RAIN))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        arrive(intent)
    }

    private fun arrive(i: Intent) {
        if (i.hasExtra(MAP)) view.map = i.getBooleanExtra(MAP, false)
        places.show(places.spots.find { it.id == i.getStringExtra(SPOT) })
    }

    private fun tell(on: Boolean) {
        RainWatch.switch(this, on)
        view.tell = RainWatch.on(this)
        if (!on || view.tell) return
        // Android asks it two times at most. After that only its settings can change it.
        if (shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) askTell.launch(Manifest.permission.POST_NOTIFICATIONS)
        else startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        kit = Kit(this)
    }

    companion object {
        private const val MAP = "map"
        private const val SPOT = "spot"

        fun intent(c: Context): Intent = Intent(c, RainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** It grows out of the place where you tapped. [spot] is a place you added, and null is where you are. */
        fun open(from: View, at: Rect, map: Boolean = false, spot: String? = null) = from.context.startActivity(
            intent(from.context).putExtra(MAP, map).putExtra(SPOT, spot),
            ActivityOptions.makeScaleUpAnimation(from, at.left.toInt(), at.top.toInt(), at.width.toInt(), at.height.toInt()).toBundle(),
        )
    }
}

/** What the rain screen shows. The place is in [WeatherView]. */
class RainView(private val c: Context, private val scope: CoroutineScope) {
    var map by mutableStateOf(false)
    /** The next day instead of the next two hours. */
    var day by mutableStateOf(false)
    /** The time you look at, and now. */
    var at by mutableLongStateOf(System.currentTimeMillis())
    var now by mutableLongStateOf(System.currentTimeMillis())
    var playing by mutableStateOf(false)
    var settings by mutableStateOf(false)
    var tell by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var busy by mutableStateOf(false)
    /** The map goes back to the place when this changes. */
    var back by mutableIntStateOf(0)
    var noMap by mutableStateOf(false)

    var pictures by mutableStateOf<List<RainPicture>>(emptyList())
        private set
    private var picturesAsked = 0L
    private var loading: Job? = null

    suspend fun ask(r: Report, older: Long) {
        busy = older == 0L || RainBox.of(r) == null
        try {
            val least = if (older == 0L) scope.launch { delay(600) } else null
            failed = RainBox.ask(r.lat, r.lon, older) == null
            least?.join()
        } finally {
            now = System.currentTimeMillis()
            if (at < now && !past) at = now
            busy = false
        }
    }

    /** Outside the Netherlands and Belgium it is the map of the world. That has no snow and clouds of its own. */
    var world by mutableStateOf(false)
        private set
    private var area: MapArea? = null
    private var spot: Pair<Double, Double>? = null

    /** On the map of the world the radar only goes back in time. */
    val past get() = world && map && kind == RainKind.RAIN
    /** The moments of that radar, see [RainPictures.radar]. */
    var radar by mutableStateOf<List<Pair<Long, String>>>(emptyList())
        private set

    /** Has to be known before anything is loaded. */
    fun goTo(r: Report) {
        val home = RainBox.onMap(r.lat, r.lon)
        val there = if (home) null else r.lat to r.lon
        if (area != null && there == spot) return
        val before = area
        spot = there
        world = !home
        area = if (home) RainBox.HOME else areaAround(r.lat, r.lon)
        if (world && kind !in WORLDLY) kind = RainKind.RAIN
        if (before != null) {
            at = now
            playing = false
            empty()
        }
    }

    /** What is on the map. */
    var kind by mutableStateOf(RainKind.RAIN)
        private set

    fun show(k: RainKind) {
        if (k == kind) return
        kind = k
        // There the radar is about the past and the wind about the coming hours.
        if (world) {
            playing = false
            at = now
        }
        empty()
        load(0)
    }

    private fun empty() {
        loading?.cancel()
        loading = null
        pictures = emptyList()
        wind = null
        radar = emptyList()
        picturesAsked = 0
    }

    /** All pictures of the map. The one for the time you look at comes first, and each can be seen as soon as it is there. */
    fun load(older: Long) {
        val area = area ?: return
        if (loading?.isActive == true || System.currentTimeMillis() - picturesAsked in 0..<older) return
        val k = kind
        loading = scope.launch {
            if (k == RainKind.WIND) return@launch blow(area)
            if (area !== RainBox.HOME) {
                val all = withContext(Dispatchers.IO) { runCatching { RainPictures.radar(c) }.getOrNull() }
                noMap = all.isNullOrEmpty() && radar.isEmpty()
                if (!all.isNullOrEmpty()) {
                    radar = all
                    picturesAsked = System.currentTimeMillis()
                }
                return@launch
            }
            val empty = pictures.isEmpty()
            val look = at.coerceAtLeast(System.currentTimeMillis())
            suspend fun fetch(t: Long, url: String) = withContext(Dispatchers.IO) { runCatching { RainPicture(t, RainPictures.picture(c, k, url)) }.getOrNull() }
            var all = RainPictures.kept(k, RainPictures.FRESH)
            if (all == null) {
                // What was there a moment ago is shown until the new one is there.
                val old = if (empty) launch { RainPictures.kept(k, 900_000)?.minByOrNull { abs(it.first - look) }?.let { (t, url) -> fetch(t, url)?.let { pictures = listOf(it) } } } else null
                all = withContext(Dispatchers.IO) { runCatching { RainPictures.list(c, k, System.currentTimeMillis()) }.getOrNull() }
                old?.cancelAndJoin()
            }
            noMap = all.isNullOrEmpty() && pictures.isEmpty()
            if (all.isNullOrEmpty()) return@launch
            val new = mutableListOf<RainPicture>()
            val few = Semaphore(6)
            suspend fun one(t: Long, url: String) {
                val p = few.withPermit { fetch(t, url) } ?: return
                new += p
                if (empty) pictures = new.sortedBy { it.time }
            }
            val order = all.sortedBy { abs(it.first - look) }
            // The first one alone, then it has the whole connection to itself.
            order.first().let { (t, url) -> one(t, url) }
            coroutineScope { for ((t, url) in order.drop(1)) launch { one(t, url) } }
            noMap = new.isEmpty()
            if (new.isNotEmpty()) pictures = new.sortedBy { it.time }
            if (new.size == all.size) picturesAsked = System.currentTimeMillis()
        }
    }

    /** Only while the wind is on the map. */
    var wind by mutableStateOf<WindField?>(null)
        private set

    private suspend fun blow(area: MapArea) {
        val (field, colours) = withContext(Dispatchers.IO) { runCatching { WindField.ask(c, area).let { it to it.pictures() } }.getOrNull() } ?: (null to emptyList())
        noMap = field == null
        if (field == null) return
        wind = field
        pictures = colours
        picturesAsked = System.currentTimeMillis()
    }

    /** On Wi-Fi all pictures are already fetched while you look at the graph, otherwise only the first. */
    fun ahead() {
        MapSetup.run(c, RainPictures.client(c.applicationContext))
        if (map || !c.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered) load(600_000)
        else if (!world) scope.launch(Dispatchers.IO) { RainPictures.warm(c) }
    }

    companion object { val WORLDLY = listOf(RainKind.RAIN, RainKind.WIND) }
}

/** A bit darker than what is behind it, as on the weather screen. */
private val SHADE = Color(0x1C00102E)
/** Under words on the map. */
private val ON_MAP = Color(0xB326334B)
private val WORDS = Color(0xDDFFFFFF)
private val LINES = Color(0x3DFFFFFF)
private const val BELL = "M6 16.500V11a6 6 0 0 1 12 0v5.500l1.500 1.500h-15zM10 20.500a2.200 2.200 0 0 0 4 0"
private const val PLAY = "M8 5.500v13l10.500-6.500z"
private const val PAUSE = "M8.500 6v12M15.500 6v12"
private const val CLOCK = "M3.500 12a8.500 8.500 0 1 0 17 0a8.500 8.500 0 1 0-17 0zM12 7v5l3.500 2"
private const val AIM = "M5.500 12a6.500 6.500 0 1 0 13 0a6.500 6.500 0 1 0-13 0zM12 2.500v3M12 18.500v3M2.500 12h3M18.500 12h3"

@Composable
private fun RainScreen(places: WeatherView, view: RainView, tell: (Boolean) -> Unit) {
    val r = places.report
    val life = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(r?.lat, r?.lon, r == null) {
        r ?: return@LaunchedEffect
        view.goTo(r)
        if (view.map) view.load(600_000)
        // Only while you look at it.
        life.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                // What you look at comes first: the map or the graph.
                if (view.map) view.ahead()
                view.ask(r, RainBox.FIVE)
                view.ahead()
                delay(60_000)
            }
        }
    }
    LaunchedEffect(view.map) { if (view.map) view.load(600_000) else view.playing = false }
    BackHandler(places.over != Over.NOTHING || view.settings) {
        when {
            view.settings -> view.settings = false
            places.over == Over.MENU -> places.over = Over.NOTHING
            else -> places.over = Over.MENU
        }
    }
    val slide = remember { Animatable(0f) }
    LaunchedEffect(places.over) { slide.animateTo(if (places.over == Over.MENU) 1f else 0f, tween(300)) }
    val look = remember(r, view.now) { r?.current() }
    BoxWithConstraints(Modifier.fillMaxSize().backdrop(look), Alignment.TopCenter) {
        if (places.over == Over.SEARCH) return@BoxWithConstraints FindPlace(places)
        if (places.over == Over.MANAGE) return@BoxWithConstraints ManagePlaces(places)
        val menu = min(353f, maxWidth.value * .86f).dp
        if (look != null) Crossfade(look.sky to look.light, animationSpec = tween(500)) { (sky, light) ->
            MovingSky(sky, light, WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 202.dp, true, Modifier.fillMaxWidth().height(520.dp))
        }
        Column(
            Modifier.widthIn(max = 600.dp).fillMaxSize().graphicsLayer { translationX = slide.value * menu.toPx() }
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
                .then(if (places.over == Over.MENU) Modifier.clearAndSetSemantics { } else Modifier),
        ) {
            Head(places, view, r)
            Tabs(places, view)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (r == null) Nowhere(places) else Body(places, view, r)
            }
        }
        if (slide.value > 0f || places.over == Over.MENU) PlacesMenu(places, menu, slide)
        AnimatedVisibility(view.settings, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
            Box(Modifier.fillMaxSize().background(Color(0x99000000)).clickable(null, null, onClickLabel = "Close") { view.settings = false })
        }
        AnimatedVisibility(
            view.settings, Modifier.align(Alignment.BottomCenter).widthIn(max = 600.dp), enter = slideInVertically(tween(300, easing = SETTLE)) { it }, exit = slideOutVertically(tween(220)) { it },
        ) { Telling(view, look, tell) }
    }
}

@Composable
private fun Head(places: WeatherView, view: RainView, r: Report?) = Row(Modifier.fillMaxWidth().padding(13.dp, 22.dp, 8.dp, 8.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
    val scope = rememberCoroutineScope()
    Press(Marks.MENU, "Places") { places.openMenu() }
    Say(r?.place ?: places.spot?.name ?: "Rain", 22f, 600, Modifier.weight(1f).padding(start = 12.dp, end = 8.dp).semantics { heading() }, lines = 1)
    Press(Marks.RENEW, "Update") {
        if (r == null) places.ask(0) else scope.launch { view.ask(r, 0); if (view.map) view.load(60_000) }
    }
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { view.settings = true }.semantics { contentDescription = "Rain alerts, ${if (view.tell) "on" else "off"}" }, Alignment.Center) {
        Drawing(BELL, Color.White, 1.9f, Modifier.size(24.dp), filled = view.tell)
    }
}

@Composable
private fun Tabs(places: WeatherView, view: RainView) {
    val line by animateFloatAsState(if (view.map) 1f else 0f, tween(260, easing = SETTLE))
    val from = LocalView.current
    BoxWithConstraints(Modifier.padding(horizontal = 10.dp).fillMaxWidth()) {
        val third = maxWidth / 3
        // The light moves along, as it does behind the days of the weather.
        Box(Modifier.matchParentSize()) { Box(Modifier.graphicsLayer { translationX = line * third.toPx() }.width(third).fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(Color(0x33FFFFFF))) }
        Row {
            for ((i, name) in listOf("Graph", "Radar", "Weather").withIndex()) Box(
                Modifier.width(third).heightIn(min = 48.dp).clip(RoundedCornerShape(18.dp)).semantics { selected = i == (if (view.map) 1 else 0) }.clickable(role = Role.Tab) {
                    if (i == 2) from.width.let { w -> WeatherActivity.open(from, Rect(w * 2f / 3, 0f, w.toFloat(), from.height / 3f), spot = places.spot?.id) } else view.map = i == 1
                },
                Alignment.Center,
            ) { (i == (if (view.map) 1 else 0)).let { on -> Say(name, 15f, if (on) 600 else 500, quiet = !on, lines = 1) } }
        }
    }
}

/** There is no weather yet, so it isn't known for where the rain has to be. */
@Composable
private fun Nowhere(places: WeatherView) = Column(Modifier.fillMaxSize().padding(28.dp), Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    val c = LocalContext.current
    val ask = askForPlace()
    when {
        places.busy -> Say("Looking up the weather…", 16f, 500, quiet = true)
        !Switches.on(c, Part.WEATHER) -> Say("The weather is off. You can switch it on in the settings of this app.", 16f, 500, align = TextAlign.Center)
        else -> {
            val no = !WeatherBox.allowed(c)
            Say(if (no) "To show the rain where you are, this needs your rough location." else "No weather. Is there internet?", 16f, 500, align = TextAlign.Center)
            if (no) WideButton("Allow location") { ask() } else WideButton("Try again") { places.ask(0) }
            WideButton("Choose a place") { places.over = Over.SEARCH }
        }
    }
}

@Composable
private fun Body(places: WeatherView, view: RainView, r: Report) {
    val soon = RainBox.of(r)?.takeIf { it.fresh(view.now) }
    val long = view.day && !view.map
    val line = remember(r, soon, long, view.now / 3_600_000) { if (long) RainBox.day(r) else soon?.line }
    // The map doesn't wait for the graph under it.
    // Going from the map to the graph, it is about now again.
    LaunchedEffect(view.past) { if (!view.past && view.at < view.now) view.at = view.now }
    if (line == null && !view.map) return Column(Modifier.fillMaxSize().padding(28.dp), Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        if (view.busy || !view.failed && !long) Say("Looking up the rain…", 16f, 500, quiet = true) else {
            Say(if (long) "The next 24 hours aren't known here." else "No rain forecast. Is there internet?", 16f, 500, align = TextAlign.Center)
            if (long) WideButton("Next 2 hours") { view.day = false }
        }
    }
    val radar = view.radar
    val g = line?.let { l ->
        if (!view.past) RainGraphic(l, view.now, l.end, r.offset, places.clock24) { RainTalk.snow(r, it) }
        else if (radar.size < 2) null else RainGraphic(l, radar.first().first, radar.last().first, r.offset, places.clock24, true) { RainTalk.snow(r, it) }
    }
    val at = { if (g == null) view.at.coerceAtLeast(view.now) else view.at.coerceIn(g.now, g.to) }
    val pick = { t: Long -> view.playing = false; view.at = t }
    if (!view.map && g != null && line != null) Column(Modifier.fillMaxSize().padding(10.dp), Arrangement.spacedBy(10.dp)) {
        Row(Modifier.card().padding(25.dp, 14.dp, 16.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Say(RainTalk.words(line, view.now, RainTalk.snow(r, view.now)) { clockOf(it, r.offset, places.clock24) }, 17f, 600, Modifier.weight(1f).padding(end = 12.dp), lines = 2)
            Spans(view)
        }
        Values(r, line, at(), places.clock24)
        RainGraph(g, Modifier.card().weight(1f).padding(20.dp, 18.dp, 20.dp, 20.dp), WORDS, LINES, 12.5f, true, "Rain per moment", Water.CLEAR, at, pick)
    } else Column(Modifier.fillMaxSize().padding(10.dp), Arrangement.spacedBy(10.dp)) {
        Values(r, line, at(), places.clock24)
        Box(Modifier.card().weight(1f)) {
            // Every place far away starts with a new map.
            val world = !RainBox.onMap(r.lat, r.lon)
            key(world, if (world) r.lat to r.lon else null) { Radar(r, view, world, at) }
        }
        Row(Modifier.card().padding(start = 6.dp, top = 12.dp, end = 20.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (g == null) Spacer(Modifier.height(104.dp)) else {
                Player(view, g)
                RainGraph(g, Modifier.weight(1f).height(104.dp), WORDS, LINES, 11.5f, false, "Rain per moment", Water.CLEAR, at, pick)
            }
        }
    }
}

private fun Modifier.card() = fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(SHADE)

/** Two hours or a whole day. */
@Composable
private fun Spans(view: RainView) = Row(Modifier.clip(CircleShape).background(Color(0x24FFFFFF))) {
    for (day in listOf(false, true)) Box(
        Modifier.width(62.dp).heightIn(min = 40.dp).clip(CircleShape).background(if (view.day == day) Color(0x4DFFFFFF) else Color.Transparent)
            .semantics { selected = view.day == day; contentDescription = if (day) "24 hours" else "2 hours" }.clickable(role = Role.Tab) { view.day = day; view.at = view.now },
        Alignment.Center,
    ) { Say(if (day) "24h" else "2h", 14.5f, 600, lines = 1) }
}

/** The time, the rain, the temperature and the wind at that time. */
@Composable
private fun Values(r: Report, line: RainLine?, at: Long, clock24: Boolean) = Row(Modifier.card().padding(8.dp, 13.dp)) {
    val h = RainTalk.hour(r, at)
    val one: @Composable RowScope.(String, Color, String, Float, Boolean) -> Unit = { mark, colour, text, turn, filled ->
        Column(Modifier.weight(1f).semantics(true) { }, Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally) {
            Drawing(mark, colour, 2f, Modifier.size(25.dp).rotate(turn), filled = filled)
            Say(text, 15.5f, 600, lines = 1)
        }
    }
    one(CLOCK, Color.White, clockOf(at, r.offset, clock24), 0f, false)
    one(Marks.DROP, Color(0xFFA6E6FF), line?.let { l -> "${WeatherTalk.millimetres(l.at(at).let { if (it < .05) 0.0 else it })} mm/h" } ?: "–", 0f, true)
    one(Marks.WARMTH, SUN, h?.let { "${it.degrees} °C" } ?: "–", 0f, false)
    // It points to where the wind goes.
    one("M12 3l6.500 17l-6.500-4l-6.500 4z", Color.White, h?.wind?.let { "$it km/h" } ?: "–", (h?.from ?: 0) + 180f, true)
}

@Composable
private fun BoxScope.Radar(r: Report, view: RainView, world: Boolean, at: () -> Long) {
    var broken by remember { mutableStateOf(false) }
    RainMap(r.lat, r.lon, if (world) view.radar else null, view.pictures, at, view.wind, view.back, { broken = true }, Modifier)
    if (view.pictures.isEmpty() && view.radar.isEmpty()) Say(
        if (view.noMap) "No pictures. Is there internet?" else "Loading the map…", 14f, 600,
        Modifier.align(Alignment.Center).clip(CircleShape).background(ON_MAP).padding(14.dp, 7.dp),
    ) else if (broken) LaunchedEffect(Unit) { delay(5000); broken = false }
    Box(
        Modifier.align(Alignment.TopEnd).padding(10.dp).size(46.dp).clip(CircleShape).background(ON_MAP).clickable(role = Role.Button) { view.back++ }
            .semantics { contentDescription = "Back to ${r.place}" },
        Alignment.Center,
    ) { Drawing(AIM, Color.White, 2f, Modifier.size(24.dp)) }
    Row(Modifier.align(Alignment.TopStart).padding(10.dp).clip(CircleShape).background(ON_MAP).padding(3.dp)) {
        for (k in if (world) RainView.WORLDLY else RainKind.entries) Box(
            Modifier.heightIn(min = 40.dp).clip(CircleShape).background(if (view.kind == k) Color(0x4DFFFFFF) else Color.Transparent)
                .semantics { selected = view.kind == k }.clickable(role = Role.Tab) { view.show(k) }.padding(horizontal = 14.dp),
            Alignment.Center,
        ) { Say(k.label, 13.5f, 600, quiet = view.kind != k, lines = 1) }
    }
    val marks = when (view.kind) {
        RainKind.RAIN -> listOf("Light" to RainPictures.PALE, "Moderate" to RainPictures.DARK, "Heavy" to RainPictures.RED) +
            if (world) listOf("Snow" to -1, "No radar" to 0xFF16210F.toInt()) else emptyList()
        RainKind.SNOW -> listOf("Snow" to -1, "Rain" to RainPictures.DARK)
        else -> emptyList()
    }
    if (view.kind == RainKind.WIND) Row(
        Modifier.align(Alignment.BottomStart).padding(10.dp).clip(CircleShape).background(ON_MAP).padding(11.dp, 6.dp).clearAndSetSemantics { },
        Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
    ) {
        Say("0", 11f, 500)
        Box(Modifier.size(110.dp, 8.dp).clip(CircleShape).background(Brush.horizontalGradient(WindField.COLOURS.map { it.second }.map(::Color))))
        Say("110 km/h", 11f, 500)
    }
    if (marks.isNotEmpty()) Row(
        Modifier.align(Alignment.BottomStart).padding(10.dp).clip(CircleShape).background(ON_MAP).padding(11.dp, 6.dp).clearAndSetSemantics { },
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        for ((name, colour) in marks) Row(Modifier, Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            Box(Modifier.size(11.dp).clip(CircleShape).background(Color(colour).copy(alpha = 1f)).border(1.dp, Color(0x99FFFFFF), CircleShape))
            Say(name, 11f, 500, lines = 1)
        }
    }
}

/** Goes through the two hours, again and again. */
@Composable
private fun Player(view: RainView, g: RainGraphic) {
    val to by rememberUpdatedState(g)
    LaunchedEffect(view.playing) {
        if (!view.playing) return@LaunchedEffect
        val go = Animatable(view.at.coerceIn(to.now, to.to).let { if (it > to.to - 300_000) 0f else (it - to.now).toFloat() / (to.to - to.now) })
        while (true) {
            go.animateTo(1f, tween(((1 - go.value) * 9000).roundToInt(), easing = LinearEasing)) { view.at = to.now + ((to.to - to.now) * value.toDouble()).toLong() }
            delay(900)
            go.snapTo(0f)
        }
    }
    Press(if (view.playing) PAUSE else PLAY, if (view.playing) "Pause" else "Play") { view.playing = !view.playing }
}

/** Behind the bell: when it tells you about rain. */
@Composable
private fun Telling(view: RainView, look: Hour?, tell: (Boolean) -> Unit) {
    val c = LocalContext.current
    val prefs = RainWatch.prefs(c)
    var more by remember { mutableStateOf(RainWatch.onlyMore(c)) }
    var night by remember { mutableStateOf(RainWatch.quietNight(c)) }
    Column(
        Modifier.widthIn(max = 600.dp).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).backdrop(look).clickable(null, null) { }
            .navigationBarsPadding().padding(24.dp, 20.dp, 24.dp, 16.dp).animateContentSize(),
        Arrangement.spacedBy(4.dp),
    ) {
        Say("Rain alerts", 20f, 600, Modifier.semantics { heading() })
        Say("You get a message up to 45 minutes before it starts, for the place where the weather was last updated.", 14f, 400, Modifier.padding(bottom = 6.dp), quiet = true)
        TellRow("Tell me when rain is coming", view.tell, tell)
        if (view.tell) {
            TellRow("Not for light rain", more) { more = it; prefs.edit().putBoolean("more", it).remove("told").apply() }
            TellRow("Quiet from 23:00 to 7:00", night) { night = it; prefs.edit().putBoolean("night", it).apply() }
        }
    }
}

@Composable
private fun TellRow(label: String, on: Boolean, change: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(on, role = Role.Switch, onValueChange = change), verticalAlignment = Alignment.CenterVertically) {
        Say(label, 16f, 500, Modifier.weight(1f).padding(end = 12.dp))
        val knob by animateFloatAsState(if (on) 1f else 0f, tween(180))
        Box(Modifier.size(48.dp, 28.dp).clip(CircleShape).background(Color.White.copy(alpha = .22f + .68f * knob))) {
            Box(Modifier.padding(start = 4.dp + 20.dp * knob, top = 4.dp).size(20.dp).clip(CircleShape).background(if (on) RAIN else Color.White))
        }
    }
