package nl.phonekit

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.Reader
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.roundToInt

// Where you can park in the Netherlands and what it costs. From the open data about parking of the RDW (CC0), where the
// municipalities and garages put it themselves.

enum class ParkKind(private val word: String) {
    STREET("On the street"), GARAGE("Garage"), LOT("Car park"), RIDE("P+R"), BLUE("Blue zone"), PERMIT("Permits only");

    val label get() = say(word)
}

/** When an area has which rules. The dates are numbers like 20270131, and the last one doesn't count any more. */
class ParkRule(val id: String, val extra: Boolean, val from: Int, val to: Int)

/** On [day], between these minutes, parking costs [fare]. An empty fare is free. */
class ParkFrame(val from: Int, val to: Int, val day: String, val start: Int, val end: Int, val fare: String, val longest: Int)

/** From [start] to [end] minutes of parking, every started [step] minutes cost [amount]. [before] is what everything before it costs. */
class ParkPart(val from: Int, val to: Int, val start: Int, val end: Int, val amount: Double, val step: Int, val before: Double)

class ParkZone(
    val manager: String, val area: String, val name: String, val kind: ParkKind, val rules: List<ParkRule>,
    /** Longitude and latitude in turn, times 100000. */
    val rings: List<IntArray>,
    /** The way in, for a garage. */
    val lat: Double, val lon: Double,
    /** What you type in a parking app. There can be more than one, and then it depends on the street. */
    val codes: List<String>,
    val room: Int, val height: Int,
    /** For how full it is. */
    val uuid: String,
) {
    val id get() = "$manager|$area"
    /** It only says what a day costs, for a street that has a price by the hour as well. */
    val ticket = Regex("dagkaart|dagtarief", RegexOption.IGNORE_CASE).containsMatchIn(name) && !Regex("met dag|uurtarief", RegexOption.IGNORE_CASE).containsMatchIn(name)
    val west: Int
    val east: Int
    val south: Int
    val north: Int

    init {
        var w = Int.MAX_VALUE; var e = Int.MIN_VALUE; var s = Int.MAX_VALUE; var n = Int.MIN_VALUE
        for (r in rings) for (i in r.indices step 2) {
            w = minOf(w, r[i]); e = maxOf(e, r[i]); s = minOf(s, r[i + 1]); n = maxOf(n, r[i + 1])
        }
        west = w; east = e; south = s; north = n
    }

    fun has(lat: Double, lon: Double): Boolean {
        val x = lon * GRID
        val y = lat * GRID
        if (rings.isEmpty() || x < west || x > east || y < south || y > north) return false
        var inside = false
        for (r in rings) {
            var j = r.size - 2
            for (i in r.indices step 2) {
                if ((r[i + 1] > y) != (r[j + 1] > y) && x < (r[j] - r[i]).toDouble() * (y - r[i + 1]) / (r[j + 1] - r[i + 1]) + r[i]) inside = !inside
                j = i
            }
        }
        return inside
    }

    companion object { const val GRID = 100_000.0 }
}

/** A parking meter. [code] is the one of its zone, and [name] is where it stands, if that is known. */
class ParkMeter(val manager: String, val code: String, val name: String, val at: ParkSpot)

