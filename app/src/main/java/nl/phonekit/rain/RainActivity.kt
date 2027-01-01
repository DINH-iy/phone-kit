package nl.phonekit

import android.Manifest
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color.TRANSPARENT
import android.net.Uri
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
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
import java.time.ZoneOffset
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
        view = RainView(lifecycleScope)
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
class RainView(private val scope: CoroutineScope) {
    var map by mutableStateOf(false)
    /** The next day instead of the next two hours. */
    var day by mutableStateOf(false)
    /** The time you look at, and now. */
    var at by mutableLongStateOf(0L)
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
            if (at < now) at = now
            busy = false
        }
    }

    /** All pictures of the map, a few at the same time. The ones that are there can be seen already. They are only fetched when you look at the map. */
    fun load(older: Long) {
        if (loading?.isActive == true || System.currentTimeMillis() - picturesAsked in 0..<older) return
        loading = scope.launch {
            val all = withContext(Dispatchers.IO) { runCatching { RainBox.pictures(System.currentTimeMillis()) }.getOrNull() }
            noMap = all.isNullOrEmpty()
            if (all.isNullOrEmpty()) return@launch
            val new = mutableListOf<RainPicture>()
            val empty = pictures.isEmpty()
            coroutineScope {
                for (few in all.chunked(4)) {
                    new += few.map { (t, url) -> async(Dispatchers.IO) { runCatching { RainPicture(t, RainBox.picture(url)) }.getOrNull() } }.mapNotNull { it.await() }
                    if (empty) pictures = new.toList()
                }
            }
            noMap = new.isEmpty()
            if (new.isNotEmpty()) pictures = new
            if (new.size == all.size) picturesAsked = System.currentTimeMillis()
        }
    }
}

private val BACK = Color(0xFF121212)
private val TOP = Color(0xFF1E1E1E)
private val QUIET = Color(0xFFB8B8B8)
private val LINES = Color(0x3DFFFFFF)
private const val BELL = "M6 16.500V11a6 6 0 0 1 12 0v5.500l1.500 1.500h-15zM10 20.500a2.200 2.200 0 0 0 4 0"
private const val SHARE = "M15.500 5.500a2.500 2.500 0 1 0 5 0a2.500 2.500 0 1 0-5 0zM3.500 12a2.500 2.500 0 1 0 5 0a2.500 2.500 0 1 0-5 0zM15.500 18.500a2.500 2.500 0 1 0 5 0a2.500 2.500 0 1 0-5 0zM8.200 10.800l7.600-4.100M8.200 13.200l7.600 4.100"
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
        // Only while you look at it.
        life.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                view.ask(r, RainBox.FIVE)
                if (view.map) view.load(600_000)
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
    BoxWithConstraints(Modifier.fillMaxSize().background(BACK), Alignment.TopCenter) {
        if (places.over == Over.SEARCH) return@BoxWithConstraints FindPlace(places)
        if (places.over == Over.MANAGE) return@BoxWithConstraints ManagePlaces(places)
        val menu = min(353f, maxWidth.value * .86f).dp
        Column(
            Modifier.fillMaxSize().graphicsLayer { translationX = slide.value * menu.toPx() }
                .then(if (places.over == Over.MENU) Modifier.clearAndSetSemantics { } else Modifier),
        ) {
            Column(Modifier.background(TOP).windowInsetsPadding(WindowInsets.statusBars)) { Head(places, view, r) }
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
            view.settings, Modifier.align(Alignment.BottomCenter), enter = slideInVertically(tween(300, easing = SETTLE)) { it }, exit = slideOutVertically(tween(220)) { it },
        ) { Telling(view, tell) }
    }
}

@Composable
private fun Head(places: WeatherView, view: RainView, r: Report?) = Row(Modifier.fillMaxWidth().padding(8.dp, 10.dp, 8.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    Row(
        Modifier.weight(1f).clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Choose a place") { places.openMenu() }.heightIn(min = 48.dp).padding(start = 14.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Say(r?.place ?: places.spot?.name ?: "Rain", 21f, 600, Modifier.weight(1f, fill = false).semantics { heading() }, lines = 1)
        Drawing("M7 10l5 5l5-5", Color.White, 2.2f, Modifier.padding(start = 6.dp).size(20.dp))
    }
    Press(Marks.RENEW, "Update") {
        if (r == null) places.ask(0) else scope.launch { view.ask(r, 0); if (view.map) view.load(60_000) }
    }
    Press(SHARE, "Share") {
        val line = r?.let { RainBox.of(it)?.line } ?: return@Press
        val text = "${r.place}: " + RainTalk.words(line, view.now, RainTalk.snow(r, view.now)) { clockOf(it, r.offset, places.clock24) }
        c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
    }
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { view.settings = true }.semantics { contentDescription = "Rain alerts, ${if (view.tell) "on" else "off"}" }, Alignment.Center) {
        Drawing(BELL, if (view.tell) Color(0xFF7FB2FF) else Color.White, 1.9f, Modifier.size(24.dp), filled = view.tell)
    }
}

