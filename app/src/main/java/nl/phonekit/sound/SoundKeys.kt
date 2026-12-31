package nl.phonekit

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import android.view.WindowManager.LayoutParams as Place
import android.widget.LinearLayout

/**
 * Number keys below the window where Android shows its code. That window closes as soon as you go to another app, so the
 * code has to be typed on top of it. The user types it: Phone Kit can't read what is on the screen.
 */
@SuppressLint("ViewConstructor")
class SoundKeys(private val service: AccessibilityService, private val done: (String) -> Unit) : Stack(service, 10f) {
    private val windows = service.getSystemService(WindowManager::class.java)
    private val kit = Kit(service)
    private val title = EdgeLabel(service, TYPE, 16f, 22f, 600, kit.text)
    private val digits = EdgeLabel(service, "", 28f, 36f, 600, kit.text).apply { letterSpacing = .2f }
    private var code = ""
    private var waits = false

    init {
        setPadding(px(12f), px(16f), px(12f), px(12f))
        shape(kit.panel or (0xFF shl 24), 28f)
        keepTouches()
        accessibilityPaneTitle = TYPE
        put(title)
        put(digits)
        for (row in listOf("12345", "67890<")) put(
            LinearLayout(service).apply {
                gravity = Gravity.CENTER
                for (key in row) addView(key(key), LinearLayout.LayoutParams(px(48f), px(52f)).apply { setMargins(px(3f), 0, px(3f), 0) })
            },
        )
        show()
        runCatching {
            windows.addView(
                this,
                Place(
                    Place.WRAP_CONTENT, Place.WRAP_CONTENT, Place.TYPE_ACCESSIBILITY_OVERLAY,
                    Place.FLAG_NOT_FOCUSABLE or Place.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.BOTTOM
                    y = px(24f)
                    setTitle("Phone Kit keys")
                },
            )
        }
    }

    private fun key(c: Char) =
        if (c == '<') DrawingView(service, "M9 6h10a1.500 1.500 0 0 1 1.500 1.500v9a1.500 1.500 0 0 1-1.500 1.500H9l-5.500-6zM11.500 9.500l5 5M16.500 9.500l-5 5", 24f, 1.7f, kit.text)
            .shape(kit.onPanel, 18f).button("Delete", soft = true) { type(code.dropLast(1)) }
        else EdgeLabel(service, c.toString(), 20f, 26f, 600, kit.text).shape(kit.onPanel, 18f).button(soft = true) { type(code + c) }

    private fun type(new: String) {
        if (waits || new.length > LENGTH) return
        code = new
        title.text = TYPE
        show()
        if (code.length == LENGTH) done(code)
    }

    private fun show() {
        digits.text = code.padEnd(LENGTH, '\u2013')
        digits.contentDescription = code.ifEmpty { "No numbers yet" }
    }

    fun busy() {
        waits = true
        title.text = "Connecting"
    }

    fun wrong() {
        waits = false
        type("")
        title.text = "That didn't work. Type the code again"
    }

    fun close() {
        if (isAttachedToWindow) windows.removeViewImmediate(this)
    }

    private companion object {
        const val LENGTH = 6
        const val TYPE = "Type the code you see above"
    }
}
