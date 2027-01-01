package nl.phonekit

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the apps in an open folder or in a list are, so they can be picked up there. */
val LocalMarks = staticCompositionLocalOf<MutableMap<String, LayoutCoordinates>?> { null }

/** Something that was picked up. [size] is how big it is on the screen, [grip] where in it the finger is. */
class Held(val item: Item, val folder: String?, val size: Size, val grip: Offset, val picture: ImageBitmap?)

/** What you can do with something you hold. [near] is where it is, so the menu can stand next to it. */
class Menu(val near: Rect, val rows: List<Row>) {
    class Row(val name: String, val drawing: String, val picture: ImageBitmap? = null, val press: () -> Unit)
}

/** A place at the top to drop something that has to go. */
enum class Bin(val label: String) { REMOVE("Remove"), UNINSTALL("Uninstall") }

/** Holding, moving and removing everything on the home screen. Nothing here runs while nothing is held. */
class HomeHand(private val act: HomeActivity, private val state: HomeState, private val view: HomeView) {
    lateinit var places: Places
    lateinit var density: Density
    /** The apps in the open folder and in the list of all apps. */
    val inFolder = HashMap<String, LayoutCoordinates>()
    val inList = HashMap<String, LayoutCoordinates>()
    private val marks get() = if (view.folder != null) inFolder else inList

    var menu by mutableStateOf<Menu?>(null)
        private set
    /** Null until the finger moves away with it. */
    var held by mutableStateOf<Held?>(null)
        private set
    /** The left top corner of what is held. */
    val at = Animatable(Offset.Zero, Offset.VectorConverter)
    /** Where it lands when you let go now. */
    var spot by mutableStateOf<Item?>(null)
        private set
    /** The [Item.id] of the app or folder it goes together with when you let go now. */
    var onto by mutableStateOf<String?>(null)
        private set
    var bin by mutableStateOf<Bin?>(null)
        private set
    var bins by mutableStateOf(emptyList<Bin>())
        private set
    /** The [Item.id] of the widget that gets another size. */
    var sizing by mutableStateOf<String?>(null)
        private set

    /** The widget that gets another background or other corners, the way it looks now. */
    var tinting by mutableStateOf<Item?>(null)
        private set

    private var ready: Held? = null
    private var base: Desk? = null
    private var finger = Offset.Zero
    private var wanted: Item? = null
    private var waiting: Job? = null
    private var turning: Job? = null
    private var leaving: Job? = null
    private var landing = false

    /** The page can't be swiped now. */
    val busy get() = menu != null || held != null || sizing != null || tinting != null || landing

    val dockTop get() = places.dock.px

    /** A swipe up or down there is for the widget itself. */
    fun scrolls(p: Offset) = state.desk?.let { find(it, p) }?.item?.let { it.isWidget && Widgets.scrolls(it.widget) } == true

    private val Float.px get() = this * density.density

    // ---- Picking up ----

    /** The finger stayed on one spot. False when there is nothing to hold here. */
    fun hold(p: Offset): Boolean {
        val desk = state.desk ?: return false
        val found = find(desk, p)
        ready = found
        if (found != null) {
            view.stopTyping()
            options(found, p - found.grip)
            return true
        }
        val free = view.folder == null && view.all.value == 0f
        if (free) view.edit()
        return free
    }

    /** The same with TalkBack. [id] is that of an item, or the key of an app in a folder or list. */
    fun options(id: String) {
        val desk = state.desk ?: return
        val i = desk.item(id)
        val box = i?.let(::box) ?: marks[id]?.takeIf { it.isAttached }?.boundsInRoot() ?: return
        options(Held(i ?: Item(id.removePrefix(TOP), "", 0, 0), if (i == null) view.folder else null, box.size, Offset.Zero, null), box.topLeft)
    }

    private fun find(desk: Desk, p: Offset): Held? {
        if (view.adding) return null // These are not in the folder yet.
        if (view.folder != null || view.all.value > 0f) {
            val (key, box) = marks.entries.firstNotNullOfOrNull { (k, c) -> c.takeIf { it.isAttached }?.boundsInRoot()?.takeIf { p in it }?.let { k to it } } ?: return null
            val icon = iconIn(box)
            return Held(Item(key.removePrefix(TOP), "", 0, 0), view.folder, icon.size, p - icon.topLeft, null)
        }
        val page = if (p.y > places.dock.px) Desk.DOCK else desk.pages.getOrNull(view.at.roundToInt())?.id ?: return null
        val i = desk.on(page).find { p in box(it) } ?: return null
        val all = box(i)
        val box = if (i.isApp || i.isFolder) iconIn(all) else all
        return Held(i, null, box.size, p - box.topLeft, if (i.isWidget) Widgets.picture(i.widget) else null)
    }

