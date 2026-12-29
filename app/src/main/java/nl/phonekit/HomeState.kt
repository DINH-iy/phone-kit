package nl.phonekit

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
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

    /** Apps with a place that Android doesn't offer right now, for example because they are switched off. */
    var away by mutableStateOf(emptySet<String>())
        private set

    /** The small icons in a closed folder, by folder. */
    private val minis = mutableStateMapOf<String, Kept>()

    private val scope: CoroutineScope = MainScope()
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
        drawIcons()
    }

    fun minis(folder: String): Kept? = minis[folder]

    /** The apps among these items, without folders and empty places. */
    fun near(items: List<String>): List<App> = items.mapNotNull { apps[it]?.app }

    /** Call when the home screen comes back. Does nothing when no colour, size or icon changed. */
    fun check() {
        kit = Kit(c)
        drawIcons()
    }

    // ---- Apps ----

    private fun loadApps() {
        loading?.cancel()
        loading = scope.launch {
            val found = withContext(Dispatchers.IO) { Apps.all(c) }
            val old = apps
            apps = found.associate { a -> a.key to (old[a.key]?.takeIf { it.app == a } ?: HomeApp(a)) }
            val now = desk ?: withContext(Dispatchers.IO) { FirstFill(c, found).make() }
            val fresh = withContext(Dispatchers.IO) { match(now, found) }
            away = fresh.placed() - apps.keys
            if (fresh != desk) change(fresh) else drawIcons()
        }
    }

    /** Makes the pages fit the apps that are installed now: new ones go at the end, gone ones go away. */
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
        fun now(key: String) = if (key in swap) swap[key] else key
        val free = d.placed().mapNotNull(::now).toSet().let { kept -> FirstFill(c, found.filter { it.key !in kept }) }
        val dock = d.dock.mapIndexed { i, key -> now(key)?.ifEmpty { null } ?: free.dock(i)?.key.orEmpty() }
        val top = d.top?.let(::now) ?: free.music()?.key
        return d.copy(
            items = d.items.mapNotNull(::now),
            folders = d.folders.map { f -> f.copy(apps = f.apps.mapNotNull(::now)) },
            dock = dock,
            top = top,
        ).tidy().let { it.copy(items = it.items + new.map { a -> a.key }.filter { k -> k !in dock && k != top }) }.roomy()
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
        val visible = d.spots(away).orEmpty().filter { it.page == d.home }.map { it.item }
        val todo = (visible + d.dock + d.top + d.folders.map { "#" + it.id } + d.items + apps.keys).distinct().mapNotNull { item ->
            if (item?.startsWith("#") == true) {
                val inside = d.folder(item.drop(1))?.apps.orEmpty().mapNotNull { apps[it]?.app }.take(GRID * GRID)
                Todo(minis.getOrPut(item.drop(1)) { Kept() }, look + inside) { drawMinis(inside, size) }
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

    private fun drawMinis(inside: List<App>, size: Int): Bitmap? {
        if (inside.isEmpty()) return null
        val dp = c.resources.displayMetrics.density
        val mini = (MINI * dp).roundToInt()
        val step = (MINI + GAP) * dp
        val all = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(all)
        inside.forEachIndexed { i, a ->
            val picture = runCatching { AppIcons.draw(c, a, mini, kit) }.getOrNull() ?: return@forEachIndexed
            canvas.drawBitmap(picture, 7 * dp + i % GRID * step, 7 * dp + i / GRID * step, null)
        }
        return all.fast()
    }

    companion object {
        /** App icons and small folders, in dp. */
        const val ICON = 57f
        private const val GRID = 3
        private const val MINI = 12f
        private const val GAP = 3.5f
        private const val BATCH = 16

        @SuppressLint("StaticFieldLeak") // It only holds the application, which lives as long as this.
        private var made: HomeState? = null
        fun get(c: Context) = made ?: HomeState(c.applicationContext).also { made = it }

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
