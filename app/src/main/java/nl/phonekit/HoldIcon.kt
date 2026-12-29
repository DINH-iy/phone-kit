package nl.phonekit

import android.content.Context

/**
 * What holding an app on the home screen does: open the screen that changes its icon. The list is the row of icons at
 * the top of that screen: the whole dock, or the apps of the same page or folder.
 *
 * FOR THE MAIN AGENT: this is the only place. As soon as IconActivity (branch stage5-icons) is in, make it
 * { c, app, near -> IconActivity.open(c, app, near) }. While it is null, holding an app does nothing.
 */
val changeIcon: ((c: Context, app: App, near: List<App>) -> Unit)? = null
