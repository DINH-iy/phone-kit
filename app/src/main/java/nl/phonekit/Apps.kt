package nl.phonekit

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.util.LruCache
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** An app that can be started. [key] is what gets saved, in folders, on pages and in the side panel. */
data class App(val component: ComponentName, val user: UserHandle, val label: String) {
    val key: String get() = component.flattenToShortString()
}

/** The apps on this phone, sorted by name. */
object Apps {
    fun all(c: Context): List<App> = c.getSystemService(LauncherApps::class.java)
        .getActivityList(null, Process.myUserHandle())
        .map { App(it.componentName, it.user, it.label.toString()) }
        .sortedBy { it.label.lowercase() }

    /** [from] is where the icon is on the screen, so the app can grow out of it. */
    fun start(c: Context, app: App, from: Rect? = null) {
        c.getSystemService(LauncherApps::class.java).startMainActivity(app.component, app.user, from, null)
        AppUse.started(c, app)
        ConnectWatcher.yours(app)
    }
}

/**
 * The one place where app icons come from, tile included. Every screen asks here, so a changed icon
 * changes everywhere.
 */
object AppIcons {
    /** Slow: call it away from the main thread and keep the result. [small] is for the icons on a closed folder. */
    fun draw(c: Context, app: App, size: Int, kit: Kit, small: Boolean = false): Bitmap {
        watch(c)
        val before = updates.get()
        val key = "${app.key} $size $small ${kit.dark} ${kit.tile} ${kit.icon} ${IconChoices.saved(c, app)}"
        kept[key]?.let { return it }
        val made = make(c, app, IconPainter(size, small), kit)
        // An app that was updated in the meantime is drawn again next time.
        if (before == updates.get()) kept.put(key, made)
        return made
    }

    private fun make(c: Context, app: App, painter: IconPainter, kit: Kit): Bitmap {
        when (val choice = IconChoices.of(c, app)) {
            is IconChoice.Drawn -> return painter.sketch(choice.sketch, choice.hue.tile(kit), choice.hue.ink(kit))
            is IconChoice.Picture -> BitmapFactory.decodeFile(IconChoices.picture(c, choice).path)
                ?.let { return painter.imported(it, if (choice.pack == null) kit.tile else Color.TRANSPARENT) }
            is IconChoice.Galaxy -> return painter.galaxy(choice.icon, kit.dark)
            IconChoice.Theme -> runCatching { return painter.theme(picture(c, app)!!, kit, suit(c, app)) }
            null -> {}
        }
        // An app with a broken icon still gets one: Android's own picture for apps without an icon.
        return runCatching { painter.plain(picture(c, app)!!) }.getOrElse { painter.plain(c.packageManager.defaultActivityIcon) }
    }

    /** The Phone Kit drawing that fits this app, if there is one. */
    fun suit(c: Context, app: App): Sketch? =
        Sketches.suit(app, runCatching { c.packageManager.getApplicationInfo(app.component.packageName, 0).category }.getOrDefault(-1))

    /** The app's own icon. Null when the app is gone. */
    fun picture(c: Context, app: App): Drawable? =
        runCatching { c.packageManager.getActivityIcon(app.component) }.getOrNull()?.mutate()
            // Apps that Android has archived are only known here.
            ?: c.getSystemService(LauncherApps::class.java).getActivityList(app.component.packageName, app.user)
                .find { it.componentName == app.component }?.getIcon(0)?.mutate()

    /** Goes up by one whenever an icon was changed, so screens know their kept icons are old. */
    fun version(c: Context): Int = IconChoices.version(c)

    private val kept = object : LruCache<String, Bitmap>(24 shl 20) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val updates = AtomicInteger()
    private val watching = AtomicBoolean()

    /** An app that is updated may have a new icon. Android tells us, so there's nothing to keep checking. */
    private fun watch(c: Context) {
        if (watching.getAndSet(true)) return
        val app = c.applicationContext
        app.getSystemService(LauncherApps::class.java).registerCallback(object : LauncherApps.Callback() {
            override fun onPackageAdded(name: String, user: UserHandle) = new(name)
            override fun onPackageChanged(name: String, user: UserHandle) = new(name)
            override fun onPackageRemoved(name: String, user: UserHandle) = new(name)
            override fun onPackagesAvailable(names: Array<String>, user: UserHandle, replacing: Boolean) = new(*names)
            override fun onPackagesUnavailable(names: Array<String>, user: UserHandle, replacing: Boolean) {}

            private fun new(vararg names: String) {
                updates.incrementAndGet()
                kept.snapshot().keys.filter { it.substringBefore('/') in names }.forEach(kept::remove)
                IconChoices.changed(app)
            }
        }, Handler(Looper.getMainLooper()))
    }
}
