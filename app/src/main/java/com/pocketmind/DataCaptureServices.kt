package com.pocketmind

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.ComponentName
import android.content.pm.PackageManager
import android.database.Cursor
import android.os.Build
import android.provider.CallLog
import android.provider.Telephony
import android.provider.ContactsContract
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.pocketmind.data.CallEntity
import com.pocketmind.attention.AttentionCandidateRecorder
import com.pocketmind.attention.NotificationCapturePolicy
import com.pocketmind.data.NotificationEntity
import com.pocketmind.data.PocketMindDao
import com.pocketmind.data.PocketMindDatabase
import com.pocketmind.data.SmsEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId

/** Privacy filter shared by every OS capture path. Limits are applied after redaction too. */
object CaptureSanitizer {
    fun safeText(value: CharSequence?, maxChars: Int = 4000): String {
        require(maxChars in 1..8000)
        val raw = value?.toString().orEmpty().take(maxChars)
        if (raw.isBlank()) return ""
        return PrivacyRedactor.redactPrivateData(PrivacyRedactor.redact(raw)).take(maxChars)
    }
}

/** Persists already-extracted notification fields; independent of Android callback classes. */
object NotificationIngestor {
    private val ingestMutex = Mutex()
    private const val DUPLICATE_WINDOW_MILLIS = 3 * 60 * 1000L

    suspend fun ingest(
        context: Context,
        dao: PocketMindDao,
        packageName: String,
        appName: String,
        title: CharSequence?,
        text: CharSequence?,
        postTime: Long,
        senderName: String? = null,
        category: String? = null,
        isMessagingStyle: Boolean = false,
        hasMediaSession: Boolean = false,
        isOngoing: Boolean = false
    ) = ingestMutex.withLock {
        if (!NotificationCapturePolicy.shouldCapture(category, isMessagingStyle, hasMediaSession, isOngoing)) return@withLock
        val safeTitle = CaptureSanitizer.safeText(title, 300)
        val safeBody = CaptureSanitizer.safeText(text, 2000)
        if (safeTitle.isBlank() && safeBody.isBlank()) return
        val safePackageName = packageName.take(200)
        if (dao.hasRecentNotification(
                safePackageName, safeTitle, safeBody,
                postTime - DUPLICATE_WINDOW_MILLIS, postTime + DUPLICATE_WINDOW_MILLIS
            )) return@withLock
        val notification = NotificationEntity(
            packageName = safePackageName,
            appName = CaptureSanitizer.safeText(appName, 120),
            title = safeTitle,
            body = safeBody,
            receivedAt = postTime
        )
        val insertedId = dao.insertNotification(notification)
        if (insertedId > 0L) {
            val safeSender = CaptureSanitizer.safeText(senderName, 120).takeIf(String::isNotBlank)
            AttentionCandidateRecorder.recordNotification(
                dao, notification.copy(id = insertedId), safeSender, fromSavedContact = safeSender != null
            )
            AutomationEventMatcher.process(context, AutomationMatchEvent(
                source = "App notifications", text = listOf(safeTitle, safeBody).filter { it.isNotBlank() }.joinToString(" "),
                senderName = safeTitle, appName = CaptureSanitizer.safeText(appName, 120),
                packageName = packageName.take(200), timestamp = postTime
            ))
            // Keep only per-day counts; never store notification text or app identity in ML history.
            val day = Instant.ofEpochMilli(postTime).atZone(ZoneId.systemDefault()).toLocalDate()
            val activity = context.getSharedPreferences("pocketmind_ml_activity", Context.MODE_PRIVATE)
            val key = day.toString()
            val editor = activity.edit().putInt(key, activity.getInt(key, 0) + 1)
            for (offset in 31L..60L) editor.remove(day.minusDays(offset).toString())
            editor.apply()
        }
    }
}

/** Resolve notification conversation titles only when they exactly match a saved contact. */
private fun resolveSavedContactName(context: Context, possibleName: String?): String? {
    if (possibleName.isNullOrBlank() ||
        context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED
    ) return null
    val uri = Uri.withAppendedPath(
        ContactsContract.Contacts.CONTENT_FILTER_URI, Uri.encode(possibleName)
    )
    return runCatching {
        context.contentResolver.query(
            uri, arrayOf(ContactsContract.Contacts.DISPLAY_NAME), null, null, null
        )?.use { cursor ->
            val index = cursor.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME)
            if (index < 0) null else {
                var match: String? = null
                while (cursor.moveToNext()) {
                    val candidate = cursor.getString(index)
                    if (candidate.equals(possibleName, ignoreCase = true)) {
                        match = candidate
                        break
                    }
                }
                match
            }
        }
    }.getOrNull()
}

