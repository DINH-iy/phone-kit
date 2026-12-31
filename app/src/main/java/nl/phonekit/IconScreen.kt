package nl.phonekit

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/** Change icon, as a screen of its own. Open it with [open]. */
class IconActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        screens++
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        val names = intent.getStringArrayListExtra(NAMES)
        val apps = intent.getStringArrayListExtra(APPS).orEmpty().mapIndexedNotNull { i, key ->
            ComponentName.unflattenFromString(key)?.let { App(it, Process.myUserHandle(), names?.getOrNull(i) ?: it.packageName) }
        }
        val first = intent.getIntExtra(FIRST, 0)
        if (first !in apps.indices) return finish()
        setContent { KitTheme(remember { Kit(this) }) { IconScreen(apps[first], apps, ::finish) } }
    }

    override fun onDestroy() {
        // Opened again for another icon, the new screen starts before this one is gone.
        if (--screens == 0 && isFinishing) IconCutter.rest()
        super.onDestroy()
    }

    companion object {
        private const val APPS = "apps"
        private const val NAMES = "names"
        private const val FIRST = "first"
        private var screens = 0

        /** [near] are the icons to choose from at the top, such as the whole dock when [app] is in it. */
        fun open(c: Context, app: App, near: List<App> = listOf(app)) {
            val all = if (app in near) near else listOf(app)
            c.startActivity(
                Intent(c, IconActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    .putStringArrayListExtra(APPS, ArrayList(all.map { it.key }))
                    .putStringArrayListExtra(NAMES, ArrayList(all.map { it.label }))
                    .putExtra(FIRST, all.indexOf(app))
            )
        }
    }
}

private enum class Source(val label: String, val drawing: String) {
    ORIGINAL("Original", "M8 4.5h8A3.5 3.5 0 0 1 19.500 8v8A3.5 3.5 0 0 1 16 19.500H8A3.5 3.5 0 0 1 4.500 16V8A3.5 3.5 0 0 1 8 4.500zM8.500 12.200l2.400 2.400L15.500 10"),
    THEME("Theme", "M12 3.500c4 4.700 6.200 7.600 6.200 10.600a6.200 6.200 0 0 1-12.400 0c0-3 2.200-5.900 6.200-10.600zM9 14.500a3 3 0 0 0 3 3"),
    GALAXY("Galaxy", "M7 12a5 5 0 1 0 10 0a5 5 0 1 0-10 0zM7.4 13.9C4.6 15.600 2.900 17.200 3.300 18c.6 1.200 5-.1 9.800-2.700s8.200-5.700 7.600-6.900c-.4-.8-2.400-.6-5 .3"),
    KIT("Phone Kit", "M4.5 7a2.5 2.5 0 0 1 2.5-2.5h10A2.5 2.5 0 0 1 19.5 7v10a2.5 2.5 0 0 1-2.5 2.5H7A2.5 2.5 0 0 1 4.5 17zM9 12h6M12 9v6"),
    PACK("Icon pack", "M4.5 4.5h6v6h-6zM13.5 4.5h6v6h-6zM4.5 13.5h6v6h-6zM13.5 13.5h6v6h-6z"),
    OWN("Yours", "M4 5h16v14H4zM5 17l5-5 3.5 3.5 2-2L19 17"),
}

/** The source used last, so the next icon can be cut from the same picture straight away. */
private var lastSource = Source.ORIGINAL

