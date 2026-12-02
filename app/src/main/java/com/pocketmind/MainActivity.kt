package com.pocketmind

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val inboxItems = remember { mutableStateListOf<String>() }
            val toolLogItems = remember { mutableStateListOf<String>() }
            var inboxSummary by remember { mutableStateOf("Inbox has not been loaded yet.") }
            var inboxLoaded by remember { mutableStateOf(false) }
            var logsLoaded by remember { mutableStateOf(false) }
            MaterialTheme { PocketMindScreen(
            inboxSummary = inboxSummary,
            inboxItems = inboxItems,
            toolLogItems = toolLogItems,
            onRefreshInbox = {
                lifecycleScope.launch {
                    val dao = PocketMindDatabase.get(applicationContext).dao()
                    inboxSummary = "Notifications: ${dao.countNotifications()} (unread ${dao.countUnreadNotifications()}) · SMS: ${dao.countSms()} · Calls: ${dao.countCalls()}"
                    inboxItems.clear()
                    inboxItems.addAll(
                        dao.recentNotifications(5).map { "Notification · ${it.appName}: ${CaptureSanitizer.safeText(it.title, 90)}" } +
                        dao.recentSms(5).map { "SMS · ${CaptureSanitizer.safeText(it.contactName ?: it.address, 60)}: ${CaptureSanitizer.safeText(it.body, 120)}" } +
                        dao.recentCalls(5).map { "Call · ${CaptureSanitizer.safeText(it.contactName ?: it.number, 60)} · ${it.durationSeconds}s" }
                    )
                    inboxLoaded = true
                }
            },
            onRefreshToolLog = {
                lifecycleScope.launch {
                    val dao = PocketMindDatabase.get(applicationContext).dao()
                    toolLogItems.clear()
                    toolLogItems.addAll(dao.recentToolLog(10).map {
                        "${if (it.succeeded) "✓" else "✕"} ${it.toolName} · ${PrivacyRedactor.redact(it.resultSummary).take(100)}"
                    })
                    logsLoaded = true
                }
            },
            inboxLoaded = inboxLoaded,
            logsLoaded = logsLoaded,
            onRequestPermissions = {
                permissionLauncher.launch(arrayOf(
                    Manifest.permission.RECEIVE_SMS,
                    Manifest.permission.READ_SMS,
                    Manifest.permission.READ_CALL_LOG
                ))
            },
            onNotificationAccess = {
                runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            },
            onImport = { importDeviceData() },
            onStartService = {
                ContextCompat.startForegroundService(
                    this, Intent(this, PocketMindForegroundService::class.java)
                        .setAction(PocketMindForegroundService.ACTION_START)
                )
            },
            onStopService = {
                startService(Intent(this, PocketMindForegroundService::class.java)
                    .setAction(PocketMindForegroundService.ACTION_STOP))
            }
        ) }
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    private fun importDeviceData() {
        lifecycleScope.launch {
            val dao = PocketMindDatabase.get(applicationContext).dao()
            val sms = if (checkSelfPermission(Manifest.permission.READ_SMS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                DeviceDataImporter.importRecentSms(this@MainActivity, dao)
            } else 0
            val calls = if (checkSelfPermission(Manifest.permission.READ_CALL_LOG) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                DeviceDataImporter.importRecentCalls(this@MainActivity, dao)
            } else 0
            android.widget.Toast.makeText(this@MainActivity, "Imported " + sms + " SMS and " + calls + " calls", android.widget.Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
private fun PocketMindScreen(
    inboxSummary: String,
    inboxItems: List<String>,
    toolLogItems: List<String>,
    inboxLoaded: Boolean,
    logsLoaded: Boolean,
    onRefreshInbox: () -> Unit,
    onRefreshToolLog: () -> Unit,
    onRequestPermissions: () -> Unit,
    onNotificationAccess: () -> Unit,
    onImport: () -> Unit,
    onStartService: () -> Unit,
    onStopService: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("PocketMind", style = MaterialTheme.typography.headlineLarge)
        Text("Inbox summary", style = MaterialTheme.typography.titleMedium)
        Text(inboxSummary)
        OutlinedButton(onClick = onRefreshInbox, modifier = Modifier.fillMaxWidth()) { Text("Refresh inbox") }
        if (inboxLoaded) {
            inboxItems.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (inboxItems.isEmpty()) Text("No captured items yet.")
        }
        Text("Recent tool activity", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = onRefreshToolLog, modifier = Modifier.fillMaxWidth()) { Text("Refresh tool log") }
        if (logsLoaded) {
            toolLogItems.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (toolLogItems.isEmpty()) Text("No tool executions yet.")
        }
        Text("Private Android assistant · API 30+ · ARMv7 friendly")
        Text("Choose which device data PocketMind may access. Permissions can be revoked in Android Settings.")
        Button(onClick = onRequestPermissions, modifier = Modifier.fillMaxWidth()) {
            Text("Grant SMS and call-log permissions")
        }
        OutlinedButton(onClick = onNotificationAccess, modifier = Modifier.fillMaxWidth()) {
            Text("Enable notification access")
        }
        OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
            Text("Import recent SMS and calls")
        }
        Button(onClick = onStartService, modifier = Modifier.fillMaxWidth()) {
            Text("Start background service")
        }
        OutlinedButton(onClick = onStopService, modifier = Modifier.fillMaxWidth()) {
            Text("Stop background service")
        }
    }
}