class ParkData(
    /** When this was fetched, and when its maps were. */
    val asked: Long, val drawn: Long,
    val zones: List<ParkZone>,
    /** By manager and rule. */
    val frames: Map<String, List<ParkFrame>>,
    /** By manager and fare. */
    val parts: Map<String, List<ParkPart>>,
    /** What a special day is called, by manager and date. */
    val special: Map<String, List<String>>,
    val managers: Map<String, String>,
    val meters: List<ParkMeter>,
) {
    fun write(to: java.io.OutputStream) = DataOutputStream(GZIPOutputStream(to).buffered(65536)).run {
        fun <T> all(l: Collection<T>, one: (T) -> Unit) { writeInt(l.size); l.forEach(one) }
        writeInt(FORM); writeLong(asked); writeLong(drawn)
        all(zones) { z ->
            writeUTF(z.manager); writeUTF(z.area); writeUTF(z.name); writeByte(z.kind.ordinal)
            all(z.rules) { writeUTF(it.id); writeBoolean(it.extra); writeInt(it.from); writeInt(it.to) }
            all(z.rings) { r -> writeInt(r.size); r.forEach { writeInt(it) } }
            writeDouble(z.lat); writeDouble(z.lon); all(z.codes) { writeUTF(it) }; writeInt(z.room); writeInt(z.height); writeUTF(z.uuid)
        }
        all(frames.entries) { (k, v) -> writeUTF(k); all(v) { writeInt(it.from); writeInt(it.to); writeUTF(it.day); writeInt(it.start); writeInt(it.end); writeUTF(it.fare); writeInt(it.longest) } }
        all(parts.entries) { (k, v) -> writeUTF(k); all(v) { writeInt(it.from); writeInt(it.to); writeInt(it.start); writeInt(it.end); writeDouble(it.amount); writeInt(it.step); writeDouble(it.before) } }
        all(special.entries) { (k, v) -> writeUTF(k); all(v) { writeUTF(it) } }
        all(managers.entries) { (k, v) -> writeUTF(k); writeUTF(v) }
        all(meters) { writeUTF(it.manager); writeUTF(it.code); writeUTF(it.name); writeDouble(it.at.lat); writeDouble(it.at.lon) }
        flush()
        close()
    }

    companion object {
        /** Goes up when the file changes, so an older one is not read. */
        private const val FORM = 2

        fun read(from: InputStream): ParkData = DataInputStream(GZIPInputStream(from, 65536).buffered(65536)).use { d ->
            with(d) {
                fun <T> all(one: () -> T): List<T> = List(readInt()) { one() }
                val seen = HashMap<String, String>()
                fun word() = readUTF().let { w -> seen.getOrPut(w) { w } }
                check(readInt() == FORM)
                ParkData(
                    readLong(), readLong(),
                    all {
                        ParkZone(
                            word(), readUTF(), readUTF(), ParkKind.entries[readByte().toInt()], all { ParkRule(word(), readBoolean(), readInt(), readInt()) },
                            all { IntArray(readInt()) { readInt() } }, readDouble(), readDouble(), all { readUTF() }, readInt(), readInt(), readUTF(),
                        )
                    },
                    all { readUTF() to all { ParkFrame(readInt(), readInt(), word(), readInt(), readInt(), word(), readInt()) } }.toMap(),
                    all { readUTF() to all { ParkPart(readInt(), readInt(), readInt(), readInt(), readDouble(), readInt(), readDouble()) } }.toMap(),
                    all { readUTF() to all { word() } }.toMap(),
                    all { readUTF() to readUTF() }.toMap(),
                    all { ParkMeter(word(), word(), readUTF(), ParkSpot(readDouble(), readDouble())) },
                )
            }
        }

        /** The tables of the RDW that are needed, and what has to be asked of them. */
        fun asks(today: Int, maps: Boolean): List<Pair<String, String>> = listOf(
            "2uc2-nnv3" to "\$select=areamanagerid,areamanagerdesc",
            "yefi-qfiq" to "\$select=areamanagerid,regulationid,regulationdesc,regulationtype",
            "qtex-qwd8" to "\$select=areamanagerid,areaid,regulationid,usageid,startdatearearegulation,enddatearearegulation&\$where=enddatearearegulation is null or enddatearearegulation>'${today}000000'",
            "nsk3-v9n7" to "\$select=areamanagerid,areaid,areageometryastext&\$where=enddatearea is null or enddatearea>'${iso(today)}'",
            "adw6-9hsg" to "\$select=areamanagerid,areaid,areadesc",
            "fk68-nf2y" to "\$select=areamanagerid,areaid,sellingpointid&\$where=enddatesellingpoint is null or enddatesellingpoint>$today&\$group=areamanagerid,areaid,sellingpointid",
            "k3dr-ge3w" to "\$select=locationreferencetype,locationreference,longitude,latitude&\$where=locationreferencetype='I-O'",
            "c653-u9z2" to "\$select=areamanagerid,areaid,entranceexitid,vehicleentrance,enddateentranceorexit",
            "b3us-f26s" to "\$select=areamanagerid,areaid,capacity,maximumvehicleheight",
            "mz4f-59fw" to "\$select=areamanagerid,areaid,uuid&\$where=usageid in('GARAGEP','TERREINP','PARKRIDE')",
            "ixf8-gtwq" to "\$select=areamanagerid,regulationid,startdatetimeframe,enddatetimeframe,daytimeframe,starttimetimeframe,endtimetimeframe,farecalculationcode,maxdurationright" + "&\$where=enddatetimeframe is null or enddatetimeframe>'${today}000000'",
            "534e-5vdg" to "\$where=enddatefarepart is null or enddatefarepart>$today",
            "hpi4-mynq" to "\$select=areamanagerid,datespecialday,namespecialday&\$where=datespecialday>=$today",
            "cgqw-pfbp" to "\$select=areamanagerid,sellingpointid,sellingpointdesc,location.latitude as lat,location.longitude as lon" +
                "&\$where=location is not null and (enddatesellingpoint is null or enddatesellingpoint>'${iso(today)}')",
        ).filter { maps || it.first != "nsk3-v9n7" }

        /** The maps are by far the most, and they seldom change. With the [old] data its maps are used again. */
        fun fetch(today: Int, now: Long, old: ParkData?, get: (table: String) -> InputStream): ParkData {
            fun rows(table: String, each: (Map<String, String>) -> Unit) = get(table).use { flat(it.reader().buffered(65536), each) }
            fun Map<String, String>.date(name: String, without: Int) = this[name]?.filter { it in '0'..'9' }?.take(8)?.toIntOrNull() ?: without
            fun Map<String, String>.whole(name: String) = this[name]?.toDoubleOrNull()?.roundToInt() ?: 0
            fun Map<String, String>.key() = this["areamanagerid"].orEmpty() + "|" + this["areaid"].orEmpty().uppercase()
            val never = 29991231

            val managers = HashMap<String, String>()
            rows("2uc2-nnv3") { managers[it["areamanagerid"].orEmpty()] = clean(it["areamanagerdesc"].orEmpty()) }
            /** Not for everybody, or for much longer than a day. */
            val others = HashSet<String>()
            val extra = HashSet<String>()
            rows("yefi-qfiq") {
                val k = it["areamanagerid"] + "|" + it["regulationid"]
                if (it["regulationtype"] == "A") extra += k
                if (OTHERS.containsMatchIn(it["regulationdesc"].orEmpty())) others += k
            }
            val uses = HashMap<String, MutableMap<String, MutableList<ParkRule>>>()
            rows("qtex-qwd8") {
                val use = it["usageid"].orEmpty()
                val k = it["areamanagerid"] + "|" + it["regulationid"]
                if (use !in USES || (k in others && use !in PERMITS)) return@rows
                uses.getOrPut(it.key()) { HashMap() }.getOrPut(use) { ArrayList() } +=
                    ParkRule(it["regulationid"].orEmpty(), k in extra, it.date("startdatearearegulation", 0), it.date("enddatearearegulation", never))
            }
            val shapes = HashMap<String, MutableList<IntArray>>()
            if (old == null) rows("nsk3-v9n7") {
                val k = it.key()
                val text = it["areageometryastext"].orEmpty()
                if (k in uses && "POLYGON" in text) shapes.getOrPut(k) { ArrayList() } += rings(text)
            } else for (z in old.zones) shapes[z.id] = z.rings.toMutableList()
            val names = HashMap<String, String>()
            rows("adw6-9hsg") { if (it.key() in uses) names[it.key()] = clean(it["areadesc"].orEmpty()) }
            val codes = HashMap<String, MutableSet<String>>()
            rows("fk68-nf2y") {
                if (it.key() in uses) codes.getOrPut(it.key()) { sortedSetOf() } += it["sellingpointid"].orEmpty()
            }
            val points = HashMap<String, Pair<Double, Double>>()
            rows("k3dr-ge3w") {
                val lat = it["latitude"]?.toDoubleOrNull()
                val lon = it["longitude"]?.toDoubleOrNull()
                if (it["locationreferencetype"] == "I-O" && lat != null && lon != null && lat in 50.0..54.0 && lon in 3.0..7.5) points[it["locationreference"].orEmpty()] = lat to lon
            }
            val ways = HashMap<String, Pair<Double, Double>>()
            val forCars = HashSet<String>()
            rows("c653-u9z2") {
                val at = points[it["entranceexitid"]]
                if (at == null || it.key() !in uses || it.date("enddateentranceorexit", never) <= today) return@rows
                // The one for cars is better than the one for people.
                if (it["vehicleentrance"] == "1" && forCars.add(it.key())) ways[it.key()] = at else ways.putIfAbsent(it.key(), at)
            }
            val size = HashMap<String, Pair<Int, Int>>()
            rows("b3us-f26s") { if (it.key() in uses) size[it.key()] = it.whole("capacity") to it.whole("maximumvehicleheight") }
            val live = HashMap<String, String>()
            rows("mz4f-59fw") { if (it.key() in uses) live[it.key()] = it["uuid"].orEmpty() }

            val zones = uses.mapNotNull { (k, by) ->
                val shape = shapes[k].orEmpty()
                val at = ways[k]
                val name = names[k].orEmpty()
                // Not for an ordinary car.
                if (BIG.containsMatchIn(name)) return@mapNotNull null
                val code = codes[k]?.singleOrNull()
                val use = (if (shape.isNotEmpty() && "BETAALDP" in by) "BETAALDP" else USES.keys.first { it in by })
                val kind = if (ONLY.containsMatchIn(name)) ParkKind.PERMIT else USES.getValue(use)
                // The street and what is like it are areas. Without one there is nothing to show.
                if (if (kind in AREAS) shape.isEmpty() else shape.isEmpty() && at == null) return@mapNotNull null
                val middle = at ?: shape.maxBy { it.size }.let { r -> (1 until r.size step 2).map { r[it] }.average() / ParkZone.GRID to (r.indices step 2).map { r[it] }.average() / ParkZone.GRID }
                ParkZone(
                    k.substringBefore('|'), k.substringAfter('|'), if (code == null) name else name.replace("($code)", "").trim(), kind, by.getValue(use), shape,
                    middle.first, middle.second, codes[k]?.toList().orEmpty(), size[k]?.first ?: 0, size[k]?.second ?: 0, live[k].orEmpty(),
                )
            }.sortedBy { it.id }

            val rules = zones.flatMapTo(HashSet()) { z -> z.rules.map { z.manager + "|" + it.id } }
            val frames = HashMap<String, MutableList<ParkFrame>>()
            val fares = HashSet<String>()
            rows("ixf8-gtwq") {
                val k = it["areamanagerid"] + "|" + it["regulationid"]
                if (k !in rules) return@rows
                val fare = it["farecalculationcode"].orEmpty()
                fares += it["areamanagerid"] + "|" + fare
                frames.getOrPut(k) { ArrayList() } += ParkFrame(
                    it.date("startdatetimeframe", 0), it.date("enddatetimeframe", never), it["daytimeframe"].orEmpty().trim(),
                    minutes(it.whole("starttimetimeframe")), minutes(it.whole("endtimetimeframe")), fare, it.whole("maxdurationright"),
                )
            }
            val parts = HashMap<String, MutableList<ParkPart>>()
            rows("534e-5vdg") {
                val k = it["areamanagerid"] + "|" + it["farecalculationcode"]
                if (k in fares) parts.getOrPut(k) { ArrayList() } += ParkPart(
                    it.date("startdatefarepart", 0), it.date("enddatefarepart", never), it.whole("startdurationfarepart"), it.whole("enddurationfarepart"),
                    it["amountfarepart"]?.toDoubleOrNull() ?: 0.0, it.whole("stepsizefarepart"), it["amountcumulative"]?.toDoubleOrNull() ?: 0.0,
                )
            }
            val special = HashMap<String, MutableList<String>>()
            rows("hpi4-mynq") {
                special.getOrPut(it["areamanagerid"] + "|" + it.date("datespecialday", 0)) { ArrayList() } += it["namespecialday"].orEmpty().trim()
            }
            // Only what belongs to a street where you pay.
            val paid = zones.filter { it.kind == ParkKind.STREET }.flatMapTo(HashSet()) { z -> z.codes.map { z.manager + "|" + it } }
            val meters = ArrayList<ParkMeter>()
            rows("cgqw-pfbp") {
                val name = it["sellingpointdesc"].orEmpty()
                val lat = it["lat"]?.toDoubleOrNull() ?: return@rows
                val lon = it["lon"]?.toDoubleOrNull() ?: return@rows
                val manager = it["areamanagerid"].orEmpty()
                val code = it["sellingpointid"].orEmpty()
                if ("$manager|$code" in paid && !NO_METER.containsMatchIn(name)) meters += ParkMeter(manager, code, street(name), ParkSpot(lat, lon))
            }
            // When something went wrong on their side, the old data is better.
            check(zones.count { it.kind == ParkKind.STREET } > 800 && frames.size > 800 && parts.size > 800) { "Too little" }
            return ParkData(now, old?.drawn ?: now, zones, frames, parts, special, managers, meters)
        }

        /** The one that comes first is what it is called when an area is used for more than one thing. */
        private val USES = linkedMapOf(
            "PARKRIDE" to ParkKind.RIDE, "GARAGEP" to ParkKind.GARAGE, "TERREINP" to ParkKind.LOT, "BETAALDP" to ParkKind.STREET,
            "BLAUWEZ" to ParkKind.BLUE, "VERGUNP" to ParkKind.PERMIT, "BEWONERP" to ParkKind.PERMIT,
        )
        private val PERMITS = setOf("VERGUNP", "BEWONERP")
        private val AREAS = setOf(ParkKind.STREET, ParkKind.BLUE, ParkKind.PERMIT)
        private val OTHERS = Regex("vergunning|bezoeker|bewoner|weekkaart|maandkaart|jaarkaart|abonnement", RegexOption.IGNORE_CASE)

        private val BIG = Regex("camper|touringcar|vrachtwagen", RegexOption.IGNORE_CASE)
        /** Others pay so much there that it is as good as not allowed. */
        private val ONLY = Regex("vergunning(houder|en)s?(zone|parkeren|gebied)|dagkaart vergunninghouders", RegexOption.IGNORE_CASE)

        /** Points that are only a sign, or only there for the administration. */
        private val NO_METER = Regex("_BORD|fictief|vergunning|administratief|bezoekersregeling|parkeergarage|^garage|\\(garage", RegexOption.IGNORE_CASE)
        /** Some tell which part of town it is, or a number of their own. That doesn't help to find it. */
        private val NO_STREET = Regex("schil|fiscaal|zone|centrum|binnenst|^[^a-z]*$|^[a-z]{0,4}[ _-]?\\d*$", RegexOption.IGNORE_CASE)

        /** "KEIZERSGRACHT 739 T/O" is "Opposite Keizersgracht 739". */
        fun street(s: String): String {
            var t = clean(s).replace(Regex("^(zone \\d+|[A-Z]{2,4}\\d+) +", RegexOption.IGNORE_CASE), "").replace(Regex("[ _/]+(ma|zo|di|wo|do|vr|za)-(ma|zo|di|wo|do|vr|za)\\b.*", RegexOption.IGNORE_CASE), "")
                .replace(Regex(" *\\(\\d+\\)"), "").trim()
            val across = Regex("\\bt/o\\b|\\bt\\.o\\.|\\btegenover\\b|\\bt\\.?o\\.? (?=huisnummer)", RegexOption.IGNORE_CASE)
            val by = Regex("\\bt/h\\b|\\bt\\.h\\.v\\.|\\bthv\\b", RegexOption.IGNORE_CASE)
            val opposite = across.containsMatchIn(t)
            t = t.replace(across, " ").replace(by, " ").replace("huisnummer", "").replace(Regex("\\s+"), " ").trim(' ', ',', '/', '-', '_')
            if (NO_STREET.containsMatchIn(t)) return ""
            if (t.none { it.isLowerCase() }) t = t.lowercase().replace(Regex("(^|[ /(-])(\\p{L})")) { it.groupValues[1] + it.groupValues[2].uppercase() }
            return if (opposite) "Opposite $t" else t.replaceFirstChar { it.uppercase() }
        }

        private fun clean(s: String) = s.replace("S\uFFFDdwest", "Súdwest").replace("\uFFFD", "").trim()
        private fun minutes(hhmm: Int) = hhmm / 100 * 60 + hhmm % 100
        fun iso(d: Int) = "%04d-%02d-%02d".format(d / 10000, d / 100 % 100, d % 100)

        /** All rings of a polygon, also of more than one. Being in an odd number of them is being inside. */
        private fun rings(text: String): List<IntArray> {
            val all = ArrayList<IntArray>()
            var at = 0
            while (true) {
                val end = text.indexOf(')', at)
                if (end < 0) return all
                val start = text.lastIndexOf('(', end)
                if (start >= at) {
                    val points = text.substring(start + 1, end).split(',')
                    val ring = ArrayList<Int>(points.size * 2)
                    for (p in points) {
                        val (x, y) = p.trim().split(' ').filter { it.isNotEmpty() }.takeIf { it.size >= 2 } ?: continue
                        val a = (x.toDouble() * ParkZone.GRID).roundToInt()
                        val b = (y.toDouble() * ParkZone.GRID).roundToInt()
                        // Rounding makes some points the same.
                        if (ring.size < 2 || ring[ring.size - 2] != a || ring[ring.size - 1] != b) { ring += a; ring += b }
                    }
                    if (ring.size >= 6) all += ring.toIntArray()
                }
                at = end + 1
            }
        }

        /** Reads a list of things with only words and numbers in them, one at a time, so a big one doesn't fill the memory. */
        private fun flat(r: Reader, each: (Map<String, String>) -> Unit) {
            var c = r.read()
            fun skip() { while (c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code || c == ','.code || c == ':'.code) c = r.read() }
            val b = StringBuilder()
            fun word(): String? {
                b.setLength(0)
                if (c != '"'.code) {
                    while (c != ','.code && c != '}'.code && c != '\n'.code && c >= 0) { b.append(c.toChar()); c = r.read() }
                    return b.toString().trim().takeIf { it != "null" }
                }
                while (true) {
                    c = r.read()
                    when (c) {
                        '"'.code -> { c = r.read(); return b.toString() }
                        '\\'.code -> when (val e = r.read().toChar()) {
                            'n', 'r', 't', 'b', 'f' -> b.append(' ')
                            'u' -> b.append(String(CharArray(4) { r.read().toChar() }).toInt(16).toChar())
                            else -> b.append(e)
                        }
                        -1 -> error("Cut off")
                        else -> b.append(c.toChar())
                    }
                }
            }
            skip()
            check(c == '['.code) { "Not a list" }
            c = r.read()
            while (true) {
                skip()
                if (c == ']'.code) return
                check(c == '{'.code) { "Cut off" }
                c = r.read()
                val row = HashMap<String, String>()
                while (true) {
                    skip()
                    if (c == '}'.code) break
                    val name = word() ?: error("Cut off")
                    skip()
                    word()?.let { row[name] = it }
                    check(c >= 0) { "Cut off" }
                }
                c = r.read()
                each(row)
            }
        }
    }
}
