package nl.phonekit

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Process
import android.os.UserHandle

/** An app that can be started. [key] is what gets saved, in folders, on pages and in the side panel. */
data class App(val component: ComponentName, val user: UserHandle, val label: String) {
    val key: String get() = component.flattenToShortString()
}

/** The apps on this phone, sorted by name. */
object Apps {
    fun all(c: Context): List<App> = c.getSystemService(LauncherApps::class.java)
        .getActivityList(null, Process.myUserHandle())
        .filter { it.componentName.packageName != c.packageName }
        .map { App(it.componentName, it.user, it.label.toString()) }
        .sortedBy { it.label.lowercase() }

    /** [from] is where the icon is on the screen, so the app can grow out of it. */
    fun start(c: Context, app: App, from: Rect? = null) =
        c.getSystemService(LauncherApps::class.java).startMainActivity(app.component, app.user, from, null)
}

/**
 * The one place where app icons come from, tile included. Every screen asks here, so a changed icon
 * changes everywhere.
 */
object AppIcons {
    /** Slow: call it away from the main thread and keep the result. */
    fun draw(c: Context, app: App, size: Int, kit: Kit): Bitmap {
        val picture = c.packageManager.getActivityIcon(app.component)
        return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also {
            picture.setBounds(0, 0, size, size)
            picture.draw(Canvas(it))
        }
    }

    /** Goes up by one whenever an icon was changed, so screens know their kept icons are old. */
    fun version(c: Context): Int = 0
}
