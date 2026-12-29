package nl.phonekit

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.os.Process
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A Bluetooth device you added. [apps] are [App.key]s. The first one is the one you see, the others open behind it. */
data class Paired(val address: String, val name: String, val apps: List<String>)

/** Which apps open when something connects. [auto] are the ones for Android Auto. */
data class Connections(val auto: List<String> = emptyList(), val devices: List<Paired> = emptyList())

object ConnectStore {
    /** In the folder that Android never copies to a backup or to a new phone. */
    private fun file(c: Context) = AtomicFile(File(c.noBackupFilesDir, "connect.json"))

    fun load(c: Context): Connections = runCatching {
        val all = JSONObject(String(file(c).readFully()))
        val devices = all.getJSONArray("devices")
        Connections(apps(all.get("auto")), List(devices.length()) {
            devices.getJSONObject(it).run { Paired(getString("address"), getString("name"), apps(get("app"))) }
        })
    }.getOrDefault(Connections())

    /** The first version had one app here, or an empty text for nothing. */
    private fun apps(saved: Any): List<String> =
        if (saved is JSONArray) List(saved.length()) { saved.getString(it) } else listOf(saved as String).filter { it.isNotEmpty() }

    fun save(c: Context, all: Connections) {
        val devices = JSONArray(all.devices.map {
            JSONObject().put("address", it.address).put("name", it.name).put("app", JSONArray(it.apps))
        })
        val f = file(c)
        val out = f.startWrite()
        out.write(JSONObject().put("auto", JSONArray(all.auto)).put("devices", devices).toString().toByteArray())
        f.finishWrite(out)
        ConnectWatcher.refresh()
    }

    /** The app behind a saved [key]. Null when it is not on the phone any more. */
    fun app(c: Context, key: String): App? {
        val name = ComponentName.unflattenFromString(key) ?: return null
        return c.getSystemService(LauncherApps::class.java).getActivityList(name.packageName, Process.myUserHandle())
            .find { it.componentName == name }?.let { App(name, it.user, it.label.toString()) }
    }
}
