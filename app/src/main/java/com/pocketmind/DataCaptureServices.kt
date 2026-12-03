package com.pocketmind

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.os.Build
import android.provider.CallLog
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.pocketmind.data.CallEntity
import com.pocketmind.data.NotificationEntity
import com.pocketmind.data.PocketMindDao
import com.pocketmind.data.PocketMindDatabase
import com.pocketmind.data.SmsEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Privacy filter shared by every OS capture path. Limits are applied after redaction too. */
object CaptureSanitizer {
    fun safeText(value: CharSequence?, maxChars: Int = 4000): String {
        require(maxChars in 1..8000)
        val raw = value?.toString().orEmpty().take(maxChars)
        if (raw.isBlank()) return ""
        return PrivacyRedactor.redact(raw).take(maxChars)
    }
}

/** Persists already-extracted notification fields; independent of Android callback classes. */
object NotificationIngestor {
    suspend fun ingest(
        dao: PocketMindDao,
        packageName: String,
        appName: String,
        title: CharSequence?,
        text: CharSequence?,
        postTime: Long
    ) {
        val safeTitle = CaptureSanitizer.safeText(title, 300)
        val safeBody = CaptureSanitizer.safeText(text, 2000)
        if (safeTitle.isBlank() && safeBody.isBlank()) return
        dao.insertNotification(
            NotificationEntity(
                packageName = packageName.take(200),
                appName = CaptureSanitizer.safeText(appName, 120),
                title = safeTitle,
                body = safeBody,
                receivedAt = postTime
            )
        )
    }
}

/** Captures notifications only after the user enables notification access in Android Settings. */
class PocketMindNotificationListener : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName == packageName) return
        val packageName = sbn.packageName
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)
        val text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)
        val postTime = sbn.postTime
        val appName = try {
            val info = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            packageName
        }
        scope.launch {
            runCatching {
                NotificationIngestor.ingest(
                    dao = PocketMindDatabase.get(applicationContext).dao(),
                    packageName = packageName,
                    appName = appName,
                    title = title,
                    text = text,
                    postTime = postTime
                )
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

/** Receives new SMS broadcasts; Android permission controls which senders can deliver them. */
class PocketMindSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = runCatching { Telephony.Sms.Intents.getMessagesFromIntent(intent).orEmpty() }
            .getOrDefault(emptyArray())
        if (messages.isEmpty()) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val dao = PocketMindDatabase.get(context.applicationContext).dao()
                val groups = messages.groupBy { it.originatingAddress.orEmpty() }
                groups.forEach { (address, parts) ->
                    if (address.isBlank()) return@forEach
                    val body = parts.joinToString(separator = "") { it.messageBody.orEmpty() }
                    val received = parts.maxOfOrNull { it.timestampMillis } ?: System.currentTimeMillis()
                    val safeBody = CaptureSanitizer.safeText(body, 4000)
                    if (safeBody.isNotBlank() && !dao.hasSms(address, received, safeBody)) {
                        dao.insertSms(SmsEntity(address = address.take(200), contactName = null, body = safeBody, receivedAt = received))
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}

/** Explicitly invoked by onboarding; imports only a bounded recent window after permission checks. */
object DeviceDataImporter {
    suspend fun importRecentSms(context: Context, dao: PocketMindDao, limit: Int = 100): Int {
        require(limit in 1..100)
        check(context.checkSelfPermission(android.Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) {
            "SMS permission is not granted"
        }
        var imported = 0
        val uri = Telephony.Sms.CONTENT_URI
        val projection = arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE)
        context.contentResolver.query(uri, projection, null, null, Telephony.Sms.DATE + " DESC LIMIT " + limit)?.use { cursor ->
            val addressIndex = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            val bodyIndex = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
            val dateIndex = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)
            while (cursor.moveToNext()) {
                val address = cursor.getString(addressIndex).orEmpty()
                val body = CaptureSanitizer.safeText(cursor.getString(bodyIndex), 4000)
                val date = cursor.getLong(dateIndex)
                if (address.isNotBlank() && body.isNotBlank() && !dao.hasSms(address, date, body)) {
                    dao.insertSms(SmsEntity(address = address.take(200), contactName = null, body = body, receivedAt = date))
                    imported++
                }
            }
        }
        return imported
    }

    suspend fun importRecentCalls(context: Context, dao: PocketMindDao, limit: Int = 100): Int {
        require(limit in 1..100)
        check(context.checkSelfPermission(android.Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED) {
            "Call-log permission is not granted"
        }
        var imported = 0
        val projection = arrayOf(
            CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.DATE,
            CallLog.Calls.DURATION, CallLog.Calls.TYPE
        )
        context.contentResolver.query(
            CallLog.Calls.CONTENT_URI, projection, null, null,
            CallLog.Calls.DATE + " DESC LIMIT " + limit
        )?.use { cursor ->
            val numberIndex = cursor.getColumnIndexOrThrow(CallLog.Calls.NUMBER)
            val nameIndex = cursor.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME)
            val dateIndex = cursor.getColumnIndexOrThrow(CallLog.Calls.DATE)
            val durationIndex = cursor.getColumnIndexOrThrow(CallLog.Calls.DURATION)
            val typeIndex = cursor.getColumnIndexOrThrow(CallLog.Calls.TYPE)
            while (cursor.moveToNext()) {
                val number = cursor.getString(numberIndex).orEmpty()
                val date = cursor.getLong(dateIndex)
                if (!dao.hasCall(number, date)) {
                    dao.insertCall(
                        CallEntity(
                            number = number.take(80),
                            contactName = if (cursor.isNull(nameIndex)) null else CaptureSanitizer.safeText(cursor.getString(nameIndex), 120),
                            date = date,
                            durationSeconds = cursor.getLong(durationIndex).coerceAtLeast(0),
                            callType = cursor.getInt(typeIndex)
                        )
                    )
                    imported++
                }
            }
        }
        return imported
    }
}

/** User-started foreground notification for persistent local agent availability. */
class PocketMindForegroundService : android.app.Service() {
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "PocketMind background service", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(true)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("PocketMind is active")
            .setContentText("Local assistant service is running")
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        startForeground(NOTIFICATION_ID, notification)
        return START_STICKY
    }

    override fun onBind(intent: Intent?) = null

    companion object {
        const val ACTION_START = "com.pocketmind.action.START"
        const val ACTION_STOP = "com.pocketmind.action.STOP"
        private const val CHANNEL_ID = "pocketmind_background"
        private const val NOTIFICATION_ID = 4102
    }
}
