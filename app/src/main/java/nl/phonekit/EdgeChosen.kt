package nl.phonekit

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.OvershootInterpolator
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.view.ViewCompat
import androidx.core.view.children
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// What you put in the Edge Panel yourself: apps, contacts and quick buttons. They all work the same way.

/** Something that can be in the panel: a picture with its name below it. */
@SuppressLint("ViewConstructor")
abstract class Cell(c: Context, kit: Kit, gap: Float, around: Float, picture: View, size: Float) : Stack(c, gap) {
    protected val name = EdgeLabel(c, "", 13f, 17f, 500, kit.text)
    private val check = DrawingView(c, TICK, 16f, 2.6f, kit.onAccent).shape(kit.accent, 11f)

    /** How it is saved. */
    var key = ""
        private set

    init {
        name.maxLines = 1
        name.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        val box = FrameLayout(c).soft()
        box.addView(picture, FrameLayout.LayoutParams(px(size), px(size)))
        box.addView(check, FrameLayout.LayoutParams(px(22f), px(22f), Gravity.BOTTOM or Gravity.RIGHT))
        put(box)
        put(name, MATCH_PARENT)
        setPadding(px(4f), px(around), px(4f), px(around))
    }

    /** [chosen] is only for choosing: with a check, and TalkBack says it too. */
    protected fun show(key: String, label: String, chosen: Boolean?) {
        // The check pops up when you just put it in, but not when this cell is used again for something else.
        val new = chosen == true && check.visibility != VISIBLE && key == this.key
        if (new || key != this.key) {
            check.animate().cancel()
            check.scaleX = if (new) .3f else 1f
            check.scaleY = check.scaleX
        }
        if (new) check.animate().scaleX(1f).scaleY(1f).setInterpolator(OvershootInterpolator(2.5f)).duration = 250
        this.key = key
        name.text = label
        contentDescription = label
        stateDescription = chosen?.let { if (it) "In panel" else "Not in panel" }
        check.visibility = if (chosen == true) VISIBLE else GONE
    }

    /** Keeps the place free for something that is still being looked up. */
    fun wait(key: String) {
        show(key, "", null)
        visibility = INVISIBLE
    }

    // The grid replaces what button() does here.
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = Button::class.java.name
    }
}

/** The three dots at the top of the panel. While you move something they are a bin. */
@SuppressLint("ViewConstructor")
class Dots(c: Context, private val kit: Kit) : DrawingView(c, DOTS, 24f, 1.7f, kit.text, filled = true) {
    fun dots() {
        draw(DOTS, filled = true)
        color(kit.text)
        background = null
    }

    /** [open] when you let go now and it is taken out. */
    fun bin(open: Boolean) {
        draw(BIN)
        color(if (open) kit.onAccent else kit.text)
        shape(if (open) kit.accent else kit.onPanel, 24f)
    }

    private companion object {
        const val DOTS = "M10.1 5.5a1.9 1.9 0 1 0 3.8 0a1.9 1.9 0 1 0 -3.8 0ZM10.1 12a1.9 1.9 0 1 0 3.8 0a1.9 1.9 0 1 0 -3.8 0Z" +
            "M10.1 18.5a1.9 1.9 0 1 0 3.8 0a1.9 1.9 0 1 0 -3.8 0Z"
        const val BIN = "M4.5 7h15M9.5 7V4.5h5V7M6.5 7l.8 11.2a1.8 1.8 0 0 0 1.8 1.8h5.8a1.8 1.8 0 0 0 1.8-1.8L17.5 7M10.3 11v5M13.7 11v5"
    }
}

/**
 * A narrow panel with what you chose, in the middle, and a plus below it. It scrolls when there is no room for all of it.
 * Hold something to move it up or down, or drop it on the [dots] to take it out.
 */
@SuppressLint("ViewConstructor")
abstract class ChosenPane(c: Context, kit: Kit, private val dots: Dots, plus: String, change: () -> Unit) : ScrollView(c) {
    private val list = Stack(c, 0f).apply { setPadding(0, px(6f), 0, px(6f)) }
    private val plus = DrawingView(c, "M12 4.5v15M4.5 12h15", 26f, 2f, kit.text).button(plus, soft = true, change)
    private val cells get() = list.children.filterIsInstance<Cell>()

    /** The keys of everything that is in this panel. */
    protected abstract var saved: List<String>
    /** The part of it that is on the screen. */
    private var shown = emptySet<String>()

    init {
        isVerticalScrollBarEnabled = false
        isFillViewport = true
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(px(24f))
        addView(list)
    }

