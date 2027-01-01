package nl.phonekit

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Your car, and how you like to travel. It stays on the phone. */
data class ParkCar(
    val plate: String = "", val name: String = "", /** Petrol, diesel, lpg or electric. */ val fuel: String = PETROL,
    /** For 100 kilometres: litres, or kWh. */ val uses: Double = 6.5, val height: Int = 0,
    val people: Int = 1, val walk: Int = 15, val card: Boolean = true,
    /** The limits for parking and tickets in cents, and for public transport in minutes, as in [ParkAsk]. */ val spend: Int = 0, val ride: Int = Int.MAX_VALUE,
    /** One of [EASE]: if money counts more, or your time. */ val ease: Int = 1,
) {
    val minute get() = EASE[ease].second

    /** The same traveller in another car. */
    fun inside(o: ParkCar) = copy(plate = o.plate, name = o.name, fuel = o.fuel, uses = o.uses, height = o.height)

    companion object {
        const val PETROL = "Petrol"
        const val DIESEL = "Diesel"
        const val LPG = "LPG"
        const val ELECTRIC = "Electric"
        val FUELS = listOf(PETROL, DIESEL, LPG, ELECTRIC)
        /** With what a minute of your time is worth then, in cents. */
        val EASE = listOf("Cheap" to 5, "Balanced" to 15, "Comfort" to 35)
    }
}

/** Everything that comes from the internet for parking, and what is kept of it. */
object ParkBox {
    private const val DAY = 86_400_000L
    private const val RDW = "https://opendata.rdw.nl/resource"
    private const val ROUTES = "https://routing.openstreetmap.de"

    var data by mutableStateOf<ParkData?>(null)
        private set
    /** From 0 to 1 while the prices are being fetched. */
    var busy by mutableStateOf(false)
        private set
    var part by mutableFloatStateOf(0f)
        private set
    var failed by mutableStateOf(false)
        private set
    private val one = Mutex()
    private var fares = false

    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("parking", Context.MODE_PRIVATE)
    private fun file(c: Context) = AtomicFile(File(c.filesDir, "parking.bin"))

    /** First what is on the phone. The prices are asked again once a day, and the maps, which are ten times as much, once a week. */
    suspend fun ask(c: Context, again: Boolean = false) = one.withLock {
        if (!fares) withContext(Dispatchers.IO) { runCatching { c.assets.open("fares.txt").use(ParkFares::read) } }
        fares = true
        if (data == null) data = withContext(Dispatchers.IO) { runCatching { file(c).openRead().use { ParkData.read(it) } }.getOrNull() }
        val now = System.currentTimeMillis()
        val old = data
        if (!again && old != null && now - old.asked in 0..<DAY) return@withLock
        busy = true
        part = 0f
        val new = withContext(Dispatchers.IO) { runCatching { fetch(c, old?.takeIf { now - it.drawn in 0..<7 * DAY }, now) }.getOrNull() }
        if (new != null) data = new
        failed = new == null
        busy = false
    }

    private suspend fun fetch(c: Context, old: ParkData?, now: Long): ParkData {
        val folder = File(c.cacheDir, "parking").apply { deleteRecursively(); mkdirs() }
        try {
            val today = LocalDate.now().number()
            val asks = ParkData.asks(today, old == null)
            val done = AtomicInteger()
            val few = Semaphore(4)
            coroutineScope {
                asks.map { (table, ask) ->
                    async {
                        few.withPermit {
                            val url = "$RDW/$table.json?\$limit=300000&" + Uri.encode(ask, "=&\$(),'*")
                            open(url, 60_000) { from -> File(folder, table).outputStream().use { from.copyTo(it) } }
                            part = done.incrementAndGet() / (asks.size + 1f)
                        }
                    }
                }.awaitAll()
            }
            val new = ParkData.fetch(today, now, old) { File(folder, it).inputStream() }
            val f = file(c)
            val out = f.startWrite()
            runCatching { new.write(out) }.onSuccess { f.finishWrite(out) }.onFailure { f.failWrite(out) }
            return new
        } finally {
            folder.deleteRecursively()
        }
    }