/** Changing the icon of [app]. [near] are the other icons that can be picked at the top of the screen. */
@Composable
fun IconScreen(app: App, near: List<App> = listOf(app), back: () -> Unit) {
    val c = LocalContext.current
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    var index by rememberSaveable { mutableIntStateOf(near.indexOf(app).coerceAtLeast(0)) }
    val target = near[index]
    val version = AppIcons.version(c)
    val choice = remember(target, version) { IconChoices.of(c, target) }
    var source by rememberSaveable {
        mutableStateOf(when (choice) {
            is IconChoice.Drawn -> Source.KIT
            is IconChoice.Galaxy -> Source.GALAXY
            is IconChoice.Picture -> if (choice.pack != null) Source.PACK else Source.OWN
            IconChoice.Theme -> Source.THEME
            null -> if (lastSource == Source.OWN && IconCutter.has(c)) Source.OWN else Source.ORIGINAL
        })
    }
    var hue by rememberSaveable { mutableStateOf(Hue.AUTO) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(message) { if (message != null) { delay(1500); message = null } }

    // The packs are looked up again when an app was installed or removed.
    var packs by remember { mutableStateOf<List<IconPack>?>(null) }
    var packId by rememberSaveable { mutableStateOf((choice as? IconChoice.Picture)?.pack) }
    var pack by remember { mutableStateOf<IconPack?>(null) }
    if (source == Source.PACK) {
        LaunchedEffect(version) {
            val found = withContext(Dispatchers.IO) { IconPack.all(c) }
            if (found.map { it.id } != packs?.map { it.id }) packs = found
        }
        LaunchedEffect(packs, packId) {
            val wanted = packs?.run { find { it.id == packId } ?: firstOrNull() }
            packId = wanted?.id ?: packId
            pack = null
            withContext(Dispatchers.IO) { wanted?.read() }
            pack = wanted
        }
    }
    if (source == Source.OWN) LaunchedEffect(Unit) { withContext(Dispatchers.IO) { IconCutter.again(c) } }

    Box(Modifier.fillMaxSize().background(Color(kit.screen)).windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            item { Top("Change icon", back) }
            item { Targets(near, index) { index = it } }
            item {
                Column(Modifier.padding(20.dp, 12.dp, 20.dp, 0.dp).selectableGroup(), Arrangement.spacedBy(6.dp)) {
                    Source.entries.chunked(3).forEach { three ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            three.forEach { s ->
                                SourceButton(s, source == s, Modifier.weight(1f)) {
                                    source = s
                                    lastSource = s
                                    if (s == Source.ORIGINAL && choice != null) scope.launch(Dispatchers.IO) { IconChoices.original(c, target) }
                                    if (s == Source.THEME && choice != IconChoice.Theme) scope.launch(Dispatchers.IO) { IconChoices.theme(c, target) }
                                    // Without another choice an app gets the drawing that fits it, as in the design.
                                    if (s == Source.KIT && (choice == null || choice == IconChoice.Theme)) scope.launch(Dispatchers.IO) { AppIcons.suit(c, target)?.let { IconChoices.draw(c, target, it, Hue.AUTO) } }
                                }
                            }
                        }
                    }
                }
            }
            when (source) {
                Source.ORIGINAL, Source.THEME -> {}
                Source.GALAXY -> {
                    cells(GalaxyIcon.entries.size) { i ->
                        val icon = GalaxyIcon.entries[i]
                        Cell(icon.label, (choice as? IconChoice.Galaxy)?.icon == icon, { scope.launch(Dispatchers.IO) { IconChoices.galaxy(c, mapOf(target to icon)) } }) {
                            val picture = packPicture(listOf(icon, kit.dark), 44) { IconPainter(it).galaxy(icon, kit.dark) }
                            picture?.let { Image(it, null, Modifier.size(44.dp)) }
                        }
                    }
                    item { GalaxyForAll(version, scope) { message = it } }
                }
                Source.KIT -> (choice as? IconChoice.Drawn).let { now ->
                    kitIcons(now, now?.hue ?: hue) { sketch, h ->
                        hue = h
                        if (sketch != null) scope.launch(Dispatchers.IO) { IconChoices.draw(c, target, sketch, h) }
                    }
                }
                Source.PACK -> packIcons(target, packs, packId, pack, choice as? IconChoice.Picture, { packId = it.id }) { bitmap, name ->
                    val from = pack?.id ?: return@packIcons
                    scope.launch(Dispatchers.IO) { IconChoices.import(c, target, bitmap, from, name) }
                }
                Source.OWN -> item { Cutter(target, scope) { message = it } }
            }
        }
        message?.let { Message(it, Modifier.align(Alignment.BottomCenter).padding(bottom = 187.dp)) }
    }
}

