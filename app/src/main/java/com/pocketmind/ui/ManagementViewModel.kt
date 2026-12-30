package com.pocketmind.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocketmind.ReminderAlarmScheduler
import com.pocketmind.UniversalScheduleInfo
import com.pocketmind.UniversalScheduleManager
import com.pocketmind.data.AlarmEntity
import com.pocketmind.data.MemoryEntity
import com.pocketmind.data.PocketMindDatabase
import com.pocketmind.data.ReminderEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class ManagementUiState(
    val reminders: List<ReminderEntity> = emptyList(),
    val alarms: List<AlarmEntity> = emptyList(),
    val memories: List<MemoryEntity> = emptyList(),
    val smartSchedules: List<UniversalScheduleInfo> = emptyList(),
    val status: String = "Your saved items stay on this device."
)

class ManagementViewModel(application: Application) : AndroidViewModel(application) {
    private val dao = PocketMindDatabase.get(application).dao()
    private val _state = MutableStateFlow(ManagementUiState())
    val state = _state.asStateFlow()

    init {
        refreshSmartSchedules()
        viewModelScope.launch {
            combine(dao.observeReminders(), dao.observeAlarms(), dao.observeMemories()) { reminders, alarms, memories ->
                ManagementUiState(reminders = reminders, alarms = alarms, memories = memories, smartSchedules = UniversalScheduleManager.list(getApplication()), status = _state.value.status)
            }.collect { _state.value = it }
        }
    }


    fun refreshSmartSchedules() {
        _state.value = _state.value.copy(smartSchedules = UniversalScheduleManager.list(getApplication()))
    }

    fun setSmartScheduleEnabled(item: UniversalScheduleInfo, enabled: Boolean) {
        runCatching { UniversalScheduleManager.setEnabled(getApplication(), item.id, enabled) }
            .onSuccess {
                refreshSmartSchedules()
                setStatus(if (enabled) "Schedule resumed." else "Schedule paused.")
            }
            .onFailure { setStatus("Could not update schedule: " + (it.message ?: "unknown error")) }
    }

    fun deleteSmartSchedule(item: UniversalScheduleInfo) {
        runCatching { UniversalScheduleManager.delete(getApplication(), item.id) }
            .onSuccess {
                refreshSmartSchedules()
                setStatus("Schedule deleted.")
            }
            .onFailure { setStatus("Could not delete schedule: " + (it.message ?: "unknown error")) }
    }

    fun setReminderCompleted(item: ReminderEntity, completed: Boolean) {
        viewModelScope.launch {
            runCatching {
                dao.setReminderCompleted(item.id, completed)
                if (completed) ReminderAlarmScheduler.cancel(getApplication(), ReminderAlarmScheduler.KIND_REMINDER, item.id)
                else if (item.triggerAt > System.currentTimeMillis()) {
                    ReminderAlarmScheduler.schedule(getApplication(), ReminderAlarmScheduler.KIND_REMINDER, item.id, item.triggerAt, item.title)
                }
            }.onSuccess { setStatus(if (completed) "Reminder completed." else "Reminder reactivated.") }
                .onFailure { setStatus("Could not update reminder: " + (it.message ?: "unknown error")) }
        }
    }

    fun deleteReminder(item: ReminderEntity) {
        viewModelScope.launch {
            runCatching {
                ReminderAlarmScheduler.cancel(getApplication(), ReminderAlarmScheduler.KIND_REMINDER, item.id)
                dao.deleteReminder(item.id)
            }.onSuccess { setStatus("Reminder deleted.") }
                .onFailure { setStatus("Could not delete reminder: " + (it.message ?: "unknown error")) }
        }
    }

    fun setAlarmEnabled(item: AlarmEntity, enabled: Boolean) {
        viewModelScope.launch {
            runCatching {
                dao.setAlarmEnabled(item.id, enabled)
                val kind = if (item.isTimer) ReminderAlarmScheduler.KIND_TIMER else ReminderAlarmScheduler.KIND_ALARM
                if (enabled && item.triggerAt > System.currentTimeMillis()) {
                    ReminderAlarmScheduler.schedule(getApplication(), kind, item.id, item.triggerAt, item.label)
                    if (!item.isTimer) {
                        ReminderAlarmScheduler.launchClockIntent(getApplication(), item.id, item.triggerAt, item.label, false)
                    }
                } else {
                    ReminderAlarmScheduler.cancel(getApplication(), kind, item.id)
                    if (!item.isTimer) ReminderAlarmScheduler.dismissClockAlarm(getApplication(), item.id)
                }
            }.onSuccess { setStatus(if (enabled) "Alarm enabled." else "Alarm disabled.") }
                .onFailure { setStatus("Could not update alarm: " + (it.message ?: "unknown error")) }
        }
    }

    fun deleteAlarm(item: AlarmEntity) {
        viewModelScope.launch {
            runCatching {
                val kind = if (item.isTimer) ReminderAlarmScheduler.KIND_TIMER else ReminderAlarmScheduler.KIND_ALARM
                ReminderAlarmScheduler.cancel(getApplication(), kind, item.id)
                if (!item.isTimer) ReminderAlarmScheduler.dismissClockAlarm(getApplication(), item.id)
                dao.deleteAlarm(item.id)
            }.onSuccess { setStatus("Alarm deleted.") }
                .onFailure { setStatus("Could not delete alarm: " + (it.message ?: "unknown error")) }
        }
    }

    fun deleteMemory(item: MemoryEntity) {
        viewModelScope.launch {
            runCatching { dao.deleteMemoryById(item.id) }
                .onSuccess { setStatus("Saved memory deleted.") }
                .onFailure { setStatus("Could not delete memory: " + (it.message ?: "unknown error")) }
        }
    }

    fun clearMemories() {
        viewModelScope.launch {
            runCatching { dao.clearMemories() }
                .onSuccess { setStatus("All saved memories deleted.") }
                .onFailure { setStatus("Could not clear memories: " + (it.message ?: "unknown error")) }
        }
    }

    private fun setStatus(message: String) {
        _state.value = _state.value.copy(status = message)
    }
}
