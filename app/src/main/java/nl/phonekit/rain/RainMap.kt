package nl.phonekit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.collect
import okhttp3.OkHttpClient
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
import org.maplibre.android.style.layers.PropertyFactory.rasterFadeDuration
import org.maplibre.android.style.layers.PropertyFactory.rasterOpacity
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.TransitionOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.ImageSource

/**
 * The map under the rain. It is drawn on the phone by MapLibre, from the free map of OpenFreeMap.org, which is made from
 * OpenStreetMap and asks for no account. Its look is our own, in assets/rainmap.json. It only asks for the piece of map
 * that is on the screen, and keeps that for the next time.
 */
private object MapSetup {
    private var done = false

    fun run(c: Context) {
        if (done) return
        done = true
        MapLibre.getInstance(c.applicationContext)
        // By itself it would say which app and which phone this is.
        HttpRequestUtil.setOkHttpClient(OkHttpClient.Builder().addInterceptor { it.proceed(it.request().newBuilder().header("User-Agent", "Android").build()) }.build())
    }
}

/** Every picture of the rain is a layer of its own that is there all the time, so going through them is only making one faint and the next one clear. */
private class RainLayers(private val style: Style) {
    private val shown = mutableListOf<RainPicture>()
    private val clear = mutableListOf<Float>()

    fun put(pictures: List<RainPicture>) {
        pictures.forEachIndexed { i, p ->
            if (i > shown.lastIndex) {
                style.addSource(ImageSource("rain$i", AREA, p.picture))
                style.addLayerBelow(
                    RasterLayer("rain$i", "rain$i").apply { setProperties(rasterOpacity(0f), rasterFadeDuration(0f)); rasterOpacityTransition = TransitionOptions(0, 0) },
                    "borders",
                )
                shown += p
                clear += 0f
            } else if (shown[i] !== p) {
                style.getSourceAs<ImageSource>("rain$i")?.setImage(p.picture)
                shown[i] = p
            }
        }
        for (i in pictures.size..shown.lastIndex) clear(i, 0f)
        count = pictures.size
    }

    private var count = 0

    fun show(time: Long) {
        if (count == 0) return
        val after = (0..<count).firstOrNull { shown[it].time >= time } ?: (count - 1)
        val before = if (shown[after].time > time) (after - 1).coerceAtLeast(0) else after
        val part = if (before == after) 1f else (time - shown[before].time).toFloat() / (shown[after].time - shown[before].time)
        for (i in 0..<count) clear(i, if (i == after) part else if (i == before) 1 - part else 0f)
    }

    private fun clear(i: Int, by: Float) {
        if (clear[i] == by) return
        clear[i] = by
        style.getLayerAs<RasterLayer>("rain$i")?.setProperties(rasterOpacity(by))
    }

    private companion object {
        val AREA = LatLngQuad(
            LatLng(RainBox.NORTH, RainBox.WEST), LatLng(RainBox.NORTH, RainBox.EAST), LatLng(RainBox.SOUTH, RainBox.EAST), LatLng(RainBox.SOUTH, RainBox.WEST),
        )
    }
}

/** The map with the rain at the time that [at] gives. It goes to the place again each time [back] changes. */
@Composable
fun RainMap(lat: Double, lon: Double, pictures: List<RainPicture>, at: () -> Long, back: Int, failed: () -> Unit, modifier: Modifier) {
    val c = LocalContext.current
    val dp = c.resources.displayMetrics.density
    val around = { CameraPosition.Builder().target(LatLng(lat, lon)).zoom(6.6).build() }
    val view = remember {
        MapSetup.run(c)
        MapView(c, MapLibreMapOptions.createFromAttributes(c).textureMode(true).camera(around()).minZoomPreference(4.6).maxZoomPreference(13.0)
            .rotateGesturesEnabled(false).tiltGesturesEnabled(false).compassEnabled(false).logoEnabled(false).attributionEnabled(false)
            .foregroundLoadColor(LAND)).apply { onCreate(null) }
    }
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
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val bad by rememberUpdatedState(failed)
    LaunchedEffect(view) {
        view.addOnDidFailLoadingMapListener { bad() }
        view.getMapAsync { m ->
            map = m
            m.setLatLngBoundsForCameraTarget(LatLngBounds.from(RainBox.NORTH + 1, RainBox.EAST + 1, RainBox.SOUTH - 1, RainBox.WEST - 1))
            m.setStyle(Style.Builder().fromJson(c.assets.open("rainmap.json").use { String(it.readBytes()) })) {
                it.addImage("pin", pin(dp))
                it.addImage("shield", shield(dp))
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
    val layers = remember(style) { style?.let(::RainLayers) }
    LaunchedEffect(layers, pictures) {
        layers ?: return@LaunchedEffect
        layers.put(pictures)
        snapshotFlow(at).collect { layers.show(it) }
    }
    AndroidView({ view }, modifier.fillMaxSize())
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
private fun shield(dp: Float): Bitmap = Bitmap.createBitmap((24 * dp).toInt(), (15 * dp).toInt(), Bitmap.Config.ARGB_8888).also { b ->
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    Canvas(b).apply {
        scale(dp, dp)
        drawRoundRect(0f, 0f, 24f, 15f, 3.5f, 3.5f, paint.apply { color = Color.WHITE })
        drawRoundRect(1f, 1f, 23f, 14f, 2.6f, 2.6f, paint.apply { color = Color.parseColor("#C93A3F") })
    }
}
