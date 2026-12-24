package com.pocketmind

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.attention.AttentionClassifier
import com.pocketmind.attention.AttentionCandidateRecorder
import com.pocketmind.data.AttentionItemEntity
import com.pocketmind.data.NotificationEntity
import com.pocketmind.data.SmsEntity
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class AttentionClassifierTest {
    private lateinit var database: PocketMindDatabase
    private lateinit var dao: com.pocketmind.data.PocketMindDao

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = PocketMindDatabase.inMemory(context)
        dao = database.dao()
    }

    @After fun tearDown() { database.close() }

    @Test fun paymentDueMessageCreatesOnlyReviewCandidate() {
        val detected = AttentionClassifier.detect("", "Your electricity bill due date is 28 December")
        assertNotNull(detected)
        assertEquals(AttentionItemEntity.CATEGORY_BILL, detected!!.category)
        assertTrue(detected.matchedTerms.contains("bill due") || detected.matchedTerms.contains("due date"))
    }

    @Test fun promotionalMessageIsNotClassifiedAsBillCandidate() {
        assertNull(AttentionClassifier.detect("", "Exclusive offer! Cashback and discount. Shop now."))
        assertNull(AttentionClassifier.detect("", "Get cashback today. Your payment due date is tomorrow."))
    }

    @Test fun strongServiceInterruptionRemainsReviewableDespitePromotionWords() {
        val detected = AttentionClassifier.detect("", "Offer: service will be disconnected unless you pay")
        assertNotNull(detected)
        assertEquals(AttentionItemEntity.CATEGORY_ACTION, detected!!.category)
    }

    @Test fun savedContactAloneNeverCreatesAttentionCandidate() {
        assertNull(AttentionClassifier.detect(
            "", "Hi, how are you? Let's catch up soon.", 1_000L,
            senderName = "Asha", fromSavedContact = true
        ))
    }

    @Test fun genuineResponseOrTaskLanguageCreatesAttentionCandidateRegardlessOfSender() {
        assertNotNull(AttentionClassifier.detect("", "Please call me back when you can."))
        assertNotNull(AttentionClassifier.detect("", "Please submit the signed form by Friday."))
        assertNotNull(AttentionClassifier.detect("", "Your task deadline is tomorrow."))
        assertNull(AttentionClassifier.detect("", "Good morning, hope you have a nice day.",
            senderName = "Asha", fromSavedContact = true))
    }

    @Test fun savedContactPromotionalMessageDoesNotCreateAttentionCandidate() {
        assertNull(AttentionClassifier.detect("", "Exclusive offer! Cashback and discount.",
            senderName = "Asha", fromSavedContact = true))
    }

    @Test fun paymentMessageExtractsDueDateAmountAndExplicitLink() {
        val receivedAt = java.time.LocalDate.of(2026, 12, 24)
            .atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val detected = AttentionClassifier.detect(
            "", "Your electricity bill due date is 28/12/2026. Amount due ₹1,250.50. Pay at https://pay.example.in/invoice/42",
            receivedAt
        )
        assertNotNull(detected)
        assertEquals(AttentionItemEntity.CATEGORY_BILL, detected!!.category)
        assertNotNull(detected.dueAt)
        assertEquals("₹1,250.50", detected.amount)
        assertEquals("https://pay.example.in/invoice/42", detected.paymentUrl)
    }

    @Test fun missedCallRequiresKnownContact() {
        assertNull(AttentionClassifier.detectMissedKnownCall(null, android.provider.CallLog.Calls.MISSED_TYPE))
        assertNull(AttentionClassifier.detectMissedKnownCall("Unknown caller", android.provider.CallLog.Calls.MISSED_TYPE))
        assertNotNull(AttentionClassifier.detectMissedKnownCall("Alex", android.provider.CallLog.Calls.MISSED_TYPE))
        assertNull(AttentionClassifier.detectMissedKnownCall("Alex", android.provider.CallLog.Calls.INCOMING_TYPE))
    }


    @Test fun matchingSmsAndItsNotificationCreateOnlyOneAttentionCandidate() = runBlocking {
        val body = "Your electricity bill due date is 28 December 2026. Amount due Rs 1250."
        val smsId = dao.insertSms(SmsEntity(
            address = "1800123456", contactName = null, body = body, receivedAt = 1_000_000L
        ))
        AttentionCandidateRecorder.recordSms(
            dao, SmsEntity(id = smsId, address = "1800123456", contactName = null,
                body = body, receivedAt = 1_000_000L)
        )

        val notificationId = dao.insertNotification(NotificationEntity(
            packageName = "com.google.android.apps.messaging", appName = "Messages",
            title = "1800123456", body = body, receivedAt = 1_045_000L
        ))
        AttentionCandidateRecorder.recordNotification(
            dao, NotificationEntity(id = notificationId,
                packageName = "com.google.android.apps.messaging", appName = "Messages",
                title = "1800123456", body = body, receivedAt = 1_045_000L)
        )

        val candidates = dao.messageAttentionCandidatesBetween(
            0L, 2_000_000L, AttentionItemEntity.SOURCE_SMS, AttentionItemEntity.SOURCE_NOTIFICATION
        )
        assertEquals(1, candidates.size)
        assertEquals(AttentionItemEntity.SOURCE_SMS, candidates.single().sourceType)
    }

    @Test fun notificationArrivingBeforeMatchingSmsStillCreatesOnlyOneCandidate() = runBlocking {
        val body = "Your water bill due date is 29 December 2026."
        val notificationId = dao.insertNotification(NotificationEntity(
            packageName = "com.example.messages", appName = "Messages",
            title = "Water account", body = body, receivedAt = 2_000_000L
        ))
        AttentionCandidateRecorder.recordNotification(
            dao, NotificationEntity(id = notificationId,
                packageName = "com.example.messages", appName = "Messages",
                title = "Water account", body = body, receivedAt = 2_000_000L)
        )

        val smsId = dao.insertSms(SmsEntity(
            address = "18005550100", contactName = null, body = body, receivedAt = 2_030_000L
        ))
        AttentionCandidateRecorder.recordSms(
            dao, SmsEntity(id = smsId, address = "18005550100", contactName = null,
                body = body, receivedAt = 2_030_000L)
        )

        val candidates = dao.messageAttentionCandidatesBetween(
            0L, 3_000_000L, AttentionItemEntity.SOURCE_SMS, AttentionItemEntity.SOURCE_NOTIFICATION
        )
        assertEquals(1, candidates.size)
        assertEquals(AttentionItemEntity.SOURCE_NOTIFICATION, candidates.single().sourceType)
    }

    @Test fun differentMessagesOrMessagesOutsideDeliveryWindowAreNotMerged() = runBlocking {
        val firstBody = "Your electricity bill due date is 28 December 2026."
        val firstId = dao.insertSms(SmsEntity(
            address = "1800123456", contactName = null, body = firstBody, receivedAt = 1_000_000L
        ))
        AttentionCandidateRecorder.recordSms(dao, SmsEntity(
            id = firstId, address = "1800123456", contactName = null,
            body = firstBody, receivedAt = 1_000_000L
        ))

        val differentBody = "Your electricity bill due date is 30 December 2026."
        val differentId = dao.insertNotification(NotificationEntity(
            packageName = "com.example.messages", appName = "Messages",
            title = "Utility", body = differentBody, receivedAt = 1_030_000L
        ))
        AttentionCandidateRecorder.recordNotification(dao, NotificationEntity(
            id = differentId, packageName = "com.example.messages", appName = "Messages",
            title = "Utility", body = differentBody, receivedAt = 1_030_000L
        ))

        val sameBodyLaterId = dao.insertNotification(NotificationEntity(
            packageName = "com.example.messages", appName = "Messages",
            title = "Utility", body = firstBody, receivedAt = 1_400_000L
        ))
        AttentionCandidateRecorder.recordNotification(dao, NotificationEntity(
            id = sameBodyLaterId, packageName = "com.example.messages", appName = "Messages",
            title = "Utility", body = firstBody, receivedAt = 1_400_000L
        ))

        val candidates = dao.messageAttentionCandidatesBetween(
            0L, 2_000_000L, AttentionItemEntity.SOURCE_SMS, AttentionItemEntity.SOURCE_NOTIFICATION
        )
        assertEquals(3, candidates.size)
    }

    @Test fun missedKnownCallIsInsertedDirectlyAsApproved() = runBlocking {
        val call = com.pocketmind.data.CallEntity(
            id = 77L, number = "123456789", contactName = "Alex",
            date = System.currentTimeMillis(), durationSeconds = 0L,
            callType = android.provider.CallLog.Calls.MISSED_TYPE
        )
        AttentionCandidateRecorder.recordMissedCall(dao, call)
        val item = dao.findAttentionItem(AttentionItemEntity.SOURCE_CALL, 77L)
        assertNotNull(item)
        assertEquals(AttentionItemEntity.STATUS_APPROVED, item!!.status)
    }

    @Test fun clearAllDismissesOnlyPendingSmsAndNotificationCandidates() = runBlocking {
        val now = System.currentTimeMillis()
        val smsId = dao.insertAttentionItem(AttentionItemEntity(
            sourceType = AttentionItemEntity.SOURCE_SMS, sourceId = 101L,
            category = AttentionItemEntity.CATEGORY_ACTION, title = "SMS task",
            preview = "Please reply", sourceLabel = "Asha", matchedTerms = "please reply",
            detectedAt = now
        ))
        val notificationId = dao.insertAttentionItem(AttentionItemEntity(
            sourceType = AttentionItemEntity.SOURCE_NOTIFICATION, sourceId = 202L,
            category = AttentionItemEntity.CATEGORY_BILL, title = "Bill due",
            preview = "Payment due", sourceLabel = "Utility", matchedTerms = "payment due",
            detectedAt = now
        ))
        val callId = dao.insertAttentionItem(AttentionItemEntity(
            sourceType = AttentionItemEntity.SOURCE_CALL, sourceId = 303L,
            category = AttentionItemEntity.CATEGORY_CALLBACK, title = "Missed call",
            preview = "Call back", sourceLabel = "Alex", matchedTerms = "missed call",
            detectedAt = now
        ))
        val approvedSmsId = dao.insertAttentionItem(AttentionItemEntity(
            sourceType = AttentionItemEntity.SOURCE_SMS, sourceId = 404L,
            category = AttentionItemEntity.CATEGORY_ACTION, title = "Already approved",
            preview = "Please reply", sourceLabel = "Asha", matchedTerms = "please reply",
            detectedAt = now, status = AttentionItemEntity.STATUS_APPROVED
        ))

        assertEquals(2, dao.observePendingMessageAttentionCount().first())
        assertEquals(2, dao.dismissAllPendingMessageAttention(updatedAt = now + 1L))
        assertEquals(0, dao.observePendingMessageAttentionCount().first())
        assertEquals(AttentionItemEntity.STATUS_DISMISSED,
            dao.findAttentionItem(AttentionItemEntity.SOURCE_SMS, 101L)!!.status)
        assertEquals(AttentionItemEntity.STATUS_DISMISSED,
            dao.findAttentionItem(AttentionItemEntity.SOURCE_NOTIFICATION, 202L)!!.status)
        assertEquals(AttentionItemEntity.STATUS_REVIEW,
            dao.findAttentionItem(AttentionItemEntity.SOURCE_CALL, 303L)!!.status)
        assertEquals(AttentionItemEntity.STATUS_APPROVED,
            dao.findAttentionItem(AttentionItemEntity.SOURCE_SMS, 404L)!!.status)
        assertTrue(smsId > 0L && notificationId > 0L && callId > 0L && approvedSmsId > 0L)
    }

    @Test fun onDeckIncludesPendingCallsSmsAndNotificationsOnly() = runBlocking {
        val now = System.currentTimeMillis()
        val items = listOf(
            AttentionItemEntity(
                sourceType = AttentionItemEntity.SOURCE_CALL, sourceId = 501L,
                category = AttentionItemEntity.CATEGORY_CALLBACK, title = "Missed call from Alex",
                preview = "Missed call", sourceLabel = "Alex", matchedTerms = "missed call",
                detectedAt = now, status = AttentionItemEntity.STATUS_APPROVED
            ),
            AttentionItemEntity(
                sourceType = AttentionItemEntity.SOURCE_SMS, sourceId = 502L,
                category = AttentionItemEntity.CATEGORY_ACTION, title = "Please reply",
                preview = "Please reply today", sourceLabel = "Asha", matchedTerms = "please reply",
                detectedAt = now - 1L, status = AttentionItemEntity.STATUS_APPROVED
            ),
            AttentionItemEntity(
                sourceType = AttentionItemEntity.SOURCE_NOTIFICATION, sourceId = 503L,
                category = AttentionItemEntity.CATEGORY_BILL, title = "Electricity bill due",
                preview = "Payment due tomorrow", sourceLabel = "Utility", matchedTerms = "payment due",
                detectedAt = now - 2L, status = AttentionItemEntity.STATUS_APPROVED
            ),
            AttentionItemEntity(
                sourceType = AttentionItemEntity.SOURCE_CALL, sourceId = 504L,
                category = AttentionItemEntity.CATEGORY_CALLBACK, title = "Dismissed call",
                preview = "Old call", sourceLabel = "Unknown", matchedTerms = "missed call",
                detectedAt = now, status = AttentionItemEntity.STATUS_DISMISSED
            ),
            AttentionItemEntity(
                sourceType = AttentionItemEntity.SOURCE_SMS, sourceId = 505L,
                category = AttentionItemEntity.CATEGORY_ACTION, title = "Completed SMS",
                preview = "Done", sourceLabel = "Asha", matchedTerms = "reply",
                detectedAt = now, status = AttentionItemEntity.STATUS_COMPLETED
            ),
            AttentionItemEntity(
                sourceType = AttentionItemEntity.SOURCE_NOTIFICATION, sourceId = 506L,
                category = AttentionItemEntity.CATEGORY_CONTACT_MESSAGE, title = "Legacy contact",
                preview = "Hello", sourceLabel = "Asha", matchedTerms = "contact",
                detectedAt = now, status = AttentionItemEntity.STATUS_REVIEW
            ),
            AttentionItemEntity(
                sourceType = AttentionItemEntity.SOURCE_SMS, sourceId = 507L,
                category = AttentionItemEntity.CATEGORY_ACTION, title = "Unreviewed SMS",
                preview = "Please call me", sourceLabel = "Asha", matchedTerms = "call me",
                detectedAt = now, status = AttentionItemEntity.STATUS_REVIEW
            ,
            AttentionItemEntity(
                sourceType = AttentionItemEntity.SOURCE_NOTIFICATION, sourceId = 508L,
                category = AttentionItemEntity.CATEGORY_ACTION, title = "Unreviewed notification",
                preview = "Please respond", sourceLabel = "Mail", matchedTerms = "respond",
                detectedAt = now, status = AttentionItemEntity.STATUS_REVIEW
            )
        )
        items.forEach { assertTrue(dao.insertAttentionItem(it) > 0L) }

        val deck = dao.pendingOnDeckAttentionItems()
        assertEquals(3, deck.size)
        assertTrue(deck.any { it.sourceType == AttentionItemEntity.SOURCE_CALL && it.sourceId == 501L })
        assertTrue(deck.any { it.sourceType == AttentionItemEntity.SOURCE_SMS && it.sourceId == 502L })
        assertTrue(deck.any { it.sourceType == AttentionItemEntity.SOURCE_NOTIFICATION && it.sourceId == 503L })
        assertFalse(deck.any { it.sourceId == 504L || it.sourceId == 505L || it.sourceId == 506L || it.sourceId == 507L })
    }

    @Test fun attentionSourceReferenceIsUniqueAndObservable() = runBlocking {
        val sourceId = dao.insertNotification(NotificationEntity(
            packageName = "com.example.utility", appName = "Utility", title = "Bill due",
            body = "Your payment due date is tomorrow", receivedAt = 1000L
        ))
        val item = AttentionItemEntity(
            sourceType = AttentionItemEntity.SOURCE_NOTIFICATION,
            sourceId = sourceId,
            category = AttentionItemEntity.CATEGORY_BILL,
            title = "Possible bill",
            preview = "Your payment is due",
            sourceLabel = "Utility",
            matchedTerms = "payment due",
            detectedAt = 1000L
        )
        assertTrue(dao.insertAttentionItem(item) > 0)
        assertEquals(-1L, dao.insertAttentionItem(item))
        assertEquals(sourceId, dao.findAttentionItem(AttentionItemEntity.SOURCE_NOTIFICATION, sourceId)!!.sourceId)
    }

    @Test fun repeatedNotificationFromSameAppWithinThreeMinutesIsRecognizedAsDuplicate() = runBlocking {
        val notification = NotificationEntity(
            packageName = "com.example.mail", appName = "Mail",
            title = "Payment received", body = "Your payment was received",
            receivedAt = 1_000_000L
        )
        dao.insertNotification(notification)

        assertTrue(dao.hasRecentNotification(
            "com.example.mail", "payment received", "Your payment was received",
            820_000L, 1_180_000L
        ))
        assertFalse(dao.hasRecentNotification(
            "com.example.other", "Payment received", "Your payment was received",
            820_000L, 1_180_000L
        ))
        assertFalse(dao.hasRecentNotification(
            "com.example.mail", "Payment received", "Different message",
            820_000L, 1_180_000L
        ))
        assertFalse(dao.hasRecentNotification(
            "com.example.mail", "Payment received", "Your payment was received",
            1_180_001L, 1_360_000L
        ))
    }
}
