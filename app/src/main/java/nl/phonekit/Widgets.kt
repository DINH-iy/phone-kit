package nl.phonekit

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Path
import android.graphics.Picture
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.util.SizeF
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.RemoteViews
import android.widget.Toast
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.children
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor

/**
 * Android's widgets on our home screen. Android gives every widget a number and keeps it, also when the phone
 * restarts. Call everything here on the main thread.
 */
object Widgets {
    /** Android knows our widgets by this number, so it may never change. */
    private const val HOST = 1

    @SuppressLint("StaticFieldLeak") // It only holds the application.
    private var made: Host? = null
    private fun host(c: Context) = made ?: Host(c.applicationContext).also { made = it }

    /** They stay, so swiping to another page doesn't build a widget again. */
    private val views = HashMap<Int, WidgetView>()

    /** Goes up when a widget has to be shown by a new view. */
    var round by mutableIntStateOf(0)
        private set

    private class Host(private val app: Context) : AppWidgetHost(app, HOST) {
        fun make(id: Int, info: AppWidgetProviderInfo?) = createView(app, id, info) as WidgetView

        override fun onCreateView(c: Context, id: Int, info: AppWidgetProviderInfo?) = WidgetView(c)

        /** Its app was uninstalled. */
        override fun onAppWidgetRemoved(id: Int) {
            views[id]?.gone()
        }

        /** Maybe an app is back that was away for a moment. */
        override fun onProvidersChanged() {
            if (views.values.removeAll { it.appWidgetInfo == null && info(app, it.appWidgetId) != null }) round++
        }
    }

    private fun info(c: Context, id: Int): AppWidgetProviderInfo? = AppWidgetManager.getInstance(c).getAppWidgetInfo(id)

    fun view(c: Context, id: Int): WidgetView = views.getOrPut(id) {
        if (views.isEmpty()) look = Configuration(c.resources.configuration)
        runCatching { host(c).make(id, info(c, id)) }
            .getOrElse { WidgetView(c.applicationContext).apply { setAppWidget(id, null); gone() } }
    }.also { listen(c) }

    // ---- Seen or not ----

    private var shown = false
    private var listening = false

    /** Widgets only do something while the home screen is seen. */
    fun seen(c: Context, now: Boolean) {
        shown = now
        listen(c)
    }

    private fun listen(c: Context) {
        val now = shown && views.isNotEmpty()
        if (now == listening) return
        listening = now
        runCatching { if (now) host(c).startListening() else host(c).stopListening() }
    }

    private var look = Configuration()

    /** Dark or light, theme colour, text size, language: then every widget has to be drawn from the start. */
    fun changed(c: Context) {
        val now = Configuration(c.resources.configuration)
        if (look.diff(now) and LOOK == 0) return
        look = now
        views.clear()
        round++
    }

    /** The home screen itself is gone. The widgets keep their numbers. */
    fun close() {
        views.clear()
        made?.stopListening()
        listening = false
        made = null
    }

    // ---- Taking off ----

    /** How it looks right now, to draw under your finger while you move it. */
    fun picture(id: Int): androidx.compose.ui.graphics.ImageBitmap? = null

    /** True when a swipe up or down is for the widget itself. */
    fun scrolls(id: Int) = false
    fun canConfigure(c: Context, id: Int) = false
    fun configure(act: HomeActivity, id: Int) {}

    /** Widgets with another number are left over and go away. */
    fun keepOnly(c: Context, ids: Set<Int>) {}

    /** The widget was taken off the home screen. */
    fun delete(c: Context, id: Int) {
        views.remove(id)
        host(c).deleteAppWidgetId(id)
    }

    /** Lets go of every widget that isn't on the home screen any more. */
    fun keepOnly(c: Context, ids: Set<Int>) {
        for (id in host(c).appWidgetIds) if (id !in ids && id != adding?.id) delete(c, id)
    }

    // ---- Size ----

    /** A widget stays as far from the edge of its place as an icon does. */
    fun side(p: Places): Dp = (p.column - HomeState.ICON.dp) / 2
    fun width(p: Places, columns: Int): Dp = p.column * columns - side(p) * 2
    fun height(p: Places, rows: Int): Dp = Places.CELL + p.row * (rows - 1)

    /** How many columns and rows a widget may have. */
    fun columns(c: Context, id: Int): IntRange = info(c, id)?.let { Fit(places(c), it, density(c)).columns } ?: 1..Desk.COLUMNS
    fun rows(c: Context, id: Int): IntRange = info(c, id)?.let { Fit(places(c), it, density(c)).rows } ?: 1..Desk.ROWS

    private fun density(c: Context) = c.resources.displayMetrics.density
    private fun places(c: Context) = c.resources.displayMetrics.run { Places((widthPixels / density).dp, (heightPixels / density).dp) }

    /** How big a widget is when it is new, and how small and big it may be made. All in columns and rows. */
    class Fit(p: Places, i: AppWidgetProviderInfo, density: Float) {
        val w: Int
        val h: Int
        val columns: IntRange
        val rows: IntRange

