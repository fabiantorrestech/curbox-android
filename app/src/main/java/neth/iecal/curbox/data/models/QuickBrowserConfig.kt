package neth.iecal.curbox.data.models

/** Which apps may open a quick browser window while the browser is blocked. */
enum class QuickBrowserOpenerMode { ALL, ONLY, EXCEPT }

/**
 * Per app group: a blocked browser may still show a quick window that another app opens
 * (a sign in or a link tab) or an installed web app. The full browser window stays blocked.
 */
data class QuickBrowserConfig(
    val isEnabled: Boolean = true,
    val allowWebApps: Boolean = true,
    val openerMode: QuickBrowserOpenerMode = QuickBrowserOpenerMode.ALL,
    /** The allowed apps when [openerMode] is ONLY. */
    val onlyOpeners: List<String> = emptyList(),
    /** The refused apps when [openerMode] is EXCEPT. */
    val exceptOpeners: List<String> = emptyList(),
) {
    /**
     * True when this config lets through no more than [old] does, so the change is not weaker.
     * Used by the settings change delay.
     */
    fun allowsNoMoreThan(old: QuickBrowserConfig): Boolean {
        if (!isEnabled) return true
        if (!old.isEnabled) return false
        if (allowWebApps && !old.allowWebApps) return false
        return when (openerMode) {
            QuickBrowserOpenerMode.ALL -> old.openerMode == QuickBrowserOpenerMode.ALL
            QuickBrowserOpenerMode.ONLY -> when (old.openerMode) {
                QuickBrowserOpenerMode.ALL -> true
                QuickBrowserOpenerMode.ONLY -> old.onlyOpeners.containsAll(onlyOpeners)
                QuickBrowserOpenerMode.EXCEPT -> onlyOpeners.none { it in old.exceptOpeners }
            }
            QuickBrowserOpenerMode.EXCEPT -> when (old.openerMode) {
                QuickBrowserOpenerMode.ALL -> true
                QuickBrowserOpenerMode.ONLY -> false
                QuickBrowserOpenerMode.EXCEPT -> exceptOpeners.containsAll(old.exceptOpeners)
            }
        }
    }
}
