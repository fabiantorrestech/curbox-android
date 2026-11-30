package neth.iecal.curbox.ui.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import neth.iecal.curbox.R
import neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.notification_filter.FilteredNotificationsFragment
import neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.notification_filter.NotificationAppTypesFragment
import neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.notification_filter.NotificationAppsFragment
import neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.notification_filter.NotificationChannelsFragment
import neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.notification_filter.NotificationFilterSettingsFragment

/** Hosts the notification filter's screens: the filtered list, its settings, and channel rules. */
class NotificationFilterActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SCREEN = "screen"
        const val SCREEN_LIST = "list"
        const val SCREEN_SETTINGS = "settings"
        const val SCREEN_CHANNELS = "channels"
        const val SCREEN_APP_TYPES = "app_types"
        const val SCREEN_APPS = "apps"

        fun intentFor(context: Context, screen: String): Intent =
            Intent(context, NotificationFilterActivity::class.java).putExtra(EXTRA_SCREEN, screen)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_notification_filter)
        val root = findViewById<android.view.View>(R.id.notificationFilterRoot)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = bars.bottom)
            insets
        }
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.notificationFilterContainer, fragmentFor(intent.getStringExtra(EXTRA_SCREEN)))
                .commit()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        supportFragmentManager.popBackStack(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
        supportFragmentManager.beginTransaction()
            .replace(R.id.notificationFilterContainer, fragmentFor(intent.getStringExtra(EXTRA_SCREEN)))
            .commit()
    }

    fun open(screen: String) {
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(
                android.R.anim.fade_in, android.R.anim.fade_out,
                android.R.anim.fade_in, android.R.anim.fade_out
            )
            .replace(R.id.notificationFilterContainer, fragmentFor(screen))
            .addToBackStack(screen)
            .commit()
    }

    /** Opens the apps screen: allowed apps, or apps for the persistent section. */
    fun openApps(stripMode: Boolean) {
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(
                android.R.anim.fade_in, android.R.anim.fade_out,
                android.R.anim.fade_in, android.R.anim.fade_out
            )
            .replace(R.id.notificationFilterContainer, NotificationAppsFragment.newInstance(stripMode))
            .addToBackStack(SCREEN_APPS)
            .commit()
    }

    /** Opens the screen with every type seen from one app. */
    fun openAppTypes(packageName: String) {
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(
                android.R.anim.fade_in, android.R.anim.fade_out,
                android.R.anim.fade_in, android.R.anim.fade_out
            )
            .replace(R.id.notificationFilterContainer, NotificationAppTypesFragment.newInstance(packageName))
            .addToBackStack(SCREEN_APP_TYPES)
            .commit()
    }

    fun close() {
        if (supportFragmentManager.backStackEntryCount > 0) supportFragmentManager.popBackStack() else finish()
    }

    private fun fragmentFor(screen: String?): Fragment = when (screen) {
        SCREEN_LIST -> FilteredNotificationsFragment()
        SCREEN_CHANNELS -> NotificationChannelsFragment()
        else -> NotificationFilterSettingsFragment()
    }
}