        init {
            val across = { n: Int -> width(p, n).value * density }
            val down = { n: Int -> height(p, n).value * density }
            columns = span(i.minWidth, i.minResizeWidth, i.maxResizeWidth, Desk.COLUMNS, across)
            rows = span(i.minHeight, i.minResizeHeight, i.maxResizeHeight, Desk.ROWS, down)
            w = (i.targetCellWidth.takeIf { it > 0 } ?: cells(i.minWidth, Desk.COLUMNS, across)).coerceIn(columns.first, Desk.COLUMNS)
            h = (i.targetCellHeight.takeIf { it > 0 } ?: cells(i.minHeight, Desk.ROWS, down)).coerceIn(rows.first, Desk.ROWS)
        }

        private fun span(min: Int, small: Int, big: Int, most: Int, long: (Int) -> Float): IntRange {
            val least = if (small > 0 && (small <= min || min == 0)) small else min
            return cells(least, most, long)..if (big >= min && big > 0) cells(big, most, long) else most
        }

        private fun cells(pixels: Int, most: Int, long: (Int) -> Float) = (1..most).firstOrNull { long(it) >= pixels } ?: most
    }

    // ---- For holding and dragging ----

    /** How the widget looks now. Null when it isn't on the screen yet. */
    fun picture(id: Int): ImageBitmap? = views[id]?.takeIf { it.width > 0 && it.height > 0 }?.let { v ->
        runCatching { Bitmap.createBitmap(v.asPicture(), v.width, v.height, Bitmap.Config.HARDWARE).asImageBitmap() }.getOrNull()
    }

    /** True when something in the widget can go up or down, like a list. */
    fun scrolls(id: Int): Boolean {
        fun View.can(): Boolean = isVisible &&
            (canScrollVertically(1) || canScrollVertically(-1) || this is ViewGroup && children.any { it.can() })
        return views[id]?.can() == true
    }

    // ---- Adding ----

    private const val BIND = 7001
    private const val SET_UP = 7002
    private const val CHANGE = 7003

    private class Adding(val id: Int, val done: () -> Unit)
    private var adding: Adding? = null

    /** Asks Android for a new widget. [done] is only called when it can be put on the home screen. */
    fun add(act: Activity, places: Places, info: AppWidgetProviderInfo, done: (id: Int, w: Int, h: Int) -> Unit) {
        if (adding != null) return // Tapped twice.
        val manager = AppWidgetManager.getInstance(act)
        val fit = Fit(places, info, density(act))
        val size = options(SizeF(width(places, fit.w).value, height(places, fit.h).value))
        val id = host(act).allocateAppWidgetId()
        adding = Adding(id) { done(id, fit.w, fit.h) }
        if (manager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, size)) return setUp(act)
        // Android asks if Phone Kit may do this. With the box ticked, only once.
        val ask = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, size)
        runCatching { act.startActivityForResult(ask, BIND) }.onFailure { failed(act) }
    }

    /** The answer of Android's question or of the widget's own settings. */
    fun answer(act: Activity, code: Int, result: Int) = when {
        code != BIND && code != SET_UP -> Unit
        result != Activity.RESULT_OK -> stop(act)
        code == BIND -> setUp(act)
        else -> finish()
    }

    /** Some widgets first ask something, such as which city or which account. */
    private fun setUp(act: Activity) {
        val id = adding?.id ?: return
        val i = info(act, id) ?: return failed(act)
        val mayWait = AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL or AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE
        if (i.configure == null || i.widgetFeatures and mayWait == mayWait) finish()
        else if (!openSettings(act, id, SET_UP)) failed(act)
    }

    private fun finish() {
        val a = adding ?: return
        adding = null
        a.done()
    }

    private fun stop(act: Activity) {
        val a = adding ?: return
        adding = null
        delete(act, a.id)
    }

    private fun failed(act: Activity) {
        stop(act)
        Toast.makeText(act, R.string.widget_gone, Toast.LENGTH_SHORT).show()
    }

    /** True when the widget has settings that can be opened later. */
    fun canConfigure(c: Context, id: Int) = info(c, id)
        ?.let { it.configure != null && it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0 } == true

    fun configure(act: Activity, id: Int) {
        openSettings(act, id, CHANGE)
    }

    private fun openSettings(act: Activity, id: Int, code: Int) = runCatching {
        val allow = ActivityOptions.makeBasic()
            .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE)
        host(act).startAppWidgetConfigureActivityForResult(act, id, 0, code, allow.toBundle())
    }.isSuccess

    /** What a widget hears about its size, in dp. */
    fun options(size: SizeF) = Bundle().apply {
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, size.width.toInt())
        putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, size.width.toInt())
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, size.height.toInt())
        putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, size.height.toInt())
        putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(size))
    }

    private const val LOOK = ActivityInfo.CONFIG_UI_MODE or ActivityInfo.CONFIG_ASSETS_PATHS or ActivityInfo.CONFIG_FONT_SCALE or
        ActivityInfo.CONFIG_FONT_WEIGHT_ADJUSTMENT or ActivityInfo.CONFIG_DENSITY or ActivityInfo.CONFIG_LOCALE or
        ActivityInfo.CONFIG_LAYOUT_DIRECTION
}

