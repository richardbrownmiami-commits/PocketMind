package com.pocketmind.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.AndroidViewModel
import com.pocketmind.data.CallEntity
import com.pocketmind.data.NotificationEntity
import com.pocketmind.data.SmsEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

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
    private val _state = MutableStateFlow(InboxUiState())
    val state = _state.asStateFlow()

    init { refreshStatus() }

    fun refreshStatus() {
        val app = getApplication<Application>()
        val power = app.getSystemService(PowerManager::class.java)
        _state.value = _state.value.copy(
            readSms = app.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED,
            receiveSms = app.checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED,
            readCalls = app.checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED,
            readContacts = app.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED,
            notificationAccess = NotificationManagerCompat.getEnabledListenerPackages(app).contains(app.packageName),
            batteryAllowed = power?.isIgnoringBatteryOptimizations(app.packageName) == true
        )
    }

    fun importNow() { refreshStatus() }
}
