package com.pocketmind.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A local attention candidate linked to an existing source row. */
@Entity(
    tableName = "attention_items",
    indices = [
        Index(value = ["sourceType", "sourceId"], unique = true),
        Index(value = ["status", "detectedAt"]),
        Index(value = ["category", "detectedAt"])
    ]
)
data class AttentionItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceType: String,
    val sourceId: Long,
    val category: String,
    val title: String,
    val preview: String,
    val sourceLabel: String,
    val matchedTerms: String,
    val detectedAt: Long,
    val proposedDueAt: Long? = null,
    val senderName: String? = null,
    val extractedAmount: String? = null,
    val paymentUrl: String? = null,
    val sourceNotes: String = "",
    val followUpAt: Long? = null,
    val status: String = STATUS_REVIEW,
    val userNote: String = "",
    val updatedAt: Long = System.currentTimeMillis()
) {
    companion object {
        const val SOURCE_SMS = "SMS"
        const val SOURCE_NOTIFICATION = "NOTIFICATION"
        const val SOURCE_CALL = "CALL"
        const val SOURCE_REMINDER = "REMINDER"
        const val SOURCE_ALARM = "ALARM"
        const val CATEGORY_BILL = "BILL_OR_SERVICE"
        const val CATEGORY_ACTION = "ACTION_REQUIRED"
        const val CATEGORY_CALLBACK = "CALL_BACK"
        const val CATEGORY_CONTACT_MESSAGE = "CONTACT_MESSAGE"
        const val CATEGORY_SCHEDULED_FOLLOW_UP = "SCHEDULED_FOLLOW_UP"
        const val STATUS_REVIEW = "REVIEW"
        const val STATUS_APPROVED = "APPROVED"
        const val STATUS_DISMISSED = "DISMISSED"
        const val STATUS_COMPLETED = "COMPLETED"
    }
}
