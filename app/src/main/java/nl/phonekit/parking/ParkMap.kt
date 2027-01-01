package nl.phonekit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.HapticFeedbackConstants
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import java.time.LocalDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource

/** The colour of a price for an hour: green is free and red is dear. */
fun parkColour(cents: Int?): Int = when {
    cents == null -> 0xFF8A93A0
    cents == 0 -> 0xFF4FD08A
    cents <= 200 -> 0xFFB6D957
    cents <= 400 -> 0xFFFFCB3D
    cents <= 600 -> 0xFFFF9A45
    else -> 0xFFFF5F5F
}.toInt()

/** All zones on the map, with the colour of an hour from then on. Slow: call it away from the main thread. */
private fun zonesAt(d: ParkData, come: LocalDateTime, chosen: String?): String {
    val b = StringBuilder("""{"type":"FeatureCollection","features":[""")
    var first = true
    for (z in d.zones) {
        if (z.rings.isEmpty() || (z.kind != ParkKind.STREET && z.kind != ParkKind.BLUE) || z.ticket) continue
        val cents = if (z.kind == ParkKind.BLUE) null else d.price(z, come, 60)?.cents
        val colour = if (z.kind == ParkKind.BLUE) 0x5A9BFF else parkColour(cents) and 0xFFFFFF
        val price = if (cents == null) "" else if (cents == 0) euro(0) else euro(cents).removeSuffix(".00") + "/h"
        // A ring in a ring is a hole. Each other one is an area of its own.
        val outer = z.rings.filter { r -> z.rings.none { it !== r && within(r, it) } }
        for (o in outer) {
            if (!first) b.append(',')
            first = false
            b.append("""{"type":"Feature","properties":{"on":${if (z.id == chosen) 1 else 0},"price":"$price","cents":${cents ?: 0},"colour":"#%06X"},"geometry":{"type":"Polygon","coordinates":[""".format(colour))
            ring(b, o)
            for (r in z.rings) if (r !== o && within(r, o)) { b.append(','); ring(b, r) }
            b.append("]}}")
        }
    }
    return b.append("]}").toString()
}

private fun within(small: IntArray, big: IntArray): Boolean {
    if (small.size == big.size && small.contentEquals(big)) return false
    val x = (small[0] + small[2]) / 2.0
    val y = (small[1] + small[3]) / 2.0
    var inside = false
    var j = big.size - 2
    for (i in big.indices step 2) {
        if ((big[i + 1] > y) != (big[j + 1] > y) && x < (big[j] - big[i]).toDouble() * (y - big[i + 1]) / (big[j + 1] - big[i + 1]) + big[i]) inside = !inside
        j = i
    }
    return inside
}

private fun ring(b: StringBuilder, r: IntArray) {
    b.append('[')
    for (i in r.indices step 2) {
        if (i > 0) b.append(',')
        b.append('[').append(r[i] / ParkZone.GRID).append(',').append(r[i + 1] / ParkZone.GRID).append(']')
    }
    if (r[0] != r[r.size - 2] || r[1] != r[r.size - 1]) b.append(",[").append(r[0] / ParkZone.GRID).append(',').append(r[1] / ParkZone.GRID).append(']')
    b.append(']')
}

private fun point(at: ParkSpot?, more: JSONObject = JSONObject()) = JSONObject().put("type", "FeatureCollection").put("features", JSONArray().apply {
    if (at != null) put(feature(at, more))
}).toString()

private fun feature(at: ParkSpot, more: JSONObject) = JSONObject().put("type", "Feature").put("properties", more)
    .put("geometry", JSONObject().put("type", "Point").put("coordinates", JSONArray().put(at.lon).put(at.lat)))

/** A label on the map: [text] is a price. */
class ParkLabel(val at: ParkSpot, val text: String, val colour: Int, val chosen: Boolean)

