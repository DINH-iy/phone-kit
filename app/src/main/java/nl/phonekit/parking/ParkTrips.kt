package nl.phonekit

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.LocalDateTime
import org.json.JSONArray
import org.json.JSONObject

/**
 * A place to park that you want to look at again: where, for what, when, and what it cost when you saved it. Or a [whole]
 * trip with all its options. Opening it asks for the prices again. It stays on the phone.
 */
data class ParkTrip(
    /** What the list shows. */ val title: String,
    /** Where you were going and what that is called. Null when it was only a place on the map. */ val to: ParkPlace?,
    val sort: ParkSort, val zone: String?, val name: String, val at: ParkSpot,
    /** A place of your own that you compared with. */ val own: Boolean,
    /** The car moves halfway. */ val move: Boolean,
    /** Null is now, whenever that is. */ val come: LocalDateTime?, val stay: Int, /** You chose when to leave, and not how long you stay. */ val until: Boolean,
    val people: Int, val cents: Int?, val saved: LocalDateTime, /** It was an estimate. */ val rough: Boolean,
    /** Not one place but all of them. Then [cents] is the cheapest, and [name] and [at] are the place of your own, if there was one. */ val whole: Boolean = false,
) {
    /** It is about this place. Streets without a zone only have a point on the map, and that can be a bit off. */
    fun fits(c: ParkChoice) = !whole && c.move == null && c.sort == sort && when {
        sort == ParkSort.RIDE -> c.name == name
        zone != null -> c.zone?.id == zone
        else -> c.at.far(at) < 90
    }

    /** The same trip, whatever it costs now. */
    fun same(o: ParkTrip) = whole == o.whole && to?.at == o.to?.at && sort == o.sort && zone == o.zone && name == o.name && move == o.move && come == o.come && stay == o.stay && people == o.people && at.far(o.at) < 90

    /** When you would go there now: later as planned, or else on the same day of the week. */
    fun next(now: LocalDateTime): LocalDateTime? {
        var t = come ?: return null
        while (!t.isAfter(now)) t = t.plusWeeks(1)
        return t
    }

    fun json(): JSONObject = JSONObject().put("title", title).put("sort", sort.name).put("zone", zone).put("name", name).put("lat", at.lat).put("lon", at.lon)
        .put("own", own).put("move", move).put("come", come?.toString()).put("stay", stay).put("until", until).put("people", people).put("cents", cents).put("saved", saved.toString()).put("rough", rough).put("whole", whole)
        .apply { to?.let { put("to", JSONObject().put("name", it.full).put("lat", it.at.lat).put("lon", it.at.lon)) } }

    companion object {
        fun of(j: JSONObject): ParkTrip {
            fun text(name: String) = if (j.isNull(name)) null else j.getString(name)
            return ParkTrip(
                j.getString("title"), j.optJSONObject("to")?.run { ParkPlace(getString("name"), ParkSpot(getDouble("lat"), getDouble("lon"))) },
                ParkSort.valueOf(j.getString("sort")), text("zone"), j.getString("name"), ParkSpot(j.getDouble("lat"), j.getDouble("lon")), j.getBoolean("own"), j.getBoolean("move"),
                text("come")?.let(LocalDateTime::parse), j.getInt("stay"), j.getBoolean("until"), j.getInt("people"), if (j.isNull("cents")) null else j.getInt("cents"), LocalDateTime.parse(j.getString("saved")),
                // The first ones that were saved don't say it.
                j.optBoolean("rough", true), j.optBoolean("whole"),
            )
        }

        fun load(c: Context): List<ParkTrip> = runCatching {
            val a = JSONArray(ParkBox.prefs(c).getString("trips", "[]"))
            List(a.length()) { runCatching { of(a.getJSONObject(it)) }.getOrNull() }.filterNotNull()
        }.getOrDefault(emptyList())

        fun save(c: Context, all: List<ParkTrip>) = ParkBox.prefs(c).edit().putString("trips", JSONArray().apply { all.forEach { put(it.json()) } }.toString()).apply()
    }
}

/** Keeps what is on the screen, or lets go of it. */
@Composable
fun SaveTrip(v: ParkView, trip: ParkTrip) {
    val old = v.trips.find { it.same(trip) }
    IconButton({ if (old != null) v.drop(old) else v.save(trip) }, Modifier.semantics { contentDescription = if (old != null) say("Saved. Remove") else if (trip.whole) say("Save trip with all options") else say("Save trip") }) {
        ParkMark(ParkMarks.SAVE, 24, if (old != null) MaterialTheme.colorScheme.primary else LocalContentColor.current, old != null)
    }
}

/** What you saved, the newest first. The older ones are behind a button. */
@Composable
fun Trips(v: ParkView) {
    val clock24 = DateFormat.is24HourFormat(LocalContext.current)
    val scheme = MaterialTheme.colorScheme
    var gone by remember { mutableStateOf<ParkTrip?>(null) }
    var open by rememberSaveable { mutableStateOf(false) }
    if (v.trips.isEmpty() && gone == null) return
    val shown = if (open) v.trips else v.trips.take(3)
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp)) {
        Txt(say("Saved"), 14f, 600, Modifier.padding(start = 8.dp, bottom = 6.dp).semantics { heading() }, color = scheme.primary)
        shown.forEachIndexed { i, t ->
            Surface({ v.open(t) }, Modifier.fillMaxWidth(), shape = piece(i, shown.size), color = scheme.surfaceContainerHigh) {
                Row(Modifier.heightIn(min = 72.dp).padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                        Txt(t.title, 16f, 600, lines = 1)
                        if (t.whole) Txt(say("All options"), 13.5f, 500, lines = 1, color = scheme.primary) else t.to?.let { Txt(say("To {place}", it.name), 13.5f, 400, quiet = true, lines = 1) }
                        // The price was for this time.
                        val at = t.come ?: t.saved
                        Txt("${day(at.toLocalDate())} ${at.exact(clock24)} · ${lasts(t.stay)}" + if (t.people > 1) " · " + say("{n} people", t.people) else "", 13.5f, 400, quiet = true, lines = 1)
                    }
                    if (t.whole && t.cents != null) Txt(say("from"), 13.5f, 400, quiet = true)
                    Txt(price(t.cents, t.rough), 17f, 600)
                    MarkButton(Marks.CLOSE, say("Remove {name}", t.title)) { gone = t; v.drop(t) }
                }
            }
        }
        gone?.let { t -> TextButton({ v.save(t); gone = null }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Txt(say("Undo"), 15f, 500) } }
        if (!open && v.trips.size > 3) ParkButton(say("{n} more", v.trips.size - 3), Modifier.fillMaxWidth().padding(top = 6.dp)) { open = true }
    }
}
