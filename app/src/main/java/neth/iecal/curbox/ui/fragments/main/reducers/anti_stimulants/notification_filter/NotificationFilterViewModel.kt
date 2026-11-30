package neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.notification_filter

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import neth.iecal.curbox.blockers.NotificationFilter
import neth.iecal.curbox.data.db.notificationfilter.ChannelTotal
import neth.iecal.curbox.data.db.notificationfilter.FilteredNotificationEntity
import neth.iecal.curbox.data.db.notificationfilter.NotificationCountEntity
import neth.iecal.curbox.data.db.notificationfilter.NotificationFilterDatabase
import neth.iecal.curbox.data.db.notificationfilter.StripNotificationEntity
import neth.iecal.curbox.data.models.GatedSettingsField
import neth.iecal.curbox.data.models.NotificationChannelRule
import neth.iecal.curbox.data.models.NotificationFilterConfig
import neth.iecal.curbox.data.models.NotificationKeywordRule
import neth.iecal.curbox.data.models.ScheduledNotificationsConfig
import neth.iecal.curbox.hardcoded.NotificationFilterDefaults
import neth.iecal.curbox.utils.DataStoreManager

class NotificationFilterViewModel(application: Application) : AndroidViewModel(application) {

    private val dataStoreManager = DataStoreManager(application)
    private val dao = NotificationFilterDatabase.getInstance(application).dao()

    private val saveLock = Mutex()

    private val _configState = MutableStateFlow(ScheduledNotificationsConfig())
    /** Includes changes still waiting out the settings change delay, like other settings screens. */
    val configState: StateFlow<ScheduledNotificationsConfig> = _configState.asStateFlow()

    private val _hasPendingChange = MutableStateFlow(false)
    val hasPendingChange: StateFlow<Boolean> = _hasPendingChange.asStateFlow()

    val filtered: Flow<List<FilteredNotificationEntity>> = dao.observeFiltered()

    val channelTotals: Flow<List<ChannelTotal>> = dao.observeTotalsSince(
        NotificationFilter.dayOf(System.currentTimeMillis() - 6 * 24 * 60 * 60_000L)
    )

    /** Every type seen in the 30 days of counts Curbox keeps, for the app types screen. */
    val storedTotals: Flow<List<ChannelTotal>> = dao.observeTotalsSince(
        NotificationFilter.dayOf(System.currentTimeMillis() - 29 * 24 * 60 * 60_000L)
    )

    init {
        viewModelScope.launch {
            dataStoreManager.settingsForEditing.collectLatest { settings ->
                _configState.value = settings.scheduledNotificationsConfig
            }
        }
        viewModelScope.launch {
            dataStoreManager.settings.collectLatest { settings ->
                _hasPendingChange.value = settings.settingsChangeDelayConfig2.pendingChanges
                    .any { it.field == GatedSettingsField.SCHEDULED_NOTIFICATIONS.name }
            }
        }
    }

    /**
     * Turning the filter on turns Scheduled Notifications off, since only one can be on. The
     * first time, the allowed apps are filled in from [NotificationFilterDefaults].
     */
    fun setActive(isActive: Boolean) {
        viewModelScope.launch {
            val current = _configState.value
            var filter = current.filter.copy(isActive = isActive)
            if (isActive && !filter.isSeeded) {
                val suggested = suggestedFor(filter.copy(allowedApps = emptyList()), installedLauncherApps())
                filter = suggested.copy(
                    isSeeded = true,
                    allowedApps = (filter.allowedApps + suggested.allowedApps).distinct().sorted()
                )
            }
            save(current.copy(isActive = current.isActive && !isActive, filter = filter))
        }
    }

    /**
     * Saves the popup for one type seen by ID: its rule ([allow] null = follow the app), whether
     * it gets through while blocked, and its keywords.
     */
    fun setTypeSettings(
        packageName: String,
        channelId: String,
        allow: Boolean?,
        whileBlocked: Boolean,
        allowKeywords: List<String>,
        filterKeywords: List<String>,
        inStrip: Boolean
    ) = updateFilter { filter ->
        val otherRules = filter.channelRules.filterNot { it.packageName == packageName && it.channelId == channelId }
        val entry = NotificationFilterConfig.entryFor(packageName, channelId)
        val otherEntries = filter.blockedAllowThrough - entry
        filter.copy(
            channelRules = if (allow == null) otherRules else otherRules + NotificationChannelRule(packageName, channelId, allow),
            blockedAllowThrough = if (whileBlocked) otherEntries + entry else otherEntries,
            keywordRules = filter.keywordRules.withKeywords(packageName, channelId, allowKeywords, filterKeywords),
            stripEntries = if (inStrip) (filter.stripEntries - entry) + entry else filter.stripEntries - entry
        )
    }

    val strip: Flow<List<StripNotificationEntity>> = dao.observeStrip()

    /**
     * "Show in the shade again": the app and its types leave the strip and the copies go. Android
     * gives the real notification back when its snooze ends, within the hour.
     */
    fun removeFromStrip(packageName: String) {
        updateFilter { filter ->
            // Entries are "pkg" or "pkg|channel".
            filter.copy(stripEntries = filter.stripEntries.filterNot { it.substringBefore('|') == packageName })
        }
        viewModelScope.launch(Dispatchers.IO) { dao.deleteStripFor(packageName) }
    }

