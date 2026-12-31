package nl.phonekit

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.text.TextUtils
import android.view.View
import android.widget.ImageView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.phonekit.EdgeStore.panelApps

/** An app with its icon and name. */
@SuppressLint("ViewConstructor")
class AppCell(c: Context, kit: Kit, private val icon: ImageView = ImageView(c)) : Cell(c, kit, 8f, 5f, icon, 57f) {
    var app: App? = null
        private set

    init {
        name.ellipsize = TextUtils.TruncateAt.END
    }

    fun show(app: App, picture: Bitmap?, chosen: Boolean? = null) {
        this.app = app
        icon.setImageBitmap(picture)
        show(app.key, app.label, chosen)
    }

    /** Where the icon is on the screen, so the app can grow out of it. */
    fun place() = Rect().also { r ->
        val box = RectF(0f, 0f, icon.width.toFloat(), icon.height.toFloat())
        Matrix().also(icon::transformMatrixToGlobal).mapRect(box)
        box.roundOut(r)
    }
}

/** The apps that were put in the panel. */
@SuppressLint("ViewConstructor")
class AppsPane(c: Context, private val kit: Kit, dots: Dots, private val open: (AppCell) -> Unit, change: () -> Unit) :
    CheckedPane<Pair<App, Bitmap>>(c, kit, dots, "Add or remove apps", change, PanelApps.kept(c, kit)) {
    override var keys: List<String>
        get() = context.panelApps.orEmpty()
        set(v) {
            context.panelApps = v
        }

    override fun load() = PanelApps.load(context, kit, px(57f))
    override fun key(item: Pair<App, Bitmap>) = item.first.key
    override fun cell(item: Pair<App, Bitmap>) = AppCell(context, kit).apply {
        show(item.first, item.second)
        button(item.first.label) { open(this) }
    }
}

/** The apps of the panel with their icons. These few pictures stay in memory, so the panel is never empty at first. */
object PanelApps {
    @Volatile private var last: Pair<Any, List<Pair<App, Bitmap>>>? = null

    private fun stamp(c: Context, kit: Kit) = listOf(AppIcons.version(c), kit.dark, kit.icon, c.resources.displayMetrics.densityDpi)

    fun kept(c: Context, kit: Kit) = last?.takeIf { it.first == stamp(c, kit) }?.second.orEmpty()

    /** Slow: not on the main thread. */
    @Synchronized
    fun load(c: Context, kit: Kit, size: Int): List<Pair<App, Bitmap>> {
        val installed = Apps.all(c)
        val keys = c.panelApps ?: first(c, installed).also { c.panelApps = it }
        val old = kept(c, kit).toMap()
        val now = keys.mapNotNull { k -> installed.find { it.key == k } }
            .mapNotNull { app -> (old[app] ?: picture(c, app, size, kit))?.let { app to it } }
        last = stamp(c, kit) to now
        return now
    }

    /** Null when the app was removed a moment ago. */
    fun picture(c: Context, app: App, size: Int, kit: Kit) = runCatching { AppIcons.draw(c, app, size, kit) }.getOrNull()

    /** To start with: the phone's own apps for maps, messages, music, photos and the calendar. */
    private fun first(c: Context, installed: List<App>) = listOf(
        Intent.CATEGORY_APP_MAPS, Intent.CATEGORY_APP_MESSAGING, Intent.CATEGORY_APP_MUSIC,
        Intent.CATEGORY_APP_GALLERY, Intent.CATEGORY_APP_CALENDAR,
    ).mapNotNull { kind ->
        val found = c.packageManager.resolveActivity(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, kind), 0)
        installed.find { it.component.packageName == found?.activityInfo?.packageName }?.key
    }.distinct()
}

/** All installed apps. */
@SuppressLint("ViewConstructor")
class ChooseApps(c: Context, private val kit: Kit, done: () -> Unit) : Chooser<App>(c, kit, c.panelApps.orEmpty(), App::key, done) {
    private val pictures = HashMap<App, Bitmap>()
    private var scope: CoroutineScope? = null

    override fun cell(item: App, old: View?, chosen: Boolean) =
        (old as? AppCell ?: AppCell(context, kit)).apply { show(item, pictures[item], chosen) }

    override fun save(chosen: List<String>, added: String?) {
        context.panelApps = chosen
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        scope = MainScope().apply {
            launch {
                all = withContext(Dispatchers.IO) { Apps.all(context) }
                // Icons come in rows, from the top down, so the first ones are there quickly.
                for (row in all.chunked(COLUMNS)) {
                    val made = withContext(Dispatchers.IO) { row.map { it to PanelApps.picture(context, it, px(57f), kit) } }
                    for ((app, picture) in made) if (picture != null) pictures[app] = picture
                    refresh()
                }
            }
        }
    }

    override fun onDetachedFromWindow() {
        scope?.cancel()
        super.onDetachedFromWindow()
    }
}
