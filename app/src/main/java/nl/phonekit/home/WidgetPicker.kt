package nl.phonekit

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.graphics.Bitmap
import android.os.Process
import android.util.LruCache
import android.widget.RemoteViews
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.phonekit.HomeState.Companion.px

/** A widget to choose from: Android's, with [info], or one of our [own]. */
private class Choice(val info: AppWidgetProviderInfo?, val own: Own?, val name: String, val w: Int, val h: Int)

private class WidgetApp(val pack: String, val name: String, val widgets: List<Choice>)

/**
 * All widgets on this phone, by app. [add] gets the number Android gave the widget and how big it likes to be.
 * Phone Kit's own ones come first; choosing one of those calls [addOwn].
 */
@Composable
fun WidgetPicker(
    act: HomeActivity, places: Places, close: () -> Unit, addOwn: (Own) -> Unit, add: (id: Int, w: Int, h: Int) -> Unit,
) {
    val own = remember { WidgetApp(act.packageName, act.getString(R.string.app_name), Own.entries.map { Choice(null, it, it.label, it.w, it.h) }) }
    val others by produceState(emptyList<WidgetApp>()) { value = withContext(Dispatchers.IO) { find(act, places) } }
    val kit = LocalKit.current
    val previews = remember(kit) { LruCache<Choice, Any>(KEPT) }
    var query by remember { mutableStateOf("") }
    // Apps that were tapped, to open or close them.
    var turned by remember { mutableStateOf(emptySet<String>()) }
    val words = query.trim().lowercase()

    BackHandler(onBack = close)
    // The home screen is still there underneath, but it may not feel this finger.
    Column(Modifier.pointerInput(Unit) { }.page().imePadding()) {
        Title("Widgets", close)
        SearchList(query, "Search widgets") { query = it }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 12.dp, 20.dp, 56.dp)) {
            for (a in listOf(own) + others) {
                val byName = words in a.name.lowercase()
                val found = if (byName) a.widgets else a.widgets.filter { words in it.name.lowercase() }
                if (found.isEmpty()) continue
                val open = (a === own || !byName) != (a.pack in turned)
                item(a.pack, "app") {
                    AppRow(a, open, Modifier.animateItem()) { turned = if (a.pack in turned) turned - a.pack else turned + a.pack }
                }
                if (open) items(found.chunked(2), { "${a.pack}/${a.widgets.indexOf(it[0])}" }, { "widgets" }) { two ->
                    Row(Modifier.animateItem().padding(bottom = 12.dp), Arrangement.spacedBy(12.dp)) {
                        for (w in two) WidgetCard(w, places, previews, Modifier.weight(1f)) {
                            if (w.own != null) addOwn(w.own) else if (w.info != null) Widgets.add(act, places, w.info, add)
                        }
                        if (two.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** Every widget that is meant for a home screen, sorted by name. */
private fun find(c: Context, places: Places): List<WidgetApp> {
    val names = c.packageManager
    val density = c.resources.displayMetrics.density
    return AppWidgetManager.getInstance(c).getInstalledProvidersForProfile(Process.myUserHandle())
        // Our own are at the top already.
        .filter { it.provider.packageName != c.packageName && it.isForHome && it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER == 0 }
        .groupBy { it.provider.packageName }
        .map { (pack, all) ->
            val widgets = all.map { i -> Widgets.Fit(places, i, density).let { Choice(i, null, i.loadLabel(names).trim(), it.w, it.h) } }
            WidgetApp(pack, all[0].activityInfo.applicationInfo.loadLabel(names).toString(), widgets.sortedBy { it.name.lowercase() })
        }
        .sortedBy { it.name.lowercase() }
}

private val AppWidgetProviderInfo.isForHome get() = widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0

@Composable
fun SearchList(query: String, name: String, change: (String) -> Unit) {
    val kit = LocalKit.current
    val text = Color(kit.text)
    Row(
        Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Color(kit.card)).padding(horizontal = 18.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Drawing(GLASS, text, 2f, Modifier.size(22.dp))
        BasicTextField(
            query, change, Modifier.weight(1f).semantics { contentDescription = name },
            singleLine = true,
            textStyle = TextStyle(text, 17.sp, fontFamily = figtree),
            cursorBrush = SolidColor(Color(kit.accent)),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
            decorationBox = { field -> Box(Modifier.heightIn(min = 52.dp), Alignment.CenterStart) { field() } },
        )
    }
}

@Composable
private fun AppRow(a: WidgetApp, open: Boolean, modifier: Modifier, turn: () -> Unit) {
    val kit = LocalKit.current
    val arrow by animateFloatAsState(if (open) 180f else 0f)
    Row(
        modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Color(kit.card))
            .clickable(role = Role.Button, onClick = turn)
            .semantics { if (open) collapse { turn(); true } else expand { turn(); true } }
            .heightIn(min = 72.dp).padding(16.dp, 10.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp)) { icon(a.pack)?.let { Image(it, null, Modifier.fillMaxSize()) } }
        Words(a.name, 17, 22, 600, Modifier.weight(1f))
        Drawing("M6 9.500l6 6l6-6", Color(kit.quiet), 2f, Modifier.size(24.dp).rotate(arrow))
    }
}

/** The icon as on the home screen. Only an app that can't be started has none there yet. */
@Composable
private fun icon(pack: String): ImageBitmap? {
    val c = LocalContext.current
    val kit = LocalKit.current
    val app = remember(pack) { HomeState.get(c).apps.values.find { it.app.component.packageName == pack } }
    if (app != null) return app.icon.picture
    return produceState<ImageBitmap?>(null, pack, kit) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                IconPainter(c.px(HomeState.ICON)).plain(c.packageManager.getApplicationIcon(pack))
            }.getOrNull()?.asImageBitmap()
        }
    }.value
}

