package neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.notification_filter

import android.content.Context
import android.graphics.drawable.Drawable

/** App names and icons for the filter screens, looked up once per package. */
class AppLabels(context: Context) {

    private val packageManager = context.applicationContext.packageManager
    private val labels = HashMap<String, String>()
    private val icons = HashMap<String, Drawable?>()

    fun labelOf(packageName: String): String = labels.getOrPut(packageName) {
        runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
        }.getOrDefault(packageName)
    }

    fun iconOf(packageName: String): Drawable? = icons.getOrPut(packageName) {
        runCatching { packageManager.getApplicationIcon(packageName) }.getOrNull()
    }

    fun hasLauncherEntry(packageName: String): Boolean =
        runCatching { packageManager.getLaunchIntentForPackage(packageName) != null }.getOrDefault(true)
}
