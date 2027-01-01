package nl.phonekit

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

data class DeskPage(val id: String)

/** [apps] are app keys, in order. [colour] is null while it follows the setting for all folders. */
data class Folder(val id: String, val name: String, val apps: List<String>, val colour: Int? = null)

private const val HIDDEN = "/hidden"

/**
 * Something on the home screen and where it is. [what] is the key of an app, # and the id of a folder, @ and Android's
 * number of a widget, or an [Own] one of Phone Kit (a picture widget with / and the name of its file, and /hidden when it is blurred; the others with / and how solid you made the background, and / and how round the corners). [x] and [y] are its
 * left column and top row, [w] and [h] how many it covers.
 * The same app can be in more than one place, so each has its own [id].
 */
data class Item(val what: String, val page: String, val x: Int, val y: Int, val w: Int = 1, val h: Int = 1, val id: String = Desk.newId("i")) {
    val isApp get() = !isFolder && !isWidget && !isOwn
    val isFolder get() = what[0] == '#'
    val isWidget get() = what[0] == '@'
    val isOwn get() = what[0] == '!'
    val folder get() = what.drop(1)
    val widget get() = what.drop(1).toInt()
    val own get() = Own.entries.find { it.what == what.substringBefore('/') }
    val picture get() = if (own == Own.PICTURE) what.split('/').getOrElse(1) { "" } else null

    /** A picture that is blurred on the page, until you open it. */
    val hidden get() = own == Own.PICTURE && what.endsWith(HIDDEN)
    fun hide(on: Boolean) = copy(what = what.removeSuffix(HIDDEN) + if (on) HIDDEN else "")

    /** How solid you made the background of one of our widgets, in percent. Null is how it is by itself. */
    val solid get() = made(1)
    /** How round you made its corners, in dp. Null is how they are by themselves, [ROUND]. */
    val round get() = made(2)
    private fun made(part: Int) = if (own != Own.PICTURE && isOwn) what.split('/').getOrNull(part)?.toIntOrNull() else null
    fun look(solid: Int? = this.solid, round: Int? = this.round) =
        copy(what = what.substringBefore('/') + "/" + (solid ?: "") + if (round == null) "" else "/$round")

    fun touches(o: Item) = page == o.page && x < o.x + o.w && o.x < x + w && y < o.y + o.h && o.y < y + h
}

/**
 * Everything on the home screen. Things stay where you put them. [home] is the page that opens when you go home.
 * The dock is a page of its own, [DOCK], with one row.
 */
data class Desk(val pages: List<DeskPage>, val home: String, val items: List<Item>, val folders: List<Folder>) {
    val homeIndex get() = pages.indexOfFirst { it.id == home }.coerceAtLeast(0)

    fun folder(id: String) = folders.find { it.id == id }
    fun item(id: String) = items.find { it.id == id }
    fun on(page: String) = items.filter { it.page == page }

    /** Every app that is somewhere on the home screen. */
    fun placed(): Set<String> = folders.flatMapTo(HashSet()) { it.apps } + items.filter { it.isApp }.map { it.what }

    /** The rows of a page where things can be. */
    fun rows(page: String): IntRange = if (page == DOCK) 0..0 else 0 until ROWS

    /** How many rows this can have on its page. A picture can't fill the whole main page. */
    fun highest(i: Item) = if (i.own == Own.PICTURE && i.page == home) 3 else i.own?.rows?.last ?: ROWS

    /** No higher than it can be on its page. */
    fun fit(i: Item) = i.copy(h = i.h.coerceAtMost(highest(i)))

    /** Makes this the main page. */
    fun main(page: String) = copy(home = page).let { d -> d.copy(items = d.items.map(d::fit)) }

    /** True when the item is within its page. */
    fun inside(i: Item) = i.x >= 0 && i.x + i.w <= COLUMNS && rows(i.page).let { i.y in it && i.y + i.h - 1 in it } &&
        (i.page != DOCK || i.isApp || i.isFolder)

    fun isFree(i: Item) = inside(i) && items.none { it.id != i.id && it.touches(i) }

    /** The free place on this page that is nearest to where the item wants to be. Null when the page is full. */
    fun near(i: Item): Item? = rows(i.page).flatMap { y -> (0 until COLUMNS).map { x -> i.copy(x = x, y = y) } }
        .filter(::isFree).minByOrNull { abs(it.x - i.x) + abs(it.y - i.y) }

