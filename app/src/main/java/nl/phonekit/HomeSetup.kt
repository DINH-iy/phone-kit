package nl.phonekit

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

/** The two cards for the home screen in "Set up Phone Kit". */
@Composable
fun HomeAppPermission() {
    val c = LocalContext.current
    val asked = remember { longArrayOf(0) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (!isHomeApp(c) && silent(asked)) c.startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
    }
    Permission(
        "Home app", "Opens Phone Kit when you go home.",
        "M4 11l8-7 8 7v7.5a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2zM9.5 20.5v-6h5v6",
        checkedOnReturn { isHomeApp(c) },
    ) {
        asked[0] = SystemClock.uptimeMillis()
        ask.launch(c.getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_HOME))
    }
}

/**
 * After saying no twice Android stops asking. An answer this quick was not given by a person, so then the phone's own
 * settings are the only way.
 */
private fun silent(asked: LongArray) = SystemClock.uptimeMillis() - asked[0] < 400

@Composable
fun PlacePermission() {
    val c = LocalContext.current
    Permission(
        "Location", "Shows the weather where you are.",
        "M12 21c-4.5-4.6-6.8-7.9-6.8-11a6.8 6.8 0 0 1 13.6 0c0 3.1-2.3 6.4-6.8 11zM9.6 10a2.4 2.4 0 1 0 4.8 0a2.4 2.4 0 1 0 -4.8 0Z",
        checkedOnReturn { WeatherBox.allowed(c) }, askForPlace(),
    )
}

fun isHomeApp(c: Context) = c.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)

/** Looks again each time this screen comes back, because the answer is given on a screen of Android. */
@Composable
private fun checkedOnReturn(look: () -> Boolean): Boolean {
    var now by remember { mutableStateOf(look()) }
    LifecycleResumeEffect(Unit) {
        now = look()
        onPauseOrDispose { }
    }
    return now
}

/** Asks for the rough location. */
@Composable
fun askForPlace(): () -> Unit {
    val c = LocalContext.current
    val asked = remember { longArrayOf(0) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes ->
        if (!yes && silent(asked)) c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")))
    }
    return {
        asked[0] = SystemClock.uptimeMillis()
        ask.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
    }
}