@Composable
private fun Top(title: String, back: () -> Unit) =
    Row(Modifier.padding(start = 10.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = back)
                .semantics { contentDescription = "Back" },
            Alignment.Center,
        ) { Drawing("M14.5 5.5L8 12l6.5 6.5", Color(LocalKit.current.text), 2f, Modifier.size(26.dp)) }
        Words(title, 24, 48, 500, Modifier.padding(start = 4.dp).semantics { heading() })
    }

@Composable
private fun Targets(apps: List<App>, selected: Int, pick: (Int) -> Unit) =
    Box(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(116.dp).clip(RoundedCornerShape(28.dp))) {
        Image(painterResource(R.drawable.preview), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        val few = apps.size <= 5
        val start = with(LocalDensity.current) { (73.dp * (selected - 2)).roundToPx() }
        Row(
            (if (few) Modifier.fillMaxSize() else Modifier.fillMaxHeight().horizontalScroll(rememberScrollState(max(0, start))))
                .padding(horizontal = 8.dp).selectableGroup(),
            if (few) Arrangement.SpaceEvenly else Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
        ) {
            apps.forEachIndexed { i, app ->
                Box(
                    Modifier.size(67.dp)
                        .drawBehind {
                            val w = 3.dp.toPx()
                            if (i == selected) drawRoundRect(
                                Color.White, Offset(-w / 2, -w / 2), Size(size.width + w, size.height + w),
                                CornerRadius(25.dp.toPx() + w / 2), Stroke(w),
                            )
                        }
                        .clip(RoundedCornerShape(25.dp))
                        .selectable(i == selected, role = Role.RadioButton) { pick(i) }
                        .semantics { contentDescription = app.label },
                    Alignment.Center,
                ) { AppIcon(app) }
            }
        }
    }

/** An app's icon as it is everywhere else. It is drawn in the background. */
@Composable
private fun AppIcon(app: App) {
    val c = LocalContext.current
    val kit = LocalKit.current
    val size = with(LocalDensity.current) { 57.dp.roundToPx() }
    val version = AppIcons.version(c)
    val icon by produceState<ImageBitmap?>(null, app, version, kit) {
        value = withContext(Dispatchers.Default) { AppIcons.draw(c, app, size, kit).asImageBitmap() }
    }
    icon?.let { Image(it, null, Modifier.size(57.dp)) }
}

@Composable
private fun SourceButton(s: Source, on: Boolean, modifier: Modifier, pick: () -> Unit) {
    val kit = LocalKit.current
    val color = Color(if (on) kit.onAccent else kit.text)
    Column(
        modifier.heightIn(min = 76.dp).clip(RoundedCornerShape(24.dp)).background(Color(if (on) kit.accent else kit.card))
            .selectable(on, role = Role.RadioButton, onClick = pick),
        Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        Drawing(s.drawing, color, 2f, Modifier.size(24.dp))
        Words(s.label, 14, 18, 600, color = color, align = TextAlign.Center)
    }
}

private fun LazyListScope.kitIcons(now: IconChoice.Drawn?, hue: Hue, pick: (Sketch?, Hue) -> Unit) {
    item {
        val kit = LocalKit.current
        Card(Modifier.padding(20.dp, 12.dp, 20.dp, 0.dp), PaddingValues(16.dp, 8.dp)) {
            Row(Modifier.selectableGroup()) {
                Hue.entries.forEach { h ->
                    Swatch(h.label, hue == h, { pick(now?.sketch, h) }, Modifier.weight(1f)) {
                        Box(Modifier.fillMaxSize().background(Color(if (h == Hue.AUTO) kit.accent else h.color)))
                    }
                }
            }
        }
    }
    cells(Sketches.all.size) { i ->
        val kit = LocalKit.current
        val s = Sketches.all[i]
        val on = now?.sketch == s
        Cell(s.name, on, { pick(s, hue) }) {
            Drawing(s.outline, Color(if (on) kit.onAccent else kit.text), 1.7f, Modifier.size(28.dp))
        }
    }
}

/** A small square to choose from, with a ring when it is the chosen one: on it, or [around] it so it also shows on a dark picture. */
@Composable
private fun Swatch(label: String, on: Boolean, pick: () -> Unit, modifier: Modifier = Modifier, around: Boolean = false, inside: @Composable () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier.height(48.dp).clip(CircleShape).selectable(on, role = Role.RadioButton, onClick = pick).semantics { contentDescription = label },
        Alignment.Center,
    ) {
        Box(Modifier.size(32.dp).clip(shape)) {
            inside()
            if (on && !around) Box(Modifier.fillMaxSize().border(3.dp, Color(LocalKit.current.text), shape))
        }
        if (on && around) Box(Modifier.size(44.dp).border(3.dp, Color(LocalKit.current.text), RoundedCornerShape(18.dp)))
    }
}

