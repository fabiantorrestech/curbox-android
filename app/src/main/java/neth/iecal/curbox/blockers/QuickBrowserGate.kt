package neth.iecal.curbox.blockers

import neth.iecal.curbox.data.models.QuickBrowserConfig
import neth.iecal.curbox.data.models.QuickBrowserOpenerMode

/** The kind of browser screen in front. */
enum class BrowserScreen { FULL, QUICK_TAB, WEB_APP }

enum class QuickBrowserDecision {
    /** Do not block this screen for the group. */
    LET_THROUGH,
    /** Apply the group's normal rules. */
    APPLY_RULES,
    /** The screen is not known yet. Check again shortly. */
    WAIT
}

/** Rules only, no Android code: whether a group's browser block applies to the screen in front. */
object QuickBrowserGate {

    /**
     * @param screen the screen in front, or null while it is not known yet
     * @param opener the app that opened a quick window, or null when unknown
     * @param isWaitOver true once an unknown screen has had time to report itself
     */
    fun decide(
        config: QuickBrowserConfig,
        screen: BrowserScreen?,
        opener: String?,
        isWaitOver: Boolean
    ): QuickBrowserDecision {
        if (!config.isEnabled) return QuickBrowserDecision.APPLY_RULES
        return when (screen) {
            null -> if (isWaitOver) QuickBrowserDecision.APPLY_RULES else QuickBrowserDecision.WAIT
            BrowserScreen.FULL -> QuickBrowserDecision.APPLY_RULES
            BrowserScreen.WEB_APP ->
                if (config.allowWebApps) QuickBrowserDecision.LET_THROUGH else QuickBrowserDecision.APPLY_RULES
            BrowserScreen.QUICK_TAB ->
                if (isOpenerAllowed(config, opener)) QuickBrowserDecision.LET_THROUGH
                else QuickBrowserDecision.APPLY_RULES
        }
    }

    fun isOpenerAllowed(config: QuickBrowserConfig, opener: String?): Boolean =
        when (config.openerMode) {
            QuickBrowserOpenerMode.ALL -> true
            QuickBrowserOpenerMode.ONLY -> opener != null && opener in config.onlyOpeners
            QuickBrowserOpenerMode.EXCEPT -> opener == null || opener !in config.exceptOpeners
        }
}