/** The map with what parking costs and where the meters are, with [meter] bigger. [on] is what was tapped. It goes to [look] each time [back] changes. When that is where you want to go, it shows the [labels] around it too. */
@Composable
fun ParkMap(
    d: ParkData?, come: LocalDateTime, me: ParkSpot?, to: ParkSpot?, look: ParkSpot?, back: Int, eye: ParkEye, labels: List<ParkLabel>, zone: String?, meter: ParkSpot?, on: ParkSpot?, /** What is over the map, in pixels. */ top: Int, low: Int, tap: (ParkSpot) -> Unit, hold: (ParkSpot) -> Unit, modifier: Modifier,
) {
    val c = LocalContext.current
    val dp = c.resources.displayMetrics.density
    val view = remember {
        MapSetup.run(c)
        MapView(c, MapLibreMapOptions.createFromAttributes(c).textureMode(true)
            .camera(eye.at?.takeIf { eye.back == back } ?: CameraPosition.Builder().target((look ?: MIDDLE).let { LatLng(it.lat, it.lon) }).zoom(if (look == null) 6.8 else 14.0).build())
            .minZoomPreference(6.0).maxZoomPreference(18.0)
            .rotateGesturesEnabled(false).tiltGesturesEnabled(false).compassEnabled(false).logoEnabled(false).attributionEnabled(false)
            .foregroundLoadColor(Color.parseColor("#171B21"))).apply { onCreate(null) }
    }
    MapLife(view)
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val tapped by rememberUpdatedState(tap)
    val held by rememberUpdatedState(hold)
    LaunchedEffect(view) {
        view.getMapAsync { m ->
            map = m
            m.prefetchZoomDelta = 0
            m.setLatLngBoundsForCameraTarget(LatLngBounds.from(53.8, 7.6, 50.5, 3.0))
            m.addOnCameraIdleListener { eye.at = m.cameraPosition }
            m.addOnMapClickListener { tapped(ParkSpot(it.latitude, it.longitude)); true }
            m.addOnMapLongClickListener {
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                held(ParkSpot(it.latitude, it.longitude))
                true
            }
            m.setStyle(Style.Builder().fromJson(c.assets.open("parkmap.json").use { String(it.readBytes()) })) {
                it.addImage("pin", flag(dp))
                it.addImage("shield", mapShield(dp))
                it.addImage("meter", sign(dp, 15f))
                it.addImage("nearest", sign(dp, 26f))
                style = it
            }
        }
    }
    LaunchedEffect(style, d, come, zone) {
        val s = style ?: return@LaunchedEffect
        if (d == null) return@LaunchedEffect
        val all = withContext(Dispatchers.Default) { zonesAt(d, come, zone) }
        s.getSourceAs<GeoJsonSource>("zones")?.setGeoJson(all)
    }
    LaunchedEffect(style, d) {
        val s = style ?: return@LaunchedEffect
        if (d == null) return@LaunchedEffect
        val all = withContext(Dispatchers.Default) {
            d.meters.joinToString(",", """{"type":"FeatureCollection","features":[""", "]}") { """{"type":"Feature","properties":{},"geometry":{"type":"Point","coordinates":[${it.at.lon},${it.at.lat}]}}""" }
        }
        s.getSourceAs<GeoJsonSource>("meters")?.setGeoJson(all)
    }
    LaunchedEffect(style, meter) { style?.getSourceAs<GeoJsonSource>("meter")?.setGeoJson(point(meter)) }
    LaunchedEffect(style, me) { style?.getSourceAs<GeoJsonSource>("me")?.setGeoJson(point(me)) }
    // A price at the same place says enough. Two markers would be behind each other.
    val alone = to?.takeIf { labels.none { l -> l.at.far(it) < 120 } }
    LaunchedEffect(style, alone) { style?.getSourceAs<GeoJsonSource>("here")?.setGeoJson(point(alone)) }
    LaunchedEffect(style, labels) {
        val s = style ?: return@LaunchedEffect
        val all = JSONArray()
        labels.forEachIndexed { i, l ->
            val name = "${l.text}/${l.colour}/${l.chosen}"
            if (s.getImage(name) == null) s.addImage(name, label(l, dp))
            // The cheapest one is on top.
            all.put(feature(l.at, JSONObject().put("icon", name).put("order", if (l.chosen) 1000 else labels.size - i)))
        }
        s.getSourceAs<GeoJsonSource>("spots")?.setGeoJson(JSONObject().put("type", "FeatureCollection").put("features", all).toString())
    }
    var first by remember { mutableStateOf(eye.at == null || eye.back != back) }
    var went by remember { mutableIntStateOf(back) }
    LaunchedEffect(map, back, labels.map { it.at }) {
        val m = map ?: return@LaunchedEffect
        if (look == null) return@LaunchedEffect
        // Without a place to go to, only when that was asked.
        if (!first && went == back && look != to) return@LaunchedEffect
        went = back
        eye.back = back
        // Places with a P+R are far apart. What is the nearest is enough, unless there is nothing else.
        val near = if (look != to) emptyList() else labels.filter { it.at.far(look) < 2500 }.ifEmpty { labels }
        val move = if (near.isNotEmpty()) CameraUpdateFactory.newLatLngBounds(
            LatLngBounds.Builder().include(LatLng(look.lat, look.lon)).apply { near.forEach { include(LatLng(it.at.lat, it.at.lon)) } }.include(LatLng(look.lat + .002, look.lon + .003)).include(LatLng(look.lat - .002, look.lon - .003)).build(),
            (34 * dp).toInt(), top + (48 * dp).toInt(), (34 * dp).toInt(), low + (24 * dp).toInt(),
        ) else CameraUpdateFactory.newCameraPosition(CameraPosition.Builder().target(LatLng(look.lat, look.lon)).zoom(14.5).padding(0.0, top.toDouble(), 0.0, low.toDouble()).build())
        if (first) { first = false; m.moveCamera(move) } else m.animateCamera(move, 500)
    }
    // What was tapped doesn't stay behind the panel. Otherwise the map stays where you put it.
    LaunchedEffect(map, on, low) {
        val m = map ?: return@LaunchedEffect
        val at = on?.let { LatLng(it.lat, it.lon) } ?: return@LaunchedEffect
        val y = m.projection.toScreenLocation(at).y
        if (view.height > 0 && (y > view.height - low - 8 * dp || y < top + 40 * dp)) m.animateCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(m.cameraPosition).target(at).padding(0.0, top.toDouble(), 0.0, low.toDouble()).build()), 400)
    }
    AndroidView({ view }, modifier)
}