/** A card with [count] choices, five next to each other. Only the rows on the screen are made. */
private fun LazyListScope.cells(count: Int, cell: @Composable (Int) -> Unit) {
    val rows = (count + 4) / 5
    items(rows) { row ->
        val top = if (row == 0) 28.dp else 0.dp
        val end = if (row == rows - 1) 28.dp else 0.dp
        Row(
            Modifier.padding(start = 20.dp, end = 20.dp, top = if (row == 0) 12.dp else 0.dp).fillMaxWidth()
                .clip(RoundedCornerShape(top, top, end, end)).background(Color(LocalKit.current.card))
                .padding(16.dp, if (row == 0) 12.dp else 5.dp, 16.dp, if (row == rows - 1) 12.dp else 5.dp),
        ) {
            repeat(5) { i ->
                Box(Modifier.weight(1f), Alignment.Center) { if (row * 5 + i < count) cell(row * 5 + i) }
            }
        }
    }
}

@Composable
private fun Cell(label: String, on: Boolean, pick: () -> Unit, inside: @Composable () -> Unit) = Box(
    Modifier.size(56.dp).clip(RoundedCornerShape(20.dp)).background(if (on) Color(LocalKit.current.accent) else Color.Transparent)
        .selectable(on, role = Role.RadioButton, onClick = pick).semantics { contentDescription = label },
    Alignment.Center,
) { inside() }

/** Puts all Galaxy icons on the apps they are made for with one press, or takes them off again. */
@Composable
private fun GalaxyForAll(version: Int, scope: CoroutineScope, say: (String) -> Unit) {
    val c = LocalContext.current
    val kit = LocalKit.current
    val apps by produceState(emptyMap<GalaxyIcon, App>(), version) { value = withContext(Dispatchers.IO) { GalaxyIcon.apps(c) } }
    if (apps.isEmpty()) return
    val on = remember(apps, version) { apps.all { (icon, app) -> IconChoices.of(c, app) == IconChoice.Galaxy(icon) } }
    val number = listOf("one", "two", "three", "four", "five")[apps.size - 1]
    Card(Modifier.padding(20.dp, 12.dp, 20.dp, 0.dp), PaddingValues(16.dp, 16.dp)) {
        Words(apps.values.joinToString(", ") { it.label }, 15, 20, 500, Modifier.fillMaxWidth().padding(bottom = 14.dp), align = TextAlign.Center)
        RoundButton(when { on -> "Back to the original icons"; apps.size == 1 -> "Use on this app"; else -> "Use on all $number apps" }, {
            scope.launch {
                withContext(Dispatchers.IO) {
                    if (on) IconChoices.original(c, *apps.values.toTypedArray())
                    else IconChoices.galaxy(c, apps.entries.associate { it.value to it.key })
                }
                say(if (on) "Original icons are back" else "Icons changed")
            }
        }, Modifier.fillMaxWidth().height(56.dp), if (on) kit.control else kit.accent, if (on) kit.text else kit.onAccent, 17)
    }
}