@Composable
private fun Tabs(places: WeatherView, view: RainView) {
    val line by animateFloatAsState(if (view.map) 1f else 0f, tween(260, easing = SETTLE))
    val from = LocalView.current
    BoxWithConstraints(Modifier.fillMaxWidth().background(BACK)) {
        val third = maxWidth / 3
        Row {
            for ((i, name) in listOf("Graph", "Radar", "Weather").withIndex()) Box(
                Modifier.width(third).heightIn(min = 52.dp).semantics { selected = i == (if (view.map) 1 else 0) }.clickable(role = Role.Tab) {
                    if (i == 2) from.width.let { w -> WeatherActivity.open(from, Rect(w * 2f / 3, 0f, w.toFloat(), from.height / 3f), spot = places.spot?.id) } else view.map = i == 1
                },
                Alignment.Center,
            ) { Say(name, 15.5f, if (i == (if (view.map) 1 else 0)) 600 else 500, lines = 1) }
        }
        Box(Modifier.align(Alignment.BottomStart).graphicsLayer { translationX = line * third.toPx() }.width(third).height(2.5.dp).background(Color.White))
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
    if (line == null) return Column(Modifier.fillMaxSize().padding(28.dp), Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        if (view.busy || !view.failed && !long) Say("Looking up the rain…", 16f, 500, quiet = true) else {
            Say(if (long) "The next 24 hours aren't known here." else "No rain forecast. Is there internet?", 16f, 500, align = TextAlign.Center)
            if (long) WideButton("Next 2 hours") { view.day = false }
        }
    }
    val g = RainGraphic(line, view.now, line.end, r.offset, places.clock24)
    val at = { view.at.coerceIn(g.now, g.to) }
    val pick = { t: Long -> view.playing = false; view.at = t }
    if (!view.map) Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(20.dp, 14.dp, 16.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Say(RainTalk.words(line, view.now, RainTalk.snow(r, view.now)) { clockOf(it, r.offset, places.clock24) }, 17f, 600, Modifier.weight(1f).padding(end = 12.dp), lines = 2)
            Spans(view)
        }
        Values(r, line, at(), places.clock24, Modifier.padding(vertical = 10.dp))
        RainGraph(g, Modifier.fillMaxWidth().weight(1f).padding(16.dp, 8.dp, 16.dp, 4.dp), QUIET, LINES, 12.5f, true, "Rain per moment", at, pick)
        Credit("Rain by Buienradar".takeIf { !long && RainBox.onMap(r.lat, r.lon) } ?: "Forecast by Open-Meteo", if (!long && RainBox.onMap(r.lat, r.lon)) RainBox.CREDIT else "https://open-meteo.com/", Modifier.align(Alignment.End))
    } else Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        Values(r, line, at(), places.clock24, Modifier.padding(top = 12.dp, bottom = 10.dp))
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
            if (!RainBox.onMap(r.lat, r.lon)) Say("The rain map is only for the Netherlands, Belgium and a bit around them.", 16f, 500, Modifier.align(Alignment.Center).padding(32.dp), align = TextAlign.Center)
            else Radar(r, view, at)
        }
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, top = 8.dp, end = 16.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Player(view, g)
            RainGraph(g, Modifier.weight(1f).height(112.dp), QUIET, LINES, 11.5f, false, "Rain per moment", at, pick)
        }
    }
}

/** Two hours or a whole day. */
@Composable
private fun Spans(view: RainView) = Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xFF2E2E2E))) {
    for (day in listOf(false, true)) Box(
        Modifier.width(62.dp).heightIn(min = 40.dp).clip(RoundedCornerShape(12.dp)).background(if (view.day == day) RAIN else Color.Transparent)
            .semantics { selected = view.day == day; contentDescription = if (day) "24 hours" else "2 hours" }.clickable(role = Role.Tab) { view.day = day; view.at = view.now },
        Alignment.Center,
    ) { Say(if (day) "24h" else "2h", 14.5f, 600, lines = 1) }
}

