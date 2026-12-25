package com.pocketmind.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocketmind.ReminderAlarmScheduler
import com.pocketmind.TaskPromptScheduler
import com.pocketmind.data.AttentionItemEntity
import com.pocketmind.data.AttentionTaskEntity
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AttentionViewModel(application: Application) : AndroidViewModel(application) {
    private val dao = PocketMindDatabase.get(application).dao()
    private val _items = MutableStateFlow<List<AttentionItemEntity>>(emptyList())
    val items = _items.asStateFlow()
    private val _tasks = MutableStateFlow<List<AttentionTaskEntity>>(emptyList())
    val tasks = _tasks.asStateFlow()

    init {
        viewModelScope.launch { dao.observeAllAttentionItems().collect { _items.value = it } }
        viewModelScope.launch { dao.observeAttentionTasks().collect { _tasks.value = it } }
        reconcileScheduledItems()
    }

    fun reconcileScheduledItems(now: Long = System.currentTimeMillis()) {
        viewModelScope.launch {
            com.pocketmind.attention.ScheduledAttentionReconciler.reconcile(dao, now)
        }
    }

    fun setTaskCompleted(task: AttentionTaskEntity, completed: Boolean) {
        viewModelScope.launch {
            dao.setAttentionTaskCompleted(
                task.id, completed,
                if (completed) System.currentTimeMillis() else null
            )
            if (completed) TaskPromptScheduler.cancelTask(getApplication(), task.id)
            else TaskPromptScheduler.scheduleNext(getApplication())
        }
    }

    fun clearAllPendingMessageCandidates() {
        viewModelScope.launch {
            dao.dismissAllPendingMessageAttention()
        }
    }

    fun loadCallNumber(item: AttentionItemEntity, onLoaded: (String?) -> Unit) {
        if (item.sourceType != AttentionItemEntity.SOURCE_CALL) {
            onLoaded(null)
            return
        }
        viewModelScope.launch {
            onLoaded(dao.callById(item.sourceId)?.number?.takeIf(String::isNotBlank))
        }
    }

    fun approve(item: AttentionItemEntity) = update(item, AttentionItemEntity.STATUS_APPROVED)
    fun dismiss(item: AttentionItemEntity) = update(item, AttentionItemEntity.STATUS_DISMISSED)

    fun complete(item: AttentionItemEntity) {
        viewModelScope.launch {
            when (item.sourceType) {
                AttentionItemEntity.SOURCE_REMINDER -> {
                    dao.completeReminder(item.sourceId)
                    ReminderAlarmScheduler.cancel(getApplication(), ReminderAlarmScheduler.KIND_REMINDER, item.sourceId)
                }
                AttentionItemEntity.SOURCE_ALARM -> {
                    dao.setAlarmEnabled(item.sourceId, false)
                    ReminderAlarmScheduler.cancel(getApplication(), ReminderAlarmScheduler.KIND_ALARM, item.sourceId)
                    ReminderAlarmScheduler.dismissClockAlarm(getApplication(), item.sourceId)
                }
            }
            dao.updateAttentionStatus(item.id, AttentionItemEntity.STATUS_COMPLETED, item.userNote)
        }
    }

    fun saveNote(item: AttentionItemEntity, note: String) {
        viewModelScope.launch { dao.updateAttentionNote(item.id, note.trim()) }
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
        private const val ONE_HOUR = 60L * 60L * 1000L
    }
}
