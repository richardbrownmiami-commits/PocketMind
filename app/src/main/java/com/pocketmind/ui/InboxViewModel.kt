package com.pocketmind.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocketmind.DataSync
import com.pocketmind.SyncResult
import com.pocketmind.data.CallEntity
import com.pocketmind.data.NotificationEntity
import com.pocketmind.data.PocketMindDatabase
import com.pocketmind.data.SmsEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class InboxUiState(
    val notifications: List<NotificationEntity> = emptyList(),
    val messages: List<SmsEntity> = emptyList(),
    val calls: List<CallEntity> = emptyList(),
    val notificationCount: Int = 0,
    val smsCount: Int = 0,
    val callCount: Int = 0,
    val lastSync: SyncResult? = null,
    val lastSyncAt: Long = 0L,
    val readSms: Boolean = false,
    val receiveSms: Boolean = false,
    val readCalls: Boolean = false,
    val readContacts: Boolean = false,
    val notificationAccess: Boolean = false,
    val batteryAllowed: Boolean = false,
    val syncing: Boolean = false
)

class InboxViewModel(application: Application) : AndroidViewModel(application) {
    private val dao = PocketMindDatabase.get(application).dao()
    private val sync = DataSync(application, dao)
    private val _state = MutableStateFlow(InboxUiState())
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch { dao.observeInboxNotifications().collect { _state.value = _state.value.copy(notifications = it) } }
        viewModelScope.launch { dao.observeInboxSms().collect { _state.value = _state.value.copy(messages = it) } }
        viewModelScope.launch { dao.observeInboxCalls().collect { _state.value = _state.value.copy(calls = it) } }
        viewModelScope.launch { dao.observeNotificationCount().collect { _state.value = _state.value.copy(notificationCount = it) } }
        viewModelScope.launch { dao.observeSmsCount().collect { _state.value = _state.value.copy(smsCount = it) } }
        viewModelScope.launch { dao.observeCallCount().collect { _state.value = _state.value.copy(callCount = it) } }
        refreshStatus()
    }

    fun refreshStatus() {
        val app = getApplication<Application>()
        val power = app.getSystemService(PowerManager::class.java)
        _state.value = _state.value.copy(
            lastSync = sync.lastResult(), lastSyncAt = sync.lastSyncAt(),
            readSms = app.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED,
            receiveSms = app.checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED,
            readCalls = app.checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED,
            readContacts = app.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED,
            notificationAccess = NotificationManagerCompat.getEnabledListenerPackages(app).contains(app.packageName),
            batteryAllowed = power?.isIgnoringBatteryOptimizations(app.packageName) == true
        )
    }

    fun importNow() {
        if (_state.value.syncing) return
        viewModelScope.launch {
            _state.value = _state.value.copy(syncing = true)
            try {
                sync.sync("inbox_manual_import", force = true)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                // The last sync result remains available for the Inbox diagnostics card.
            }
            refreshStatus()
            _state.value = _state.value.copy(syncing = false)
        }
    }
}
