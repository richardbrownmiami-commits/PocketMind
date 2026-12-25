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

    internal fun show(context: Context, hour: Int) {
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
                .setContentText("Review missed calls, approved messages, and overdue alarms or reminders.")
                .setStyle(
                    NotificationCompat.BigTextStyle().bigText(
                        "Open Tasks to review your approved missed calls, approved SMS and notifications, and overdue alarms or reminders. Mark an item done only after confirmation."
                    )
                )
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
        DailyBriefingScheduler.show(context, hour)
        DailyBriefingScheduler.scheduleNext(context.applicationContext)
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
