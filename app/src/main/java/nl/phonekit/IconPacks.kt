package nl.phonekit

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** An installed icon pack of the usual kind, for ADW, Nova and most other home screens. */
class IconPack(val id: String, val label: String, private val res: Resources) {
    /** Every drawing in the pack. */
    var names = emptyList<String>()
        private set
    private val byApp = HashMap<String, String>()
    private val backs = ArrayList<String>()
    private var mask: String? = null
    private var upon: String? = null
    private var scale = 1f

    /** The drawing this pack has for an app: for this exact icon, or else for another icon of the same app. */
    fun nameFor(app: App): String? = byApp[app.key] ?: byApp[app.component.packageName]

    /** Many packs can put an app they don't know in their own style. */
    val dresses get() = backs.isNotEmpty() || mask != null || upon != null

    private fun id(name: String) = res.getIdentifier(name, "drawable", id)

    /** Slow. A pack that is broken halfway gives what could be read; a huge one stops at [MOST] lines. */
    fun read() {
        val all = LinkedHashSet<String>()
        runCatching {
            open("appfilter") { tag, get ->
                when (tag) {
                    "item" -> get("drawable")?.let { name ->
                        all += name
                        val app = ComponentName.unflattenFromString(
                            get("component").orEmpty().trim().removePrefix("ComponentInfo{").removeSuffix("}"))
                        if (app != null) {
                            byApp.putIfAbsent(app.flattenToShortString(), name)
                            byApp.putIfAbsent(app.packageName, name)
                        }
                    }
                    "iconback" -> for (i in 1..20) backs += get("img$i") ?: get("img").takeIf { i == 1 } ?: break
                    "iconmask" -> mask = get("img1") ?: get("img")
                    "iconupon" -> upon = get("img1") ?: get("img")
                    "scale" -> scale = get("factor")?.toFloatOrNull()?.takeIf { it in .1f..2f } ?: 1f
                }
            }
        }
        runCatching { open("drawable") { tag, get -> if (tag == "item") get("drawable")?.let { all += it } } }
        // Packs often list drawings they don't have.
        names = all.filter { id(it) != 0 }
        val real = names.toHashSet()
        byApp.values.removeAll { it !in real }
        backs.removeAll { id(it) == 0 }
    }

    private fun open(file: String, each: (tag: String, get: (String) -> String?) -> Unit) {
        fun read(xml: XmlPullParser) {
            var lines = 0
            while (lines < MOST) when (xml.next()) {
                XmlPullParser.END_DOCUMENT -> return
                XmlPullParser.START_TAG -> { lines++; each(xml.name) { xml.getAttributeValue(null, it) } }
            }
        }
        val built = res.getIdentifier(file, "xml", id)
        if (built != 0) return res.getXml(built).use { read(it) }
        val raw = res.getIdentifier(file, "raw", id)
        (if (raw != 0) res.openRawResource(raw) else res.assets.open("$file.xml")).use { s ->
            read(Xml.newPullParser().apply { setInput(s, null) })
        }
    }

    /** Slow. The picture in its own colours, or null when it can't be read. */
    fun picture(name: String, size: Int): Bitmap? = runCatching {
        val id = id(name)
        // Pictures are read at the size needed, however big they are. Other drawings are drawn at that size.
        runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(res, id)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val big = max(info.size.width, info.size.height)
                if (big > size) d.setTargetSize(max(1, info.size.width * size / big), max(1, info.size.height * size / big))
            }
        }.getOrElse { IconPainter(size, 0f).plain(res.getDrawable(id, null)) }
    }.getOrNull()

    /** The app's own icon on the background of the pack, for apps that are not in it. */
    fun dressed(c: Context, app: App, size: Int): Bitmap? = runCatching {
        val made = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(made)
        val all = Rect(0, 0, size, size)
        val smooth = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        fun put(name: String?, paint: Paint = smooth) = name?.let { picture(it, size) }?.let { canvas.drawBitmap(it, null, all, paint) }

        // The same app always gets the same background.
        if (backs.isNotEmpty()) put(backs[abs(app.key.hashCode() % backs.size)])
        canvas.saveLayer(null, null)
        val icon = AppIcons.picture(c, app)!!
        val edge = (size * (1 - scale) / 2).toInt()
        icon.setBounds(edge, edge, size - edge, size - edge)
        icon.draw(canvas)
        put(mask, Paint(smooth).apply { blendMode = BlendMode.DST_OUT })
        canvas.restore()
        put(upon)
        made
    }.getOrNull()

    companion object {
        private const val MOST = 40_000

        /** How packs make themselves known. The same three are in the manifest, or Android would hide the packs. */
        private val signs = listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME", "com.gau.go.launcherex.theme")

        /** Slow. Without their drawings: call [read] for those. */
        fun all(c: Context): List<IconPack> = c.packageManager.let { pm ->
            signs.flatMap { pm.queryIntentActivities(Intent(it), PackageManager.ResolveInfoFlags.of(0)) }
                .map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }
                .mapNotNull { runCatching { IconPack(it.packageName, it.loadLabel(pm).toString(), pm.getResourcesForApplication(it)) }.getOrNull() }
                .sortedBy { it.label.lowercase() }
        }
    }
}