/** The time, the rain, the temperature and the wind at that time. */
@Composable
private fun Values(r: Report, line: RainLine, at: Long, clock24: Boolean, modifier: Modifier) = Row(modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
    val h = RainTalk.hour(r, at)
    val one: @Composable RowScope.(String, Color, String, Float, Boolean) -> Unit = { mark, colour, text, turn, filled ->
        Column(Modifier.weight(1f).semantics(true) { }, Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally) {
            Drawing(mark, colour, 2f, Modifier.size(25.dp).rotate(turn), filled = filled)
            Say(text, 15.5f, 600, lines = 1)
        }
    }
    one(CLOCK, Color.White, clockOf(at, r.offset, clock24), 0f, false)
    one(Marks.DROP, Color(0xFF55A5FF), "${WeatherTalk.millimetres(line.at(at).let { if (it < .05) 0.0 else it })} mm/h", 0f, true)
    one(Marks.WARMTH, Color(0xFFF0963C), h?.let { "${it.degrees} °C" } ?: "–", 0f, false)
    // It points to where the wind goes.
    one("M12 3l6.500 17l-6.500-4l-6.500 4z", Color(0xFFE5484D), h?.wind?.let { "$it km/h" } ?: "–", (h?.from ?: 0) + 180f, true)
}

@Composable
private fun BoxScope.Radar(r: Report, view: RainView, at: () -> Long) {
    var broken by remember { mutableStateOf(false) }
    RainMap(r.lat, r.lon, view.pictures, at, view.back, { broken = true }, Modifier)
    if (view.pictures.isEmpty()) Say(
        if (view.noMap) "No rain pictures. Is there internet?" else "Loading the rain…", 14f, 600,
        Modifier.align(Alignment.TopCenter).padding(top = 12.dp).clip(CircleShape).background(Color(0xCC121212)).padding(14.dp, 7.dp),
    ) else if (broken) LaunchedEffect(Unit) { delay(5000); broken = false }
    Box(
        Modifier.align(Alignment.TopEnd).padding(10.dp).size(46.dp).clip(CircleShape).background(Color(0xCC121212)).clickable(role = Role.Button) { view.back++ }
            .semantics { contentDescription = "Back to ${r.place}" },
        Alignment.Center,
    ) { Drawing(AIM, Color.White, 2f, Modifier.size(24.dp)) }
    Column(Modifier.align(Alignment.TopStart).padding(10.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xB3121212)).padding(9.dp, 6.dp).clearAndSetSemantics { }) {
        Box(Modifier.size(92.dp, 7.dp).clip(CircleShape).background(Brush.horizontalGradient(listOf(Color(0xFFDDE1FF), Color(0xFF7884FF), Color(0xFF1A36D8), Color(0xFF7D1A92), Color(0xFFFA1603)))))
        Row(Modifier.width(92.dp).padding(top = 3.dp), Arrangement.SpaceBetween) { Say("Light", 10.5f, 500); Say("Heavy", 10.5f, 500) }
    }
    Row(Modifier.align(Alignment.BottomEnd)) {
        Credit("Buienradar", RainBox.CREDIT, Modifier, true)
        Credit("OpenFreeMap © OpenMapTiles, data from OpenStreetMap", "https://www.openstreetmap.org/copyright", Modifier, true)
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

@Composable
private fun Credit(text: String, link: String, modifier: Modifier, onMap: Boolean = false) {
    val c = LocalContext.current
    Say(
        text, if (onMap) 9.5f else 11.5f, 500,
        modifier.clickable(role = Role.Button) { runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } }
            .then(if (onMap) Modifier.background(Color(0x99121212)).padding(6.dp, 4.dp) else Modifier.padding(20.dp, 8.dp)),
        quiet = true, lines = 1,
    )
}

/** Behind the bell: when it tells you about rain. */
@Composable
private fun Telling(view: RainView, tell: (Boolean) -> Unit) {
    val c = LocalContext.current
    val prefs = RainWatch.prefs(c)
    var more by remember { mutableStateOf(RainWatch.onlyMore(c)) }
    var night by remember { mutableStateOf(RainWatch.quietNight(c)) }
    val kit = LocalKit.current
    Column(
        Modifier.widthIn(max = 600.dp).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Color(kit.card)).clickable(null, null) { }
            .navigationBarsPadding().padding(24.dp, 20.dp, 24.dp, 16.dp).animateContentSize(),
        Arrangement.spacedBy(4.dp),
    ) {
        Words("Rain alerts", 20, 26, 600, Modifier.semantics { heading() })
        Words("You get a message up to 45 minutes before it starts, for the place where the weather was last updated.", 14, 19, 400, Modifier.padding(bottom = 6.dp), Color(kit.quiet))
        SwitchRow("Tell me when rain is coming", view.tell, tell)
        if (view.tell) {
            SwitchRow("Not for light rain", more) { more = it; prefs.edit().putBoolean("more", it).remove("told").apply() }
            SwitchRow("Quiet from 23:00 to 7:00", night) { night = it; prefs.edit().putBoolean("night", it).apply() }
        }
    }
}
