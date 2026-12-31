package nl.phonekit

import android.content.Context
import android.content.pm.ApplicationInfo

/**
 * Icons as on the user's Galaxy S22, in their own colours, on a 100 x 100 grid. The tile goes from [top] to [bottom].
 * The names are what gets saved. [packages] are the apps they are meant for, best one first.
 */
enum class GalaxyIcon(val label: String, private val packages: String, val top: Long, val bottom: Long, vararg val parts: Part) {
    CAMERA("Camera", "camera", 0xFFE71F53, 0xFFDE0358,
        Part("M29 26.2h42a9.6 9.6 0 0 1 9.6 9.6v28.4a9.6 9.6 0 0 1-9.6 9.6h-42a9.6 9.6 0 0 1-9.6-9.6v-28.4a9.6 9.6 0 0 1 9.6-9.6z", 0xFFFFFFFF),
        Part("M37.6 50.1a12.4 12.4 0 1 0 24.8 0a12.4 12.4 0 1 0-24.8 0z", 0xFFD00152),
        Part("M63.7 37.6a5.6 5.6 0 1 0 11.2 0a5.6 5.6 0 1 0-11.2 0z", 0xFFF11F4E)),
    PHONE("Phone", "dialer phone", 0xFF07AE62, 0xFF01A16B,
        Part("M59.9 18.8a4.2 4.2 0 0 1 4.2 4.2v10.5a4.2 4.2 0 0 1-4.2 4.2h-9.5a4.8 4.8 0 0 0-4.8 4.8v15.2a4.8 4.8 0 0 0 4.8 4.8h9.5a4.2 4.2 0 0 1 4.2 4.2v10.5a4.2 4.2 0 0 1-4.2 4.2h-2.2C42 81.4 33.1 72.4 33.1 57.4v-14.6C33.1 27.8 42 18.8 57.7 18.8z", 0xFFFFFFFF)),
    FILES("My Files", "files myfiles filemanager documentsui", 0xFFFFD311, 0xFFF0A803,
        Part("M16.7 35.1v-6.5a5.2 5.2 0 0 1 5.2-5.2h22a5 5 0 0 1 3.2 1.1l2 1.7a5 5 0 0 0 3.2 1.1h25.9a5.2 5.2 0 0 1 5.2 5.2v2.6z", 0x94FFFFFF),
        Part("M16.7 35.1h66.7v36.8a5.2 5.2 0 0 1-5.2 5.2h-56.3a5.2 5.2 0 0 1-5.2-5.2z", 0xFFFFFFFF)),
    CHROME("Chrome", "chrome", 0xFFFFFFFF, 0xFFFFFFFF,
        Part("M50 31.55H81.96A36.9 36.9 0 0 0 18.04 31.55L34.02 59.22A18.45 18.45 0 0 1 50 31.55z", 0xFFD93025, 0xFFEA4335, 18f, 36f, 82f, 36f),
        Part("M65.98 59.22L50 86.9A36.9 36.9 0 0 0 81.96 31.55H50A18.45 18.45 0 0 1 65.98 59.22z", 0xFFFCC934, 0xFFFBBC04, 45f, 86.4f, 76.9f, 31f),
        Part("M34.02 59.22L18.04 31.55A36.9 36.9 0 0 0 50 86.9L65.98 59.22A18.45 18.45 0 0 1 34.02 59.22z", 0xFF1E8E3E, 0xFF34A853, 54f, 84.6f, 22f, 29.2f),
        Part("M31.55 50a18.45 18.45 0 1 0 36.9 0a18.45 18.45 0 1 0-36.9 0z", 0xFFFFFFFF),
        Part("M35.4 50a14.6 14.6 0 1 0 29.2 0a14.6 14.6 0 1 0-29.2 0z", 0xFF1A73E8)),
    CLOCK("Clock", "deskclock clock clockpackage", 0xFF5C58D6, 0xFF3A43C8,
        Part("M17.2 50a32.8 32.8 0 1 0 65.6 0a32.8 32.8 0 1 0-65.6 0z", 0xFFFFFFFF),
        Part("M30.7 43.4L50 49.7L43.5 64.4", 0xFF493EAD, line = 6.1f));

    /** [d] in one [color], or going to a second one between two points. With a [line] it isn't filled. */
    class Part(
        val d: String, val color: Long, val to: Long = color,
        val x1: Float = 0f, val y1: Float = 0f, val x2: Float = 0f, val y2: Float = 0f, val line: Float = 0f,
    )

    companion object {
        /** The round-square tile of a Galaxy. */
        const val TILE = "M50 0C86 0 100 14 100 50C100 86 86 100 50 100C14 100 0 86 0 50C0 14 14 0 50 0z"

        /** The app on this phone for every icon. Only apps that came with the phone, so a photo app never gets the camera. Slow. */
        fun apps(c: Context): Map<GalaxyIcon, App> {
            val all = Apps.all(c).filter { a ->
                runCatching { c.packageManager.getApplicationInfo(a.component.packageName, 0).flags and ApplicationInfo.FLAG_SYSTEM != 0 }.getOrDefault(false)
            }.map { it to it.component.packageName.lowercase().split('.') }
            return entries.mapNotNull { icon ->
                icon.packages.split(' ').firstNotNullOfOrNull { word ->
                    all.find { (_, parts) -> word in parts } ?: all.find { (_, parts) -> word in parts.last() }
                }?.let { icon to it.first }
            }.toMap()
        }
    }
}
