package com.pocketmind.attention

import com.pocketmind.data.AttentionItemEntity
import com.pocketmind.data.CallEntity
import com.pocketmind.data.NotificationEntity
import com.pocketmind.data.PocketMindDao
import com.pocketmind.data.SmsEntity

/** Converts captured source rows into deduplicated review-only candidates. */
object AttentionCandidateRecorder {
    suspend fun recordNotification(
        dao: PocketMindDao,
        source: NotificationEntity,
        senderName: String? = null,
        fromSavedContact: Boolean = false
    ) {
        val detection = AttentionClassifier.detect(
            source.title, source.body, source.receivedAt, senderName, fromSavedContact
        ) ?: return
        dao.insertAttentionItem(
            AttentionItemEntity(
                sourceType = AttentionItemEntity.SOURCE_NOTIFICATION,
                sourceId = source.id,
                category = detection.category,
                title = detection.title,
                preview = listOf(source.title, source.body).filter(String::isNotBlank).joinToString(" — ").take(240),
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

    suspend fun recordSms(dao: PocketMindDao, source: SmsEntity) {
        if (source.messageType != android.provider.Telephony.Sms.MESSAGE_TYPE_INBOX) return
        val sender = source.contactName?.takeIf(String::isNotBlank)
        val detection = AttentionClassifier.detect(
            "", source.body, source.receivedAt, sender, fromSavedContact = sender != null
        ) ?: return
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
                detectedAt = source.date
            )
        )
    }
}