/** Where the map looks [at], after it went there for [back]. */
class ParkEye { var at: CameraPosition? = null; var back = -1 }

/** What you see before it is known where you are: the whole country. */
private val MIDDLE = ParkSpot(52.15, 5.35)

/** A price in a bubble with a point. */
private fun label(l: ParkLabel, dp: Float): Bitmap {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = if (l.chosen) 15f else 13f; isFakeBoldText = true; textAlign = Paint.Align.CENTER }
    val wide = paint.measureText(l.text) + 18
    val tall = if (l.chosen) 28f else 24f
    return Bitmap.createBitmap(((wide + 4) * dp).toInt(), ((tall + 10) * dp).toInt(), Bitmap.Config.ARGB_8888).also { b ->
        val on = Canvas(b).apply { scale(dp, dp) }
        val x = (wide + 4) / 2
        val shape = Path().apply {
            addRoundRect(2f, 2f, wide + 2, tall + 2, tall / 2, tall / 2, Path.Direction.CW)
            op(Path().apply { moveTo(x - 6, tall); lineTo(x, tall + 9); lineTo(x + 6, tall); close() }, Path.Op.UNION)
        }
        on.drawPath(shape, paint.apply { color = l.colour })
        if (l.chosen) on.drawPath(shape, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2f })
        on.drawText(l.text, x, tall / 2 + 2 - (paint.ascent() + paint.descent()) / 2, paint.apply { color = Color.parseColor("#14181E") })
    }
}

/** A parking meter: a white P on blue. */
private fun sign(dp: Float, size: Float): Bitmap = Bitmap.createBitmap((size * dp).toInt(), (size * dp).toInt(), Bitmap.Config.ARGB_8888).also { b ->
    val on = Canvas(b).apply { scale(dp, dp) }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size * .68f; isFakeBoldText = true; textAlign = Paint.Align.CENTER }
    on.drawRoundRect(0f, 0f, size, size, size * .25f, size * .25f, paint.apply { color = Color.WHITE })
    on.drawRoundRect(size * .07f, size * .07f, size * .93f, size * .93f, size * .19f, size * .19f, paint.apply { color = Color.parseColor("#2F6FE4") })
    on.drawText("P", size / 2, size / 2 - (paint.ascent() + paint.descent()) / 2, paint.apply { color = Color.WHITE })
}

/** Where you want to go. */
private fun flag(dp: Float): Bitmap = Bitmap.createBitmap((30 * dp).toInt(), (38 * dp).toInt(), Bitmap.Config.ARGB_8888).also { b ->
    val on = Canvas(b).apply { scale(dp, dp) }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val shape = Path().apply { moveTo(15f, 37f); cubicTo(12f, 30f, 2f, 24f, 2f, 15f); cubicTo(2f, -2f, 28f, -2f, 28f, 15f); cubicTo(28f, 24f, 18f, 30f, 15f, 37f); close() }
    on.drawPath(shape, paint.apply { color = Color.WHITE })
    on.drawCircle(15f, 14.5f, 5.5f, paint.apply { color = Color.parseColor("#2F6FE4") })
}
