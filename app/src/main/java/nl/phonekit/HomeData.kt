package nl.phonekit

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

/** [MAIN] is the page with the search field, [LEFT] the page with more weather. */
enum class Kind { LEFT, MAIN, OTHER }

data class DeskPage(val id: String, val kind: Kind)

/** [apps] are app keys, in order. [colour] is null while it follows the setting for all folders. */
data class Folder(val id: String, val name: String, val apps: List<String>, val colour: Int? = null)

/**
 * Something on the home screen and where it is. [what] is the key of an app, # and the id of a folder, @ and Android's
 * number of a widget, or [WEATHER]. [x] and [y] are its left column and top row, [w] and [h] how many it covers.
 */
data class Item(val what: String, val page: String, val x: Int, val y: Int, val w: Int = 1, val h: Int = 1) {
    val isApp get() = !isFolder && !isWidget && what != WEATHER
    val isFolder get() = what[0] == '#'
    val isWidget get() = what[0] == '@'
    val folder get() = what.drop(1)
    val widget get() = what.drop(1).toInt()

    fun covers(x: Int, y: Int) = x in this.x until this.x + w && y in this.y until this.y + h
    fun touches(o: Item) = page == o.page && x < o.x + o.w && o.x < x + w && y < o.y + o.h && o.y < y + h

    companion object {
        const val WEATHER = "!weather"
    }
}

/**
 * Everything on the home screen. Things stay where you put them. [home] is the page that opens when you go home.
 * The dock is a page of its own, [DOCK], with one row.
 */
data class Desk(val pages: List<DeskPage>, val home: String, val items: List<Item>, val folders: List<Folder>) {
    val homeIndex get() = pages.indexOfFirst { it.id == home }.coerceAtLeast(0)

    fun folder(id: String) = folders.find { it.id == id }
    fun item(what: String) = items.find { it.what == what }
    fun on(page: String) = items.filter { it.page == page }

    /** Every app that is somewhere on the home screen. */
    fun placed(): Set<String> = folders.flatMapTo(HashSet()) { it.apps } + items.filter { it.isApp }.map { it.what }

    /** The rows of a page where things can be. On the main page the search field has the first row. */
    fun rows(page: String): IntRange = when {
        page == DOCK -> 0..0
        else -> when (pages.find { it.id == page }?.kind) {
            Kind.MAIN -> 1 until ROWS
            Kind.OTHER -> 0 until ROWS
            else -> IntRange.EMPTY
        }
    }

    /** True when the item is within its page. */
    fun inside(i: Item) = i.x >= 0 && i.x + i.w <= COLUMNS && rows(i.page).let { i.y in it && i.y + i.h - 1 in it } &&
        (i.page != DOCK || i.w == 1 && !i.isWidget && i.what != Item.WEATHER)

    fun isFree(i: Item) = inside(i) && items.none { it.what != i.what && it.touches(i) }

    /** The free place on this page that is nearest to where the item wants to be. Null when the page is full. */
    fun near(i: Item): Item? = rows(i.page).flatMap { y -> (0 until COLUMNS).map { x -> i.copy(x = x, y = y) } }
        .filter(::isFree).minByOrNull { abs(it.x - i.x) + abs(it.y - i.y) }

    /**
     * Puts an item exactly there. What was there moves to the nearest free place on the same page. Null when that
     * doesn't fit. An app that was in a folder leaves it.
     */
    fun put(i: Item): Desk? {
        if (!inside(i)) return null
        val hit = items.filter { it.what != i.what && it.touches(i) }
        var d = copy(items = items.filter { it.what != i.what && it !in hit } + i)
        for (h in hit) d = d.copy(items = d.items + (d.near(h) ?: return null))
        return if (i.isApp) d.outOfFolders(i.what) else d
    }