@Composable
private fun WidgetCard(w: Choice, places: Places, previews: LruCache<Choice, Any>, modifier: Modifier, press: () -> Unit) {
    val kit = LocalKit.current
    Column(
        modifier.clip(RoundedCornerShape(28.dp)).background(Color(kit.card)).clickable(role = Role.Button, onClick = press)
            .semantics { contentDescription = "${w.name}, ${w.w} by ${w.h}" }.padding(12.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(138.dp).clip(RoundedCornerShape(20.dp)).background(Color(kit.control)), Alignment.Center) {
            if (w.own != null) OwnPreview(w.own, places)
            else if (w.info != null) key(previews) { Preview(w, w.info, places, previews) }
        }
        Column(Modifier.padding(4.dp, 0.dp, 4.dp, 2.dp).clearAndSetSemantics { }) {
            Words(w.name, 16, 21, 600)
            Words("${w.w} × ${w.h}", 14, 19, 400, color = Color(kit.quiet))
        }
    }
}

@Composable
private fun OwnPreview(own: Own, places: Places) {
    val kit = LocalKit.current
    val report = WeatherBox.report
    when {
        own == Own.SEARCH -> Box(Modifier.width(WIDE.dp).height(30.dp).clip(RoundedCornerShape(15.dp)).background(Color(kit.card)).padding(start = 10.dp), Alignment.CenterStart) {
            Drawing(GLASS, Color(kit.text), 2f, Modifier.size(14.dp))
        }
        own == Own.PICTURE -> Drawing(WALL, Color(kit.icon), 1.7f, Modifier.size(40.dp))
        own == Own.CALENDAR -> Drawing(Span.MONTH.mark, Color(kit.icon), 1.5f, Modifier.size(48.dp))
        own == Own.DEVICE -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Ring(Gauge("", .8f, "80%", false), 52.dp); Ring(Gauge("", .4f, "40°", false), 52.dp) }
        own == Own.RAIN -> SkyDrawing(Sky.RAIN, true, kit.cloud, 56.dp, false, pale = !kit.dark)
        own == Own.FORECAST && report != null -> {
            val width = Widgets.width(places, own.w)
            val height = Widgets.height(places, own.h)
            WeatherCard(
                report, true,
                Modifier.scale(minOf(WIDE.dp / width, HIGH.dp / height)).requiredSize(width, height).clip(RoundedCornerShape(28.dp)).background(Color(kit.card)),
            )
        }
        else -> SkyDrawing(Sky.PARTLY, true, kit.cloud, 56.dp, false, pale = !kit.dark)
    }
}

/** What the widget looks like: laid out by its app, or else a picture. */
@Composable
private fun Preview(w: Choice, info: AppWidgetProviderInfo, places: Places, previews: LruCache<Choice, Any>) {
    val c = LocalContext.current
    var broken by remember { mutableStateOf(false) }
    val look by produceState(previews[w], broken) {
        if (value != null && !broken) return@produceState
        value = null
        value = withContext(Dispatchers.IO) { (if (broken) null else layout(c, info)) ?: picture(c, info) }?.also { previews.put(w, it) }
    }
    when (val now = look) {
        is ImageBitmap -> Image(now, null)
        // About as big as it will be on the home screen and then shown smaller, so it looks the same.
        is RemoteViews -> with(LocalDensity.current) {
            val width = max(Widgets.width(places, w.w), info.minWidth.toDp())
            val height = max(Widgets.height(places, w.h), info.minHeight.toDp())
            AndroidView(
                { WidgetView(it.applicationContext) { broken = true }.apply { setAppWidget(0, info); updateAppWidget(now) } },
                Modifier.scale(minOf(WIDE / width.value, HIGH / height.value, 1f)).requiredSize(width, height),
            )
        }
    }
}

/** Newer widgets bring something real to look at. Android only gives it when we may add widgets. */
private fun layout(c: Context, i: AppWidgetProviderInfo): RemoteViews? {
    val made = if (i.generatedPreviewCategories and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN == 0) null else runCatching {
        AppWidgetManager.getInstance(c).getWidgetPreview(i.provider, i.profile, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)
    }.getOrNull()
    return made ?: if (i.previewLayout != 0) RemoteViews(i.provider.packageName, i.previewLayout) else null
}

/** Older ones only have a picture. Without that it's the icon of the app. */
private fun picture(c: Context, i: AppWidgetProviderInfo): ImageBitmap? = runCatching {
    val d = i.loadPreviewImage(c, 0) ?: i.loadIcon(c, 0)
    val wide = c.px(WIDE)
    val high = c.px(HIGH)
    val part = min(wide / d.intrinsicWidth.toFloat(), high / d.intrinsicHeight.toFloat()).coerceIn(0f, 1f)
    val w = if (d.intrinsicWidth > 0) (d.intrinsicWidth * part).roundToInt().coerceAtLeast(1) else wide
    val h = if (d.intrinsicHeight > 0) (d.intrinsicHeight * part).roundToInt().coerceAtLeast(1) else high
    val b = createBitmap(w, h)
    d.setBounds(0, 0, w, h)
    d.draw(android.graphics.Canvas(b))
    (b.copy(Bitmap.Config.HARDWARE, false) ?: b).asImageBitmap()
}.getOrNull()

/** How many previews stay in memory while the page is open. */
private const val KEPT = 16

/** The room for a preview, in dp. */
private const val WIDE = 136f
private const val HIGH = 118f