    protected fun fill(cells: List<Cell>) {
        letGo(keep = false)
        list.removeAllViews()
        for (cell in cells) {
            list.put(cell, MATCH_PARENT)
            ViewCompat.addAccessibilityAction(cell, "Move up") { _, _ -> step(cell, -1); true }
            ViewCompat.addAccessibilityAction(cell, "Move down") { _, _ -> step(cell, 1); true }
            ViewCompat.addAccessibilityAction(cell, "Remove") { _, _ -> list.removeView(cell); save(); true }
        }
        list.put(plus, px(48f), px(48f))
        shown = cells.map { it.key }.toSet()
        fan(open, way)
    }

    private var open = 1f
    private var way = 0f

    /** They come in one after the other, also the ones that are only there later. See [comeIn]. */
    fun fan(open: Float, way: Float) {
        this.open = open
        this.way = way
        list.children.forEachIndexed { i, v -> v.comeIn(open, i, way) }
    }

    private fun save() {
        // What can't be shown right now, like an app that is just being updated, keeps its place.
        val now = cells.map { it.key }.toList()
        val next = now.iterator()
        saved = saved.mapNotNull { if (it !in shown) it else if (next.hasNext()) next.next() else null }
        shown = now.toSet()
    }

    /** For TalkBack. */
    private fun step(cell: Cell, by: Int) {
        val to = (list.indexOfChild(cell) + by).coerceIn(0, shown.size - 1)
        list.removeView(cell)
        list.addView(cell, to)
        save()
        cell.post { cell.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS.id, null) }
    }

    // ---- Moving by hand ----

    /** What the finger is moving. It then lies on top of the panel, and [space] keeps its place in the list. */
    private var held: Cell? = null
    private val space = View(c)
    private var from = 0
    /** Above the bin: letting go takes it out. */
    private var out = false
    /** From the top of [held] to the finger. */
    private var grabbed = 0f
    private var startX = 0f
    private var startY = 0f
    private var y = 0f

    private val holding = Runnable {
        val at = y + scrollY
        cells.find { it.visibility == VISIBLE && at >= it.top && at < it.bottom }?.let(::lift)
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = e.x
                startY = e.y
                postDelayed(holding, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                val slop = ViewConfiguration.get(context).scaledTouchSlop
                if (abs(e.x - startX) > slop || abs(e.y - startY) > slop) removeCallbacks(holding)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> removeCallbacks(holding)
        }
        if (held == null) return super.dispatchTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_UP -> letGo(keep = true)
            MotionEvent.ACTION_CANCEL -> letGo(keep = false)
        }
        return true
    }

    private fun lift(cell: Cell) {
        // Letting go is not a tap on it any more, and the panel doesn't slide away with it.
        val stop = MotionEvent.obtain(0, 0, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        super.dispatchTouchEvent(stop)
        stop.recycle()
        parent.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)

        cell.comeIn(1f, 0, 0f)
        held = cell
        grabbed = y + scrollY - cell.top
        from = list.indexOfChild(cell)
        list.removeView(cell)
        list.addView(space, from, LinearLayout.LayoutParams(cell.width, cell.height))
        (parent as ViewGroup).addView(cell, FrameLayout.LayoutParams(cell.width, cell.height))
        above(bin = false)
        postOnAnimation(moving)
    }

    /** Once for every picture on the screen, until the finger lets go. */
    private val moving = object : Runnable {
        override fun run() {
            val cell = held ?: return
            // With a long list the rest comes along when the finger is near the top or the bottom.
            val by = if (out) 0 else if (y < px(40f)) -px(3f) else if (y > height - px(40f)) px(3f) else 0
            if (by != 0 && canScrollVertically(by)) scrollBy(0, by)
            cell.translationY = top + y - grabbed
            if (out != y < 0) above(bin = y < 0)
            if (!out && !list.isLayoutRequested) makeRoom(y - grabbed + scrollY + cell.height / 2)
            postOnAnimation(this)
        }
    }

    /** More than halfway over the next one they change places. [middle] is that of the one that is held. */
    private fun makeRoom(middle: Float) {
        val at = list.indexOfChild(space)
        val above = list.getChildAt(at - 1)
        val below = list.getChildAt(at + 1)
        val sure = px(8f)
        if (above != null && middle < above.bottom - sure) swap(above, at - 1, -space.height)
        else if (below is Cell && middle > below.top + sure) swap(below, at + 1, space.height)
    }

    private fun above(bin: Boolean) {
        out = bin
        dots.bin(open = bin)
        val size = if (bin) .6f else 1.12f
        held?.animate()?.scaleX(size)?.scaleY(size)?.duration = 120
    }

    /** The one that was there glides to the free place. */
    private fun swap(other: View, to: Int, came: Int) {
        list.removeView(space)
        list.addView(space, to)
        other.translationY = came.toFloat()
        other.animate().translationY(0f).duration = 150
    }

    /** Without [keep] Android took the touch away: then it goes back to its old place. */
    private fun letGo(keep: Boolean) {
        val cell = held ?: return
        held = null
        dots.dots()
        (parent as ViewGroup).removeView(cell)
        val to = if (keep) list.indexOfChild(space) else from
        val away = y - grabbed + scrollY - space.top
        list.removeView(space)
        if (!keep || !out) {
            list.addView(cell, to, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            cell.translationY = away
            cell.animate().translationY(0f).scaleX(1f).scaleY(1f).duration = 150
        }
        if (keep) save()
    }
}

