package nl.phonekit

import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap

/** The things an app offers when you hold its icon, like "New message". Android only tells them to the home app. */
class Shortcut(val info: ShortcutInfo, val label: String, val picture: ImageBitmap?)

object Shortcuts {
    private const val MOST = 4

    /** Slow: call it away from the main thread. */
    fun of(c: Context, app: App): List<Shortcut> = runCatching {
        val apps = c.getSystemService(LauncherApps::class.java)
        val ask = LauncherApps.ShortcutQuery().setPackage(app.component.packageName).setActivity(app.component)
            .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC)
        apps.getShortcuts(ask, app.user).orEmpty().filter { it.isEnabled }
            .sortedWith(compareBy({ !it.isDeclaredInManifest }, { it.rank })).take(MOST)
            .map { s ->
                val size = (24 * c.resources.displayMetrics.density).toInt()
                val picture = runCatching { apps.getShortcutIconDrawable(s, 0)?.toBitmap(size, size, Bitmap.Config.ARGB_8888) }.getOrNull()
                Shortcut(s, (s.shortLabel ?: s.longLabel).toString(), picture?.asImageBitmap())
            }
    }.getOrDefault(emptyList())

    fun start(c: Context, s: Shortcut, from: Rect) {
        val at = android.graphics.Rect(from.left.toInt(), from.top.toInt(), from.right.toInt(), from.bottom.toInt())
        runCatching { c.getSystemService(LauncherApps::class.java).startShortcut(s.info, at, null) }
    }
}
