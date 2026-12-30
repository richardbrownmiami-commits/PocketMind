package com.pocketmind

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.pocketmind.data.AttentionItemEntity
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Delivers the two fixed local-time Daily Briefing reminders.
 * Each delivery re-arms the next 10:00 and 20:00 occurrences.
 */
object DailyBriefingScheduler {
    private const val ACTION_BRIEFING = "com.pocketmind.action.DAILY_BRIEFING"
    private const val EXTRA_HOUR = "briefing_hour"
    private const val CHANNEL_ID = "pocketmind_daily_briefing"
    private val HOURS = listOf(10, 20)

    fun scheduleNext(context: Context) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val now = java.time.ZonedDateTime.now()
        HOURS.forEach { hour ->
            val next = now.toLocalDate().atTime(hour, 0).atZone(now.zone)
                .let { if (it.isAfter(now)) it else it.plusDays(1) }
            val intent = Intent(context, DailyBriefingReceiver::class.java)
                .setAction(ACTION_BRIEFING)
                .putExtra(EXTRA_HOUR, hour)
                .setData(android.net.Uri.parse("pocketmind://daily-briefing/$hour"))
            val pending = PendingIntent.getBroadcast(
                context, hour, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            try {
                manager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP, next.toInstant().toEpochMilli(), pending
                )
            } catch (_: SecurityException) {
                manager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP, next.toInstant().toEpochMilli(), pending
                )
            }
        }
    }

    internal fun show(context: Context, hour: Int, summary: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Daily Briefing",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Morning and evening reminders to review your Daily Briefing"
                }
            )
        }
        val openTasks = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN_TASKS, true)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val contentIntent = PendingIntent.getActivity(
            context, 10_000 + hour, openTasks,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val period = if (hour < 12) "Morning" else "Evening"
        manager.notify(
            20_000 + hour,
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_agenda)
                .setContentTitle("$period Daily Briefing")
                .setContentText(summary)
                .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
        )
    }
}

class DailyBriefingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != "com.pocketmind.action.DAILY_BRIEFING") return
        val hour = intent.getIntExtra("briefing_hour", 10)
        DailyBriefingScheduler.scheduleNext(context.applicationContext)
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val now = System.currentTimeMillis()
                val dao = PocketMindDatabase.get(context.applicationContext).dao()
                val items = dao.dailyBriefingItems(now, now - 2L * 60L * 60L * 1000L)
                val taskCount = dao.pendingAttentionTasks().size
                val messageCount = items.count { it.sourceType == AttentionItemEntity.SOURCE_SMS || it.sourceType == AttentionItemEntity.SOURCE_NOTIFICATION }
                val callCount = items.count { it.sourceType == AttentionItemEntity.SOURCE_CALL }
                val reminderCount = items.count { it.category == AttentionItemEntity.CATEGORY_SCHEDULED_FOLLOW_UP }
                val summary = if (messageCount + callCount + reminderCount + taskCount == 0) {
                    "You're all caught up. No items need attention right now."
                } else {
                    buildList {
                        if (taskCount > 0) add("$taskCount personal tasks")
                        if (messageCount > 0) add("$messageCount messages")
                        if (callCount > 0) add("$callCount calls")
                        if (reminderCount > 0) add("$reminderCount overdue alarms or reminders")
                    }.joinToString(" · ") + " waiting for you."
                }
                DailyBriefingScheduler.show(context, hour, summary)
            } catch (_: Exception) {
                DailyBriefingScheduler.show(context, hour, "Your briefing couldn't be loaded. Open Tasks to check your items.")
            } finally {
                pendingResult.finish()
            }
        }
    }
}

class DailyBriefingBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> DailyBriefingScheduler.scheduleNext(context.applicationContext)
        }
    }
}
