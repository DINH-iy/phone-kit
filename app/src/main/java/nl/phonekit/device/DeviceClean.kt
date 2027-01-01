package nl.phonekit

import android.app.ActivityManager
import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Closes what isn't used, like Clean now on a Samsung. Since Android 14 an app may not do that to other apps. So it goes
 * through the helper of Separate app sound when that runs, and otherwise through the Clear all button of recent apps.
 */
object DeviceClean {
    enum class Way { BACKGROUND, RECENTS, NONE }

    var busy by mutableStateOf(false)
        private set

    fun way() = if (Sound.ready) Way.BACKGROUND else if (ClearAllService.there()) Way.RECENTS else Way.NONE

    private fun free(c: Context) = ActivityManager.MemoryInfo().also { c.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.availMem

    /** It goes on when its screen closes, as recent apps comes over it. */
    fun start(from: Context) {
        if (busy) return
        val c = from.applicationContext
        busy = true
        MainScope().launch {
            try {
                val before = free(c)
                // A helper from before an update doesn't know this yet.
                if (Sound.ask(SoundHelper.CLEAN) { readInt() } != 1) ClearAllService.clear()
                // Android needs a moment to get the memory back.
                var most = before
                repeat(6) { delay(500); most = maxOf(most, free(c)) }
                val more = (most - before) / 1048576
                Toast.makeText(c, if (more < 50) "Already clean" else "%s free".format(if (more < 1000) "$more MB more" else "%.1f GB more".format(more / 1024f)), Toast.LENGTH_LONG).show()
            } finally {
                busy = false
            }
        }
    }
}
