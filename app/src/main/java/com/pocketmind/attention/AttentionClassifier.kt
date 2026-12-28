package com.pocketmind.attention

import com.pocketmind.data.AttentionItemEntity
import java.util.Locale

data class AttentionDetection(
    val category: String,
    val title: String,
    val matchedTerms: List<String>,
    val dueAt: Long? = null,
    val amount: String? = null,
    val paymentUrl: String? = null
)

/** Conservative local detection. Every result is a review candidate, never an approved task. */
object AttentionClassifier {
    private val billTerms = listOf(
        "bill due", "payment due", "due date", "amount due", "pay by", "last date to pay",
        "recharge due", "recharge expires", "bill generated", "invoice due",
        "electricity bill", "water bill", "gas bill", "broadband bill", "internet bill",
        "wifi bill", "mobile bill", "insurance premium", "loan emi", "emi due",
        "subscription renewal", "renewal due"
    )
    private val actionTerms = listOf(
        "action required", "please respond", "document required", "verification required",
        "account will be suspended", "service will be disconnected", "payment failed",
        "renew immediately", "renewal required", "please call", "call me", "call back",
        "please reply", "reply by", "respond by", "please submit", "please complete", "must submit", "must complete", "you need to", "needs your response", "action needed", "task required",
        "deadline", "due today", "due tomorrow", "submit by", "upload by",
        "complete by", "confirm by", "follow up", "follow-up", "do not forget",
        "urgent", "emergency"
    )
    private val promotionalTerms = listOf(
        "limited time offer", "exclusive offer", "shop now", "buy now", "cashback",
        "discount", "coupon", "promo code", "sale ends", "unsubscribe", "win a"
    )

    fun detect(
        title: String,
        body: String,
        receivedAt: Long = System.currentTimeMillis(),
        senderName: String? = null,
        fromSavedContact: Boolean = false
    ): AttentionDetection? {
        val text = (title + " " + body).lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ").trim()
        if (text.isBlank()) return null
        val promotional = promotionalTerms.filter(text::contains)
        val bills = billTerms.filter(text::contains)
        val actions = actionTerms.filter(text::contains)
        val strongAction = actions.any {
            it == "account will be suspended" || it == "service will be disconnected" ||
                it == "payment failed"
        }
        val paymentDetails = if (bills.isNotEmpty() || actions.isNotEmpty())
            PaymentMessageExtractor.extract(title + " " + body, receivedAt) else PaymentMessageDetails()
        // Sender identity alone is never an attention signal.
        if (promotional.isNotEmpty() && !strongAction) return null
        return when {
            bills.isNotEmpty() -> AttentionDetection(
                AttentionItemEntity.CATEGORY_BILL, "Possible bill or service follow-up", bills,
                paymentDetails.dueAt, paymentDetails.amount.takeIf(String::isNotBlank),
                paymentDetails.paymentUrl.takeIf(String::isNotBlank)
            )
            actions.isNotEmpty() -> AttentionDetection(
                AttentionItemEntity.CATEGORY_ACTION, "Possible action required", actions,
                paymentDetails.dueAt, paymentDetails.amount.takeIf(String::isNotBlank),
                paymentDetails.paymentUrl.takeIf(String::isNotBlank)
            )
            else -> null
        }
    }

    fun detectMissedKnownCall(contactName: String?, callType: Int): AttentionDetection? {
        if (callType != android.provider.CallLog.Calls.MISSED_TYPE ||
            contactName.isNullOrBlank() || contactName.equals("Unknown caller", true)) return null
        return AttentionDetection(
            AttentionItemEntity.CATEGORY_CALLBACK,
            "Did you return ${contactName.trim()}'s call?",
            listOf("missed call", "known contact")
        )
    }
}
