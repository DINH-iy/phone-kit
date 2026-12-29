package nl.phonekit

import android.content.Context

/**
 * What holding an app on the home screen does: open the screen that changes its icon. The list is the row of icons at
 * the top of that screen: the whole dock, or the apps of the same page or folder. While it is null, holding does nothing.
 */
val changeIcon: ((c: Context, app: App, near: List<App>) -> Unit)? = { c, app, near -> IconActivity.open(c, app, near) }