    private fun <T> open(url: String, wait: Int = 12_000, read: (java.io.InputStream) -> T): T {
        val con = URL(url).openConnection() as HttpURLConnection
        try {
            con.connectTimeout = 10_000
            con.readTimeout = wait
            con.setRequestProperty("User-Agent", "Android") // The standard text would tell which phone this is.
            return con.inputStream.use(read)
        } finally {
            con.disconnect()
        }
    }

    private fun text(url: String) = open(url) { String(it.readBytes()) }

    /**
     * Places in the Netherlands with a name that starts like [typed]. Garages are in our own data, streets and towns come from the
     * Kadaster, and shops, museums and stations from the search of Android itself. Only what is typed goes there. Each time there
     * is more it goes to [some]. False when the addresses couldn't be asked. Android's own search doesn't say that: without
     * internet it just finds nothing.
     */
    suspend fun find(c: Context, typed: String, me: ParkSpot?, some: (List<ParkPlace>) -> Unit): Boolean = coroutineScope {
        val words = ParkFind.words(typed)
        if (words.isEmpty()) return@coroutineScope true
        val own = if (typed.length < 3) emptyList() else withContext(Dispatchers.Default) {
            (data?.zones.orEmpty().filter { it.kind == ParkKind.GARAGE || it.kind == ParkKind.LOT }.map { ParkPlace(it.name, ParkSpot(it.lat, it.lon), it.kind.label, ParkFound.GARAGE) } +
                ParkRides.all.map { ParkPlace(it.name, ParkSpot(it.lat, it.lon), "P+R", ParkFound.GARAGE) })
                .filter { it.name.isNotEmpty() && ParkFind.fits(words, it.name) }
        }
        val all = ArrayList(own)
        fun show() = some(ParkFind.order(typed, all, me).let { l -> l.filter { it.sort != ParkFound.GARAGE } .let { rest -> rest.take(3) + l.filter { it.sort == ParkFound.GARAGE }.take(3) + rest.drop(3) } }.take(25))
        if (own.isNotEmpty()) show()
        val asks = listOf(async { runCatching { streets(typed) } }, async { runCatching { places(c, typed) } })
        asks.map { ask -> async { ask.await().onSuccess { new -> all += new.filter { n -> n.sort != ParkFound.PLACE || all.none { it.name.equals(n.name, true) && it.at.far(n.at) < 3000 } }; show() }.isSuccess } }.awaitAll().first()
    }

    private suspend fun streets(typed: String): List<ParkPlace> = withContext(Dispatchers.IO) {
        val sorts = if (typed.any { it.isDigit() }) "woonplaats OR weg OR adres OR postcode" else "woonplaats OR weg"
        val docs = JSONObject(text("https://api.pdok.nl/bzk/locatieserver/search/v3_1/suggest?rows=60&fl=type,weergavenaam,centroide_ll,woonplaatsnaam,provincienaam&fq=" + Uri.encode("type:($sorts)") + "&q=" + Uri.encode(typed)))
            .getJSONObject("response").getJSONArray("docs")
        (0..<docs.length()).mapNotNull { i ->
            val d = docs.getJSONObject(i)
            val (lon, lat) = d.optString("centroide_ll").removePrefix("POINT(").removeSuffix(")").split(' ').mapNotNull { it.toDoubleOrNull() }.takeIf { it.size == 2 } ?: return@mapNotNull null
            val name = known(d.getString("weergavenaam"))
            if (d.optString("type") == "woonplaats") ParkPlace(known(d.optString("woonplaatsnaam")), ParkSpot(lat, lon), d.optString("provincienaam"), ParkFound.TOWN)
            else ParkPlace(name.substringBefore(", "), ParkSpot(lat, lon), name.substringAfter(", ", ""), ParkFound.STREET)
        }
    }

    /** The nearest address, for a place that was pointed at on the map. Null when there is none close by. */
    suspend fun address(at: ParkSpot): ParkPlace? = withContext(Dispatchers.IO) {
        runCatching {
            val d = JSONObject(text("https://api.pdok.nl/bzk/locatieserver/search/v3_1/reverse?rows=1&type=adres&lat=${at.lat}&lon=${at.lon}")).getJSONObject("response").getJSONArray("docs").getJSONObject(0)
            val name = known(d.getString("weergavenaam"))
            ParkPlace(name.substringBefore(", "), at, name.substringAfter(", ", "").replace(Regex("^\\d{4} ?[A-Z]{2} "), ""), ParkFound.STREET).takeIf { d.getDouble("afstand") < 200 }
        }.getOrNull()
    }

