package neth.iecal.curbox.blockers

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import neth.iecal.curbox.data.models.QuickBrowserConfig
import neth.iecal.curbox.hardcoded.FULL_BROWSER_ACTIVITIES
import neth.iecal.curbox.hardcoded.QUICK_TAB_ACTIVITIES
import neth.iecal.curbox.hardcoded.QUICK_TAB_OR_WEB_APP_ACTIVITIES
import neth.iecal.curbox.hardcoded.WEB_APP_ACTIVITIES
import neth.iecal.curbox.hardcoded.WEB_APP_LAUNCHER_ACTIVITIES
import neth.iecal.curbox.utils.QuickBrowserApps

/**
 * Tracks which browser screen is in front (full window, quick window or web app) and which
 * app opened a quick window. Called from the accessibility thread only.
 */
class QuickBrowserTracker(private val context: Context) {

    companion object {
        /** How long an unknown browser screen may stay unblocked while it reports itself. */
        const val SCREEN_WAIT_MS = 3_000L
        /** How often an unknown screen is checked again while waiting. */
        const val SCREEN_RECHECK_MS = 300L
        /** A web app launcher seen this recently means the next shared screen is a web app. */
        private const val WEB_APP_LAUNCH_WINDOW_MS = 3_000L
        /** How far back the usage log is read for the browser's latest screen. */
        private const val USAGE_LOOKBACK_MS = 5_000L
        private const val USAGE_QUERY_INTERVAL_MS = 250L
    }

    private data class Visit(val screen: BrowserScreen, val opener: String?)

    /** The last screen seen per browser. Kept after leaving, to know a window again on return. */
    private val visits = HashMap<String, Visit>()

    /** Browsers whose screen was seen since they last came to the front. */
    private val freshBrowsers = HashSet<String>()

    private val webAppLaunchAt = HashMap<String, Long>()

    private var foregroundPackage = ""
    private var previousForegroundPackage = ""
    private var foregroundSince = 0L
    private var lastUsageQueryAt = 0L

    private val usageStatsManager = context.getSystemService(UsageStatsManager::class.java)

    /** Launchers, which also show Recents. Settings' fallback home screen has a negative priority. */
    private val homePackages: Set<String> by lazy {
        context.packageManager
            .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .filter { it.priority >= 0 }
            .map { it.activityInfo.packageName }
            .toSet()
    }

    /**
     * Reads the screen class from a window change. Returns true when the browser's screen
     * changed, so the caller checks it again even though the package did not change.
     */
    fun onWindowEvent(event: AccessibilityEvent, packageName: String, now: Long): Boolean {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return false
        val activityClass = event.className?.toString() ?: return false
        return onScreenClass(packageName, activityClass, now)
    }

    private fun onScreenClass(packageName: String, activityClass: String, at: Long): Boolean {
        if (activityClass in WEB_APP_LAUNCHER_ACTIVITIES) {
            webAppLaunchAt[packageName] = at
            return false
        }
        val screen = when (activityClass) {
            in FULL_BROWSER_ACTIVITIES -> BrowserScreen.FULL
            in QUICK_TAB_ACTIVITIES -> BrowserScreen.QUICK_TAB
            in WEB_APP_ACTIVITIES -> BrowserScreen.WEB_APP
            in QUICK_TAB_OR_WEB_APP_ACTIVITIES ->
                if (at - (webAppLaunchAt[packageName] ?: 0L) <= WEB_APP_LAUNCH_WINDOW_MS) BrowserScreen.WEB_APP
                else BrowserScreen.QUICK_TAB
            // Menus, dialogs and other screens keep the screen already known
            else -> return false
        }

        val previous = visits[packageName]
        val wasFresh = packageName in freshBrowsers
        val visit = visitFor(packageName, screen, activityClass, previous, wasFresh)
        visits[packageName] = visit
        freshBrowsers.add(packageName)
        return !wasFresh || visit != previous
    }

    private fun visitFor(
        packageName: String,
        screen: BrowserScreen,
        activityClass: String,
        previous: Visit?,
        wasFresh: Boolean
    ): Visit {
        if (screen != BrowserScreen.QUICK_TAB) return Visit(screen, null)

        // A link app often passes through the browser's own launch screen first,
        // so the opener is the app before the browser came to the front.
        val cameFrom = when {
            packageName != foregroundPackage -> foregroundPackage
            wasFresh -> packageName
            else -> previousForegroundPackage
        }
        val isReturning = cameFrom.isEmpty() || cameFrom == packageName || cameFrom in homePackages
        if (!isReturning) return Visit(BrowserScreen.QUICK_TAB, cameFrom)

        // Back from Home or Recents: the same window as before
        if (previous != null && previous.screen != BrowserScreen.FULL) return previous
        // Opened from the home screen with no web app launch seen: an installed web app
        if (activityClass in QUICK_TAB_OR_WEB_APP_ACTIVITIES) return Visit(BrowserScreen.WEB_APP, null)
        return Visit(BrowserScreen.QUICK_TAB, null)
    }

    /** Call for each app that comes to the front. */
    fun onForegroundPackage(packageName: String, now: Long) {
        if (packageName == foregroundPackage) return
        previousForegroundPackage = foregroundPackage
        foregroundPackage = packageName
        foregroundSince = now
        freshBrowsers.retainAll { it == packageName }
    }

    fun decide(config: QuickBrowserConfig, packageName: String, now: Long): QuickBrowserDecision {
        if (!config.isEnabled) return QuickBrowserDecision.APPLY_RULES
        if (!QuickBrowserApps.supportsQuickWindows(context.packageManager, packageName)) {
            return QuickBrowserDecision.APPLY_RULES
        }
        if (packageName !in freshBrowsers) readScreenFromUsageLog(packageName, now)
        val visit = if (packageName in freshBrowsers) visits[packageName] else null
        val isWaitOver = packageName != foregroundPackage || now >= waitEndsAt()
        return QuickBrowserGate.decide(config, visit?.screen, visit?.opener, isWaitOver)
    }

    /** When to check an unknown screen of the browser in front again. */
    fun nextRecheckAt(now: Long): Long = minOf(now + SCREEN_RECHECK_MS, waitEndsAt() + 50L)

    private fun waitEndsAt(): Long = foregroundSince + SCREEN_WAIT_MS

    /**
     * A browser starting cold reports its window late, but Android's usage log already has
     * the screen it resumed. Curbox has usage access for its usage limits.
     */
    @Suppress("DEPRECATION") // MOVE_TO_FOREGROUND is ACTIVITY_RESUMED, which needs API 29
    private fun readScreenFromUsageLog(packageName: String, now: Long) {
        if (now - lastUsageQueryAt < USAGE_QUERY_INTERVAL_MS) return
        lastUsageQueryAt = now
        val events = try {
            usageStatsManager?.queryEvents(now - USAGE_LOOKBACK_MS, now + 1L)
        } catch (e: Exception) {
            Log.w("QuickBrowserTracker", "Usage log not readable", e)
            null
        } ?: return

        var screenClass: String? = null
        var screenAt = 0L
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.packageName != packageName ||
                event.eventType != UsageEvents.Event.MOVE_TO_FOREGROUND
            ) continue
            val activityClass = event.className ?: continue
            if (activityClass in WEB_APP_LAUNCHER_ACTIVITIES) {
                webAppLaunchAt[packageName] = event.timeStamp
            } else {
                screenClass = activityClass
                screenAt = event.timeStamp
            }
        }
        screenClass?.let { onScreenClass(packageName, it, screenAt) }
    }
}
