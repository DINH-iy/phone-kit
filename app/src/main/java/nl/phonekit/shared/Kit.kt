package nl.phonekit

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color

/** Colours from docs/design/SPEC.md. Greys are fixed; the rest are the phone's live theme colours. */
class Kit(c: Context) {
    val dark = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    private fun grey(d: Long, l: Long) = (if (dark) d else l).toInt()

    val text = grey(0xFFF2F2F2, 0xFF1F1F1F)
    val quiet = grey(0xFFBABABA, 0xFF555555)
    val screen = grey(0xFF1E1E1E, 0xFFF8F8F8)
    val card = grey(0xFF2A2A2A, 0xFFE9E9E9)
    val control = grey(0xFF454545, 0xFFD2D2D2)
    val tile = grey(0xFF353535, 0xFFFFFFFF)
    val border = grey(0x47FFFFFF, 0x4D1F1F1F)

    /** Edge Panel, over a blurred background. */
    val panel = grey(0xD11E1E1E, 0xEBE6E6E6)

    /** The control colour on that panel. See-through, so it also stands out when something bright or dark shines through. */
    val onPanel = grey(0x2CFFFFFF, 0x16000000)

    /** Buttons on the solid strip: white on dark, grey on light. */
    val button = grey(0xFFFFFFFF, 0xFF4D4D4D)

    val accent = c.getColor(if (dark) android.R.color.system_primary_dark else android.R.color.system_primary_light)
    val onAccent = c.getColor(if (dark) android.R.color.system_on_primary_dark else android.R.color.system_on_primary_light)
    val icon = c.getColor(if (dark) android.R.color.system_on_primary_container_dark else android.R.color.system_accent1_700)

    /** Light theme colour, readable on a wallpaper in both modes. */
    val theme = c.getColor(android.R.color.system_primary_dark)
    private val medium = c.getColor(android.R.color.system_accent1_300)
    private val deep = c.getColor(android.R.color.system_accent1_500)

    val glow = fade(accent, if (dark) .75f else .5f)

    fun tint(t: Tint, auto: Int) = when (t) {
        Tint.AUTO -> auto
        Tint.WHITE -> Color.WHITE
        Tint.BLACK -> 0xFF10202F.toInt()
        Tint.THEME -> theme
        Tint.MEDIUM -> medium
        Tint.DEEP -> deep
    }

    companion object {
        fun fade(c: Int, a: Float) = Color.argb((Color.alpha(c) * a).toInt(), Color.red(c), Color.green(c), Color.blue(c))
    }
}
