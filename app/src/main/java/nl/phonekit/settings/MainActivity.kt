package nl.phonekit

import android.content.ComponentName
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

private enum class Page { KIT, BUTTONS, FOLDERS, EDGE, SOUND, CONNECT, PERMISSIONS, SETUP }

class MainActivity : ComponentActivity() {
    private var access by mutableStateOf(false)
    private var onTop by mutableStateOf(false)
    private var clearAll by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        check()
        val first = if (intent.hasExtra("edge_panel")) Page.EDGE else if (intent.hasExtra("sound")) Page.SOUND else if (access) Page.KIT else Page.SETUP
        setContent {
            // The activity restarts on a dark, light or theme colour change, so this is always current.
            KitTheme(Kit(this)) {
                var page by rememberSaveable { mutableStateOf(first) }
                // Kept here, so you come back where you were.
                val scroll = rememberScrollState()
                val kitPage = { page = Page.KIT }
                BackHandler(page != Page.KIT && page != first, kitPage)
                when (page) {
                    Page.KIT -> KitScreen(
                        access, clearAll, scroll, back = ::finish, buttons = { page = Page.BUTTONS }, folders = { page = Page.FOLDERS },
                        edge = { page = Page.EDGE }, sound = { page = Page.SOUND }, connect = { page = Page.CONNECT }, permissions = { page = Page.PERMISSIONS }, setClearAll = ::switchClearAll,
                    )
                    Page.BUTTONS -> ButtonsScreen(clearAll, ::switchClearAll, kitPage)
                    Page.FOLDERS -> FolderScreen(kitPage)
                    Page.CONNECT -> ConnectScreen(kitPage)
                    Page.EDGE -> EdgePanelScreen(kitPage)
                    Page.SOUND -> SoundScreen(kitPage)
                    Page.PERMISSIONS -> PermissionScreen(kitPage)
                    Page.SETUP -> SetupScreen(
                        access, onTop,
                        allowAccess = { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                        allowOnTop = {
                            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                        },
                        next = kitPage,
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, changed)
    }

    override fun onStop() {
        contentResolver.unregisterContentObserver(changed)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        check()
    }

    private val changed = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(self: Boolean) = check()
    }

    private fun check() {
        access = isOn(StripService::class.java)
        clearAll = isOn(ClearAllService::class.java)
        onTop = Settings.canDrawOverlays(this)
    }

    private fun open(i: Intent) = startActivity(i)

    /** Android lets an app switch its own service off, but only the user can switch it on, in Android's settings. */
    private fun switchClearAll(on: Boolean) {
        if (on || !ClearAllService.stop()) open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    /** Android's list of running services leaves out ours for a while after an update, so this looks at what is allowed. */
    private fun isOn(service: Class<*>) = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == ComponentName(this, service) }
}
