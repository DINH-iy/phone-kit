package nl.phonekit

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.MediaStore

/** How the home screen starts: search, the weather, and five apps in the dock. All the rest is up to you. */
object FirstFill {
    fun make(c: Context, apps: List<App>) = Desk(
        pages = listOf(DeskPage("left"), DeskPage("main")),
        home = "main",
        items = listOf(Own.FORECAST.item("left"), Own.SEARCH.item("main"), Own.WEATHER.item("main", y = 1)) + dock(c, apps).mapIndexed { i, a -> Item(a.key, Desk.DOCK, i, 0) },
        folders = emptyList(),
    )

    /** Camera, phone, files, browser and clock. Android knows which app it opens for most of these. */
    private fun dock(c: Context, apps: List<App>) = listOf(
        Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA) to "camera",
        Intent(Intent.ACTION_DIAL) to "dialer .phone",
        null to "nbu.files documentsui myfiles filemanager",
        Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE) to "android.chrome firefox browser",
        Intent(AlarmClock.ACTION_SHOW_ALARMS) to "deskclock clock",
    ).mapNotNull { (ask, words) ->
        val usual = ask?.let { c.packageManager.resolveActivity(it, 0)?.activityInfo?.packageName }
        apps.find { it.component.packageName == usual }
            ?: words.split(' ').firstNotNullOfOrNull { w -> apps.find { w in it.component.packageName.lowercase() } }
    }.distinct()
}
