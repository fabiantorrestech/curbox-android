package neth.iecal.curbox.utils

import android.content.ComponentName
import android.content.pm.PackageManager
import neth.iecal.curbox.hardcoded.FULL_BROWSER_ACTIVITIES

/** Browsers whose quick windows Curbox can tell apart from the full browser. */
object QuickBrowserApps {

    private val cache = HashMap<String, Boolean>()

    @Synchronized
    fun supportsQuickWindows(packageManager: PackageManager, packageName: String): Boolean =
        cache.getOrPut(packageName) {
            FULL_BROWSER_ACTIVITIES.any { activityClass ->
                hasActivity(packageManager, packageName, activityClass)
            }
        }

    @Suppress("DEPRECATION")
    private fun hasActivity(packageManager: PackageManager, packageName: String, activityClass: String): Boolean =
        try {
            packageManager.getActivityInfo(ComponentName(packageName, activityClass), 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
}
