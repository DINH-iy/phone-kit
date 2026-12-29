package nl.phonekit

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.os.Process
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A Bluetooth device you added. [app] is an [App.key], or empty when it opens nothing. */
data class Paired(val address: String, val name: String, val app: String)

/** Which app opens when something connects. [auto] is the one for Android Auto. */
data class Connections(val auto: String = "", val devices: List<Paired> = emptyList())

object ConnectStore {
    /** In the folder that Android never copies to a backup or to a new phone. */
    private fun file(c: Context) = AtomicFile(File(c.noBackupFilesDir, "connect.json"))

    fun load(c: Context): Connections = runCatching {
        val all = JSONObject(String(file(c).readFully()))
        val devices = all.getJSONArray("devices")
        Connections(all.getString("auto"), List(devices.length()) {
            devices.getJSONObject(it).run { Paired(getString("address"), getString("name"), getString("app")) }
        })
    }.getOrDefault(Connections())

    fun save(c: Context, all: Connections) {
        val devices = JSONArray(all.devices.map {
            JSONObject().put("address", it.address).put("name", it.name).put("app", it.app)
        })
        val f = file(c)
        val out = f.startWrite()
        out.write(JSONObject().put("auto", all.auto).put("devices", devices).toString().toByteArray())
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