/**
 * For things that can change while the panel is closed, like apps. Shows the ones it knew last right away, and checks
 * then if something was removed or looks different.
 */
@SuppressLint("ViewConstructor")
abstract class CheckedPane<T>(c: Context, private val kit: Kit, dots: Dots, plus: String, change: () -> Unit, private var items: List<T>) :
    ChosenPane(c, kit, dots, plus, change) {
    private var scope: CoroutineScope? = null

    /** What is saved. */
    protected abstract var keys: List<String>
    protected abstract fun key(item: T): String
    protected abstract fun cell(item: T): Cell
    /** Slow: not on the main thread. */
    protected abstract fun load(): List<T>

    final override var saved: List<String>
        get() = keys
        set(v) {
            keys = v
            items = v.mapNotNull { key -> items.find { key(it) == key } }
            check()
        }

    private fun check() {
        scope?.launch {
            val now = withContext(Dispatchers.IO) { load() }
            if (now == items && now.isNotEmpty()) return@launch
            items = now
            fill(now.map(::cell))
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Until they are known only their places are kept free, so nothing moves after opening.
        fill(if (items.isEmpty()) keys.map { Waiting(context, kit).apply { wait(it) } } else items.map(::cell))
        scope = MainScope()
        check()
    }

    override fun onDetachedFromWindow() {
        scope?.cancel()
        super.onDetachedFromWindow()
    }

    private class Waiting(c: Context, kit: Kit) : Cell(c, kit, 8f, 5f, View(c), 57f)
}

/** Everything there is. Tap something to put it in the panel or to take it out. */
@SuppressLint("ViewConstructor")
abstract class Chooser<T>(c: Context, kit: Kit, saved: List<String>, private val key: (T) -> String, done: () -> Unit) : FrameLayout(c) {
    private val chosen = ArrayList(saved)
    protected val grid = GridView(c)
    protected var all = emptyList<T>()
        set(v) {
            field = v
            refresh()
        }

    /** [old] can be used again. */
    protected abstract fun cell(item: T, old: View?, chosen: Boolean): Cell

    /** [added] is what was just put in, if it was not taken out. */
    protected abstract fun save(chosen: List<String>, added: String?)

    private val adapter = object : BaseAdapter() {
        override fun getCount() = all.size
        override fun getItem(i: Int) = all[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val cell = cell(all[i], old, key(all[i]) in chosen)
            if (old == null) {
                cell.layoutParams = AbsListView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                cell.button { flip(cell.key) }
            }
            return cell
        }
    }

    init {
        grid.apply {
            numColumns = COLUMNS
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            selector = ColorDrawable(0)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(0, 0, 0, px(15f))
            adapter = this@Chooser.adapter
        }
        addView(grid, LayoutParams(MATCH_PARENT, MATCH_PARENT).apply { topMargin = px(56f) })
        val ready = DrawingView(c, TICK, 26f, 2f, kit.text).button("Done", soft = true, done)
        addView(ready, LayoutParams(px(48f), px(48f), Gravity.RIGHT).apply { setMargins(px(6f), px(4f), px(6f), 0) })
    }

    protected fun refresh() = adapter.notifyDataSetChanged()

    /** For when it wasn't known yet what is in the panel. */
    protected fun tick(saved: List<String>) {
        chosen.clear()
        chosen.addAll(saved)
        refresh()
    }

    private fun flip(key: String) {
        val out = chosen.remove(key)
        if (!out) chosen.add(key)
        save(chosen, if (out) null else key)
        refresh()
    }

    companion object {
        const val COLUMNS = 4
    }
}

private const val TICK = "M5 12.5l4.5 4.5L19 7.5"
