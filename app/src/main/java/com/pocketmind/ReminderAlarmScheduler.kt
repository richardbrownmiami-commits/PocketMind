package com.pocketmind

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.provider.AlarmClock
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.pocketmind.data.PocketMindDatabase
import com.pocketmind.attention.ScheduledAttentionReconciler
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
    // A new channel ID is intentional: Android does not apply changed importance/sound
    // settings to an existing channel created by an older app version.
    private const val CHANNEL_ID = "pocketmind_reminders_v2"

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
        intent.data = android.net.Uri.parse("pocketmind://scheduled/$kind/$id")
        return PendingIntent.getBroadcast(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Ask the installed Clock app to create the matching native alarm/timer without
     * requiring a second confirmation screen. PocketMind's own AlarmManager schedule
     * remains in place as a local notification fallback if no Clock app handles it.
     */
    internal fun clockAlarmLabel(id: Long, label: String): String = "$label [PocketMind:$id]"

    internal fun buildClockAlarmIntent(id: Long, triggerAt: Long, label: String): Intent? {
        val local = Instant.ofEpochMilli(triggerAt).atZone(ZoneId.systemDefault())
        val now = java.time.ZonedDateTime.now(ZoneId.systemDefault())
        val nextOccurrence = now.toLocalDate().atTime(local.toLocalTime())
            .let { candidate -> if (candidate.isAfter(now.toLocalDateTime())) candidate else candidate.plusDays(1) }
        // ACTION_SET_ALARM cannot encode an arbitrary calendar date. Only hand off
        // when the Clock app's next daily occurrence is the requested local date.
        if (nextOccurrence.toLocalDate() != local.toLocalDate()) return null
        return Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, local.hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, local.minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, clockAlarmLabel(id, label))
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
    }

    internal fun buildDismissClockAlarmIntent(id: Long): Intent =
        Intent(AlarmClock.ACTION_DISMISS_ALARM)
            .putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_LABEL)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "[PocketMind:$id]")

    /** Ask Clock to create a labelled alarm; PocketMind's AlarmManager remains the fallback. */
    fun launchClockIntent(context: Context, id: Long, triggerAt: Long, label: String, isTimer: Boolean) {
        val intent = if (isTimer) {
            Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, ((triggerAt - System.currentTimeMillis()) / 1000L).coerceAtLeast(1).toInt())
                .putExtra(AlarmClock.EXTRA_MESSAGE, label)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        } else buildClockAlarmIntent(id, triggerAt, label) ?: return
        if (intent.resolveActivity(context.packageManager) != null) {
            runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    /** Best-effort removal of the exact Clock alarm created for this PocketMind row. */
    fun dismissClockAlarm(context: Context, id: Long) {
        val intent = buildDismissClockAlarmIntent(id)
        if (intent.resolveActivity(context.packageManager) != null) {
            runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    /**
     * A receiver broadcast is consumed even if Room or notification delivery fails.
     * Retry once per minute using the same stable PendingIntent identity so transient
     * storage/provider failures do not silently lose an alarm notification.
     */
    internal fun retryDelivery(context: Context, kind: String, id: Long, title: String) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val retryAt = System.currentTimeMillis() + 60_000L
        manager.setAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            retryAt,
            pendingIntent(context, kind, id, title)
        )
    }

    internal fun postNotification(context: Context, kind: String, id: Long, title: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Alarms and reminders",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Audible notifications when PocketMind alarms and reminders are due"
                enableVibration(true)
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
            }
            manager.createNotificationChannel(channel)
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
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(if (kind == KIND_ALARM || kind == KIND_TIMER) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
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
                UniversalScheduleManager.restore(context.applicationContext)
                val dao = ReminderAlarmRuntime.databaseProvider(context.applicationContext).dao()
                when (kind) {
                    ReminderAlarmScheduler.KIND_REMINDER -> dao.markReminderFired(id, System.currentTimeMillis())
                    ReminderAlarmScheduler.KIND_ALARM -> {
                        dao.markAlarmFired(id, System.currentTimeMillis())
                        dao.disableAlarm(id)
                    }
                    ReminderAlarmScheduler.KIND_TIMER -> dao.disableAlarm(id)
                    else -> return@launch
                }
                ReminderAlarmScheduler.postNotification(context, kind, id, title)
            } catch (_: Exception) {
                // The broadcast is consumed even when delivery fails; restore it for a
                // later attempt rather than silently dropping the user's scheduled item.
                runCatching { ReminderAlarmScheduler.retryDelivery(context, kind, id, title) }
            } finally {
                pending.finish()
            }
        }
    }
}

class ReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in setOf(
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED,
                Intent.ACTION_MY_PACKAGE_REPLACED
            )
        ) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                // Universal schedules live in SharedPreferences, not Room. Restore them
                // independently so a Room reconciliation failure cannot block their alarms.
                runCatching { UniversalScheduleManager.restore(context.applicationContext) }
                val dao = ReminderAlarmRuntime.databaseProvider(context.applicationContext).dao()
                // Reconcile overdue items on boot/time changes as well as app resume.
                ScheduledAttentionReconciler.reconcile(dao)
                // Isolate individual rows: one malformed/expired item must not prevent
                // every later alarm or reminder from being restored.
                dao.pendingReminders().forEach { reminder ->
                    runCatching {
                        ReminderAlarmScheduler.schedule(
                            context, ReminderAlarmScheduler.KIND_REMINDER, reminder.id,
                            reminder.triggerAt,
                            listOf(reminder.title, reminder.notes).filter { it.isNotBlank() }.joinToString(" — ")
                        )
                    }
                }
                dao.enabledAlarms().forEach { alarm ->
                    runCatching {
                        val kind = if (alarm.isTimer) ReminderAlarmScheduler.KIND_TIMER else ReminderAlarmScheduler.KIND_ALARM
                        ReminderAlarmScheduler.schedule(
                            context, kind, alarm.id, alarm.triggerAt,
                            listOf(alarm.label, alarm.notes).filter { it.isNotBlank() }.joinToString(" — ")
                        )
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