private fun LazyListScope.packIcons(
    app: App, packs: List<IconPack>?, chosen: String?, pack: IconPack?, now: IconChoice.Picture?,
    open: (IconPack) -> Unit, pick: (android.graphics.Bitmap, String) -> Unit,
) {
    if (packs == null) return
    if (packs.isEmpty()) return item { NoPacks() }
    if (packs.size > 1) item {
        Card(Modifier.padding(20.dp, 12.dp, 20.dp, 0.dp), PaddingValues(16.dp, 8.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup()) {
                packs.forEach { p ->
                    Swatch(p.label, p.id == chosen, { open(p) }, Modifier.width(48.dp), around = true) {
                        val c = LocalContext.current
                        val icon = packPicture(p.id, 32) { runCatching { IconPainter(it).plain(c.packageManager.getApplicationIcon(p.id)) }.getOrNull() }
                        icon?.let { Image(it, null, Modifier.fillMaxSize()) }
                    }
                }
            }
        }
    }
    if (pack == null) return
    // What the pack has for this app comes first; an app it doesn't know can still get the pack's background.
    val own = pack.nameFor(app) ?: "".takeIf { pack.dresses }
    val names = listOfNotNull(own) + pack.names.filter { it != own }
    cells(names.size) { i ->
        val c = LocalContext.current
        val name = names[i]
        val make = { size: Int -> if (name == "") pack.dressed(c, app, size) else pack.picture(name, size) }
        val scope = rememberCoroutineScope()
        val size = with(LocalDensity.current) { 57.dp.roundToPx() }
        // A drawing that can't be read stays an empty place, not a button that does nothing.
        packPicture(listOf(pack.id, name, app.key), 44, make)?.let { icon ->
            Cell(name.replace('_', ' ').ifEmpty { app.label }, now?.pack == pack.id && now.name == name, {
                scope.launch { withContext(Dispatchers.IO) { make(size) }?.let { pick(it, name) } }
            }) { Image(icon, null, Modifier.size(44.dp)) }
        } ?: Spacer(Modifier.size(56.dp))
    }
}

/** Reads a picture from a pack in the background, as soon as its place comes on the screen. */
@Composable
private fun packPicture(what: Any, size: Int, make: (Int) -> android.graphics.Bitmap?): ImageBitmap? {
    val px = with(LocalDensity.current) { size.dp.roundToPx() }
    var picture by remember(what) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(what) { picture = withContext(reading) { make(px)?.asImageBitmap() } }
    return picture
}

/** Two at a time, so a slow pack never keeps the whole phone busy. */
private val reading = Dispatchers.IO.limitedParallelism(2)

@Composable
private fun NoPacks() {
    val c = LocalContext.current
    val kit = LocalKit.current
    Card(Modifier.padding(20.dp, 12.dp, 20.dp, 0.dp), PaddingValues(24.dp, 32.dp, 24.dp, 24.dp)) {
        Words("No icon packs on this phone yet", 17, 24, 500, Modifier.fillMaxWidth().padding(bottom = 20.dp), align = TextAlign.Center)
        RoundButton("Find icon packs", {
            fun open(link: String) = c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            try {
                open("market://search?q=icon%20pack&c=apps")
            } catch (_: ActivityNotFoundException) {
                runCatching { open("https://play.google.com/store/search?q=icon%20pack&c=apps") }
            }
        }, Modifier.fillMaxWidth().height(56.dp), kit.accent, kit.onAccent, 17)
    }
}