    private val androidx.compose.ui.unit.Dp.px get() = value * density.density

    /** Where an item is on its page, in pixels. */
    fun box(i: Item): Rect {
        val top = if (i.page == Desk.DOCK) places.dock else places.top
        return Rect(Offset((12.dp + places.column * i.x).px, (top + places.row * i.y).px), Size((places.column * i.w).px, places.high(i).px))
    }

    /** The icon in the place of an app. In the dock it is in the middle, elsewhere it is above its name. */
    private fun iconIn(box: Rect): Rect {
        val size = HomeState.ICON.px
        val top = if (box.height < 70f.px) box.center.y - size / 2 else box.top
        return Rect(Offset(box.center.x - size / 2, top), Size(size, size))
    }

    // ---- The menu ----

    private fun options(h: Held, corner: Offset) {
        val what = h.item.what
        val app = state.apps[what]?.app
        val placed = h.item.page.isNotEmpty()
        val near = Rect(corner, h.size)
        view.scope.launch {
            val rows = ArrayList<Menu.Row>()
            if (app != null) {
                val quick = withContext(Dispatchers.IO) { Shortcuts.of(act, app) }
                quick.forEach { s -> rows += Menu.Row(s.label, "", s.picture) { Shortcuts.start(act, s, near) } }
                if (!placed && h.folder == null) {
                    rows += Menu.Row("Add to home screen", PLUS) { add(h.item) }
                    val mine = what in state.rows.favourites
                    rows += Menu.Row(if (mine) "Remove favourite" else "Add to favourites", STAR) {
                        if (!state.favour(what)) {
                            view.picking = Pick.FAVOURITES
                            view.fullRow()
                        }
                    }
                    if (mine) rows += Menu.Row("Choose favourites", PEN) { view.picking = Pick.FAVOURITES }
                }
                rows += Menu.Row("Change icon", PEN) { IconActivity.open(act, app, around(h)) }
                rows += Menu.Row("App info", INFO) { open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app) }
            }
            if (h.item.isWidget) {
                if (Widgets.canConfigure(act, h.item.widget)) rows += Menu.Row("Change widget", PEN) { Widgets.configure(act, h.item.widget) }
            }
            if (h.item.own == Own.PICTURE) {
                rows += Menu.Row(if (h.item.hidden) "Unblur" else "Blur", if (h.item.hidden) Marks.EYE else EYE_OFF) { hide(h.item.id, !h.item.hidden) }
                rows += Menu.Row("Change picture", PEN) { changePicture(h.item.id) }
            }
            if (placed && h.item.own?.back != null) rows += Menu.Row("Appearance", TINT) { tinting = h.item }
            if (placed && sizes(h.item)) rows += Menu.Row("Resize", RESIZE) { sizing = h.item.id; sizeFrom = state.desk }
            if (h.item.isFolder) rows += Menu.Row("Take apart", APART) { apart(h.item) }
            if (placed || h.folder != null) rows += Menu.Row("Remove", CROSS) { remove(h) }
            if (app != null && removable(app)) rows += Menu.Row("Uninstall", BIN) { uninstall(app) }
            if (held == null) menu = Menu(near, rows)
        }
    }

    fun closeMenu() {
        menu = null
        ready = null
    }

    /** The other apps of the same row, page or folder, for the screen that changes icons. */
    private fun around(h: Held): List<App> {
        val desk = state.desk ?: return emptyList()
        val keys = if (h.folder != null) desk.folder(h.folder)?.apps.orEmpty() else desk.on(h.item.page).map { it.what }
        return keys.mapNotNull { state.apps[it]?.app }
    }

    fun wider(i: Item) = columns(i).count() > 1
    fun higher(i: Item) = rows(i).count() > 1
    private fun columns(i: Item) = i.own?.columns ?: if (i.isWidget) Widgets.columns(act, i.widget) else 1..1
    private fun rows(i: Item) = i.own?.rows?.let { it.first..(state.desk?.highest(i) ?: it.last) } ?: if (i.isWidget) Widgets.rows(act, i.widget) else 1..1
    private fun sizes(i: Item) = wider(i) || higher(i)

    private fun removable(a: App) = runCatching {
        act.packageManager.getApplicationInfo(a.component.packageName, 0).flags and ApplicationInfo.FLAG_SYSTEM == 0
    }.getOrDefault(false) && a.component.packageName != act.packageName

    private fun uninstall(a: App) = open(Intent.ACTION_DELETE, a)

    private fun open(what: String, a: App) {
        runCatching { act.startActivity(Intent(what, Uri.fromParts("package", a.component.packageName, null))) }
    }

    /** Puts something new on this page, or on the next one with room. */
    fun add(i: Item) {
        val desk = state.desk ?: return
        val here = desk.pages.getOrNull(view.at.roundToInt())?.id ?: desk.home
        val new = desk.add(i.copy(page = here))
        state.change(new)
        view.closeAll()
        view.go(new.pages.indexOfFirst { it.id == new.item(i.id)?.page })
    }

    /** Lets you choose another picture for this widget. */
    fun changePicture(id: String) = act.choosePicture { name ->
        val desk = state.desk ?: return@choosePicture
        state.change(desk.copy(items = desk.items.map { if (it.id == id) it.copy(what = Own.PICTURE.item(picture = name).what).hide(it.hidden) else it }))
        if (view.message == null) state.tidy() // Not while Undo can still bring the old one back.
    }

    /** Blurs the picture on the page, or not any more. */
    fun hide(id: String, on: Boolean) {
        val desk = state.desk ?: return
        state.change(desk.copy(items = desk.items.map { if (it.id == id) it.hide(on) else it }))
    }

    fun enlarge(id: String, from: Rect) = view.enlarge(id, from)

    /** Takes the picture that is open off the page. */
    fun removePicture(i: Item) {
        view.closeBig()
        remove(Held(i, null, Size.Zero, Offset.Zero, null))
    }

    private fun remove(h: Held) {
        val old = state.desk ?: return
        settle(old, without(old, h))
        view.say("Removed") { state.change(old) }
    }

    private fun without(d: Desk, h: Held) = if (h.folder != null) d.outOf(h.folder, h.item.what) else d.remove(h.item)

    /** All apps of a folder get their own place again. */
    private fun apart(i: Item) {
        val old = state.desk ?: return
        val apps = old.folder(i.folder)?.apps ?: return
        val page = if (i.page == Desk.DOCK) old.home else i.page
        val new = apps.drop(1).fold(old.remove(i).put(Item(apps[0], i.page, i.x, i.y))!!) { d, a -> d.add(Item(a, page, 0, 0)) }
        state.change(new)
        view.say("Taken apart") { state.change(old) }
    }

    // ---- Moving ----

    /** The finger moves away: from now on it is dragged. */
    fun lift(p: Offset) {
        val h = ready ?: return
        val desk = state.desk ?: return
        menu = null
        held = h
        finger = p
        wanted = null
        // One more page than there are, to make a new page by dropping something there.
        val last = desk.pages.last()
        base = if (desk.on(last.id).any { it.id != h.item.id }) desk.copy(pages = desk.pages + DeskPage(Desk.newId("p"))) else desk
        state.trial = base
        val app = state.apps[h.item.what]?.app
        bins = listOfNotNull(Bin.REMOVE.takeIf { h.item.page.isNotEmpty() || h.folder != null }, Bin.UNINSTALL.takeIf { app != null && removable(app) })
        if (h.folder == null && h.item.page.isEmpty()) {
            view.query = ""
            view.closeAll()
        }
        move(p)
    }

    fun move(p: Offset) {
        val h = held ?: return
        finger = p
        view.scope.launch { at.snapTo(p - h.grip) }
        turn(p)
        aim(h, p)
    }

    /** Which place at the top is under the finger. */
    private fun binAt(p: Offset): Bin? =
        if (p.y > 100f.px || bins.isEmpty()) null else bins[(p.x / (places.width.px / bins.size)).toInt().coerceIn(bins.indices)]

    private fun aim(h: Held, p: Offset) {
        val desk = base ?: return
        val now = binAt(p)
        if (now != bin) bin = now
        if (now != null) return want(null) { desk }
        val open = view.folder
        if (open != null) return inFolder(desk, open, h.item.what, p)
        val middle = p - h.grip + h.size.center
        val page = if (p.y > places.dock.px - 12f.px) Desk.DOCK else desk.pages.getOrNull(view.at.roundToInt())?.id ?: return
        val rows = desk.rows(page)
        val i = desk.fit(h.item.copy(page = page))
        if (page == Desk.DOCK && !i.isApp && !i.isFolder) return want(null) { desk }
        val first = box(i.copy(x = 0, y = 0))
        val spot = i.copy(
            x = ((middle.x - first.width / 2 - first.left) / places.column.px).roundToInt().coerceIn(0, Desk.COLUMNS - i.w),
            y = if (page == Desk.DOCK) 0 else ((middle.y - (if (i.isApp || i.isFolder) h.size.height else first.height) / 2 - first.top) / places.row.px).roundToInt().coerceIn(rows.first, rows.last + 1 - i.h),
        )
        val there = desk.items.find { it.id != i.id && it.touches(spot) }
        if (i.isApp && there != null && (there.isApp || there.isFolder) && (iconIn(box(there)).center - middle).getDistance() < places.column.px * .3f) {
            want(null) { desk }
            onto = there.id
            return
        }
        want(spot) { desk.put(spot) }
    }

    /** Things only make room when the finger stays there for a moment. Otherwise everything jumps while you pass. */
    private fun want(i: Item?, make: () -> Desk?) {
        onto = null
        if (i == wanted && (i != null || spot == null)) return
        wanted = i
        waiting?.cancel()
        val show = {
            val made = make()
            spot = i.takeIf { made != null }
            state.trial = made ?: base
        }
        if (i == null || base?.isFree(i) == true) show() else waiting = view.scope.launch {
            delay(280)
            show()
        }
    }

    /** Another order in the open folder. Outside it the folder closes, and then it goes to a page. */
    private fun inFolder(desk: Desk, id: String, what: String, p: Offset) {
        if (p !in places.folder.let { Rect(it.left.px, it.top.px, it.right.px, it.bottom.px) }) {
            if (leaving?.isActive != true) leaving = view.scope.launch {
                delay(220)
                view.closeFolder()
                delay(240)
                wanted = null
                held?.let { aim(it, finger) }
            }
            return
        }
        leaving?.cancel()
        val f = (state.trial ?: desk).folder(id) ?: return
        val on = marks.entries.firstOrNull { (k, c) -> k != what && c.isAttached && p in c.boundsInRoot() }?.key ?: return
        val place = f.apps.indexOf(on)
        if (place < 0) return
        state.trial = desk.copy(folders = desk.folders.map { if (it.id == id) it.copy(apps = (it.apps - what).toMutableList().apply { add(place.coerceAtMost(size), what) }) else it })
    }

    /** At the left or right edge the next page comes, again and again while the finger stays there. */
    private fun turn(p: Offset) {
        val way = if (p.x < 22f.px) -1 else if (p.x > places.width.px - 22f.px) 1 else 0
        if (way == 0 || view.folder != null) {
            turning?.cancel()
            turning = null
        } else if (turning == null) turning = view.scope.launch {
            while (true) {
                delay(450)
                view.go(view.at.roundToInt() + way)
                delay(500)
                held?.let { aim(it, finger) }
            }
        }
    }

    // ---- Letting go ----

    fun drop(cancelled: Boolean = false) {
        val h = held ?: return
        val old = state.desk
        val desk = base
        waiting?.cancel()
        turning?.cancel()
        turning = null
        leaving?.cancel()
        // Let go quickly: then there was no time to make room yet.
        val late = wanted?.takeIf { it != spot && !cancelled }?.let { w -> desk?.put(w)?.also { spot = w } }
        val what = h.item.what
        val app = state.apps[what]?.app
        val new = when {
            cancelled || old == null || desk == null -> null
            bin == Bin.REMOVE -> without(desk, h)
            bin == Bin.UNINSTALL -> null.also { app?.let(::uninstall) }
            onto != null -> desk.item(onto!!)?.let { o ->
                if (o.isFolder) without(desk, h).intoFolder(what, o.folder) else without(desk, h).join(h.item, o, "Folder")
            }
            view.folder != null -> state.trial
            spot != null -> (late ?: state.trial)?.let { if (h.folder != null) it.outOf(h.folder, what) else it }
            else -> null.also { if (wanted != null) view.say("No room here") }
        }
        val gone = bin
        landing = true
        view.scope.launch {
            val to = when {
                gone != null -> null
                view.folder != null -> null
                onto != null -> desk?.item(onto!!)?.let { iconIn(box(it)) }
                spot != null -> spot!!.let { s -> box(s).let { if (s.isApp || s.isFolder) iconIn(it) else it } }
                else -> null
            }
            if (to != null) at.animateTo(to.topLeft, spring(stiffness = 900f, visibilityThreshold = Offset(1f, 1f)))
            if (old != null && new != null) {
                settle(old, new)
                if (gone == Bin.REMOVE) view.say("Removed") { state.change(old) }
            }
            state.trial = null
            held = null
            ready = null
            spot = null
            onto = null
            bin = null
            base = null
            landing = false
        }
    }

    /** Saves the new pages, without the pages that this made empty. */
    private fun settle(old: Desk, new: Desk) {
        val had = old.pages.filter { old.on(it.id).isNotEmpty() || it.id == old.home }.map { it.id }
        val keep = new.pages.filter { p ->
            new.on(p.id).isNotEmpty() || p.id == new.home || p.id in old.pages.map { it.id } && p.id !in had
        }
        val here = new.pages.getOrNull(view.at.roundToInt())
        val at = keep.indexOf(here).takeIf { it >= 0 }
        state.change(new.copy(pages = keep))
        if (at == null) view.go(view.at.roundToInt().coerceAtMost(keep.size - 1)) else if (at != view.at.roundToInt()) view.jump(at)
    }

    // ---- Another size for a widget ----

    private var sizeFrom: Desk? = null

    /** Gives the widget this place and size, when that is allowed and there is room. */
    fun size(i: Item) {
        if (i.w !in columns(i) || i.h !in rows(i)) return
        sizeFrom?.put(i)?.let(state::change)
    }

    fun doneSizing() {
        sizing = null
    }

    fun tint(percent: Int) {
        tinting = tinting?.look(solid = percent)
    }

    fun round(dp: Int) {
        tinting = tinting?.look(round = dp)
    }

    /** What you see stays. Nothing is written when it is the same as before. */
    fun doneTinting() {
        val now = tinting ?: return
        tinting = null
        val desk = state.desk ?: return
        val i = desk.item(now.id) ?: return
        if (now.solid != i.solid || now.round != i.round) state.change(desk.copy(items = desk.items.map { if (it.id == i.id) it.look(now.solid, now.round) else it }))
    }

    /** Going home or to another app: whatever was held goes back. */
    fun letGo() {
        closeMenu()
        doneSizing()
        doneTinting()
        if (held != null && !landing) drop(cancelled = true)
    }

    companion object {
        /** Goes before the key of an app in the rows above the list of all apps, because the app is in that list too. */
        const val TOP = "*"

        private const val PLUS = "M12 4.5v15M4.5 12h15"
        private const val STAR = "M12 4l2.400 5.100 5.600.7-4.100 3.800 1.100 5.500L12 16.400l-5 2.700 1.100-5.500L4 9.800l5.600-.7z"
        const val EYE_OFF = Marks.EYE + "M4.500 20L19.500 4"
        const val PEN = "M4.5 19.5l1-4.500L16 5a2.100 2.100 0 0 1 3 3L8.500 18.500zM14 7l3 3"
        private const val INFO = "M12 3.500a8.500 8.500 0 1 0 0 17a8.500 8.500 0 0 0 0-17zM12 11v5.500M12 7.700h.01"
        private const val CROSS = "M6 6l12 12M18 6L6 18"
        const val BIN = "M4.500 6.500h15M9.500 6.500v-2h5v2M6.500 6.500l.8 13h9.400l.8-13M10.500 10.500v5.500M13.500 10.500v5.500"
        private const val TINT = "M12 3.500c3.500 4.200 6 7.400 6 10.500a6 6 0 0 1-12 0c0-3.100 2.500-6.300 6-10.500zM12 8v9.500"
        private const val RESIZE = "M14 4.500h5.500V10M19.500 4.500L13 11M10 19.500H4.500V14M4.500 19.500L11 13"
        private const val APART = "M4.500 4.500h5.500v5.500h-5.500zM14 4.500h5.500v5.500H14zM4.500 14h5.500v5.500h-5.500zM14 14h5.500v5.500H14z"
    }
}

private val Size.center get() = Offset(width / 2, height / 2)
