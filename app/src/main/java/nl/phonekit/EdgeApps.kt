package nl.phonekit

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.ScrollView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.phonekit.EdgeStore.panelApps

/** An app with its icon and name. */
@SuppressLint("ViewConstructor")
class AppCell(c: Context, private val kit: Kit) : Stack(c, 8f) {
    private val icon = ImageView(c)
    private val name = EdgeLabel(c, "", 13f, 17f, 500, kit.text)
    private val check = DrawingView(c, "M5 12.5l4.5 4.5L19 7.5", 16f, 2.6f, kit.onAccent).shape(kit.accent, 11f)
    var app: App? = null
        private set

    init {
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        name.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        val box = FrameLayout(c)
        box.addView(icon, FrameLayout.LayoutParams(px(57f), px(57f)))
        box.addView(check, FrameLayout.LayoutParams(px(22f), px(22f), android.view.Gravity.BOTTOM or android.view.Gravity.RIGHT))
        put(box)
        put(name, MATCH_PARENT)
        setPadding(px(4f), 0, px(4f), 0)
    }

    /** [chosen] is only for choosing apps: with a check, and TalkBack says it too. */
    fun show(app: App, picture: Bitmap?, chosen: Boolean? = null) {
        this.app = app
        icon.setImageBitmap(picture)
        name.text = app.label
        contentDescription = app.label
        stateDescription = chosen?.let { if (it) "In panel" else "Not in panel" }
        check.visibility = if (chosen == true) VISIBLE else GONE
    }

    // The grid replaces what button() does here.
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = Button::class.java.name
    }

    /** Where the icon is on the screen, so the app can grow out of it. */
    fun place() = Rect().also { r ->
        val at = IntArray(2).also(icon::getLocationOnScreen)
        r.set(at[0], at[1], at[0] + icon.width, at[1] + icon.height)
    }
}

/** The apps that were put in the panel, with a plus below them to change which ones. */
@SuppressLint("ViewConstructor")
class AppsPane(c: Context, private val kit: Kit, private val open: (AppCell) -> Unit, change: () -> Unit) : ScrollView(c) {
    private val list = Stack(c, 10f).apply { setPadding(0, px(20f), 0, px(20f)) }
    private val plus = DrawingView(c, "M12 4.5v15M4.5 12h15", 26f, 2f, kit.text).button("Add or remove apps", change)
    private var scope: CoroutineScope? = null

    init {
        isVerticalScrollBarEnabled = false
        addView(list)
        fill(PanelApps.kept(c, kit).ifEmpty { c.panelApps.orEmpty().map { null } })
    }

    /** Null is an app that is still being looked up: only its place is kept free, so the panel doesn't grow after opening. */
    private fun fill(apps: List<Pair<App, Bitmap>?>) {
        list.removeAllViews()
        for (a in apps) {
            val cell = AppCell(context, kit)
            if (a == null) cell.visibility = INVISIBLE else {
                cell.show(a.first, a.second)
                cell.button(a.first.label) { open(cell) }
            }
            list.put(cell, MATCH_PARENT)
        }
        list.put(plus, px(48f), px(48f))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Shows the last known apps right away, and checks here if something was removed or got another icon.
        val before = PanelApps.kept(context, kit)
        scope = MainScope().apply {
            launch {
                val now = withContext(Dispatchers.IO) { PanelApps.load(context, kit, px(57f)) }
                if (now != before || now.isEmpty()) fill(now)
            }
        }
    }

    override fun onDetachedFromWindow() {
        scope?.cancel()
        super.onDetachedFromWindow()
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

/** All installed apps. Tap one to put it in the panel or take it out. */
@SuppressLint("ViewConstructor")
class ChooseApps(c: Context, private val kit: Kit, done: () -> Unit) : FrameLayout(c) {
    private var all = emptyList<App>()
    private val chosen = ArrayList(c.panelApps.orEmpty())
    private val pictures = HashMap<App, Bitmap>()
    private var scope: CoroutineScope? = null

    private val adapter = object : BaseAdapter() {
        override fun getCount() = all.size
        override fun getItem(i: Int) = all[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val cell = old as? AppCell ?: AppCell(context, kit).apply {
                setPadding(px(4f), px(5f), px(4f), px(5f))
                layoutParams = AbsListView.LayoutParams(MATCH_PARENT, AbsListView.LayoutParams.WRAP_CONTENT)
                button { app?.let(::flip) }
            }
            cell.show(all[i], pictures[all[i]], all[i].key in chosen)
            return cell
        }
    }

    init {
        val grid = GridView(c).apply {
            numColumns = COLUMNS
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            selector = android.graphics.drawable.ColorDrawable(0)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(0, 0, 0, px(15f))
            adapter = this@ChooseApps.adapter
        }
        addView(grid, LayoutParams(MATCH_PARENT, MATCH_PARENT).apply { topMargin = px(56f) })
        val ready = DrawingView(c, "M5 12.5l4.5 4.5L19 7.5", 26f, 2f, kit.text).button("Done", done)
        addView(ready, LayoutParams(px(48f), px(48f), android.view.Gravity.RIGHT).apply { setMargins(px(6f), px(4f), px(6f), 0) })
    }

    private fun flip(app: App) {
        if (!chosen.remove(app.key)) chosen.add(app.key)
        context.panelApps = chosen
        adapter.notifyDataSetChanged()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        scope = MainScope().apply {
            launch {
                all = withContext(Dispatchers.IO) { Apps.all(context) }
                adapter.notifyDataSetChanged()
                // Icons come in rows, from the top down, so the first ones are there quickly.
                for (row in all.chunked(COLUMNS)) {
                    val made = withContext(Dispatchers.IO) { row.map { it to PanelApps.picture(context, it, px(57f), kit) } }
                    for ((app, picture) in made) if (picture != null) pictures[app] = picture
                    adapter.notifyDataSetChanged()
                }
            }
        }
    }

    override fun onDetachedFromWindow() {
        scope?.cancel()
        super.onDetachedFromWindow()
    }

    companion object {
        const val COLUMNS = 4
    }
}
