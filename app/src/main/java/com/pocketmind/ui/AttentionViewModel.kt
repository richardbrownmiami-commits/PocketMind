package com.pocketmind.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocketmind.ReminderAlarmScheduler
import com.pocketmind.data.AttentionItemEntity
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AttentionViewModel(application: Application) : AndroidViewModel(application) {
    private val dao = PocketMindDatabase.get(application).dao()
    private val _items = MutableStateFlow<List<AttentionItemEntity>>(emptyList())
    val items = _items.asStateFlow()

    init {
        viewModelScope.launch { dao.observeAllAttentionItems().collect { _items.value = it } }
        reconcileScheduledItems()
    }

    fun reconcileScheduledItems(now: Long = System.currentTimeMillis()) {
        viewModelScope.launch {
            val cutoff = now - TWO_HOURS
            dao.overdueReminders(cutoff).forEach { reminder ->
                dao.insertAttentionItem(
                    AttentionItemEntity(
                        sourceType = AttentionItemEntity.SOURCE_REMINDER,
                        sourceId = reminder.id,
                        category = AttentionItemEntity.CATEGORY_SCHEDULED_FOLLOW_UP,
                        title = reminder.title,
                        preview = "Reminder was scheduled for " + reminder.triggerAt,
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
                        preview = "Alarm was scheduled for " + alarm.triggerAt,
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

    fun approve(item: AttentionItemEntity) = update(item, AttentionItemEntity.STATUS_APPROVED)
    fun dismiss(item: AttentionItemEntity) = update(item, AttentionItemEntity.STATUS_DISMISSED)

    fun complete(item: AttentionItemEntity) {
        viewModelScope.launch {
            when (item.sourceType) {
                AttentionItemEntity.SOURCE_REMINDER -> dao.completeReminder(item.sourceId)
            }
            dao.updateAttentionStatus(item.id, AttentionItemEntity.STATUS_COMPLETED, item.userNote)
        }
    }

    fun later(item: AttentionItemEntity) {
        viewModelScope.launch { dao.deferAttentionItem(item.id, System.currentTimeMillis() + ONE_HOUR) }
    }

    fun reschedule(item: AttentionItemEntity, triggerAt: Long) {
        viewModelScope.launch {
            if (triggerAt <= System.currentTimeMillis()) return@launch
            when (item.sourceType) {
                AttentionItemEntity.SOURCE_REMINDER -> {
                    dao.rescheduleReminder(item.sourceId, triggerAt)
                    ReminderAlarmScheduler.cancel(getApplication(), ReminderAlarmScheduler.KIND_REMINDER, item.sourceId)
                    ReminderAlarmScheduler.schedule(
                        getApplication(), ReminderAlarmScheduler.KIND_REMINDER, item.sourceId, triggerAt,
                        listOf(item.title, item.sourceNotes).filter(String::isNotBlank).joinToString(" — ")
                    )
                }
                AttentionItemEntity.SOURCE_ALARM -> {
                    dao.rescheduleAlarm(item.sourceId, triggerAt)
                    ReminderAlarmScheduler.cancel(getApplication(), ReminderAlarmScheduler.KIND_ALARM, item.sourceId)
                    ReminderAlarmScheduler.schedule(
                        getApplication(), ReminderAlarmScheduler.KIND_ALARM, item.sourceId, triggerAt,
                        listOf(item.title, item.sourceNotes).filter(String::isNotBlank).joinToString(" — ")
                    )
                    ReminderAlarmScheduler.dismissClockAlarm(getApplication(), item.sourceId)
                    ReminderAlarmScheduler.launchClockIntent(
                        getApplication(), item.sourceId, triggerAt, item.title, false
                    )
                }
            }
            dao.updateAttentionSchedule(item.id, triggerAt)
        }
    }

    private fun update(item: AttentionItemEntity, status: String) {
        viewModelScope.launch {
            dao.updateAttentionStatus(item.id, status, item.userNote, System.currentTimeMillis())
        }
    }

    companion object {
        private const val TWO_HOURS = 2L * 60L * 60L * 1000L
        private const val ONE_HOUR = 60L * 60L * 1000L
    }
}
