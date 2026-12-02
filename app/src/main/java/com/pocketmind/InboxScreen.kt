package com.pocketmind

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pocketmind.data.*
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
fun PocketMindScreen(
    dao: PocketMindDao,
    onRequestPermissions: () -> Unit,
    onNotificationAccess: () -> Unit,
    onImport: () -> Unit,
    onStartService: () -> Unit,
    onStopService: () -> Unit
) {
    var showInbox by remember { mutableStateOf(false) }
    if (showInbox) { PocketMindInboxScreen(dao, onBack = { showInbox = false }); return }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("PocketMind", style = MaterialTheme.typography.headlineLarge)
        Text("Private Android assistant · API 30+ · ARMv7 friendly")
        Text("Choose which device data PocketMind may access. Permissions can be revoked in Android Settings.")
        Button(onClick = onRequestPermissions, modifier = Modifier.fillMaxWidth()) { Text("Grant SMS and call-log permissions") }
        OutlinedButton(onClick = onNotificationAccess, modifier = Modifier.fillMaxWidth()) { Text("Enable notification access") }
        OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Text("Import recent SMS and calls") }
        OutlinedButton(onClick = { showInbox = true }, modifier = Modifier.fillMaxWidth()) { Text("View inbox and tool log") }
        Button(onClick = onStartService, modifier = Modifier.fillMaxWidth()) { Text("Start background service") }
        OutlinedButton(onClick = onStopService, modifier = Modifier.fillMaxWidth()) { Text("Stop background service") }
    }
}

@Composable
fun PocketMindInboxScreen(dao: PocketMindDao, onBack: () -> Unit) {
    var notifications by remember { mutableStateOf<List<NotificationEntity>>(emptyList()) }
    var messages by remember { mutableStateOf<List<SmsEntity>>(emptyList()) }
    var calls by remember { mutableStateOf<List<CallEntity>>(emptyList()) }
    var logs by remember { mutableStateOf<List<ToolLogEntity>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun refresh() { scope.launch {
        notifications = dao.recentNotifications(10); messages = dao.recentSms(10)
        calls = dao.recentCalls(10); logs = dao.recentToolLog(20); loaded = true
    } }
    LaunchedEffect(dao) { refresh() }
    val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Inbox and tool log", style = MaterialTheme.typography.headlineMedium)
        Text("Locally captured data only. Entries are bounded and sensitive codes are redacted.")
        OutlinedButton(onClick = onBack) { Text("Back") }
        OutlinedButton(onClick = { refresh() }) { Text("Refresh") }
        if (!loaded) Text("Loading local data…")
        Text("Notifications (${notifications.size})", style = MaterialTheme.typography.titleMedium)
        if (notifications.isEmpty()) Text("No captured notifications.")
        notifications.forEach { Text("${it.appName} · ${it.title}\n${it.body}\n${time.format(Date(it.receivedAt))}") }
        Text("SMS (${messages.size})", style = MaterialTheme.typography.titleMedium)
        if (messages.isEmpty()) Text("No captured SMS messages.")
        messages.forEach { Text("${it.contactName ?: it.address}\n${it.body}\n${time.format(Date(it.receivedAt))}") }
        Text("Calls (${calls.size})", style = MaterialTheme.typography.titleMedium)
        if (calls.isEmpty()) Text("No captured calls.")
        calls.forEach { Text("${it.contactName ?: it.number} · ${it.durationSeconds}s · type ${it.callType}\n${time.format(Date(it.date))}") }
        Text("Tool execution log (${logs.size})", style = MaterialTheme.typography.titleMedium)
        if (logs.isEmpty()) Text("No tool executions recorded.")
        logs.forEach { Text("${if (it.succeeded) "OK" else "Blocked/failed"} · ${it.toolName}\n${it.arguments}\n${it.resultSummary}\n${time.format(Date(it.createdAt))}") }
    }
}
