package nl.phonekit

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The picture widget on another home screen. Each has a copy of its own, in the app. */
object OutPicture {
    fun file(c: Context, id: Int) = File(File(c.filesDir, "pictures-out"), "$id")

    /** To look at it closely. */
    fun intent(c: Context, id: Int): Intent = Intent(c, OutPictureActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)

    /** The whole picture in the middle, with round corners. An empty plate when there is none. */
    suspend fun read(c: Context, id: Int, w: Int, h: Int): Bitmap = withContext(Dispatchers.IO) {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val on = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val p = runCatching { open(c, id) { pw, ph -> min(w / pw, h / ph) } }.getOrNull()
        if (p == null) {
            val r = ROUND * c.resources.displayMetrics.density
            paint.color = Kit(c).card
            on.drawRoundRect(0f, 0f, w.toFloat(), h.toFloat(), r, r, paint)
            return@withContext out
        }
        // A small picture is made as big as the widget.
        val by = min(w.toFloat() / p.width, h.toFloat() / p.height)
        on.translate((w - p.width * by) / 2, (h - p.height * by) / 2)
        on.scale(by, by)
        paint.shader = BitmapShader(p, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val r = min(p.width, p.height) * .09f
        on.drawRoundRect(0f, 0f, p.width.toFloat(), p.height.toFloat(), r, r, paint)
        out
    }

    /** Slow. [by] gets how big it is and says how much of that is needed. */
    fun open(c: Context, id: Int, by: (Float, Float) -> Float): Bitmap = decode(ImageDecoder.createSource(file(c, id)), by)

    private fun decode(from: ImageDecoder.Source, by: (Float, Float) -> Float) = ImageDecoder.decodeBitmap(from) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        val w = info.size.width.toFloat()
        val h = info.size.height.toFloat()
        val much = by(w, h)
        if (much < 1) d.setTargetSize(max(1, (w * much).roundToInt()), max(1, (h * much).roundToInt()))
    }

    /** Slow. Not bigger than the screen can show. */
    fun copy(c: Context, from: Uri, id: Int): Boolean = runCatching {
        val m = c.resources.displayMetrics
        val p = decode(ImageDecoder.createSource(c.contentResolver, from)) { w, h -> max(m.widthPixels, m.heightPixels) / max(w, h) }
        val to = file(c, id)
        to.parentFile!!.mkdirs()
        val new = File(to.path + ".new")
        new.outputStream().use { check(p.compress(Bitmap.CompressFormat.WEBP_LOSSY, 90, it)) }
        check(new.renameTo(to))
    }.isSuccess
}

/** Lets you choose the picture when the widget is new or you want another one, and shows it big after a tap. */
class OutPictureActivity : ComponentActivity() {
    private val id by lazy { intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) }
    private val scope = Out.scope

    private val pick = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@registerForActivityResult finish()
        scope.launch {
            val good = withContext(Dispatchers.IO) { OutPicture.copy(applicationContext, uri, id) }
            if (good) {
                setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                Out.draw(applicationContext, Own.PICTURE, id)
            } else Toast.makeText(applicationContext, "This picture can't be read", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setResult(Activity.RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        if (AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider?.className != OutPhoto::class.java.name) return finish()
        if (intent.action == AppWidgetManager.ACTION_APPWIDGET_CONFIGURE || !OutPicture.file(this, id).exists()) {
            if (state == null) pick.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
            return
        }
        enableEdgeToEdge()
        scope.launch {
            val p = withContext(Dispatchers.IO) { runCatching { OutPicture.open(applicationContext, id) { _, _ -> 1f }.asImageBitmap() }.getOrNull() } ?: return@launch finish()
            setContent {
                var zoom by remember { mutableFloatStateOf(1f) }
                var at by remember { mutableStateOf(Offset.Zero) }
                Box(
                    Modifier.fillMaxSize().background(Color.Black)
                        .pointerInput(Unit) { detectTapGestures { finish() } }
                        .pointerInput(Unit) {
                            detectTransformGestures { _, move, more, _ ->
                                zoom = (zoom * more).coerceIn(1f, 6f)
                                val x = size.width * (zoom - 1) / 2
                                val y = size.height * (zoom - 1) / 2
                                at = Offset((at.x + move.x).coerceIn(-x, x), (at.y + move.y).coerceIn(-y, y))
                            }
                        },
                ) {
                    Image(p, "Picture", Modifier.fillMaxSize().graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = at.x; translationY = at.y }, contentScale = ContentScale.Fit)
                }
            }
        }
    }
}
