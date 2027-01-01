package nl.phonekit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** One ring: how full or how warm something is. [much] means you may want to look at it. */
class Gauge(val name: String, val part: Float, val words: String, val much: Boolean)

fun degrees(t: Float) = "${t.roundToInt()}°"

fun gauges(v: Vitals): List<Gauge> {
    fun full(name: String, used: Long, all: Long, much: Float) = (used.toFloat() / all.coerceAtLeast(1)).let { Gauge(name, it, "${(it * 100).roundToInt()}%", it > much) }
    val cpu = v.cpu
    return listOf(
        Gauge("Battery", v.battery / 100f, "${v.battery}%", v.battery <= 15 && !v.charging),
        full("Memory", v.memory, v.memoryAll, .92f),
        full("Storage", v.storage, v.storageAll, .9f),
        // Without the permission there is only the battery, which is a good deal cooler.
        if (cpu != null) Gauge("CPU", cpu / 100, degrees(cpu), cpu >= 85) else Gauge("Warmth", v.batteryHeat / 60, degrees(v.batteryHeat), v.batteryHeat >= 43),
    )
}

/** Battery, memory, storage and temperature, like Device care. With more room there is more of it. */
@Composable
fun DeviceWidget(modifier: Modifier) {
    val kit = LocalKit.current
    val v = DeviceBox.now
    if (v == null) return Box(modifier)
    val all = gauges(v)
    BoxWithConstraints(modifier.clearAndSetSemantics { contentDescription = "Phone: " + all.joinToString { "${it.name} ${it.words}" } }.padding(12.dp, 10.dp), Alignment.Center) {
        val big = LocalDensity.current.fontScale
        val lines = facts(v)
        val square = maxWidth < 200.dp && maxHeight > 130.dp
        val rows = if (square) 2 else 1
        // One line of words below is worth more than a bigger ring.
        val room = ((maxHeight - 104.dp * big * rows) / (22.dp * big)).toInt().coerceIn(0, lines.size)
        val high = (maxHeight - 22.dp * big * room) / rows
        val wide = maxWidth / (all.size / rows)
        // A name never gets wider than its ring has room for.
        val name = with(LocalDensity.current) { min(13.sp.toDp(), (wide - 3.dp) / 4).toSp() }
        // Bigger words when everything fits twice as high.
        val line = if (maxHeight - 104.dp * big * rows > 30.dp * big * lines.size) 17 else 14
        val ring = min(wide - 10.dp, high - 22.dp * big).coerceIn(24.dp, 92.dp)
        Column(Modifier.fillMaxSize(), Arrangement.SpaceEvenly) {
            all.chunked(all.size / rows).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    for (g in row) Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Ring(g, ring)
                        BasicText(
                            g.name, Modifier.padding(top = 3.dp), TextStyle(Color(kit.quiet), name, FontWeight(500), fontFamily = figtree), softWrap = false, maxLines = 1,
                        )
                    }
                }
            }
            if (room > 0) Column(Modifier.padding(horizontal = 8.dp), Arrangement.spacedBy(if (line > 14) 5.dp else 0.dp)) { for ((what, now) in lines.take(room)) Fact(what, now, line) }
        }
    }
}

private fun facts(v: Vitals) = listOfNotNull(
    v.busy?.let { "Processor in use" to "$it%" },
    v.gpu?.let { "Graphics chip" to degrees(it) },
    "Battery" to degrees(v.batteryHeat),
    v.skin?.let { "Outside of the phone" to degrees(it) },
    "Free storage" to gigabytes(v.storageAll - v.storage),
    "On since" to lasting(v.up),
)

@Composable
fun Fact(name: String, what: String, size: Int) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    Words(name, size, size + 6, 400, Modifier.weight(1f), Color(LocalKit.current.quiet))
    Words(what, size, size + 6, 600)
}

private val HOT = Color(0xFFFF7A59)

@Composable
fun Ring(g: Gauge, size: Dp) {
    val kit = LocalKit.current
    val colour = if (g.much) HOT else Color(kit.accent)
    Box(Modifier.size(size), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = this.size.width * .1f
            val at = Offset(w / 2, w / 2)
            val s = Size(this.size.width - w, this.size.height - w)
            drawArc(Color(kit.control), 0f, 360f, false, at, s, style = Stroke(w))
            drawArc(colour, -90f, 360 * g.part.coerceIn(.01f, 1f), false, at, s, style = Stroke(w, cap = StrokeCap.Round))
        }
        // The number has to fit in the ring, also when letters are big.
        val letters = with(LocalDensity.current) { (size * .25f).toSp() }
        BasicText(g.words, style = TextStyle(Color(kit.text), letters, FontWeight(600), fontFamily = figtree), maxLines = 1)
    }
}

/** Storage is counted in thousands, like on the box of the phone. */
fun gigabytes(bytes: Long) = (bytes / 1e9).let { if (it < 10) "%.1f GB".format(it) else "${it.roundToInt()} GB" }

fun lasting(ms: Long): String {
    val minutes = ms / 60_000
    return when {
        minutes < 60 -> "$minutes min"
        minutes < 48 * 60 -> "${minutes / 60} h ${minutes % 60} min"
        else -> "${minutes / 1440} days"
    }
}
