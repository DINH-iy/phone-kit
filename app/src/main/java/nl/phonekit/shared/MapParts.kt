package nl.phonekit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Cache
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.maps.MapView
import org.maplibre.android.module.http.HttpRequestUtil

// The app Parking for the family uses this too, see parking-app.

/**
 * The maps are drawn on the phone by MapLibre, from the free map of OpenFreeMap.org, which is made from OpenStreetMap and
 * asks for no account. Their looks are our own, in assets. Most of the map is in the app, see [MapPieces]. Only what isn't
 * is fetched, and kept for the next time.
 */
object MapSetup {
    private var done = false

    /** [client] fetches the map from then on. Without one the map gets a simple one of its own, if it has none yet. */
    fun run(c: Context, client: OkHttpClient? = null) {
        if (!done) {
            MapLibre.getInstance(c.applicationContext)
            // The map in the app is also there without internet.
            MapLibre.setConnected(true)
        }
        if (client != null || !done) HttpRequestUtil.setOkHttpClient(client ?: builder(c, "map").build())
        done = true
    }

    /** One connection for all pieces, which is a lot faster than a new one each time. They are kept in [folder]. */
    fun builder(c: Context, folder: String): OkHttpClient.Builder = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = 10 })
        .cache(Cache(File(c.cacheDir, folder), 60L shl 20))
        // By itself it would say which app and which phone this is.
        .addInterceptor { it.proceed(it.request().newBuilder().header("User-Agent", "Android").build()) }
        .addInterceptor(MapPieces(c.applicationContext))
}

/**
 * The map of the Netherlands and around it is in the app, in assets/map, so it is there at once and also without internet.
 * Only what is further away or closer by is fetched. tools/map/strip.js makes those files.
 */
private class MapPieces(private val c: Context) : Interceptor {
    /** The address of the newest map. It changes every week. */
    private var newest: String? = null

    override fun intercept(chain: Interceptor.Chain): Response {
        val ask = chain.request()
        if (ask.url.host != HOST) return chain.proceed(ask)
        val path = ask.url.pathSegments
        val file = if (path[0] == "fonts") path.drop(1).joinToString("-").removeSuffix(".pbf") else if (path.getOrNull(1) == "now") path.drop(2).joinToString("-").removeSuffix(".pbf") else null
        if (file != null) try {
            return Response.Builder().request(ask).protocol(Protocol.HTTP_1_1).code(200).message("OK").header("Cache-Control", "max-age=604800")
                .body(c.assets.open("map/$file").use { it.readBytes() }.toResponseBody()).build()
        } catch (_: FileNotFoundException) {
        }
        if (path.getOrNull(1) != "now") return chain.proceed(ask)
        return chain.proceed(ask.newBuilder().url(newest(chain) + path.drop(2).joinToString("/")).build())
    }

    @Synchronized
    private fun newest(chain: Interceptor.Chain) = newest ?: chain.proceed(Request.Builder().url("https://$HOST/planet").header("User-Agent", "Android").build()).use {
        if (!it.isSuccessful) throw IOException("No map")
        JSONObject(it.body!!.string()).getJSONArray("tiles").getString(0).substringBefore("{z}")
    }.also { check(it.startsWith("https://$HOST/")) { "Another address" }; newest = it }

    private companion object { const val HOST = "tiles.openfreemap.org" }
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

/** Behind the number of a motorway. */
fun mapShield(dp: Float): Bitmap = Bitmap.createBitmap((24 * dp).toInt(), (15 * dp).toInt(), Bitmap.Config.ARGB_8888).also { b ->
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    Canvas(b).apply {
        scale(dp, dp)
        drawRoundRect(0f, 0f, 24f, 15f, 3.5f, 3.5f, paint.apply { color = Color.WHITE })
        drawRoundRect(1f, 1f, 23f, 14f, 2.6f, 2.6f, paint.apply { color = Color.parseColor("#C93A3F") })
    }
}
