package com.pocketmind

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.attention.AttentionClassifier
import com.pocketmind.data.AttentionItemEntity
import com.pocketmind.data.NotificationEntity
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.runBlocking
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

    @Test fun savedContactMessageIsCapturedForReview() {
        val detected = AttentionClassifier.detect(
            "", "Hi, please call me when free.", 1_000L,
            senderName = "Asha", fromSavedContact = true
        )
        assertNotNull(detected)
        assertEquals(AttentionItemEntity.CATEGORY_CONTACT_MESSAGE, detected!!.category)
        assertTrue(detected.title.contains("Asha"))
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
}
