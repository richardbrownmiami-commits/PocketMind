package com.pocketmind.attention

import com.pocketmind.data.AttentionItemEntity
import com.pocketmind.data.PocketMindDao

/** Idempotently mirrors overdue scheduled items into Attention without completing the source task. */
object ScheduledAttentionReconciler {
    private const val TWO_HOURS_MILLIS = 2L * 60L * 60L * 1000L

    suspend fun reconcile(dao: PocketMindDao, now: Long = System.currentTimeMillis()) {
        val cutoff = now - TWO_HOURS_MILLIS
        dao.overdueReminders(cutoff).forEach { reminder ->
            dao.insertAttentionItem(
                AttentionItemEntity(
                    sourceType = AttentionItemEntity.SOURCE_REMINDER,
                    sourceId = reminder.id,
                    category = AttentionItemEntity.CATEGORY_SCHEDULED_FOLLOW_UP,
                    title = reminder.title,
                    preview = "Reminder scheduled for " + reminder.triggerAt,
                    sourceLabel = "Reminder",
                    matchedTerms = "overdue reminder",
                    detectedAt = reminder.triggerAt,
                    proposedDueAt = reminder.triggerAt,
                    sourceNotes = reminder.notes
                )
            )
        }
        dao.overdueAlarms(cutoff).forEach { alarm ->
            dao.insertAttentionItem(
                AttentionItemEntity(
                    sourceType = AttentionItemEntity.SOURCE_ALARM,
                    sourceId = alarm.id,
                    category = AttentionItemEntity.CATEGORY_SCHEDULED_FOLLOW_UP,
                    title = alarm.label,
                    preview = "Alarm scheduled for " + alarm.triggerAt,
                    sourceLabel = "Alarm",
                    matchedTerms = "overdue alarm",
                    detectedAt = alarm.triggerAt,
                    proposedDueAt = alarm.triggerAt,
                    sourceNotes = alarm.notes
                )
            )
        }
    }
}
