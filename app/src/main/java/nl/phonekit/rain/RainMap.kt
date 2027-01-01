package nl.phonekit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.style.layers.Property.NONE
import org.maplibre.android.style.layers.Property.VISIBLE
import org.maplibre.android.style.layers.PropertyFactory.rasterFadeDuration
import org.maplibre.android.style.layers.PropertyFactory.rasterOpacity
import org.maplibre.android.style.layers.PropertyFactory.visibility
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.TransitionOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.ImageSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet

/**
 * The map under the rain. It is drawn on the phone by MapLibre, from the free map of OpenFreeMap.org, which is made from
 * OpenStreetMap and asks for no account. Its look is our own, in assets/rainmap.json. Most of the map is in the app, see
 * [MapPieces]. Only what isn't is fetched, and kept for the next time.
 */
object MapSetup {
    private var done = false

    fun run(c: Context) {
        if (done) return
        done = true
        MapLibre.getInstance(c.applicationContext)
        // The map in the app is also there without internet.
        MapLibre.setConnected(true)
        HttpRequestUtil.setOkHttpClient(RainPictures.client(c.applicationContext))
    }
}

/** Every picture of the rain is a layer of its own that is there all the time, so going through them is only making one faint and the next one clear. */
private class RainLayers(private val style: Style, private val area: MapArea) {
    private class Layer(val name: String) { var picture: RainPicture? = null; var clear = 0f }

    private val all = mutableListOf<Layer>()
    /** The ones in use, by time. */
    private var now = emptyList<Layer>()

    fun put(pictures: List<RainPicture>) {
        for (l in all) if (l.picture != null && l.picture !in pictures) {
            l.picture = null
            clear(l, 0f)
        }
        for (p in pictures) if (all.none { it.picture === p }) {
            val free = all.find { it.picture == null }
            if (free != null) style.getSourceAs<ImageSource>(free.name)?.setImage(p.picture)
            val l = free ?: Layer("rain${all.size}").also { l ->
                style.addSource(ImageSource(l.name, corners, p.picture))
                style.addLayerBelow(
                    RasterLayer(l.name, l.name).apply { setProperties(rasterOpacity(0f), rasterFadeDuration(0f)); rasterOpacityTransition = TransitionOptions(0, 0) },
                    "borders",
                )
                all += l
            }
            l.picture = p
        }
        now = all.filter { it.picture != null }.sortedBy { it.picture!!.time }
    }

    /** One sharp picture at a time. Two over each other are a blur, because the rain has moved in between. Only the wind [flows]. */
    fun show(time: Long, flows: Boolean) {
        if (now.isEmpty()) return
        if (!flows) {
            val nearest = now.minBy { abs(it.picture!!.time - time) }
            // First the new one, so there is never a moment without.
            clear(nearest, 1f)
            for (l in now) if (l !== nearest) clear(l, 0f)
            return
        }
        val after = now.firstOrNull { it.picture!!.time >= time } ?: now.last()
        val before = now.lastOrNull { it.picture!!.time <= time } ?: now.first()
        val from = before.picture!!.time
        val to = after.picture!!.time
        val part = if (to <= from) 1f else (time - from).toFloat() / (to - from)
        for (l in now) clear(l, if (l === after) part else if (l === before) 1 - part else 0f)
    }

    private fun clear(l: Layer, by: Float) {
        if (l.clear == by) return
        l.clear = by
        style.getLayerAs<RasterLayer>(l.name)?.setProperties(rasterOpacity(by))
    }

    private val corners get() = LatLngQuad(LatLng(area.north, area.west), LatLng(area.north, area.east), LatLng(area.south, area.east), LatLng(area.south, area.west))
}

/** The radar of the whole world. Each moment is a layer of its own, that fetches only the pieces that are on the screen. */
private class WorldLayers(private val style: Style) {
    private class Layer(val time: Long, val name: String) { var clear = 0f }

    private var all = emptyList<Layer>()

