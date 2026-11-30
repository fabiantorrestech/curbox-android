package neth.iecal.curbox.receivers

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import neth.iecal.curbox.CrashLogger
import neth.iecal.curbox.R
import neth.iecal.curbox.data.db.notificationfilter.NotificationFilterDatabase
import neth.iecal.curbox.data.models.NotificationFilterConfig
import neth.iecal.curbox.ui.activity.NotificationFilterActivity
import neth.iecal.curbox.utils.DataStoreManager
import java.util.Calendar

/**
 * Reminders to read filtered notifications, at the times set for each weekday. Inexact alarms
 * with a 10 minute window, so no exact alarm permission is needed. A reminder only shows when
 * there are unread filtered notifications.
 */
object NotificationFilterReminders {

    const val ACTION_REMIND = "neth.iecal.curbox.notificationfilter.REMIND"
    private const val CHANNEL_ID = "NotificationFilterRemindersChannel"
    private const val NOTIFICATION_ID = 1007
    private const val WINDOW_MS = 10 * 60_000L

    /** The first reminder time after [nowMs], within the next week. */
    fun nextReminderAtMs(config: NotificationFilterConfig, nowMs: Long): Long? {
        if (!config.isActive) return null
        for (dayOffset in 0..7) {
            val day = Calendar.getInstance().apply {
                timeInMillis = nowMs
                add(Calendar.DAY_OF_YEAR, dayOffset)
            }
            val weekday = day.get(Calendar.DAY_OF_WEEK) - 1
            val next = config.remindersFor(weekday).sorted().map { minutes ->
                (day.clone() as Calendar).apply {
                    set(Calendar.HOUR_OF_DAY, minutes / 60)
                    set(Calendar.MINUTE, minutes % 60)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
            }.firstOrNull { it > nowMs }
            if (next != null) return next
        }
        return null
    }

    fun schedule(context: Context, config: NotificationFilterConfig) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID,
            Intent(context, NotificationFilterReminderReceiver::class.java).setAction(ACTION_REMIND),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val next = nextReminderAtMs(config, System.currentTimeMillis())
        if (next == null) {
            alarmManager.cancel(intent)
        } else {
            alarmManager.setWindow(AlarmManager.RTC_WAKEUP, next, WINDOW_MS, intent)
        }
    }

    fun showReminder(context: Context, unreadCount: Int) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.nf_channel_reminders),
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )
        val openList = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            NotificationFilterActivity.intentFor(context, NotificationFilterActivity.SCREEN_LIST),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.icon)
            .setContentTitle(context.getString(R.string.nf_reminder_title))
            .setContentText(
                context.resources.getQuantityString(R.plurals.nf_reminder_body, unreadCount, unreadCount)
            )
            .setContentIntent(openList)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIFICATION_ID, notification)
    }
}

/** Fires a reminder, and sets the next one again after boot, an update, or a time change. */
class NotificationFilterReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val config = DataStoreManager(appContext).settings.first().scheduledNotificationsConfig.filter
                if (intent.action == NotificationFilterReminders.ACTION_REMIND && config.isActive) {
                    val unread = NotificationFilterDatabase.getInstance(appContext).dao().unreadCount()
                    if (unread > 0) NotificationFilterReminders.showReminder(appContext, unread)
                }
                NotificationFilterReminders.schedule(appContext, config)
            } catch (e: Exception) {
                CrashLogger(appContext).logNonFatalError(e)
            } finally {
                pending.finish()
            }
        }
    }
}