    /** Puts something new on the first free place, starting at [page]. Makes a new page when everything is full. */
    fun add(what: String, w: Int, h: Int, page: String): Desk {
        val order = pages.filter { it.kind != Kind.LEFT }.let { all -> all.drop(all.indexOfFirst { it.id == page }.coerceAtLeast(0)) }
        for (p in order) near(Item(what, p.id, 0, 0, w, h))?.let { return put(it)!! }
        val new = DeskPage(newId("p"), Kind.OTHER)
        return copy(pages = pages + new).put(Item(what, new.id, 0, 0, w, h))!!
    }

    /** Takes something off the home screen. A folder goes with everything in it. */
    fun remove(what: String) = copy(items = items.filter { it.what != what }, folders = folders.filter { "#" + it.id != what }).outOfFolders(what)

    /** Puts an app in a folder and takes it away where it was. */
    fun intoFolder(app: String, folder: String) = outOfFolders(app, except = folder).let { d ->
        d.copy(
            items = d.items.filter { it.what != app },
            folders = d.folders.map { if (it.id == folder && app !in it.apps) it.copy(apps = it.apps + app) else it },
        )
    }

    /** Makes a folder out of two apps, on the place of the second one. */
    fun join(app: String, onto: Item, name: String): Desk {
        val f = Folder(newId("f"), name, listOf(onto.what, app))
        val d = outOfFolders(app)
        return d.copy(items = d.items.filter { it.what != app && it.what != onto.what } + onto.copy(what = "#" + f.id), folders = d.folders + f)
    }

    /** Folders without apps go away. */
    private fun outOfFolders(app: String, except: String? = null): Desk {
        val now = folders.map { if (it.id != except && app in it.apps) it.copy(apps = it.apps - app) else it }
        val empty = now.filter { it.apps.isEmpty() }.map { "#" + it.id }
        return copy(folders = now.filter { "#" + it.id !in empty }, items = items.filter { it.what !in empty })
    }

    /** Changes the key of every app. Apps without a new key go away. */
    fun rename(key: (String) -> String?): Desk {
        val gone = HashSet<String>()
        val items = items.mapNotNull { i -> if (!i.isApp) i else key(i.what)?.let { i.copy(what = it) } }
        val folders = folders.mapNotNull { f ->
            f.copy(apps = f.apps.mapNotNull(key)).takeIf { it.apps.isNotEmpty() }.also { if (it == null) gone += "#" + f.id }
        }
        return copy(items = items.filter { it.what !in gone }, folders = folders)
    }

    companion object {
        const val COLUMNS = 5
        const val ROWS = 5
        const val DOCK = "dock"
        fun newId(start: String) = start + System.nanoTime().toString(36)
    }
}

/** Keeps the [Desk] in one small file. A half-written file can't happen: the old one stays until the new one is complete. */
object DeskFile {
    private val writer = Executors.newSingleThreadExecutor()

    private fun file(c: Context) = AtomicFile(File(c.filesDir, "home.json"))

    fun load(c: Context): Desk? = runCatching {
        read(JSONObject(String(file(c).readFully())))
    }.getOrNull()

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
        .put("items", JSONArray(d.items.map {
            JSONObject().put("what", it.what).put("page", it.page).put("x", it.x).put("y", it.y).put("w", it.w).put("h", it.h)
        }))
        .put("folders", JSONArray(d.folders.map {
            JSONObject().put("id", it.id).put("name", it.name).put("apps", JSONArray(it.apps)).put("colour", it.colour)
        }))

    private fun read(j: JSONObject) = Desk(
        pages = j.getJSONArray("pages").objects().map { DeskPage(it.getString("id"), Kind.valueOf(it.getString("kind"))) },
        home = j.getString("home"),
        items = j.getJSONArray("items").objects().map {
            Item(it.getString("what"), it.getString("page"), it.getInt("x"), it.getInt("y"), it.getInt("w"), it.getInt("h"))
        },
        folders = j.getJSONArray("folders").objects().map {
            Folder(it.getString("id"), it.getString("name"), it.getJSONArray("apps").strings(), if (it.has("colour")) it.getInt("colour") else null)
        },
    )

    private fun JSONArray.strings() = List(length()) { getString(it) }
    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
}
