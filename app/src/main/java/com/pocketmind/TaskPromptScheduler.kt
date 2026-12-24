package com.pocketmind

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.Build
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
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
    private const val NOTIFICATION_ID = 4207
    private const val SERVICE_NOTIFICATION_ID = 4208

    fun scheduleNext(context: Context, nowMillis: Long = System.currentTimeMillis()) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        if (prefs.getString("last_alert_date", null) == today.toString()) {
            scheduleForDate(context, today.plusDays(1), zone, nowMillis, prefs)
            return
        }
        val existing = prefs.getLong("scheduled_at", 0L)
        if (existing > nowMillis && prefs.getString("scheduled_date", null) == today.toString()) return
        scheduleForDate(context, today, zone, nowMillis, prefs)
    }

    private fun scheduleForDate(context: Context, date: LocalDate, zone: ZoneId, now: Long,
        prefs: android.content.SharedPreferences) {
        val start = date.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val end = date.atTime(22, 0).atZone(zone).toInstant().toEpochMilli()
        val lower = maxOf(start, now + 60_000L)
        if (lower >= end) {
            scheduleForDate(context, date.plusDays(1), zone, now, prefs)
            return
        }
        val at = lower + (Random().nextDouble() * (end - lower).coerceAtLeast(1L).toDouble()).toLong()
        prefs.edit().putLong("scheduled_at", at).putString("scheduled_date", date.toString()).apply()
        val intent = Intent(context, TaskPromptReceiver::class.java).setAction(ACTION_FIRE)
            .setData(android.net.Uri.parse("pocketmind://task-prompt/daily"))
        val pending = PendingIntent.getBroadcast(context, 4207, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        try { alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending) }
        catch (_: SecurityException) { alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending) }
    }

    fun cancel(context: Context) {
        val intent = Intent(context, TaskPromptReceiver::class.java).setAction(ACTION_FIRE)
            .setData(android.net.Uri.parse("pocketmind://task-prompt/daily"))
        val pending = PendingIntent.getBroadcast(context, 4207, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pending)
        pending.cancel()
    }
    internal fun prefsName() = PREFS
    internal fun channelId() = CHANNEL
    internal fun notificationId() = NOTIFICATION_ID
    internal fun serviceNotificationId() = SERVICE_NOTIFICATION_ID
}

class TaskPromptReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != TaskPromptScheduler.ACTION_FIRE) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val app = context.applicationContext
                val dao = PocketMindDatabase.get(app).dao()
                app.getSharedPreferences(TaskPromptScheduler.prefsName(), Context.MODE_PRIVATE)
                    .edit().putString("last_alert_date", LocalDate.now().toString()).apply()
                val tasks = dao.pendingAttentionTasks().take(3)
                if (tasks.isNotEmpty()) {
                    tasks.forEach { dao.markAttentionTaskPrompted(it.id, System.currentTimeMillis()) }
                    val fullText = tasks.mapIndexed { index, task -> "${index + 1}. ${task.title}" }.joinToString("\n")
                    val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        manager.createNotificationChannel(NotificationChannel(TaskPromptScheduler.channelId(),
                            "Task check-ins", NotificationManager.IMPORTANCE_HIGH))
                    }
                    val open = PendingIntent.getActivity(app, 4207, Intent(app, MainActivity::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    val builder = NotificationCompat.Builder(app, TaskPromptScheduler.channelId())
                        .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Your pending tasks")
                        .setContentText(tasks.first().title).setStyle(NotificationCompat.BigTextStyle().bigText(fullText))
                        .setContentIntent(open).setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH)
                    tasks.forEach { task ->
                        val action = Intent(app, TaskPromptActionReceiver::class.java)
                            .setAction("com.pocketmind.action.COMPLETE_PROMPTED_TASK").putExtra("task_id", task.id)
                        val actionPending = PendingIntent.getBroadcast(app, task.id.hashCode(), action,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                        builder.addAction(android.R.drawable.checkbox_on_background, "Done: ${task.title.take(24)}", actionPending)
                    }
                    manager.notify(TaskPromptScheduler.notificationId(), builder.build())
                    val speech = "Your pending tasks. " + tasks.joinToString(". ") { it.title }
                    ContextCompat.startForegroundService(app,
                        Intent(app, TaskPromptSpeechService::class.java).putExtra(TaskPromptScheduler.EXTRA_SPEECH, speech))
                }
            } finally {
                TaskPromptScheduler.scheduleNext(context.applicationContext)
                pending.finish()
            }
        }
    }
}

class TaskPromptActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != "com.pocketmind.action.COMPLETE_PROMPTED_TASK") return
        val id = intent.getLongExtra("task_id", -1L)
        if (id <= 0L) return
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            PocketMindDatabase.get(context.applicationContext).dao()
                .setAttentionTaskCompleted(id, true, System.currentTimeMillis())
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
                NotificationChannel(TaskPromptScheduler.channelId(), "Task check-ins", NotificationManager.IMPORTANCE_LOW))
        }
        val notification = NotificationCompat.Builder(this, TaskPromptScheduler.channelId())
            .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Reading your tasks aloud")
            .setContentText("PocketMind is reading your pending task list.").setOngoing(true).build()
        startForeground(TaskPromptScheduler.serviceNotificationId(), notification)
        tts?.shutdown()
        tts = TextToSpeech(applicationContext, this)
        return START_NOT_STICKY
    }
    override fun onInit(status: Int) {
        val engine = tts ?: return
        if (status != TextToSpeech.SUCCESS || speech.isBlank()) { stopSelf(); return }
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
        if (intent?.action !in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED)) return
        TaskPromptScheduler.scheduleNext(context.applicationContext)
    }
}