@Composable
private fun Cutter(app: App, scope: CoroutineScope, say: (String) -> Unit) {
    val c = LocalContext.current
    val kit = LocalKit.current
    val picture = IconCutter.picture
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri: Uri? ->
        // Nothing chosen: everything stays as it was.
        if (uri != null) scope.launch {
            if (!withContext(Dispatchers.IO) { IconCutter.take(c, uri) }) say("That picture could not be opened")
        }
    }
    val choose = { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
    val card = Modifier.fillMaxWidth().height(330.dp).clip(RoundedCornerShape(28.dp)).background(Color(kit.card))
    Column(Modifier.padding(20.dp, 12.dp, 20.dp, 0.dp)) {
        if (picture == null) {
            Column(
                card.clickable(role = Role.Button, onClick = choose),
                Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
            ) {
                Drawing("M12 5v14M5 12h14", Color(kit.text), 2f, Modifier.size(36.dp))
                Words("Choose a picture or screenshot", 17, 22, 600, align = TextAlign.Center)
            }
            return
        }
        Frame(picture, card)
        Card(Modifier.padding(top = 12.dp), PaddingValues(16.dp, 4.dp)) {
            SliderRow("Zoom", IconCutter.zoom.roundToInt(), 0..100, plain = true) { IconCutter.zoom = it.toFloat() }
        }
        Row(Modifier.padding(top = 14.dp), Arrangement.spacedBy(12.dp)) {
            RoundButton("Other picture", choose, Modifier.weight(1f).height(56.dp), kit.control, kit.text, 17)
            RoundButton("Use", {
                scope.launch {
                    val done = withContext(Dispatchers.IO) {
                        runCatching { IconChoices.import(c, app, IconCutter.cut((57 * c.resources.displayMetrics.density).roundToInt())!!) }
                    }
                    say(if (done.isSuccess) "${app.label} icon changed" else "That picture could not be used")
                }
            }, Modifier.weight(1f).height(56.dp), kit.accent, kit.onAccent, 17)
        }
    }
}

/** The picture behind the frame: one finger moves it, two fingers also zoom. */
@Composable
private fun Frame(picture: android.graphics.Bitmap, modifier: Modifier) {
    val image = remember(picture) { picture.asImageBitmap() }
    Canvas(
        modifier
            .semantics {
                contentDescription = "Picture to cut the icon from"
                fun step(name: String, x: Float, y: Float) = CustomAccessibilityAction(name) { IconCutter.move(x * 20, y * 20); true }
                customActions = listOf(step("Move left", -1f, 0f), step("Move right", 1f, 0f), step("Move up", 0f, -1f), step("Move down", 0f, 1f))
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    do {
                        val e = awaitPointerEvent()
                        val by = e.calculateZoom()
                        if (by != 1f && by > 0) IconCutter.pinch(by)
                        e.calculatePan().let { IconCutter.move(it.x / density, it.y / density) }
                        e.changes.forEach { it.consume() }
                    } while (e.changes.any { it.pressed })
                }
            }
    ) {
        val s = IconCutter.scale(picture) * density
        val (x, y) = IconCutter.middle(picture)
        val w = picture.width * s
        val h = picture.height * s
        drawImage(
            image, dstOffset = IntOffset((center.x - x * w).roundToInt(), (center.y - y * h).roundToInt()),
            dstSize = IntSize(w.roundToInt(), h.roundToInt()), filterQuality = FilterQuality.Low,
        )
        val half = IconCutter.FRAME.dp.toPx() / 2
        val line = 3.dp.toPx()
        val hole = Path().apply { addRoundRect(RoundRect(Rect(center, half), CornerRadius(56.dp.toPx()))) }
        clipPath(hole, ClipOp.Difference) { drawRect(Color(0x99060C14)) }
        drawRoundRect(
            Color.White, center - Offset(half - line / 2, half - line / 2), Size(half * 2 - line, half * 2 - line),
            CornerRadius(56.dp.toPx() - line / 2), Stroke(line),
        )
    }
}

@Composable
private fun Message(text: String, modifier: Modifier) {
    val shape = RoundedCornerShape(24.dp)
    val menu = LocalKit.current.run { if (dark) tile else 0xFFFFFFFF.toInt() }
    Box(
        modifier.padding(horizontal = 20.dp).shadow(8.dp, shape).background(Color(menu), shape).padding(20.dp, 12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) { Words(text, 15, 20, 500, align = TextAlign.Center) }
}