    /** A rule typed in by the type's name. [allow] null removes it. */
    fun setNameRule(packageName: String, channelName: String, allow: Boolean?) = updateFilter { filter ->
        val name = channelName.trim()
        val otherRules = filter.channelRules.filterNot {
            it.packageName == packageName && it.channelId.isEmpty() && it.channelName.equals(name, ignoreCase = true)
        }
        filter.copy(
            channelRules = if (allow == null || name.isEmpty()) otherRules else {
                otherRules + NotificationChannelRule(packageName, "", allow, name)
            }
        )
    }

    /** Keywords for every type from one app. */
    fun setAppKeywords(packageName: String, allowKeywords: List<String>, filterKeywords: List<String>) =
        updateFilter { filter ->
            filter.copy(keywordRules = filter.keywordRules.withKeywords(packageName, "", allowKeywords, filterKeywords))
        }

    private fun List<NotificationKeywordRule>.withKeywords(
        packageName: String,
        channelId: String,
        allowKeywords: List<String>,
        filterKeywords: List<String>
    ): List<NotificationKeywordRule> {
        val others = filterNot { it.packageName == packageName && it.channelId == channelId }
        val allow = allowKeywords.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
        val filtered = filterKeywords.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
        return if (allow.isEmpty() && filtered.isEmpty()) others else {
            others + NotificationKeywordRule(packageName, channelId, allow, filtered)
        }
    }

    private fun suggestedFor(filter: NotificationFilterConfig, installed: List<String>): NotificationFilterConfig =
        filter.copy(
            allowedApps = installed.filter(NotificationFilterDefaults::isAllowedByDefault).sorted(),
            channelRules = withSuggestedRules(filter.channelRules, installed)
        )

    private fun withSuggestedRules(ownRules: List<NotificationChannelRule>, installed: List<String>): List<NotificationChannelRule> {
        val addedRules = NotificationFilterDefaults.CHANNEL_RULES.filter { rule ->
            rule.packageName in installed &&
                ownRules.none { it.packageName == rule.packageName && it.channelId == rule.channelId }
        }
        return ownRules + addedRules
    }

    /**
     * Changes run one at a time and each sees the one before, so quick taps on several
     * checkboxes cannot overwrite each other.
     */
    fun updateFilter(transform: (NotificationFilterConfig) -> NotificationFilterConfig) {
        viewModelScope.launch {
            saveLock.withLock {
                val current = _configState.value
                val updated = transform(current.filter)
                if (updated != current.filter) {
                    val next = current.copy(filter = updated)
                    _configState.value = next
                    save(next)
                }
            }
        }
    }

    /** Allows or filters a whole app from the apps screen. */
    fun setAppAllowed(packageName: String, allowed: Boolean) = updateFilter { filter ->
        val others = filter.allowedApps - packageName
        filter.copy(allowedApps = if (allowed) (others + packageName).sorted() else others)
    }

    /** Puts a whole app in the persistent section, or takes it out. Its single types stay. */
    fun setAppInStrip(packageName: String, inStrip: Boolean) = updateFilter { filter ->
        val others = filter.stripEntries - packageName
        filter.copy(stripEntries = if (inStrip) others + packageName else others)
    }

    /** Replaces the allowed apps with the suggested ones and adds the suggested type rules. */
    fun applySuggested() {
        viewModelScope.launch {
            val installed = installedLauncherApps()
            updateFilter { filter -> suggestedFor(filter, installed) }
        }
    }

    /** Every app in the app drawer, Curbox included, for the apps screen. */
    suspend fun launcherApps(): List<String> = installedLauncherApps()

    fun addReminder(weekday: Int, minutes: Int) = updateFilter { filter ->
        val times = filter.remindersFor(weekday)
        if (minutes in times || times.size >= NotificationFilterConfig.MAX_REMINDERS_PER_DAY) return@updateFilter filter
        filter.copy(reminderMinutesByWeekday = filter.reminderMinutesByWeekday.withDay(weekday, (times + minutes).sorted()))
    }

    fun removeReminder(weekday: Int, minutes: Int) = updateFilter { filter ->
        filter.copy(
            reminderMinutesByWeekday = filter.reminderMinutesByWeekday.withDay(weekday, filter.remindersFor(weekday) - minutes)
        )
    }

    fun markAllRead() {
        viewModelScope.launch(Dispatchers.IO) { dao.markAllRead() }
    }

    fun delete(id: Long) {
        viewModelScope.launch(Dispatchers.IO) { dao.deleteFiltered(id) }
    }

    fun clearAll() {
        viewModelScope.launch(Dispatchers.IO) { dao.clearFiltered() }
    }

    suspend fun allCounts(): List<NotificationCountEntity> = withContext(Dispatchers.IO) { dao.allCounts() }

    private suspend fun save(config: ScheduledNotificationsConfig) {
        dataStoreManager.updateScheduledNotificationsConfig(config)
    }

    private suspend fun installedLauncherApps(): List<String> = withContext(Dispatchers.Default) {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        getApplication<Application>().packageManager.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName }
            .distinct()
    }

    private fun List<List<Int>>.withDay(weekday: Int, times: List<Int>): List<List<Int>> =
        List(7) { day -> if (day == weekday) times else getOrNull(day).orEmpty() }
}