/** Builds widgets away from the main thread. A picture that doesn't fit in the memory may not stop the home screen. */
private val behind = Executor { job -> Dispatchers.Default.asExecutor().execute { runCatching(job::run) } }

/**
 * What another app draws. Whatever goes wrong in there, our home screen goes on: then this shows a grey tile. With
 * [broken] it is only something to look at in the list of widgets, and calls that when it doesn't work.
 */
class WidgetView(c: Context, private val broken: (() -> Unit)? = null) : AppWidgetHostView(c) {
    init {
        setExecutor(behind)
        outlineProvider = Corners
        clipToOutline = true
        if (broken != null) importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    override fun dispatchTouchEvent(e: MotionEvent) = broken == null && super.dispatchTouchEvent(e)

    fun gone() = updateAppWidget(RemoteViews(context.packageName, R.layout.widget_gone))

    override fun getErrorView(): View {
        broken?.invoke()
        return LayoutInflater.from(context).inflate(R.layout.widget_gone, this, false)
    }

    /** Android would keep extra room around it. */
    override fun setAppWidget(id: Int, info: AppWidgetProviderInfo?) {
        super.setAppWidget(id, info)
        setPadding(0, 0, 0, 0)
    }

    /** Tells the app of the widget how big it is now, once per size. */
    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        super.onSizeChanged(w, h, oldW, oldH)
        val id = appWidgetId
        if (id <= 0 || appWidgetInfo == null) return
        val density = resources.displayMetrics.density
        val now = SizeF(w / density, h / density)
        behind.execute {
            val manager = AppWidgetManager.getInstance(context)
            runCatching {
                val known = manager.getAppWidgetOptions(id)
                    .getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)?.singleOrNull()
                val same = known != null && abs(known.width - now.width) < 1 && abs(known.height - now.height) < 1
                if (!same) manager.updateAppWidgetOptions(id, Widgets.options(now))
            }
        }
    }

    /** Android catches what goes wrong while building and drawing a widget, but not while measuring it. */
    override fun onMeasure(w: Int, h: Int) = try {
        super.onMeasure(w, h)
    } catch (e: RuntimeException) {
        setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h))
        post { broken?.invoke() ?: gone() }
        Unit
    }

    /** It only catches that for a part of the widget when the whole widget is drawn again. */
    override fun onDescendantInvalidated(child: View, target: View) {
        super.onDescendantInvalidated(child, target)
        invalidate()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        invalidateOutline()
    }

    /** Draws on the graphics chip, because many widgets have pictures that only exist there. */
    fun asPicture(): Picture = object : Picture() {
        override fun getWidth() = this@WidgetView.width
        override fun getHeight() = this@WidgetView.height
        override fun requiresHardwareAcceleration() = true
        override fun draw(canvas: Canvas) {
            val o = Outline().also { Corners.getOutline(this@WidgetView, it) }
            val r = Rect()
            if (o.getRect(r)) canvas.clipPath(Path().apply { addRoundRect(RectF(r), o.radius, o.radius, Path.Direction.CW) })
            this@WidgetView.draw(canvas)
        }
    }
}

/** Round corners, as large as Android wants them. A widget that takes care of its own corners is left alone. */
private object Corners : ViewOutlineProvider() {
    override fun getOutline(v: View, outline: Outline) {
        val all = v as ViewGroup
        val back = all.findViewById<View>(android.R.id.background) ?: all.getChildAt(0)
        val r = Rect(0, 0, back?.width ?: 0, back?.height ?: 0)
        if (back == null || r.isEmpty || back.clipToOutline) return outline.setRect(0, 0, v.width, v.height)
        all.offsetDescendantRectToMyCoords(back, r)
        outline.setRoundRect(r, v.resources.getDimension(android.R.dimen.system_app_widget_background_radius))
    }
}

/** One widget. It never handles holding or swiping sideways: the page does that. */
@Composable
fun WidgetBox(id: Int, modifier: Modifier) {
    val c = LocalContext.current
    val screen = LocalWindowInfo.current.containerDpSize
    key(id, Widgets.round) {
        val view = remember { Widgets.view(c, id) }
        AndroidView(
            { view.also { (it.parent as? ViewGroup)?.removeView(it) } },
            modifier.padding(horizontal = Widgets.side(Places(screen.width, screen.height)))
                // On a page that isn't seen, nothing in it has to move.
                .onVisibilityChanged(minDurationMs = 0, minFractionVisible = 0f) { view.isInvisible = !it },
        )
    }
}