    /** Puts an item exactly there. What was there moves to the nearest free place on the same page. Null when that doesn't fit. */
    fun put(i: Item): Desk? {
        if (!inside(i)) return null
        val hit = items.filter { it.id != i.id && it.touches(i) }
        var d = copy(items = items.filter { it.id != i.id && it !in hit } + i)
        for (h in hit) d = d.copy(items = d.items + (d.near(h) ?: return null))
        return d
    }

    /** Puts something new on the first free place, starting at [page]. Makes a new page when everything is full. */
    fun add(i: Item): Desk {
        for (p in pages.drop(pages.indexOfFirst { it.id == i.page }.coerceAtLeast(0))) near(i.copy(page = p.id, x = 0, y = 0))?.let { return put(it)!! }
        val new = DeskPage(newId("p"))
        return copy(pages = pages + new).put(i.copy(page = new.id, x = 0, y = 0))!!
    }

    /** Takes something off the home screen. A folder goes with everything in it. */
    fun remove(i: Item) = copy(items = items.filter { it.id != i.id }, folders = folders.filter { "#" + it.id != i.what })

    /** An app in [folder] goes. A folder without apps goes away too. */
    fun outOf(folder: String, app: String): Desk {
        val now = folders.mapNotNull { f -> if (f.id != folder) f else f.copy(apps = f.apps - app).takeIf { it.apps.isNotEmpty() } }
        return copy(folders = now, items = items.filter { !it.isFolder || now.any { f -> f.id == it.folder } })
    }

    /** Takes an app off the home screen, wherever it is. */
    fun without(app: String) = folders.filter { app in it.apps }.fold(this) { d, f -> d.outOf(f.id, app) }
        .let { d -> d.copy(items = d.items.filter { it.what != app }) }

    fun intoFolder(app: String, folder: String) =
        copy(folders = folders.map { if (it.id == folder && app !in it.apps) it.copy(apps = it.apps + app) else it })

    /** Makes a folder out of two apps, on the place of the second one. */
    fun join(i: Item, onto: Item, name: String): Desk {
        val f = Folder(newId("f"), name, listOf(onto.what, i.what).distinct())
        return copy(items = items.filter { it.id != i.id && it.id != onto.id } + onto.copy(what = "#" + f.id, id = newId("i")), folders = folders + f)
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
        private val counter = AtomicInteger()
        fun newId(start: String) = start + System.currentTimeMillis().toString(36) + counter.incrementAndGet().toString(36)
    }
}

/** Keeps the [Desk] in one small file. A half-written file can't happen: the old one stays until the new one is complete. */
object DeskFile {
    private val writer = Executors.newSingleThreadExecutor()

    private fun file(c: Context) = AtomicFile(File(c.filesDir, "home.json"))

    fun load(c: Context): Desk? = runCatching { read(JSONObject(String(file(c).readFully()))) }.onFailure {
        // The home screen starts afresh then. What was there is kept, just in case.
        runCatching { File(c.filesDir, "home.json").copyTo(File(c.filesDir, "home-old.json")) }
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
        .put("pages", JSONArray(d.pages.map { JSONObject().put("id", it.id) }))
        .put("home", d.home)
        .put("items", JSONArray(d.items.map {
            JSONObject().put("what", it.what).put("page", it.page).put("x", it.x).put("y", it.y).put("w", it.w).put("h", it.h)
        }))
        .put("folders", JSONArray(d.folders.map {
            JSONObject().put("id", it.id).put("name", it.name).put("apps", JSONArray(it.apps)).put("colour", it.colour)
        }))

    private fun read(j: JSONObject) = Desk(
        pages = j.getJSONArray("pages").objects().map { DeskPage(it.getString("id")) },
        home = j.getString("home"),
        items = j.getJSONArray("items").objects().map {
            Item(it.getString("what"), it.getString("page"), it.getInt("x"), it.getInt("y"), it.getInt("w"), it.getInt("h"))
        } + j.getJSONArray("pages").objects().mapNotNull {
            // In the first versions these were not widgets yet, but a fixed part of two special pages.
            when (it.optString("kind")) {
                "LEFT" -> Own.FORECAST.item(it.getString("id"))
                "MAIN" -> Own.SEARCH.item(it.getString("id"))
                else -> null
            }
        },
        folders = j.getJSONArray("folders").objects().map {
            Folder(it.getString("id"), it.getString("name"), it.getJSONArray("apps").strings(), if (it.has("colour")) it.getInt("colour") else null)
        },
    )

    private fun JSONArray.strings() = List(length()) { getString(it) }
    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
}