/** Captures notifications only after the user enables notification access in Android Settings. */
class PocketMindNotificationListener : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        try { activeNotifications.orEmpty().filter { it.packageName != packageName }.forEach { onNotificationPosted(it) } }
        catch (_: SecurityException) { }
        catch (_: IllegalStateException) { }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        runCatching { requestRebind(ComponentName(this, PocketMindNotificationListener::class.java)) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName == packageName) return
        val packageName = sbn.packageName
        val extras = sbn.notification.extras
        val messagingStyle = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            ?.let { runCatching { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }.getOrNull() }
            ?.lastOrNull()
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)
        val text = messagingStyle?.text
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)
        if (title.isNullOrBlank() && text.isNullOrBlank()) return
        val postTime = sbn.postTime
        val isOngoing = (sbn.notification.flags and Notification.FLAG_ONGOING_EVENT) != 0
        val hasMediaSession = extras.containsKey(Notification.EXTRA_MEDIA_SESSION)
        if (!NotificationCapturePolicy.shouldCapture(
                sbn.notification.category, messagingStyle != null, hasMediaSession, isOngoing
            )) return
        val possibleSender = messagingStyle?.senderPerson?.name?.toString()?.trim()
            ?: title?.toString()?.trim()
        val appName = try {
            val info = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            packageName
        }
        scope.launch {
            runCatching {
                val savedContactSender = resolveSavedContactName(applicationContext, possibleSender)
                NotificationIngestor.ingest(
                    context = applicationContext,
                    dao = PocketMindDatabase.get(applicationContext).dao(),
                    packageName = packageName,
                    appName = appName,
                    title = title,
                    text = text,
                    postTime = postTime,
                    senderName = savedContactSender,
                    category = sbn.notification.category,
                    isMessagingStyle = messagingStyle != null,
                    hasMediaSession = hasMediaSession,
                    isOngoing = isOngoing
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
            try { SmsCapture.persist(context.applicationContext, messages) }
            finally { pending.finish() }
        }
    }
}

object SmsCapture {
    suspend fun persist(context: Context, messages: Array<out android.telephony.SmsMessage>) {
        val dao = PocketMindDatabase.get(context).dao()
        val content = AndroidDeviceContentSource(context)
        messages.groupBy { it.originatingAddress.orEmpty() }.forEach { (address, parts) ->
            if (address.isBlank()) return@forEach
            val body = CaptureSanitizer.safeText(parts.joinToString("") { it.messageBody.orEmpty() }, 4000)
            val received = parts.maxOfOrNull { it.timestampMillis } ?: System.currentTimeMillis()
            if (body.isNotBlank() && !dao.hasSms(address, received, body)) {
                val name = if (content.hasPermission(android.Manifest.permission.READ_CONTACTS))
                    runCatching { content.lookupContact(address) }.getOrNull() else null
                val sms = SmsEntity(address = address.take(200), contactName = name, body = body, receivedAt = received)
                val insertedId = dao.insertSms(sms)
                if (insertedId > 0L) AttentionCandidateRecorder.recordSms(dao, sms.copy(id = insertedId))
                AutomationEventMatcher.process(context, AutomationMatchEvent(
                    source = "SMS", text = body, senderName = name.orEmpty(), contactName = name.orEmpty(),
                    number = address, timestamp = received
                ))
            }
        }
    }
}

object DeviceDataImporter {
    suspend fun importRecentSms(context: Context, dao: PocketMindDao, limit: Int = 100): Int {
        require(limit in 1..300)
        return DataSync(context, dao).sync("legacy_sms_import", force = true, limit = limit).smsImported
    }
    suspend fun importRecentCalls(context: Context, dao: PocketMindDao, limit: Int = 100): Int {
        require(limit in 1..300)
        return DataSync(context, dao).sync("legacy_calls_import", force = true, limit = limit).callsImported
    }
}

/** User-started foreground notification for persistent local agent availability. */
class PocketMindForegroundService : android.app.Service() {
    private var observers: DeviceDataObservers? = null
    override fun onCreate() {
        super.onCreate()
        observers = DeviceDataObservers(this) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                DataSync(applicationContext, PocketMindDatabase.get(applicationContext).dao()).sync("service_content_observer")
            }
        }.also { it.register() }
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

    override fun onDestroy() { observers?.unregister(); observers = null; super.onDestroy() }

    companion object {
        const val ACTION_START = "com.pocketmind.action.START"
        const val ACTION_STOP = "com.pocketmind.action.STOP"
        private const val CHANNEL_ID = "pocketmind_background"
        private const val NOTIFICATION_ID = 4102
    }
}
