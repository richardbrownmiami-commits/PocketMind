package com.pocketmind

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.pocketmind.data.AttentionTaskEntity
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.Random

object TaskPromptScheduler {
    const val ACTION_FIRE = "com.pocketmind.action.FIRE_TASK_PROMPT"
    const val EXTRA_SPEECH = "speech"
    private const val PREFS = "pocketmind_task_prompts"
    private const val CHANNEL = "pocketmind_task_checkins"
    private const val SERVICE_NOTIFICATION_ID = 4208
    private const val SLOT_COUNT = 2
    private const val TEST_DELAY_MILLIS = 2 * 60 * 1000L
    private const val WINDOW_START_HOUR = 9
    private const val WINDOW_END_HOUR = 22

    fun scheduleNext(context: Context, nowMillis: Long = System.currentTimeMillis()) {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val tasks = PocketMindDatabase.get(context.applicationContext).dao().pendingAttentionTasks()
            tasks.forEach { task ->
                scheduleTaskSlot(context.applicationContext, task, 0, nowMillis)
                scheduleTaskSlot(context.applicationContext, task, 1, nowMillis)
            }
        }
    }

    internal fun hasRepeatedTestKeyword(text: String): Boolean =
        Regex("\\btest\\b", RegexOption.IGNORE_CASE).findAll(text).count() >= 2

    internal fun testPromptAt(nowMillis: Long): Long = nowMillis + TEST_DELAY_MILLIS

    fun scheduleTestPrompt(context: Context, taskId: Long) {
        if (taskId <= 0L) return
        val pending = PendingIntent.getBroadcast(
            context, testRequestCode(taskId), promptIntent(context, taskId, 2),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val triggerAt = testPromptAt(System.currentTimeMillis())
        try {
            alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        } catch (_: SecurityException) {
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        }
    }

    fun cancelTask(context: Context, taskId: Long) {
        repeat(SLOT_COUNT) { slot ->
            val intent = promptIntent(context, taskId, slot)
            val pending = PendingIntent.getBroadcast(
                context, requestCode(taskId, slot), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pending)
            pending.cancel()
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove(key(taskId, slot, "scheduled_at"))
                .remove(key(taskId, slot, "scheduled_date"))
                .remove(key(taskId, slot, "fired_date"))
                .apply()
        }
        val testPending = PendingIntent.getBroadcast(
            context, testRequestCode(taskId), promptIntent(context, taskId, 2),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(testPending)
        testPending.cancel()
    }

    private fun scheduleTaskSlot(context: Context, task: AttentionTaskEntity, slot: Int, now: Long) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val firedDate = prefs.getString(key(task.id, slot, "fired_date"), null)
        val storedDate = prefs.getString(key(task.id, slot, "scheduled_date"), null)
        val storedAt = prefs.getLong(key(task.id, slot, "scheduled_at"), 0L)

        if (firedDate == today.toString()) {
            if (storedDate == today.plusDays(1).toString() && storedAt > now) {
                armAlarm(context, task.id, slot, storedAt)
                return
            }
            scheduleSlotForDate(context, task.id, slot, today.plusDays(1), now, prefs, zone)
            return
        }
        if (storedDate == today.toString() && storedAt > now) {
            armAlarm(context, task.id, slot, storedAt)
            return
        }
        if (storedDate == today.plusDays(1).toString() && storedAt > now) {
            armAlarm(context, task.id, slot, storedAt)
            return
        }

        val endToday = today.atTime(WINDOW_END_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
        val targetDate = if (now + 60_000L < endToday) today else today.plusDays(1)
        scheduleSlotForDate(context, task.id, slot, targetDate, now, prefs, zone)
    }

    private fun scheduleSlotForDate(
        context: Context, taskId: Long, slot: Int, date: LocalDate, now: Long,
        prefs: android.content.SharedPreferences, zone: ZoneId
    ) {
        val start = date.atTime(WINDOW_START_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
        val end = date.atTime(WINDOW_END_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
        val lower = maxOf(start, now + 60_000L)
        if (lower >= end) {
            scheduleSlotForDate(context, taskId, slot, date.plusDays(1), now, prefs, zone)
            return
        }
        var at = lower + (Random().nextDouble() * (end - lower).coerceAtLeast(1L).toDouble()).toLong()
        val otherSlot = 1 - slot
        val otherDate = prefs.getString(key(taskId, otherSlot, "scheduled_date"), null)
        val otherAt = prefs.getLong(key(taskId, otherSlot, "scheduled_at"), 0L)
        if (otherDate == date.toString() && kotlin.math.abs(otherAt - at) < 60_000L) {
            at = if (at + 60_000L < end) at + 60_000L else maxOf(lower, at - 60_000L)
        }

        prefs.edit()
            .putLong(key(taskId, slot, "scheduled_at"), at)
            .putString(key(taskId, slot, "scheduled_date"), date.toString())
            .apply()
        armAlarm(context, taskId, slot, at)
    }

    private fun armAlarm(context: Context, taskId: Long, slot: Int, at: Long) {
        val pending = PendingIntent.getBroadcast(
            context, requestCode(taskId, slot), promptIntent(context, taskId, slot),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        try {
            alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        } catch (_: SecurityException) {
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        }
    }

    private fun promptIntent(context: Context, taskId: Long, slot: Int) =
        Intent(context, TaskPromptReceiver::class.java)
            .setAction(ACTION_FIRE)
            .setData(android.net.Uri.parse("pocketmind://task-prompt/" + taskId + "/" + slot))
            .putExtra("task_id", taskId)
            .putExtra("task_slot", slot)

    private fun requestCode(taskId: Long, slot: Int): Int =
        ((taskId % 1_000_000L).toInt() * SLOT_COUNT) + slot

    private fun testRequestCode(taskId: Long): Int =
        2_000_000 + (taskId % 1_000_000L).toInt()

    private fun key(taskId: Long, slot: Int, suffix: String) = "task_" + taskId + "_" + slot + "_" + suffix

    internal fun prefsName() = PREFS
    internal fun channelId() = CHANNEL
    internal fun serviceNotificationId() = SERVICE_NOTIFICATION_ID
    internal fun taskNotificationId(taskId: Long) = 100_000 + (taskId % 1_000_000L).toInt()
}

class TaskPromptReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != TaskPromptScheduler.ACTION_FIRE) return
        val taskId = intent.getLongExtra("task_id", -1L)
        val slot = intent.getIntExtra("task_slot", -1)
        if (taskId <= 0L || slot !in 0..2) return
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val app = context.applicationContext
                val dao = PocketMindDatabase.get(app).dao()
                val task = dao.pendingAttentionTasks().firstOrNull { it.id == taskId }
                if (task != null) {
                    app.getSharedPreferences(TaskPromptScheduler.prefsName(), Context.MODE_PRIVATE).edit()
                        .putString("task_" + taskId + "_" + slot + "_fired_date", LocalDate.now(ZoneId.systemDefault()).toString())
                        .apply()
                    dao.markAttentionTaskPrompted(taskId, System.currentTimeMillis())

                    val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        manager.createNotificationChannel(
                            NotificationChannel(TaskPromptScheduler.channelId(), "Task check-ins", NotificationManager.IMPORTANCE_HIGH)
                        )
                    }
                    val openTasks = Intent(app, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_OPEN_TASKS, true)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    val contentIntent = PendingIntent.getActivity(
                        app, 4207, openTasks,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    val doneIntent = Intent(app, TaskPromptActionReceiver::class.java)
                        .setAction("com.pocketmind.action.COMPLETE_PROMPTED_TASK")
                        .setData(android.net.Uri.parse("pocketmind://task-done/" + taskId))
                        .putExtra("task_id", taskId)
                    val donePending = PendingIntent.getBroadcast(
                        app, (taskId % 1_000_000L).toInt(), doneIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    val notification = NotificationCompat.Builder(app, TaskPromptScheduler.channelId())
                        .setSmallIcon(android.R.drawable.ic_dialog_info)
                        .setContentTitle("Task reminder")
                        .setContentText(task.title)
                        .setStyle(NotificationCompat.BigTextStyle().bigText(task.title))
                        .setContentIntent(contentIntent)
                        .setAutoCancel(true)
                        .setPriority(NotificationCompat.PRIORITY_HIGH)
                        .addAction(android.R.drawable.checkbox_on_background, "Done", donePending)
                        .build()
                    manager.notify(TaskPromptScheduler.taskNotificationId(taskId), notification)

                    ContextCompat.startForegroundService(
                        app,
                        Intent(app, TaskPromptSpeechService::class.java)
                            .putExtra(TaskPromptScheduler.EXTRA_SPEECH, "Task reminder. " + task.title)
                    )
                }
                TaskPromptScheduler.scheduleNext(app)
            } finally {
                pendingResult.finish()
            }
        }
    }
}

class TaskPromptActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != "com.pocketmind.action.COMPLETE_PROMPTED_TASK") return
        val id = intent.getLongExtra("task_id", -1L)
        if (id <= 0L) return
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                PocketMindDatabase.get(context.applicationContext).dao()
                    .setAttentionTaskCompleted(id, true, System.currentTimeMillis())
                TaskPromptScheduler.cancelTask(context.applicationContext, id)
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.cancel(TaskPromptScheduler.taskNotificationId(id))
            } finally {
                pendingResult.finish()
            }
        }
    }
}

class TaskPromptSpeechService : Service(), TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    private var speech = ""

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        speech = intent?.getStringExtra(TaskPromptScheduler.EXTRA_SPEECH).orEmpty()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(TaskPromptScheduler.channelId(), "Task check-ins", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notification = NotificationCompat.Builder(this, TaskPromptScheduler.channelId())
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Reading task aloud")
            .setContentText("PocketMind is reading your task.")
            .setOngoing(true)
            .build()
        startForeground(TaskPromptScheduler.serviceNotificationId(), notification)
        tts?.stop()
        tts?.shutdown()
        tts = TextToSpeech(applicationContext, this)
        return START_NOT_STICKY
    }

    override fun onInit(status: Int) {
        val engine = tts ?: return
        if (status != TextToSpeech.SUCCESS || speech.isBlank()) {
            stopSelf()
            return
        }
        engine.language = Locale.getDefault()
        engine.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) { stopSelf() }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { stopSelf() }
        })
        engine.speak(speech, TextToSpeech.QUEUE_FLUSH, null, "pocketmind-task-checkin")
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        stopForeground(true)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

class TaskPromptBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action !in setOf(
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED,
                Intent.ACTION_MY_PACKAGE_REPLACED
            )
        ) return
        TaskPromptScheduler.scheduleNext(context.applicationContext)
    }
}