    fun put(radar: List<Pair<Long, String>>) {
        if (radar.isNotEmpty() && style.getSource(DARK) == null) {
            style.addSource(RasterSource(DARK, TileSet("2.2.0", RainPictures.unseen(radar[0].second)).apply { maxZoom = 6f }, 512))
            style.addLayerBelow(RasterLayer(DARK, DARK).apply { setProperties(rasterOpacity(.38f), rasterFadeDuration(0f)) }, "borders")
        }
        for (l in all) if (radar.none { it.first == l.time }) {
            style.removeLayer(l.name)
            style.removeSource(l.name)
        }
        all = radar.map { (time, url) ->
            all.find { it.time == time } ?: Layer(time, "radar$time").also { l ->
                // Further in there is nothing more to see.
                style.addSource(RasterSource(l.name, TileSet("2.2.0", url).apply { maxZoom = 6f }, 512))
                style.addLayerBelow(
                    RasterLayer(l.name, l.name).apply { setProperties(visibility(NONE), rasterFadeDuration(0f)); rasterOpacityTransition = TransitionOptions(0, 0) },
                    "borders",
                )
            }
        }
    }

    /** A layer is only fetched when it isn't switched off. With [others] they all are, but you don't see them. */
    fun show(time: Long, others: Boolean) {
        if (all.isEmpty()) return
        val nearest = all.minBy { abs(it.time - time) }
        clear(nearest, 1f)
        for (l in all) if (l !== nearest) clear(l, if (others || l.clear > 0f) BARELY else 0f)
    }

    private fun clear(l: Layer, by: Float) {
        if (l.clear == by) return
        l.clear = by
        style.getLayerAs<RasterLayer>(l.name)?.setProperties(visibility(VISIBLE), rasterOpacity(by))
    }

    private companion object {
        const val DARK = "unseen"
        const val BARELY = .003f
    }
}

/** The map is awake as long as the screen is. */
@Composable
fun MapLife(view: MapView) {
    val life = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(view, life) {
        // It hears everything from the start, also when the screen was there already.
        val hear = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
        }
        life.addObserver(hear)
        onDispose {
            life.removeObserver(hear)
            if (life.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
            if (life.currentState.isAtLeast(Lifecycle.State.STARTED)) view.onStop()
            view.onDestroy()
        }
    }
}

