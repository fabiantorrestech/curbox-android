package neth.iecal.curbox.blockers

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import neth.iecal.curbox.CrashLogger
import neth.iecal.curbox.R
import neth.iecal.curbox.data.db.notificationfilter.FilteredNotificationEntity
import neth.iecal.curbox.data.db.notificationfilter.NotificationCountEntity
import neth.iecal.curbox.data.db.notificationfilter.NotificationFilterDatabase
import neth.iecal.curbox.data.db.notificationfilter.StripNotificationEntity
import neth.iecal.curbox.data.models.AppGroup
import neth.iecal.curbox.data.models.NotificationFilterConfig
import neth.iecal.curbox.data.models.Settings
import neth.iecal.curbox.data.models.upgradeLegacyAppGroupConfigs
import neth.iecal.curbox.receivers.NotificationFilterReminders
import neth.iecal.curbox.ui.activity.NotificationFilterActivity
import neth.iecal.curbox.utils.UsageStatsHelper
import neth.iecal.curbox.utils.activeWindow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The notification filter, run by the notification listener. Removes notifications from apps
 * that are not allowed, saves them for the list screen, and counts every app's notifications
 * per channel and day (counts only).
 *
 * Every method is called on the main thread, like the listener callbacks.
 */
class NotificationFilter(
    private val service: NotificationListenerService,
    private val scope: CoroutineScope,
    private val crashLogger: CrashLogger
) {

    companion object {
        /** Asks the listener for a saved notification's tap action. Ordered broadcast. */
        const val ACTION_GET_TAP_ACTION = "neth.iecal.curbox.notificationfilter.GET_TAP_ACTION"
        const val EXTRA_KEY = "key"
        const val EXTRA_TAP_ACTION = "tap_action"

        private const val CHANNEL_ID = "NotificationFilterChannel"
        private const val COUNT_NOTIFICATION_ID = 1006
        private const val KEEP_ENTRIES_MS = 7 * 24 * 60 * 60_000L
        private const val KEEP_ENTRIES = 500
        private const val KEEP_COUNT_DAYS = 30
        private const val MAX_TAP_ACTIONS = 200
        private const val COUNT_FLUSH_MS = 60_000L
        private const val USAGE_CACHE_MS = 60_000L
        /** Short, so turning "also filter ongoing" off brings them back within the hour. */
        private const val ONGOING_SNOOZE_MS = 60 * 60_000L

        /** Shared by every instance, so a quick listener restart can't run two flushes at once. */
        private val flushLock = Mutex()

        fun dayOf(ms: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))
    }

    private data class CountKey(val packageName: String, val channelId: String)

    private class CountDelta(var channelName: String, var importance: Int) {
        var newCount = 0
        var updateCount = 0
        var filteredCount = 0
    }

    private val dao by lazy { NotificationFilterDatabase.getInstance(service).dao() }
    private val notificationManager by lazy {
        service.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }
    private val appBlockerPrefs: SharedPreferences by lazy {
        // Written by AppBlocker in this same process, so reads see its latest unlocks.
        service.getSharedPreferences("app_blocker_prefs", Context.MODE_PRIVATE)
    }
    private val usageStats by lazy { UsageStatsHelper(service) }

    private var config = NotificationFilterConfig()
    private var appGroups: List<AppGroup> = emptyList()
    private var isConnected = false
    private var hasSettings = false
    private var isHoldActive = false
    /** Filtered keys, so an app posting the same notification again counts as an update. */
    private val filteredKeys = object : LinkedHashSet<String>() {
        override fun add(element: String): Boolean {
            val added = super.add(element)
            if (size > MAX_TAP_ACTIONS) remove(first())
            return added
        }
    }
    private var unreadCount = 0

    private val activeKeys = HashSet<String>()
    private val launcherCache = HashMap<String, Boolean>()
    private val usageExhaustedCache = HashMap<String, Pair<Long, Boolean>>()
    private val tapActions = object : LinkedHashMap<String, PendingIntent>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PendingIntent>?) =
            size > MAX_TAP_ACTIONS
    }

    private var countDay = dayOf(System.currentTimeMillis())
    private val pendingCounts = HashMap<CountKey, CountDelta>()
    private var flushJob: Job? = null
    private var unreadJob: Job? = null
    private var lastPruneMs = 0L
    private var receiverRegistered = false

    private val tapActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            try {
                val key = intent.getStringExtra(EXTRA_KEY) ?: return
                // Kept, not removed: a strip item can be opened again and again.
                val tapAction = tapActions[key] ?: return
                setResultExtras(Bundle().apply { putParcelable(EXTRA_TAP_ACTION, tapAction) })
                resultCode = Activity.RESULT_OK
            } catch (e: Exception) {
                crashLogger.logNonFatalError(e)
            }
        }
    }

    fun updateSettings(settings: Settings) {
        val newConfig = settings.scheduledNotificationsConfig.filter
        val changed = !hasSettings || newConfig != config
        hasSettings = true
        config = newConfig
        isHoldActive = settings.scheduledNotificationsConfig.isActive
        // Settings are written often (for example the blocker's heartbeat), so only drop the
        // usage cache when the app groups really changed.
        val newGroups = settings.blockedAppGroups.upgradeLegacyAppGroupConfigs()
        if (newGroups != appGroups) {
            appGroups = newGroups
            usageExhaustedCache.clear()
        }
        if (!changed) return
        NotificationFilterReminders.schedule(service, newConfig)
        if (isConnected) {
            filterShowing()
            updateCountNotification()
        }
    }

    fun onConnected() {
        isConnected = true
        if (!receiverRegistered) {
            ContextCompat.registerReceiver(
                service,
                tapActionReceiver,
                IntentFilter(ACTION_GET_TAP_ACTION),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }
        activeKeys.clear()
        service.activeNotifications?.forEach { activeKeys.add(it.key) }
        if (hasSettings) filterShowing()
        observeUnreadCount()
        startCountFlushing()
        pruneIfDue()
    }

    /** Returns true when the notification was taken away, so nothing else should handle it. */
    fun onPosted(sbn: StatusBarNotification): Boolean {
        val isUpdate = !activeKeys.add(sbn.key) || sbn.key in filteredKeys
        val channel = channelOf(sbn)
        val channelId = channel?.id ?: sbn.notification?.channelId.orEmpty()
        // Counts are only kept while one of the two notification modes is on.
        if (config.isActive || isHoldActive) countPosted(sbn.packageName, channelId, channel, isUpdate)
        if (hasSettings && moveToStrip(sbn, channelId)) return true
        if (!hasSettings || !shouldFilter(sbn, channelId)) return false
        remove(sbn, channelId)
        return true
    }

    fun onRemoved(sbn: StatusBarNotification) {
        activeKeys.remove(sbn.key)
        // Since Android 14 people can swipe away ongoing notifications too. While the filter is
        // on, the count notification comes straight back. Turning the filter off cancels it with
        // isActive already false, so it stays gone then.
        if (isCountNotification(sbn) && config.isActive) {
            updateCountNotification()
        }
    }

    fun onDestroy() {
        isConnected = false
        if (receiverRegistered) {
            runCatching { service.unregisterReceiver(tapActionReceiver) }
            receiverRegistered = false
        }
        flushJob?.cancel()
        unreadJob?.cancel()
        flushCounts()
    }

    /** Runs the filter over everything already showing, after connecting or a settings change. */
    private fun filterShowing() {
        if (!config.isActive) return
        service.activeNotifications?.forEach { sbn ->
            val channelId = channelOf(sbn)?.id ?: sbn.notification?.channelId.orEmpty()
            if (moveToStrip(sbn, channelId)) return@forEach
            if (shouldFilter(sbn, channelId)) remove(sbn, channelId)
        }
    }

    private fun shouldFilter(sbn: StatusBarNotification, channelId: String): Boolean {
        if (!config.isActive) return false
        if (!NotificationFilterRules.shouldFilter(config, factsOf(sbn, channelId))) return false
        if (!sbn.isGroupSummary()) return true
        // Removing a group's summary removes the whole group, so keep it while any member stays.
        return service.activeNotifications.orEmpty().none { other ->
            other.key != sbn.key && other.groupKey == sbn.groupKey && !other.isGroupSummary() &&
                !NotificationFilterRules.shouldFilter(
                    config,
                    factsOf(other, channelOf(other)?.id ?: other.notification?.channelId.orEmpty())
                )
        }
    }

    private fun factsOf(sbn: StatusBarNotification, channelId: String): NotificationFacts {
        val notification = sbn.notification
        val isUrgent = notification != null && (
            notification.fullScreenIntent != null ||
                notification.category == Notification.CATEGORY_CALL ||
                notification.category == Notification.CATEGORY_ALARM ||
                // Media controls, also while paused, when the app makes them swipeable.
                notification.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)
            )
        val channel = channelOf(sbn)
        val text = notification?.let { "${titleOf(it)}\n${textOf(it)}".lowercase() }.orEmpty()
        return NotificationFacts(
            packageName = sbn.packageName,
            channelId = channelId,
            isFromCurbox = isCountNotification(sbn),
            isUrgent = isUrgent,
            isOngoing = sbn.isOngoing || !sbn.isClearable,
            // Curbox's own notifications come through unless a type rule or keyword says otherwise.
            hasLauncherEntry = sbn.packageName != service.packageName && hasLauncherEntry(sbn.packageName),
            isBlockedNow = config.filterBlockedApps && isBlockedNow(sbn),
            channelName = channel?.name?.toString(),
            parentChannelId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) channel?.parentChannelId else null,
            text = text
        )
    }

    /**
     * Ongoing notifications from apps or types picked for the strip leave the shade: snoozed for
     * an hour, with a copy saved for the strip. When the snooze ends they come back, get snoozed
     * again and refresh the copy. Returns true when the notification went to the strip.
     */
    private fun moveToStrip(sbn: StatusBarNotification, channelId: String): Boolean {
        if (!config.isActive || isCountNotification(sbn)) return false
        if (sbn.isClearable && !sbn.isOngoing) return false
        if (!config.isInStrip(sbn.packageName, channelId)) return false
        // A ringing alarm, timer or call always shows, even from an app picked for the strip.
        val urgent = sbn.notification?.let {
            it.fullScreenIntent != null || it.category == Notification.CATEGORY_CALL || it.category == Notification.CATEGORY_ALARM
        } == true
        if (urgent) return false
        service.snoozeNotification(sbn.key, ONGOING_SNOOZE_MS)
        val notification = sbn.notification ?: return true
        notification.contentIntent?.let { tapActions[sbn.key] = it }
        val now = System.currentTimeMillis()
        val entry = StripNotificationEntity(
            key = sbn.key,
            packageName = sbn.packageName,
            channelId = channelId,
            title = titleOf(notification),
            text = textOf(notification),
            updatedAtMs = now
        )
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    dao.upsertStrip(entry)
                    // A copy not refreshed for two snoozes means the app took its notification away.
                    dao.pruneStrip(now - 2 * ONGOING_SNOOZE_MS - 60_000L)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                crashLogger.logNonFatalError(e)
            }
        }
        return true
    }

    private fun remove(sbn: StatusBarNotification, channelId: String) {
        // Android ignores a listener's cancel for ongoing notifications but lets it snooze them.
        // They come back when the snooze ends and are snoozed again if still filtered. They
        // update often, so they are never counted as filtered or saved to the list.
        if (sbn.isOngoing || !sbn.isClearable) {
            service.snoozeNotification(sbn.key, ONGOING_SNOOZE_MS)
            return
        }
        service.cancelNotification(sbn.key)
        activeKeys.remove(sbn.key)
        filteredKeys.add(sbn.key)
        countFiltered(sbn.packageName, channelId)
        if (sbn.isGroupSummary()) return
        val notification = sbn.notification ?: return
        notification.contentIntent?.let { tapActions[sbn.key] = it }
        val entry = FilteredNotificationEntity(
            key = sbn.key,
            packageName = sbn.packageName,
            channelId = channelId,
            title = titleOf(notification),
            text = textOf(notification),
            postedAtMs = sbn.postTime
        )
        scope.launch {
            try {
                withContext(Dispatchers.IO) { dao.upsertFiltered(entry) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                crashLogger.logNonFatalError(e)
            }
        }
    }

    private fun titleOf(notification: Notification): String {
        val extras = notification.extras ?: return ""
        return (extras.getCharSequence(Notification.EXTRA_TITLE)
            ?: extras.getCharSequence(Notification.EXTRA_TITLE_BIG))?.toString().orEmpty()
    }

    private fun textOf(notification: Notification): String {
        val extras = notification.extras ?: return ""
        extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.let { return it.toString() }
        extras.getCharSequence(Notification.EXTRA_TEXT)?.let { return it.toString() }
        extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.let { lines ->
            if (lines.isNotEmpty()) return lines.joinToString("\n")
        }
        return (extras.getCharSequence(Notification.EXTRA_SUB_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_INFO_TEXT))?.toString().orEmpty()
    }

    private fun channelOf(sbn: StatusBarNotification): NotificationChannel? = runCatching {
        val ranking = NotificationListenerService.Ranking()
        if (service.currentRanking?.getRanking(sbn.key, ranking) == true) ranking.channel else null
    }.getOrNull()

    private fun hasLauncherEntry(packageName: String): Boolean = launcherCache.getOrPut(packageName) {
        runCatching { service.packageManager.getLaunchIntentForPackage(packageName) != null }
            .getOrDefault(true)
    }

    /**
     * Blocked means an active app group holds this app right now and it is not unlocked: its
     * schedule is on and either the warning shows on each open or the usage limit is used up.
     */
    private fun isBlockedNow(sbn: StatusBarNotification): Boolean {
        val now = System.currentTimeMillis()
        for (group in appGroups) {
            if (!group.isActive || sbn.packageName !in group.selectedPackages.map(String::trim)) continue
            val groupConfig = group.config ?: continue
            if (appBlockerPrefs.getLong("cooldown_${group.id}", 0L) > now) continue
            val window = groupConfig.schedule.activeWindow(now) ?: continue
            if (group.warningScreenConfig.isOnOpenConfig) return true
            if (isUsageUsedUp(group, window.startMs, minOf(now, window.endMs))) return true
        }
        return false
    }

    /**
     * Usage needs a database read, so it is cached for a minute. On a cache miss the answer is
     * "not used up" for now; the read runs in the background and filters the notification
     * afterwards if the limit turns out to be used up.
     */
    private fun isUsageUsedUp(group: AppGroup, startMs: Long, endMs: Long): Boolean {
        val now = System.currentTimeMillis()
        usageExhaustedCache[group.id]?.let { (atMs, usedUp) ->
            if (now - atMs < USAGE_CACHE_MS) return usedUp
        }
        usageExhaustedCache[group.id] = now to false
        scope.launch {
            try {
                val usedMs = withContext(Dispatchers.IO) {
                    usageStats.getForegroundUsageBetween(
                        group.selectedPackages.map(String::trim).toSet(), startMs, endMs
                    )
                }
                val usage = group.config?.usage ?: return@launch
                val dayIndex = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK) - 1
                val limitMinutes = if (usage.isDailyUniform) usage.uniformLimit else usage.dailyLimits[dayIndex]
                val usedUp = usedMs >= limitMinutes * 60_000L
                usageExhaustedCache[group.id] = System.currentTimeMillis() to usedUp
                // Notifications that came in while the read ran saw "not used up", so check
                // everything showing again, not just the one that started the read.
                if (usedUp && isConnected) filterShowing()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                crashLogger.logNonFatalError(e)
            }
        }
        return false
    }

    /** The filter's own count notification: never filtered, never moved to the strip. */
    private fun isCountNotification(sbn: StatusBarNotification): Boolean =
        sbn.packageName == service.packageName && sbn.id == COUNT_NOTIFICATION_ID

    private fun StatusBarNotification.isGroupSummary() =
        (notification?.flags ?: 0) and Notification.FLAG_GROUP_SUMMARY != 0

    // Counting

    private fun countPosted(packageName: String, channelId: String, channel: NotificationChannel?, isUpdate: Boolean) {
        if (packageName == service.packageName && channelId == CHANNEL_ID) return
        rollDayIfNeeded()
        val delta = pendingCounts.getOrPut(CountKey(packageName, channelId)) {
            CountDelta(channel?.name?.toString().orEmpty(), channel?.importance ?: 0)
        }
        channel?.let {
            delta.channelName = it.name?.toString().orEmpty()
            delta.importance = it.importance
        }
        if (isUpdate) delta.updateCount++ else delta.newCount++
    }

    private fun countFiltered(packageName: String, channelId: String) {
        rollDayIfNeeded()
        pendingCounts.getOrPut(CountKey(packageName, channelId)) { CountDelta("", 0) }.filteredCount++
    }

    private fun rollDayIfNeeded() {
        val today = dayOf(System.currentTimeMillis())
        if (today != countDay) {
            flushCounts()
            countDay = today
        }
    }

    private fun startCountFlushing() {
        flushJob?.cancel()
        flushJob = scope.launch {
            while (isActive) {
                delay(COUNT_FLUSH_MS)
                rollDayIfNeeded()
                flushCounts()
                pruneIfDue()
            }
        }
    }

    /** Writes the counts gathered since the last flush. Survives the scope being cancelled. */
    private fun flushCounts() {
        if (pendingCounts.isEmpty()) return
        val day = countDay
        val deltas = pendingCounts.toMap()
        pendingCounts.clear()
        CoroutineScope(Dispatchers.IO + NonCancellable).launch {
            try {
                flushLock.withLock { writeCounts(day, deltas) }
            } catch (e: Exception) {
                crashLogger.logNonFatalError(e)
            }
        }
    }

    /** Adds [deltas] to the stored day totals. Runs under [flushLock], so adds never overlap. */
    private suspend fun writeCounts(day: String, deltas: Map<CountKey, CountDelta>) {
        deltas.forEach { (key, delta) ->
            val old = dao.count(day, key.packageName, key.channelId)
            dao.upsertCount(
                NotificationCountEntity(
                    day = day,
                    packageName = key.packageName,
                    channelId = key.channelId,
                    channelName = delta.channelName.ifEmpty { old?.channelName.orEmpty() },
                    importance = if (delta.channelName.isEmpty()) old?.importance ?: 0 else delta.importance,
                    newCount = (old?.newCount ?: 0) + delta.newCount,
                    updateCount = (old?.updateCount ?: 0) + delta.updateCount,
                    filteredCount = (old?.filteredCount ?: 0) + delta.filteredCount
                )
            )
        }
    }

    private fun pruneIfDue() {
        val now = System.currentTimeMillis()
        if (now - lastPruneMs < 6 * 60 * 60_000L) return
        lastPruneMs = now
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    dao.pruneFiltered(now - KEEP_ENTRIES_MS, KEEP_ENTRIES)
                    dao.pruneCounts(dayOf(now - KEEP_COUNT_DAYS * 24 * 60 * 60_000L))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                crashLogger.logNonFatalError(e)
            }
        }
    }

    // The silent notification that shows how many were filtered

    private fun observeUnreadCount() {
        unreadJob?.cancel()
        unreadJob = scope.launch {
            try {
                dao.observeUnreadCount().collectLatest { count ->
                    unreadCount = count
                    updateCountNotification()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                crashLogger.logNonFatalError(e)
            }
        }
    }

    private fun updateCountNotification() {
        if (!config.isActive) {
            notificationManager.cancel(COUNT_NOTIFICATION_ID)
            return
        }
        notificationManager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                service.getString(R.string.nf_channel_count),
                NotificationManager.IMPORTANCE_LOW
            ).apply { setShowBadge(false) }
        )
        val openList = PendingIntent.getActivity(
            service,
            COUNT_NOTIFICATION_ID,
            NotificationFilterActivity.intentFor(service, NotificationFilterActivity.SCREEN_LIST),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = if (unreadCount == 0) {
            service.getString(R.string.nf_count_none)
        } else {
            service.resources.getQuantityString(R.plurals.nf_count_some, unreadCount, unreadCount)
        }
        val notification = NotificationCompat.Builder(service, CHANNEL_ID)
            .setSmallIcon(R.drawable.icon)
            .setContentTitle(service.getString(R.string.nf_count_title))
            .setContentText(text)
            .setContentIntent(openList)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        notificationManager.notify(COUNT_NOTIFICATION_ID, notification)
    }
}