    private fun known(s: String) = s.replace("'s-Gravenhage", "Den Haag").replace("'s-Hertogenbosch", "Den Bosch")

    /** What Android finds by itself. There is no answer on a phone without it. */
    private suspend fun places(c: Context, typed: String): List<ParkPlace> {
        if (typed.length < 3 || !Geocoder.isPresent()) return emptyList()
        val found = withTimeoutOrNull(8000) {
            val search = Geocoder(c, Locale.forLanguageTag("nl-NL"))
            @Suppress("DEPRECATION") // Before Android 13 it was asked like this.
            if (Build.VERSION.SDK_INT < 33) withContext(Dispatchers.IO) { runCatching { search.getFromLocationName(typed, 8, 50.7, 3.2, 53.6, 7.3) }.getOrNull().orEmpty() }
            else suspendCancellableCoroutine<List<Address>> { answer ->
                search.getFromLocationName(typed, 8, 50.7, 3.2, 53.6, 7.3, object : Geocoder.GeocodeListener {
                    override fun onGeocode(all: MutableList<Address>) { if (answer.isActive) answer.resume(all) }
                    override fun onError(message: String?) { if (answer.isActive) answer.resume(mutableListOf()) }
                })
            }
        } ?: return emptyList()
        return found.filter { it.countryCode == "NL" && it.hasLatitude() }.mapNotNull { a ->
            val line = a.getAddressLine(0).orEmpty().substringBefore(", ")
            val own = a.featureName?.takeIf { f -> f.any { it.isLetter() } }
            // Often it only tells the address. Then what was typed is the best name, unless that is the address.
            val name = own ?: if (ParkFind.words(typed).any { w -> ParkFind.words(line).any { it.startsWith(w) } }) line else typed.replaceFirstChar { it.uppercase() }
            ParkPlace(name, ParkSpot(a.latitude, a.longitude), listOfNotNull((if (own == null) line else a.thoroughfare)?.takeIf { it != name && it.isNotEmpty() }, a.locality?.takeIf { it != name }).joinToString(", "), ParkFound.PLACE).takeIf { name.isNotEmpty() }
        }
    }

    /** They stay on the phone. */
    fun favourites(c: Context): List<ParkFavourite> = runCatching {
        val a = JSONArray(prefs(c).getString("favourites", "[]"))
        List(a.length()) { a.getJSONObject(it).run { ParkFavourite(getString("name"), ParkSpot(getDouble("lat"), getDouble("lon")), getString("full")) } }
    }.getOrDefault(emptyList())

    fun saveFavourites(c: Context, all: List<ParkFavourite>) = prefs(c).edit().putString("favourites", JSONArray().apply {
        all.forEach { put(JSONObject().put("name", it.name).put("lat", it.at.lat).put("lon", it.at.lon).put("full", it.full)) }
    }.toString()).apply()

    /** The last places you looked for. They stay on the phone. */
    fun before(c: Context): List<ParkPlace> = prefs(c).getString("before", "")!!.lines().mapNotNull { l ->
        val (lat, lon, name) = l.split('\t').takeIf { it.size == 3 } ?: return@mapNotNull null
        ParkPlace(name, ParkSpot(lat.toDouble(), lon.toDouble()))
    }

    fun keep(c: Context, p: ParkPlace) =
        prefs(c).edit().putString("before", (listOf(p) + before(c).filter { it.full != p.full }).take(8).joinToString("\n") { "${it.at.lat}\t${it.at.lon}\t${it.full}" }).apply()

    fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Where you are, as exactly as it may be, and how many metres it can be wrong. Only when you look at the screen. */
    @SuppressLint("MissingPermission")
    suspend fun where(c: Context): Pair<ParkSpot, Int>? {
        if (!allowed(c) && c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        val places = c.getSystemService(LocationManager::class.java)
        // Before Android 12 there is none that picks the best by itself. Indoors GPS finds nothing, so there the network goes first.
        val by = if (Build.VERSION.SDK_INT >= 31) listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).find { places.hasProvider(it) } ?: return null
        else listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).find { runCatching { places.isProviderEnabled(it) }.getOrDefault(false) } ?: return null
        val last = runCatching { places.getLastKnownLocation(by) }.getOrNull()
        val fresh = last != null && SystemClock.elapsedRealtimeNanos() - last.elapsedRealtimeNanos < 30_000_000_000
        val at = if (fresh) last else suspendCancellableCoroutine { answer ->
            runCatching {
                if (Build.VERSION.SDK_INT >= 31) {
                    val ask = LocationRequest.Builder(0).setQuality(LocationRequest.QUALITY_HIGH_ACCURACY).setDurationMillis(10_000).build()
                    places.getCurrentLocation(by, ask, null, c.mainExecutor) { if (answer.isActive) answer.resume(it) }
                } else once(places, by) { if (answer.isActive) answer.resume(it) }
            }.onFailure { if (answer.isActive) answer.resume(null) }
        } ?: last
        return at?.let { ParkSpot(it.latitude, it.longitude) to it.accuracy.roundToInt() }
    }

    /** One place, or null after 10 seconds. For before Android 12. */
    @SuppressLint("MissingPermission")
    private fun once(places: LocationManager, by: String, got: (Location?) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        val ear = object : LocationListener {
            fun done(at: Location?) {
                places.removeUpdates(this)
                main.removeCallbacksAndMessages(null)
                got(at)
            }
            override fun onLocationChanged(at: Location) = done(at)
            // These have to be here: older phones call them and have none of their own.
            override fun onProviderEnabled(p: String) {}
            override fun onProviderDisabled(p: String) = done(null)
            @Deprecated("Older phones still call it")
            override fun onStatusChanged(p: String?, status: Int, more: Bundle?) {}
        }
        places.requestLocationUpdates(by, 0, 0f, ear, Looper.getMainLooper())
        main.postDelayed({ ear.done(null) }, 10_000)
    }

    /** What the Dutch register of cars knows about a number plate. Null when there is no such car. */
    suspend fun car(plate: String, now: ParkCar): ParkCar? = withContext(Dispatchers.IO) {
        val p = plate.filter { it.isLetterOrDigit() }.uppercase()
        val car = JSONArray(text("$RDW/m9d7-ebf2.json?kenteken=" + Uri.encode(p))).optJSONObject(0) ?: return@withContext null
        val fuels = JSONArray(text("$RDW/8ys7-d773.json?kenteken=" + Uri.encode(p))).let { a -> (0..<a.length()).map(a::getJSONObject) }
        val burns = fuels.find { "Elektr" !in it.optString("brandstof_omschrijving") } ?: fuels.firstOrNull()
        val what = burns?.optString("brandstof_omschrijving").orEmpty()
        val fuel = when {
            "Elektr" in what -> ParkCar.ELECTRIC
            "Diesel" in what -> ParkCar.DIESEL
            "LPG" in what -> ParkCar.LPG
            else -> ParkCar.PETROL
        }
        fun number(vararg names: String) = names.firstNotNullOfOrNull { n -> burns?.optString(n)?.toDoubleOrNull()?.takeIf { it > 0 } }
        // On the road it is always more than on paper.
        val uses = if (fuel == ParkCar.ELECTRIC) number("elektrisch_verbruik_enkel_elektrisch_wltp", "elektrisch_verbruik_extern_opladen_wltp")?.div(10)?.times(1.12)
        else number("brandstof_verbruik_gecombineerd_wltp", "brandstofverbruik_gecombineerd")?.times(1.12)
        val brand = car.optString("merk")
        val model = car.optString("handelsbenaming")
        val name = (if (model.startsWith(brand)) model else "$brand $model").lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
        now.copy(
            plate = p, name = name, fuel = fuel, uses = ((uses ?: if (fuel == ParkCar.ELECTRIC) 18.0 else 6.5) * 10).roundToInt() / 10.0,
            height = car.optString("hoogte_voertuig").toIntOrNull() ?: 0,
        )
    }

    fun loadCar(c: Context) = prefs(c).run {
        val n = ParkCar()
        ParkCar(
            getString("plate", "")!!, getString("name", "")!!, getString("fuel", n.fuel)!!, getFloat("uses", n.uses.toFloat()).let { (it * 10).roundToInt() / 10.0 }, getInt("height", 0),
            getInt("people", 1), getInt("walk", n.walk), getBoolean("card", true),
            getInt("spend", 0), getInt("ride", Int.MAX_VALUE), getInt("ease", 1).coerceIn(ParkCar.EASE.indices),
        )
    }

    /** All cars, and which one of them is [now]. */
    fun loadCars(c: Context, now: ParkCar): Pair<List<ParkCar>, Int> {
        val all = runCatching {
            val a = JSONArray(prefs(c).getString("cars", "[]"))
            List(a.length()) { a.getJSONObject(it).run { ParkCar(getString("plate"), getString("name"), getString("fuel"), getDouble("uses"), getInt("height")) } }
        }.getOrDefault(emptyList()).ifEmpty { listOf(now) }
        val which = prefs(c).getInt("which", 0).coerceIn(all.indices)
        return all.mapIndexed { i, v -> if (i == which) now else v } to which
    }

    fun saveCars(c: Context, all: List<ParkCar>, which: Int) = prefs(c).edit().putInt("which", which).putString("cars", JSONArray(all.map {
        JSONObject().put("plate", it.plate).put("name", it.name).put("fuel", it.fuel).put("uses", it.uses).put("height", it.height)
    }).toString()).apply()

    fun saveCar(c: Context, v: ParkCar) = prefs(c).edit().putString("plate", v.plate).putString("name", v.name).putString("fuel", v.fuel).putFloat("uses", v.uses.toFloat())
        .putInt("height", v.height).putInt("people", v.people).putInt("walk", v.walk).putBoolean("card", v.card)
        .putInt("spend", v.spend).putInt("ride", v.ride).putInt("ease", v.ease).apply()

    /** What a kilometre costs in cents. The price at the pump is the average of the country from the CBS. Electricity is as at home. */
    suspend fun perKm(c: Context, car: ParkCar): Double = withContext(Dispatchers.IO) {
        val p = prefs(c)
        val now = System.currentTimeMillis()
        if (car.fuel != ParkCar.ELECTRIC && now - p.getLong("pump", 0) !in 0..<DAY) runCatching {
            val from = LocalDate.now().minusDays(21).number()
            val all = JSONObject(text("https://opendata.cbs.nl/ODataApi/odata/80416ned/TypedDataSet?\$format=json&\$filter=" + Uri.encode("Perioden ge '$from'"))).getJSONArray("value")
            val last = all.getJSONObject(all.length() - 1)
            p.edit().putFloat(ParkCar.PETROL, last.getDouble("BenzineEuro95_1").toFloat()).putFloat(ParkCar.DIESEL, last.getDouble("Diesel_2").toFloat())
                .putFloat(ParkCar.LPG, last.getDouble("Lpg_3").toFloat()).putLong("pump", now).apply()
        }
        val each = when (car.fuel) {
            ParkCar.ELECTRIC -> .28f
            ParkCar.DIESEL -> p.getFloat(car.fuel, 2.05f)
            ParkCar.LPG -> p.getFloat(car.fuel, 1.03f)
            else -> p.getFloat(car.fuel, 2.09f)
        }
        car.uses * each
    }

    /** The last time there was no answer about the roads. Then the distances are a guess. */
    var guessed by mutableStateOf(false)
        private set
    private var routed = 0L
    private val road = Mutex()

    /** They ask for not more than one question a second. Once more when it didn't work. */
    private suspend fun route(what: String): JSONObject? = road.withLock {
        for (turn in 0..1) {
            delay(routed + 1100 + turn * 1500 - SystemClock.elapsedRealtime())
            val answer = runCatching { JSONObject(text("$ROUTES/$what")) }
            routed = SystemClock.elapsedRealtime()
            answer.getOrNull()?.let { return@withLock it }
        }
        null
    }

    private fun points(l: List<ParkSpot>) = l.joinToString(";") { String.format(Locale.ROOT, "%.5f,%.5f", it.lon, it.lat) }

    /**
     * The real roads, from the free route planner of the German OpenStreetMap club. First by car, because that also says which
     * street is the nearest, and then on foot. That can take long, so what is known before it goes to [almost]. Without an answer
     * the guess stays.
     */
    suspend fun routes(d: ParkData, all: List<ParkChoice>, ask: ParkAsk, almost: (List<ParkChoice>) -> Unit): List<ParkChoice> = withContext(Dispatchers.IO) {
        if (all.isEmpty()) return@withContext all
        // They don't have to know exactly where you are.
        val from = ask.from?.let { ParkSpot((it.lat * 1000).roundToInt() / 1000.0, (it.lon * 1000).roundToInt() / 1000.0) } ?: ask.to
        val driven = runCatching {
            val j = route("routed-car/table/v1/driving/${points(listOf(from) + all.map { it.at })}?sources=0&annotations=duration,distance")!!
            val far = j.getJSONArray("distances").getJSONArray(0)
            val long = j.getJSONArray("durations").getJSONArray(0)
            val ends = j.getJSONArray("destinations")
            all.mapIndexed { i, c ->
                val end = ends.getJSONObject(i + 1)
                val at = end.getJSONArray("location").let { ParkSpot(it.getDouble(1), it.getDouble(0)) }
                val snap = at.far(c.at) < 90
                val same = c.zone == null || c.zone.has(at.lat, at.lon)
                val km = far.optDouble(i + 1).takeIf { ask.from != null && !it.isNaN() }?.div(1000)
                c.with(
                    if (c.sort in listOf(ParkSort.STREET, ParkSort.FREE, ParkSort.BLUE) && snap && same) at else c.at, if (c.sort == ParkSort.FREE) end.optString("name").takeIf { snap }.orEmpty() else c.name,
                    km = km, drive = long.optDouble(i + 1).takeIf { km != null && !it.isNaN() }?.div(60)?.roundToInt(), fuel = km?.let { (it * 2 * ask.perKm).roundToInt() } ?: 0,
                ).let { n -> if (ask.leave && n.drive != null) ParkPlan.later(d, n, ask, ask.come.plusMinutes(n.drive.toLong())) else n }
            }
        }.getOrNull()
        currentCoroutineContext().ensureActive()
        withContext(Dispatchers.Main) { guessed = driven == null }
        if (driven == null) return@withContext ParkPlan.finish(d, all, ask)
        val feet = driven.filter { it.sort != ParkSort.RIDE && (it.sort != ParkSort.FREE || it.name.isNotEmpty()) }
        val soon = ParkPlan.finish(d, driven, ask)
        withContext(Dispatchers.Main) { almost(soon) }
        val walked = runCatching {
            if (feet.isEmpty()) return@runCatching emptyMap()
            val rows = route("routed-foot/table/v1/foot/${points(feet.map { it.at } + ask.to)}?destinations=${feet.size}&annotations=duration")!!.getJSONArray("durations")
            feet.withIndex().associate { (i, c) -> c to rows.getJSONArray(i).optDouble(0).let { if (it.isNaN()) c.walk else (it / 60).roundToInt() } }
        }.getOrNull().orEmpty()
        ParkPlan.finish(d, driven.map { c -> walked[c]?.let { c.with(walk = it) } ?: c }, ask)
    }

    /** How many places are free now, or null when they don't say or it is too long ago. */
    suspend fun room(z: ParkZone): Pair<Int, Int>? = withContext(Dispatchers.IO) {
        if (z.uuid.isEmpty()) return@withContext null
        runCatching {
            val s = JSONObject(text("https://npropendata.rdw.nl/parkingdata/v2/dynamic/" + Uri.encode(z.uuid))).getJSONObject("parkingFacilityDynamicInformation").getJSONObject("facilityActualStatus")
            val free = s.getInt("vacantSpaces")
            val all = s.getInt("parkingCapacity")
            if (System.currentTimeMillis() / 1000 - s.getLong("lastUpdated") > 1800 || free !in 0..all) null else free to all
        }.getOrNull()
    }
}
