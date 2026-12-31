package nl.phonekit

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A picture that is drawn away from the main thread and then kept. [look] is what it was drawn with. */
class Kept {
    var picture by mutableStateOf<ImageBitmap?>(null)
    var look: Any? = null
}

class HomeApp(val app: App) {
    val icon = Kept()
}

/**
 * What the home screen shows. There is one of these as long as Phone Kit runs, so the home screen has everything
 * ready in memory when it comes back. Nothing here runs by itself: Android calls when an app is installed,
 * changed or removed.
 */
class HomeState private constructor(private val c: Context) {
    /** Null until the pages were filled for the first time. */
    var desk by mutableStateOf(DeskFile.load(c))
        private set
    var apps by mutableStateOf(emptyMap<String, HomeApp>())
        private set

    /** The apps above the list of all apps. */
    var rows by mutableStateOf(AppUse.Rows())
        private set

    /** Puts this app in the row with your favourites, or takes it out. False when that row is full. */
    fun favour(key: String): Boolean {
        val old = rows.favourites
        if (key !in old && old.size >= Desk.COLUMNS) return false
        val new = if (key in old) old - key else old + key
        rows = AppUse.Rows(rows.recent - key, new)
        AppUse.choose(c, new)
        scope.launch { rank() }
        return true
    }

    /** What the pages would look like if you let go now of what you are moving. */
    var trial by mutableStateOf<Desk?>(null)
    val shown get() = trial ?: desk

    /** The small icons in a closed folder, by folder. */
    private val minis = mutableStateMapOf<String, Kept>()

    private val scope: CoroutineScope = MainScope()
    val pictures = HomePictures(c, scope)
    private val changes = Changes()
    private var loading: Job? = null
    private var drawing: Job? = null
    private var kit = Kit(c)

    init {
        c.getSystemService(LauncherApps::class.java).registerCallback(changes, Handler(Looper.getMainLooper()))
        loadApps()
    }

    fun change(d: Desk) {
        desk = d
        DeskFile.save(c, d)
        draw()
    }

    /** The apps with this in their name. The ones that start with it go first. */
    fun find(query: String): List<HomeApp> =
        if (query.isEmpty()) apps.values.toList()
        else apps.values.filter { query in it.app.label.lowercase() }.sortedBy { !it.app.label.lowercase().startsWith(query) }

    fun minis(folder: String): Kept? = minis[folder]

    /** Call when the home screen comes back. Only draws when a colour, size or icon changed. */
    fun check() {
        kit = Kit(c)
        draw()
        scope.launch { rank() }
    }

    private fun draw() {
        drawIcons()
        desk?.let(pictures::read)
    }

    /** Deletes what was kept for Undo. */
    fun tidy() {
        if (desk != null) pictures.tidy { desk?.items.orEmpty().mapNotNull { it.picture }.toSet() }
    }

    // ---- Apps ----

    private suspend fun rank() {
        val here = apps.values.map { it.app }
        if (here.isNotEmpty()) rows = withContext(Dispatchers.IO) { AppUse.rows(c, here, Desk.COLUMNS) }
    }

    private fun loadApps() {
        loading?.cancel()
        loading = scope.launch {
            val found = withContext(Dispatchers.IO) { Apps.all(c) }
            val old = apps
            apps = found.associate { a -> a.key to (old[a.key]?.takeIf { it.app == a } ?: HomeApp(a)) }
            val now = desk ?: withContext(Dispatchers.IO) { FirstFill.make(c, found) }
            val fresh = withContext(Dispatchers.IO) { match(now, found) }
            if (fresh != desk) change(fresh) else draw()
            rank()
        }
    }

    /**
     * Makes the pages fit the apps that are installed now. Gone ones go away. A new one only gets a place when you
     * give it one. An app that is switched off for now keeps its place.
     */
    private fun match(d: Desk, found: List<App>): Desk {
        val here = found.mapTo(HashSet()) { it.key }
        val new = found.filterTo(LinkedHashSet()) { it.key !in d.placed() }
        val swap = HashMap<String, String?>()
        for (key in d.placed() - here) {
            val pack = key.substringBefore('/')
            // An update can give an app another start screen. Then it is still the same app.
            val same = new.find { it.component.packageName == pack }
            if (same != null) new -= same
            if (same != null || !installed(pack)) swap[key] = same?.key
        }
        return if (swap.isEmpty()) d else d.rename { if (it in swap) swap[it] else it }
    }

