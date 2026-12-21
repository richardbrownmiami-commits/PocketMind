package com.pocketmind

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.provider.AlarmClock
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/**
 * Schedules local reminder delivery. PendingIntents are stable across process death and
 * are rebuilt from Room after BOOT_COMPLETED. Exact alarms are used where the OS permits.
 */
object ReminderAlarmScheduler {
    const val ACTION_FIRE = "com.pocketmind.action.FIRE_SCHEDULED_ITEM"
    const val KIND_REMINDER = "reminder"
    const val KIND_ALARM = "alarm"
    const val KIND_TIMER = "timer"
    const val EXTRA_KIND = "kind"
    const val EXTRA_ID = "item_id"
    const val EXTRA_TITLE = "title"
    private const val CHANNEL_ID = "pocketmind_reminders"

    fun schedule(context: Context, kind: String, id: Long, triggerAt: Long, title: String) {
        val planner = ReminderPlanner(Clock.systemDefaultZone(), AlarmGateway { itemKind, itemId, at, label ->
            val pending = pendingIntent(context, itemKind, itemId, label)
            val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            try {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            } catch (_: SecurityException) {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            }
        })
        planner.schedule(kind, id, triggerAt, title)
    }

    fun cancel(context: Context, kind: String, id: Long) {
        val pending = pendingIntent(context, kind, id, "")
        (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pending)
        pending.cancel()
    }

    private fun pendingIntent(context: Context, kind: String, id: Long, title: String): PendingIntent {
        val intent = Intent(context, ReminderNotificationReceiver::class.java)
            .setAction(ACTION_FIRE)
            .putExtra(EXTRA_KIND, kind)
            .putExtra(EXTRA_ID, id)
            .putExtra(EXTRA_TITLE, title)
        val requestCode = (kind.hashCode() * 31 + id.hashCode())
        return PendingIntent.getBroadcast(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** Hand off alarms/timers to the user's installed Clock app when it supports these intents. */
    fun launchClockIntent(context: Context, triggerAt: Long, label: String, isTimer: Boolean) {
        val intent = if (isTimer) {
            Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, ((triggerAt - System.currentTimeMillis()) / 1000L).coerceAtLeast(1).toInt())
                .putExtra(AlarmClock.EXTRA_MESSAGE, label)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        } else {
            val local = Instant.ofEpochMilli(triggerAt).atZone(ZoneId.systemDefault())
            Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, local.hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, local.minute)
                .putExtra(AlarmClock.EXTRA_MESSAGE, label)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        }
        if (intent.resolveActivity(context.packageManager) != null) {
            runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    internal fun postNotification(context: Context, kind: String, id: Long, title: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Reminders and timers", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val openApp = PendingIntent.getActivity(
            context, id.hashCode(), Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val heading = when (kind) {
            KIND_TIMER -> "Timer finished"
            KIND_ALARM -> "Alarm"
            else -> "Reminder"
        }
        manager.notify(
            (kind.hashCode() * 31 + id.hashCode()),
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(heading)
                .setContentText(title.ifBlank { "Your scheduled item is due." })
                .setContentIntent(openApp)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
        )
    }
}

object ReminderAlarmRuntime {
    /** Test seam; production always resolves the persistent application Room database. */
    var databaseProvider: (Context) -> com.pocketmind.data.PocketMindDatabase = { PocketMindDatabase.get(it) }
}

class ReminderNotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ReminderAlarmScheduler.ACTION_FIRE) return
        val kind = intent.getStringExtra(ReminderAlarmScheduler.EXTRA_KIND) ?: return
        val id = intent.getLongExtra(ReminderAlarmScheduler.EXTRA_ID, -1L)
        if (id <= 0L) return
        val title = intent.getStringExtra(ReminderAlarmScheduler.EXTRA_TITLE).orEmpty()
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val dao = ReminderAlarmRuntime.databaseProvider(context.applicationContext).dao()
                when (kind) {
                    ReminderAlarmScheduler.KIND_REMINDER -> dao.completeReminder(id)
                    ReminderAlarmScheduler.KIND_ALARM, ReminderAlarmScheduler.KIND_TIMER -> dao.disableAlarm(id)
                    else -> return@launch
                }
                ReminderAlarmScheduler.postNotification(context, kind, id, title)
            } finally {
                pending.finish()
            }
        }
    }
}

class ReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val dao = ReminderAlarmRuntime.databaseProvider(context.applicationContext).dao()
                dao.pendingReminders().forEach { reminder ->
                    ReminderAlarmScheduler.schedule(context, ReminderAlarmScheduler.KIND_REMINDER, reminder.id, reminder.triggerAt,
                        listOf(reminder.title, reminder.notes).filter { it.isNotBlank() }.joinToString(" — "))
                }
                dao.enabledAlarms().forEach { alarm ->
                    val kind = if (alarm.isTimer) ReminderAlarmScheduler.KIND_TIMER else ReminderAlarmScheduler.KIND_ALARM
                    ReminderAlarmScheduler.schedule(context, kind, alarm.id, alarm.triggerAt,
                        listOf(alarm.label, alarm.notes).filter { it.isNotBlank() }.joinToString(" — "))
                }
            } finally {
                pending.finish()
            }
        }
    }
}
