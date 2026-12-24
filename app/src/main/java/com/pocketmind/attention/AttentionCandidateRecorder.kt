package com.pocketmind.attention

import com.pocketmind.data.AttentionItemEntity
import com.pocketmind.data.CallEntity
import com.pocketmind.data.NotificationEntity
import com.pocketmind.data.PocketMindDao
import com.pocketmind.data.SmsEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Converts captured source rows into deduplicated review-only candidates. */
object AttentionCandidateRecorder {
    // Notification and SMS callbacks can arrive on separate dispatchers. Serialize the
    // cross-source check + insert so one message cannot win both paths concurrently.
    private val messageCandidateMutex = Mutex()

    suspend fun recordNotification(
        dao: PocketMindDao,
        source: NotificationEntity,
        senderName: String? = null,
        fromSavedContact: Boolean = false
    ) {
        val detection = AttentionClassifier.detect(
            source.title, source.body, source.receivedAt, senderName, fromSavedContact
        ) ?: return
        val messageBody = source.body.ifBlank { source.title }
        messageCandidateMutex.withLock {
            if (isDuplicateAcrossSmsAndNotifications(
                    dao, AttentionItemEntity.SOURCE_NOTIFICATION, source.id,
                    messageBody, senderName, source.receivedAt
                )
            ) return@withLock
            dao.insertAttentionItem(
            AttentionItemEntity(
                sourceType = AttentionItemEntity.SOURCE_NOTIFICATION,
                sourceId = source.id,
                category = detection.category,
                title = detection.title,
                preview = messageBody.take(240),
                sourceLabel = source.appName.ifBlank { source.packageName }.take(120),
                matchedTerms = detection.matchedTerms.joinToString(", ").take(500),
                detectedAt = source.receivedAt,
                proposedDueAt = detection.dueAt,
                senderName = senderName,
                extractedAmount = detection.amount,
                paymentUrl = detection.paymentUrl
            )
            )
        }
    }

    suspend fun recordSms(dao: PocketMindDao, source: SmsEntity) {
        if (source.messageType != android.provider.Telephony.Sms.MESSAGE_TYPE_INBOX) return
        val sender = source.contactName?.takeIf(String::isNotBlank)
        val detection = AttentionClassifier.detect(
            "", source.body, source.receivedAt, sender, fromSavedContact = sender != null
        ) ?: return
        messageCandidateMutex.withLock {
            if (isDuplicateAcrossSmsAndNotifications(
                    dao, AttentionItemEntity.SOURCE_SMS, source.id,
                    source.body, sender, source.receivedAt
                )
            ) return@withLock
            dao.insertAttentionItem(
            AttentionItemEntity(
                sourceType = AttentionItemEntity.SOURCE_SMS,
                sourceId = source.id,
                category = detection.category,
                title = detection.title,
                preview = source.body.take(240),
                sourceLabel = (source.contactName ?: source.address).take(120),
                matchedTerms = detection.matchedTerms.joinToString(", ").take(500),
                detectedAt = source.receivedAt,
                proposedDueAt = detection.dueAt,
                senderName = sender,
                extractedAmount = detection.amount,
                paymentUrl = detection.paymentUrl
            )
            )
        }
    }

    /**
     * SMS apps commonly mirror an incoming SMS as a notification. Treat the two
     * records as one alert only when their complete normalized bodies match and
     * their timestamps are within a short delivery window. Distinct messages are
     * kept, even when they come from the same sender.
     */
    private suspend fun isDuplicateAcrossSmsAndNotifications(
        dao: PocketMindDao,
        incomingSourceType: String,
        incomingSourceId: Long,
        incomingBody: String,
        incomingSender: String?,
        receivedAt: Long
    ): Boolean {
        val normalizedIncoming = normalizeMessage(incomingBody)
        if (normalizedIncoming.length < MIN_DEDUPE_MESSAGE_LENGTH) return false

        val candidates = dao.messageAttentionCandidatesBetween(
            receivedAt - CROSS_SOURCE_WINDOW_MS,
            receivedAt + CROSS_SOURCE_WINDOW_MS,
            AttentionItemEntity.SOURCE_SMS,
            AttentionItemEntity.SOURCE_NOTIFICATION
        )
        for (candidate in candidates) {
            if (candidate.sourceType == incomingSourceType && candidate.sourceId == incomingSourceId) continue
            if (candidate.sourceType == incomingSourceType) continue

            val existingBody = when (candidate.sourceType) {
                AttentionItemEntity.SOURCE_SMS -> dao.smsById(candidate.sourceId)?.body
                AttentionItemEntity.SOURCE_NOTIFICATION -> dao.notificationById(candidate.sourceId)?.let { it.body.ifBlank { it.title } }
                else -> null
            } ?: continue
            if (normalizeMessage(existingBody) != normalizedIncoming) continue

            val existingSender = candidate.senderName?.trim()?.takeIf(String::isNotEmpty)
            val currentSender = incomingSender?.trim()?.takeIf(String::isNotEmpty)
            if (existingSender != null && currentSender != null &&
                !existingSender.equals(currentSender, ignoreCase = true)
            ) continue
            return true
        }
        return false
    }

    private fun normalizeMessage(value: String): String =
        value.lowercase().filter(Char::isLetterOrDigit)

    private const val CROSS_SOURCE_WINDOW_MS = 3L * 60L * 1000L
    private const val MIN_DEDUPE_MESSAGE_LENGTH = 12

    suspend fun recordMissedCall(dao: PocketMindDao, source: CallEntity, now: Long = System.currentTimeMillis()) {
        if (source.date < now - 24L * 60L * 60L * 1000L || source.date > now + 60_000L) return
        val detection = AttentionClassifier.detectMissedKnownCall(source.contactName, source.callType) ?: return
        dao.insertAttentionItem(
            AttentionItemEntity(
                sourceType = AttentionItemEntity.SOURCE_CALL,
                sourceId = source.id,
                category = detection.category,
                title = detection.title,
                preview = "Missed call from ${source.contactName}",
                sourceLabel = source.contactName.orEmpty().take(120),
                matchedTerms = detection.matchedTerms.joinToString(", "),
                detectedAt = source.date,
                status = AttentionItemEntity.STATUS_APPROVED
            )
        )
    }
}