    private fun installed(pack: String) = runCatching {
        c.getSystemService(LauncherApps::class.java).getApplicationInfo(pack, 0, Process.myUserHandle())
    }.getOrNull() != null

    private inner class Changes : LauncherApps.Callback() {
        override fun onPackageAdded(name: String, user: UserHandle) = changed(name, user)
        override fun onPackageChanged(name: String, user: UserHandle) = changed(name, user)
        override fun onPackageRemoved(name: String, user: UserHandle) = changed(name, user)
        override fun onPackagesAvailable(names: Array<out String>, user: UserHandle, replacing: Boolean) = loadApps()
        override fun onPackagesUnavailable(names: Array<out String>, user: UserHandle, replacing: Boolean) = loadApps()
        override fun onPackagesSuspended(names: Array<out String>, user: UserHandle) = Unit

        private fun changed(name: String, user: UserHandle) {
            if (user != Process.myUserHandle() || name == c.packageName) return
            // An update can bring a new icon.
            apps.values.filter { it.app.component.packageName == name }.forEach { it.icon.look = null }
            desk?.folders?.filter { f -> f.apps.any { it.startsWith("$name/") } }?.forEach { minis[it.id]?.look = null }
            loadApps()
        }
    }

    // ---- Icons ----

    private class Todo(val kept: Kept, val look: Any, val make: () -> Bitmap?)

    /** Draws whatever is not drawn yet or drawn with old colours. What you see first goes first. */
    private fun drawIcons() {
        drawing?.cancel()
        val d = desk ?: return
        val size = c.px(ICON)
        val look = listOf(AppIcons.version(c), size, kit.dark, kit.icon, kit.tile)
        val folders = FolderStore.load(c)
        val placed = d.items.sortedBy { it.page != d.home && it.page != Desk.DOCK }.map { it.what }
        val todo = (placed + apps.keys).distinct().mapNotNull { item ->
            if (item[0] == '#') {
                val inside = d.folder(item.drop(1))?.apps.orEmpty().mapNotNull { apps[it]?.app }.take(folders.grid * folders.grid)
                Todo(minis.getOrPut(item.drop(1)) { Kept() }, look + folders.grid + inside) { folders.draw(c, inside, size, kit)?.fast() }
            } else apps[item]?.let { a -> Todo(a.icon, look) { draw(a.app, size) } }
        }.filter { it.kept.look != it.look }
        if (todo.isEmpty()) return
        drawing = scope.launch {
            for (part in todo.chunked(BATCH)) {
                val done = coroutineScope { part.map { async(Dispatchers.Default) { it.make() } }.awaitAll() }
                part.forEachIndexed { i, t ->
                    t.kept.picture = done[i]?.asImageBitmap()
                    t.kept.look = t.look
                }
            }
        }
    }

    /** A picture in graphics memory, so nothing has to be copied when the home screen comes back. */
    private fun Bitmap.fast(): Bitmap = copy(Bitmap.Config.HARDWARE, false) ?: this

    private fun draw(a: App, size: Int) = runCatching { AppIcons.draw(c, a, size, kit).fast() }.getOrNull()

    companion object {
        /** App icons and small folders, in dp. */
        const val ICON = 57f
        private const val BATCH = 16

        @SuppressLint("StaticFieldLeak") // It only holds the application, which lives as long as this.
        private var made: HomeState? = null
        fun get(c: Context) = made ?: HomeState(c.applicationContext).also { made = it }

        /** Another screen changed something that is drawn here. Does it now, so it is ready before you are back. */
        fun changed() = made?.check()

        /** The home screen is switched off: nothing has to be kept or heard any more. */
        fun close() {
            made?.run {
                scope.cancel()
                c.getSystemService(LauncherApps::class.java).unregisterCallback(changes)
            }
            made = null
        }

        fun Context.px(dp: Float) = (dp * resources.displayMetrics.density).roundToInt()
    }
}
