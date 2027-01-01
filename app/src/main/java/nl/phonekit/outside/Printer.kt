package nl.phonekit

import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Makes a picture of something that is normally on the screen. Android only draws in a window, so there is one for a moment
 * on a display that nobody sees.
 */
object Printer {
    private class Life : SavedStateRegistryOwner {
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle = LifecycleRegistry(this)
        override val savedStateRegistry get() = saved.savedStateRegistry
        init { saved.performRestore(null) }
    }

    /** Whoever draws waits until its last picture is taken away. That may not be the main thread, or both wait for ever. */
    private val taker by lazy { Handler(HandlerThread("taker").apply { start() }.looper) }

    /** Null when it didn't work in time. [w] and [h] are in pixels. Call it on the main thread. */
    suspend fun print(c: Context, w: Int, h: Int, spots: Spots, what: @Composable () -> Unit): Bitmap? {
        val paper = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        paper.setOnImageAvailableListener({ runCatching { it.acquireLatestImage()?.close() } }, taker)
        val display = c.getSystemService(DisplayManager::class.java).createVirtualDisplay(
            "widget", w, h, c.resources.displayMetrics.densityDpi, paper.surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
        )
        val life = Life()
        var window: Presentation? = null
        try {
            val done = CompletableDeferred<Bitmap?>()
            window = Presentation(c, display.display, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
            val view = ComposeView(window.context)
            view.setViewTreeLifecycleOwner(life)
            view.setViewTreeSavedStateRegistryOwner(life)
            view.setContent {
                val layer = rememberGraphicsLayer()
                CompositionLocalProvider(LocalSpots provides spots) {
                    KitTheme(Kit(c)) {
                        Box(Modifier.fillMaxSize().drawWithContent {
                            layer.record { this@drawWithContent.drawContent() }
                            drawLayer(layer)
                        }) { what() }
                    }
                }
                LaunchedEffect(Unit) {
                    // The sizes are known after the first, and what depends on them is there after the second.
                    repeat(4) { withFrameNanos { } }
                    done.complete(runCatching { layer.toImageBitmap().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false) }.getOrNull())
                }
            }
            window.setContentView(view)
            window.window!!.decorView.setViewTreeLifecycleOwner(life)
            window.window!!.decorView.setViewTreeSavedStateRegistryOwner(life)
            window.window!!.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            life.lifecycle.currentState = Lifecycle.State.RESUMED
            window.show()
            return withTimeoutOrNull(3000) { done.await() }
        } finally {
            life.lifecycle.currentState = Lifecycle.State.DESTROYED
            runCatching { window?.dismiss() }
            display.release()
            paper.close()
        }
    }
}
