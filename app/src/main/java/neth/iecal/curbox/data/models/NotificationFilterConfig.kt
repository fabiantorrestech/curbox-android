package neth.iecal.curbox.data.models

/**
 * Notification filter: notifications from apps that are not allowed are removed as they arrive
 * and saved to a list in Curbox. Lives inside [ScheduledNotificationsConfig], so it shares that
 * setting's change delay.
 *
 * [blockedAllowThrough] holds entries made with [NotificationFilterConfig.entryFor]: a package
 * name alone, or a package and channel. They are not filtered just because an app group blocks
 * the app; the normal rules still decide.
 */
data class NotificationFilterConfig(
    val isActive: Boolean = false,
    /** True once the default allowed apps were filled in, so they are only filled in once. */
    val isSeeded: Boolean = false,
    val allowedApps: List<String> = emptyList(),
    val channelRules: List<NotificationChannelRule> = emptyList(),
    val keywordRules: List<NotificationKeywordRule> = emptyList(),
    val hideOngoing: Boolean = false,
    val filterBlockedApps: Boolean = false,
    val blockedAllowThrough: List<String> = emptyList(),
    /**
     * True: opening the list marks everything read, so the count goes back to 0. False: the count
     * only goes down as entries are opened, swiped away or cleared. Not a restriction, so not gated.
     */
    val resetCountOnOpen: Boolean = true,
    /**
     * Apps ("pkg") or types ("pkg|channel") whose ongoing notifications leave the shade and show
     * in the strip above the list. Made with [entryFor]. Not a restriction, so not gated.
     */
    val stripEntries: List<String> = emptyList(),
    /** Seven lists, Sunday first, of minutes since midnight. Not gated by the change delay. */
    val reminderMinutesByWeekday: List<List<Int>> = List(7) { emptyList() }
) {
    companion object {
        const val MAX_REMINDERS_PER_DAY = 6
        private const val SEPARATOR = "|"

        fun entryFor(packageName: String, channelId: String? = null): String =
            if (channelId.isNullOrEmpty()) packageName else packageName + SEPARATOR + channelId
    }

    /** The rule saved for exactly this type ID, for the screens. */
    fun ruleFor(packageName: String, channelId: String?): NotificationChannelRule? =
        channelRules.find { it.packageName == packageName && it.channelId.isNotEmpty() && it.channelId == channelId }

    /**
     * The rule that decides a notification: its own type, then the type a conversation was made
     * from, then a rule typed in by name.
     */
    fun matchingRule(packageName: String, channelId: String?, parentChannelId: String?, channelName: String?): NotificationChannelRule? =
        ruleFor(packageName, channelId)
            ?: parentChannelId?.let { ruleFor(packageName, it) }
            ?: channelName?.takeIf { it.isNotBlank() }?.let { name ->
                channelRules.find { it.packageName == packageName && it.channelId.isEmpty() && it.channelName.equals(name.trim(), ignoreCase = true) }
            }

    /** Keywords for one type ([channelId]) or for the whole app (empty [channelId]). */
    fun keywordsFor(packageName: String, channelId: String): NotificationKeywordRule? =
        keywordRules.find { it.packageName == packageName && it.channelId == channelId }

    fun isInStrip(packageName: String, channelId: String?): Boolean =
        entryFor(packageName) in stripEntries ||
            (!channelId.isNullOrEmpty() && entryFor(packageName, channelId) in stripEntries)

    fun allowsThroughWhileBlocked(packageName: String, channelId: String?): Boolean =
        entryFor(packageName) in blockedAllowThrough ||
            (channelId != null && entryFor(packageName, channelId) in blockedAllowThrough)

    fun remindersFor(dayOfWeekSundayFirst: Int): List<Int> =
        reminderMinutesByWeekday.getOrNull(dayOfWeekSundayFirst).orEmpty()
}

/**
 * [allow] true always lets this channel through; false always filters it. A rule with an empty
 * [channelId] was typed in by hand and matches the type's name as shown in Android's settings.
 */
data class NotificationChannelRule(
    val packageName: String = "",
    val channelId: String = "",
    val allow: Boolean = false,
    val channelName: String = ""
)

/**
 * Words looked for in a notification's title and text, ignoring capitals. An empty [channelId]
 * means every type from the app. Allow words win over filter words.
 */
data class NotificationKeywordRule(
    val packageName: String = "",
    val channelId: String = "",
    val allowKeywords: List<String> = emptyList(),
    val filterKeywords: List<String> = emptyList()
)
