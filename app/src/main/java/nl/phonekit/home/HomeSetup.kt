package nl.phonekit

import android.Manifest
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

@Composable
fun HomeAppPermission() {
    val c = LocalContext.current
    var on by checkedOnReturn { isHomeApp(c) }
    Permission("Home app", "Opens this home screen when you go home.", HOUSE, on, askForHome()) {
        homeScreen(c, false)
        on = isHomeApp(c)
    }
}

/** The home screen on the Phone Kit page. On means that Phone Kit is the home app. */
@Composable
fun HomeRow() {
    val c = LocalContext.current
    val ask = askForHome()
    var on by checkedOnReturn { isHomeApp(c) }
    PartRow("Home screen", "Pages, dock and all apps", HOUSE, on, true, {}, null) {
        if (it) ask() else {
            homeScreen(c, false)
            on = isHomeApp(c)
        }
    }
}

@Composable
fun WeatherRow(fix: () -> Unit) {
    val c = LocalContext.current
    var on by remember { mutableStateOf(Switches.on(c, Part.WEATHER)) }
    PartRow(
        "Weather", "Widgets, Rain and alerts", CLOUD,
        on, checkedOnReturn { WeatherBox.allowed(c) }.value, fix, null,
    ) {
        on = it
        Switches.set(c, Part.WEATHER, it)
        if (!it) WeatherBox.forget(c)
    }
}

const val CLOUD = "M7.5 14.5a4 4 0 0 1 .2-8A5.5 5.5 0 0 1 18 8a3.3 3.3 0 0 1-.5 6.5zM8.5 17.5l-1 2.5M12.5 17.5l-1 2.5M16.5 17.5l-1 2.5"
private const val HOUSE = "M4 11l8-7 8 7v7.5a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2zM9.5 20.5v-6h5v6"

/** Asks to become the home app. */
@Composable
fun askForHome(): () -> Unit {
    val c = LocalContext.current
    val asked = remember { longArrayOf(0) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (!isHomeApp(c) && silent(asked)) c.startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
    }
    return {
        homeScreen(c, true)
        asked[0] = SystemClock.uptimeMillis()
        ask.launch(c.getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_HOME))
    }
}

/**
 * An app can't stop being the home app by itself. But when its home screen doesn't exist for Android any more, Android
 * goes back to Google's. The pages and folders stay in their file.
 */
private fun homeScreen(c: Context, on: Boolean) = c.packageManager.setComponentEnabledSetting(
    ComponentName(c, HomeActivity::class.java),
    if (on) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
    PackageManager.DONT_KILL_APP,
)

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
        checkedOnReturn { WeatherBox.allowed(c) }.value, askForPlace(),
    )
}

fun isHomeApp(c: Context) = c.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME) &&
    c.packageManager.getComponentEnabledSetting(ComponentName(c, HomeActivity::class.java)) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED

/** Looks again each time this screen comes back, because the answer is given on a screen of Android. */
@Composable
private fun checkedOnReturn(look: () -> Boolean): MutableState<Boolean> {
    val now = remember { mutableStateOf(look()) }
    LifecycleResumeEffect(Unit) {
        now.value = look()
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
