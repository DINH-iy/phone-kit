package nl.phonekit

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

/** [MAIN] is the page with the search field and the weather, [LEFT] the page with more weather. */
enum class Kind { LEFT, MAIN, OTHER }

data class DeskPage(val id: String, val kind: Kind) {
    val rows get() = if (kind == Kind.MAIN) 3 else 5
}

/** [apps] are app keys, in order. */
data class Folder(val id: String, val name: String, val apps: List<String>)

/**
 * Everything on the home screen. An item is the key of an app, or # and the id of a folder. Items have no fixed
 * spot: they fill the pages in this order, and what doesn't fit moves to the next page.
 * [home] is the page that opens when you go home, [top] is the app next to the weather. The [dock] has five places;
 * an empty text is an empty place.
 */
data class Desk(
    val pages: List<DeskPage>,
    val home: String,
    val items: List<String>,
    val folders: List<Folder>,
    val top: String?,
    val dock: List<String>,
) {
    /** Where an item is: on which page, in which column and row. */
    data class Spot(val item: String, val page: String, val x: Int, val y: Int)

    val homeIndex get() = pages.indexOfFirst { it.id == home }.coerceAtLeast(0)

    fun folder(id: String) = folders.find { it.id == id }

    /** Every app that is somewhere on the home screen. */
    fun placed(): Set<String> =
        folders.flatMapTo(HashSet()) { it.apps } + items.filter { it[0] != '#' } + dock.filter { it.isNotEmpty() } + listOfNotNull(top)

    /** Null when not everything fits on the pages there are. [away] are apps that are switched off for now. */
    fun spots(away: Set<String> = emptySet()): List<Spot>? {
        val free = pages.filter { it.kind != Kind.LEFT }.sortedBy { it.kind }.flatMap { p ->
            (0 until p.rows * COLUMNS).map { Spot("", p.id, it % COLUMNS, it / COLUMNS) }
        }
        val shown = items.filter { it !in away }
        if (shown.size > free.size) return null
        return shown.mapIndexed { i, item -> free[i].copy(item = item) }
    }

    /** Adds pages at the end until everything fits. */
    fun roomy(): Desk {
        var d = this
        while (d.spots() == null) d = d.copy(pages = d.pages + DeskPage(newId("p"), Kind.OTHER))
        return d
    }

    /** Puts an app in a folder and takes it away where it was. In the dock and next to the weather it stays as well. */
    fun put(app: String, folder: String): Desk = copy(
        items = items - app,
        folders = folders.map {
            when {
                it.id == folder -> it.copy(apps = it.apps - app + app)
                app in it.apps -> it.copy(apps = it.apps - app)
                else -> it
            }
        },
    ).tidy()

    /** Folders without apps go away. */
    fun tidy(): Desk {
        val empty = folders.filter { it.apps.isEmpty() }.map { it.id }
        return if (empty.isEmpty()) this
        else copy(folders = folders.filter { it.id !in empty }, items = items.filter { it.drop(1) !in empty || it[0] != '#' })
    }

    companion object {
        const val COLUMNS = 5
        fun newId(start: String) = start + System.nanoTime().toString(36)
    }
}

/** Keeps the [Desk] in one small file. A half-written file can't happen: the old one stays until the new one is complete. */
object DeskFile {
    private val writer = Executors.newSingleThreadExecutor()

    private fun file(c: Context) = AtomicFile(File(c.filesDir, "home.json"))

    fun load(c: Context): Desk? = runCatching { read(JSONObject(String(file(c).readFully()))) }.getOrNull()

    fun save(c: Context, d: Desk) = writer.execute {
        val f = file(c)
        val out = f.startWrite()
        try {
            out.write(write(d).toString().toByteArray())
            f.finishWrite(out)
        } catch (e: java.io.IOException) {
            f.failWrite(out)
        }
    }

    private fun write(d: Desk) = JSONObject()
        .put("pages", JSONArray(d.pages.map { JSONObject().put("id", it.id).put("kind", it.kind.name) }))
        .put("home", d.home)
        .put("items", JSONArray(d.items))
        .put("folders", JSONArray(d.folders.map {
            JSONObject().put("id", it.id).put("name", it.name).put("apps", JSONArray(it.apps))
        }))
        .put("top", d.top)
        .put("dock", JSONArray(d.dock))

    private fun read(j: JSONObject) = Desk(
        pages = j.getJSONArray("pages").objects().map { DeskPage(it.getString("id"), Kind.valueOf(it.getString("kind"))) },
        home = j.getString("home"),
        items = j.getJSONArray("items").strings(),
        folders = j.getJSONArray("folders").objects().map {
            Folder(it.getString("id"), it.getString("name"), it.getJSONArray("apps").strings())
        },
        top = j.optString("top").ifEmpty { null },
        dock = j.getJSONArray("dock").strings(),
    )

    private fun JSONArray.strings() = List(length()) { getString(it) }
    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
}
