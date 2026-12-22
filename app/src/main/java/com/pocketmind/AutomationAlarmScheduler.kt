package com.pocketmind

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.app.NotificationCompat
import com.pocketmind.ui.AutomationDraft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** Offline recurring automation scheduler. Scheduled actions are local notifications only. */
object AutomationAlarmScheduler {
    const val ACTION_FIRE = "com.pocketmind.action.FIRE_AUTOMATION"
    private const val PREFS = "pocketmind_automations"
    private const val CHANNEL_ID = "pocketmind_automation_alerts"

    fun scheduleNext(context: Context, draft: AutomationDraft) {
        if (!draft.enabled) return
        val time = runCatching { LocalTime.parse(draft.scheduleTime) }.getOrNull() ?: return
        val next = nextOccurrenceMillis(time, draft.daysOfWeek.toSet(), System.currentTimeMillis()) ?: return
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pending = pendingIntent(context, draft.id)
        try {
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pending)
        } catch (_: SecurityException) {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pending)
        }
    }

    fun cancel(context: Context, id: Long) {
        val pending = pendingIntent(context, id)
        (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pending)
        pending.cancel()
    }

    internal fun nextOccurrenceMillis(time: LocalTime, days: Set<Int>, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        if (days.isEmpty()) return null
        val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), zone)
        for (offset in 0L..7L) {
            val date = now.toLocalDate().plusDays(offset)
            if (date.dayOfWeek.value !in days) continue
            val candidate = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
            if (candidate > nowMillis) return candidate
        }
        return null
    }

    private fun pendingIntent(context: Context, id: Long): PendingIntent {
        val intent = Intent(context, AutomationAlarmReceiver::class.java)
            .setAction(ACTION_FIRE).putExtra("automation_id", id)
        intent.data = android.net.Uri.parse("pocketmind://automation/$id")
        return PendingIntent.getBroadcast(context, id.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    internal fun storedDraft(context: Context, id: Long): JSONObject? = runCatching {
        val array = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("drafts", "[]"))
        (0 until array.length()).mapNotNull { array.optJSONObject(it) }.firstOrNull { it.optLong("id") == id }
    }.getOrNull()

    internal fun notifyDue(context: Context, draft: JSONObject) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL_ID, "Automation reminders", NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Local reminders from PocketMind automation schedules" })
        }
        val title = draft.optString("title").ifBlank { "PocketMind automation" }
        val action = draft.optString("action").ifBlank { "Your scheduled plan is due." }
        val openApp = PendingIntent.getActivity(context, title.hashCode(),
            Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(draft.optLong("id").hashCode() xor 0x504d,
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Automation due: $title")
                .setContentText(action.take(180))
                .setStyle(NotificationCompat.BigTextStyle().bigText("Your local schedule is due. Review this plan: $action"))
                .setContentIntent(openApp).setAutoCancel(true).build())
    }
}

class AutomationAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != AutomationAlarmScheduler.ACTION_FIRE) return
        val id = intent.getLongExtra("automation_id", -1L)
        if (id <= 0L) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val app = context.applicationContext
                val draft = AutomationAlarmScheduler.storedDraft(app, id) ?: return@launch
                if (!draft.optBoolean("enabled", false)) return@launch
                val days = draft.optJSONArray("daysOfWeek") ?: JSONArray()
                val today = LocalDate.now().dayOfWeek.value
                val selectedToday = (0 until days.length()).any { days.optInt(it) == today }
                if (selectedToday && batteryConditionMet(app, draft.optInt("batteryBelowPercent", 0))) {
                    AutomationAlarmScheduler.notifyDue(app, draft)
                }
                val scheduleDays = (0 until days.length()).map { days.optInt(it) }.filter { it in 1..7 }
                val schedule = AutomationDraft(
                    id = id, title = draft.optString("title"), trigger = draft.optString("trigger"),
                    condition = draft.optString("condition"), action = draft.optString("action"),
                    prompt = draft.optString("prompt"), scheduleTime = draft.optString("scheduleTime", "08:00"),
                    daysOfWeek = scheduleDays, batteryBelowPercent = draft.optInt("batteryBelowPercent", 0), enabled = true
                )
                AutomationAlarmScheduler.scheduleNext(app, schedule)
            } finally {
                pending.finish()
            }
        }
    }

    private fun batteryConditionMet(context: Context, threshold: Int): Boolean {
        if (threshold <= 0) return true
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        val level = intent.getIntExtra("level", -1)
        val scale = intent.getIntExtra("scale", -1)
        if (level < 0 || scale <= 0) return false
        return (level * 100) / scale < threshold
    }
}

class AutomationBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action !in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED)) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val app = context.applicationContext
                val array = JSONArray(app.getSharedPreferences("pocketmind_automations", Context.MODE_PRIVATE)
                    .getString("drafts", "[]"))
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    if (!item.optBoolean("enabled", false)) continue
                    val days = item.optJSONArray("daysOfWeek") ?: JSONArray()
                    val schedule = AutomationDraft(
                        id = item.optLong("id"), title = item.optString("title"),
                        trigger = item.optString("trigger"), condition = item.optString("condition"),
                        action = item.optString("action"), prompt = item.optString("prompt"),
                        scheduleTime = item.optString("scheduleTime", "08:00"),
                        daysOfWeek = (0 until days.length()).map { days.optInt(it) }.filter { it in 1..7 },
                        batteryBelowPercent = item.optInt("batteryBelowPercent", 0), enabled = true
                    )
                    runCatching { AutomationAlarmScheduler.scheduleNext(app, schedule) }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