/** Without [radar] it is the map of home, and otherwise that of the whole world. It shows the rain at the time that [at] gives. It goes to the place again each time [back] changes. */
@Composable
fun RainMap(lat: Double, lon: Double, radar: List<Pair<Long, String>>?, pictures: List<RainPicture>, at: () -> Long, wind: WindField?, back: Int, failed: () -> Unit, modifier: Modifier) {
    val c = LocalContext.current
    val dp = c.resources.displayMetrics.density
    val around = { CameraPosition.Builder().target(LatLng(lat, lon)).zoom(6.6).build() }
    val view = remember {
        MapSetup.run(c)
        MapView(c, MapLibreMapOptions.createFromAttributes(c).textureMode(true).camera(around()).minZoomPreference(if (radar == null) 4.6 else 2.0).maxZoomPreference(13.0)
            .rotateGesturesEnabled(false).tiltGesturesEnabled(false).compassEnabled(false).logoEnabled(false).attributionEnabled(false)
            .foregroundLoadColor(LAND)).apply { onCreate(null) }
    }
    MapLife(view)
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    /** The map itself is there. Until then only one picture goes over it, because all of them together hold it up. */
    var whole by remember { mutableStateOf(false) }
    val bad by rememberUpdatedState(failed)
    LaunchedEffect(view) {
        view.addOnDidFailLoadingMapListener { bad() }
        view.addOnDidFinishRenderingMapListener { fully -> if (fully) whole = true }
        view.getMapAsync { m ->
            map = m
            // It doesn't have to fetch a coarse map first.
            m.prefetchZoomDelta = 0
            if (radar == null) m.setLatLngBoundsForCameraTarget(LatLngBounds.from(RainBox.NORTH + 1, RainBox.EAST + 1, RainBox.SOUTH - 1, RainBox.WEST - 1))
            m.setStyle(Style.Builder().fromJson(c.assets.open("rainmap.json").use { String(it.readBytes()) })) {
                it.addImage("pin", pin(dp))
                it.addImage("shield", mapShield(dp))
                style = it
            }
        }
    }
    LaunchedEffect(style, lat, lon) {
        style?.getSourceAs<GeoJsonSource>("here")?.setGeoJson("""{"type":"Feature","properties":{},"geometry":{"type":"Point","coordinates":[$lon,$lat]}}""")
    }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(map, lat, lon, back) {
        val m = map ?: return@LaunchedEffect
        if (first) first = false else m.animateCamera(CameraUpdateFactory.newCameraPosition(around()), 600)
    }
    val layers = remember(style) { style?.let { RainLayers(it, if (radar == null) RainBox.HOME else areaAround(lat, lon)) } }
    val world = remember(style) { style?.let(::WorldLayers) }
    LaunchedEffect(world, radar) {
        if (world == null || radar == null) return@LaunchedEffect
        world.put(radar)
        // The one you look at comes first. The others follow a moment later, or when you go back in time.
        val from = System.currentTimeMillis()
        launch {
            delay(1800)
            world.show(at(), true)
        }
        snapshotFlow(at).collect { world.show(it, System.currentTimeMillis() - from > 1800) }
    }
    val flows = wind != null
    LaunchedEffect(style) {
        if (style == null) return@LaunchedEffect
        delay(1500)
        whole = true
    }
    LaunchedEffect(layers, pictures, flows, whole) {
        layers ?: return@LaunchedEffect
        layers.put(if (whole) pictures else listOfNotNull(pictures.minByOrNull { abs(it.time - at()) }))
        snapshotFlow(at).collect { layers.show(it, flows) }
    }
    Box(modifier.fillMaxSize()) {
        AndroidView({ view }, Modifier.fillMaxSize())
        map?.let { m -> if (wind != null) WindOver(m, wind, at) }
    }
}

private val LAND = Color.parseColor("#47662F")

/** A blue pin with a white drop, its point at the bottom. */
private fun pin(dp: Float): Bitmap = Bitmap.createBitmap((34 * dp).toInt(), (44 * dp).toInt(), Bitmap.Config.ARGB_8888).also { b ->
    val on = Canvas(b).apply { scale(dp, dp) }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val shape = Path().apply {
        moveTo(17f, 43f); cubicTo(14f, 35f, 2f, 28f, 2f, 17f); cubicTo(2f, 8.5f, 8.7f, 2f, 17f, 2f)
        cubicTo(25.3f, 2f, 32f, 8.5f, 32f, 17f); cubicTo(32f, 28f, 20f, 35f, 17f, 43f); close()
    }
    on.drawPath(shape, paint.apply { color = Color.parseColor("#1F6FE0") })
    on.drawPath(shape, paint.apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 1.6f })
    val drop = Path().apply { moveTo(17f, 8.5f); cubicTo(20f, 12.5f, 22.5f, 15.5f, 22.5f, 18.8f); cubicTo(22.5f, 26f, 11.5f, 26f, 11.5f, 18.8f); cubicTo(11.5f, 15.5f, 14f, 12.5f, 17f, 8.5f); close() }
    on.drawPath(drop, paint.apply { style = Paint.Style.FILL })
}

/** Behind the number of a motorway. */
fun mapShield(dp: Float): Bitmap = Bitmap.createBitmap((24 * dp).toInt(), (15 * dp).toInt(), Bitmap.Config.ARGB_8888).also { b ->
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    Canvas(b).apply {
        scale(dp, dp)
        drawRoundRect(0f, 0f, 24f, 15f, 3.5f, 3.5f, paint.apply { color = Color.WHITE })
        drawRoundRect(1f, 1f, 23f, 14f, 2.6f, 2.6f, paint.apply { color = Color.parseColor("#C93A3F") })
    }
}
