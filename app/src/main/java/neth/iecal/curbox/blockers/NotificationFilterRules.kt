package neth.iecal.curbox.blockers

import neth.iecal.curbox.data.models.NotificationFilterConfig
import neth.iecal.curbox.data.models.NotificationKeywordRule

/**
 * What the notification filter knows about one notification. Built by [NotificationFilter] so
 * the rules below stay free of Android code.
 */
data class NotificationFacts(
    val packageName: String,
    val channelId: String?,
    /** The filter's own count notification. Curbox's other notifications follow the rules. */
    val isFromCurbox: Boolean,
    /** A call, an alarm, media controls, or a notification that opens a full screen. */
    val isUrgent: Boolean,
    /** Ongoing, or not swipeable. */
    val isOngoing: Boolean,
    /** The app shows up in the app drawer. System parts like Android System do not. */
    val hasLauncherEntry: Boolean,
    /** An app group in Curbox is blocking this app right now. */
    val isBlockedNow: Boolean,
    /** The type's name as shown in Android's settings. */
    val channelName: String? = null,
    /** For a conversation's own type: the type it was made from, like "Message notifications". */
    val parentChannelId: String? = null,
    /** Title and text, lowercased, for keyword rules. */
    val text: String = ""
)

object NotificationFilterRules {

    /** True when [facts] describes a notification the filter takes away. */
    fun shouldFilter(config: NotificationFilterConfig, facts: NotificationFacts): Boolean {
        if (!config.isActive || facts.isFromCurbox || facts.isUrgent) return false
        if (facts.isOngoing && !config.hideOngoing) return false

        // The allow through list only exempts from this step; the normal rules below still apply.
        if (config.filterBlockedApps && facts.isBlockedNow &&
            !config.allowsThroughWhileBlocked(facts.packageName, facts.channelId)
        ) {
            return true
        }

        val keywordRules = listOfNotNull(
            facts.channelId?.let { config.keywordsFor(facts.packageName, it) },
            facts.parentChannelId?.let { config.keywordsFor(facts.packageName, it) },
            config.keywordsFor(facts.packageName, "")
        )
        if (keywordRules.any { it.allowKeywords.containsAnyIn(facts.text) }) return false
        if (keywordRules.any { it.filterKeywords.containsAnyIn(facts.text) }) return true

        config.matchingRule(facts.packageName, facts.channelId, facts.parentChannelId, facts.channelName)
            ?.let { return !it.allow }
        if (facts.packageName in config.allowedApps) return false
        return facts.hasLauncherEntry
    }

    /**
     * Same or stricter means nothing the filter takes away now would come through after the
     * change. Reminder times and the count setting never weaken the filter.
     */
    fun isSameOrStricter(old: NotificationFilterConfig, new: NotificationFilterConfig): Boolean {
        if (!old.isActive) return true
        if (!new.isActive) return false
        fun keysOf(config: NotificationFilterConfig, allow: Boolean) = config.channelRules
            .filter { it.allow == allow }
            .map { Triple(it.packageName, it.channelId, it.channelName.lowercase()) }
        return old.allowedApps.containsAll(new.allowedApps) &&
            keysOf(new, allow = false).containsAll(keysOf(old, allow = false)) &&
            keysOf(old, allow = true).containsAll(keysOf(new, allow = true)) &&
            keywordsOf(old) { it.allowKeywords }.containsAll(keywordsOf(new) { it.allowKeywords }) &&
            keywordsOf(new) { it.filterKeywords }.containsAll(keywordsOf(old) { it.filterKeywords }) &&
            (!old.hideOngoing || new.hideOngoing) &&
            (!old.filterBlockedApps || new.filterBlockedApps) &&
            (!old.filterBlockedApps || old.blockedAllowThrough.containsAll(new.blockedAllowThrough))
    }

    private fun keywordsOf(
        config: NotificationFilterConfig,
        pick: (NotificationKeywordRule) -> List<String>
    ): Set<Triple<String, String, String>> =
        config.keywordRules.flatMap { rule ->
            pick(rule).map { Triple(rule.packageName, rule.channelId, it.trim().lowercase()) }
        }.toSet()

    private fun List<String>.containsAnyIn(text: String): Boolean =
        any { keyword -> keyword.isNotBlank() && text.contains(keyword.trim().lowercase()) }
}
