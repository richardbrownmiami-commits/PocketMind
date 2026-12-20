package com.pocketmind.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.pocketmind.data.CallEntity
import com.pocketmind.data.NotificationEntity
import com.pocketmind.data.SmsEntity

@Composable
fun InboxScreen(viewModel: InboxViewModel, onFixPermissions: () -> Unit) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("inbox_screen"),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text("Inbox", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 16.dp)) }
        item {
            Card(Modifier.fillMaxWidth().testTag("inbox_status_card")) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Device sync status", style = MaterialTheme.typography.titleLarge)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        StatusDot("SMS", state.readSms && state.receiveSms)
                        StatusDot("Calls", state.readCalls)
                        StatusDot("Contacts", state.readContacts)
                        StatusDot("Notification access", state.notificationAccess)
                    }
                    Text("In database: ${state.notificationCount} notifications, ${state.smsCount} SMS, ${state.callCount} calls")
                    val last = state.lastSync
                    val lastText = when {
                        last == null -> "Never imported"
                        last.errors.isNotEmpty() -> "Last import error: " + last.errors.joinToString("; ")
                        else -> "Last import: " + DateUtils.getRelativeTimeSpanString(last.finishedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS) +
                            ", ${last.smsImported} SMS, ${last.callsImported} calls"
                    }
                    Text(lastText, color = if (last?.errors?.isNotEmpty() == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("inbox_last_import"))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = viewModel::importNow, enabled = !state.syncing, modifier = Modifier.testTag("inbox_import_now")) { Text("Import now") }
                        OutlinedButton(onClick = onFixPermissions, modifier = Modifier.testTag("inbox_fix_permissions")) { Text("Fix permissions") }
                    }
                    if (state.syncing) CircularProgressIndicator()
                    OutlinedButton(onClick = { copyDiagnostics(context, state) }, modifier = Modifier.testTag("inbox_copy_diagnostics")) { Text("Copy diagnostics") }
                }
            }
        }
        item { Text("Notifications (${state.notificationCount})", style = MaterialTheme.typography.titleLarge) }
        if (state.notifications.isEmpty()) item {
            Text(if (!state.notificationAccess) "No notifications: enable Notification access in Android Settings, then return here."
                else "No notifications imported yet. New notifications will appear after another app posts one.")
        }
        items(state.notifications, key = { "notification-${it.id}" }) { item ->
            InboxRow(item.appName.ifBlank { item.packageName }, item.title, item.body, item.receivedAt)
        }
        item { Text("Messages (${state.smsCount})", style = MaterialTheme.typography.titleLarge) }
        if (state.messages.isEmpty()) item {
            Text(if (!state.readSms) "No SMS: READ_SMS permission is missing. Use Fix permissions and allow SMS."
                else "No SMS imported yet. Tap Import now to read the recent message window.")
        }
        items(state.messages, key = { "sms-${it.id}" }) { item ->
            InboxRow(item.contactName?.takeIf(String::isNotBlank) ?: item.address, "SMS", item.body, item.receivedAt)
        }
        item { Text("Calls (${state.callCount})", style = MaterialTheme.typography.titleLarge) }
        if (state.calls.isEmpty()) item {
            Text(if (!state.readCalls) "No calls: READ_CALL_LOG permission is missing. Use Fix permissions."
                else "No calls imported yet. Tap Import now to read recent call history.")
        }
        items(state.calls, key = { "call-${it.id}" }) { item -> CallRow(item) }
    }
}

@Composable
private fun StatusDot(label: String, ok: Boolean) {
    Column {
        Text(if (ok) "●" else "●", color = if (ok) Color(0xFF2E7D32) else Color(0xFFC62828))
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun InboxRow(title: String, subtitle: String, body: String, timestamp: Long) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(DateUtils.getRelativeTimeSpanString(timestamp, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString(),
                    style = MaterialTheme.typography.labelSmall)
            }
            Text(subtitle, style = MaterialTheme.typography.labelMedium)
            if (body.isNotBlank()) Text(body.take(500), style = MaterialTheme.typography.bodyMedium, maxLines = 2)
        }
    }
}

@Composable
private fun CallRow(item: CallEntity) {
    val context = LocalContext.current
    val label = item.contactName?.takeIf(String::isNotBlank) ?: item.number
    val kind = when (item.callType) {
        1 -> "Received"
        2 -> "Outgoing"
        3 -> "Missed"
        5 -> "Rejected"
        6 -> "Blocked"
        else -> "Call"
    }
    val badgeColor = when (item.callType) {
        3, 5, 6 -> MaterialTheme.colorScheme.errorContainer
        1 -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val badgeTextColor = when (item.callType) {
        3, 5, 6 -> MaterialTheme.colorScheme.onErrorContainer
        1 -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val duration = item.durationSeconds.coerceAtLeast(0)
    val answered = item.callType == 1 || item.callType == 2
    val durationText = when {
        duration >= 3600 -> "${duration / 3600} hr ${(duration % 3600) / 60} min ${duration % 60} sec"
        duration >= 60 -> "${duration / 60} min ${duration % 60} sec"
        else -> "${duration} sec"
    }
    val callDate = android.text.format.DateFormat.getDateFormat(context).format(java.util.Date(item.date))
    val callTime = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(item.date))

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            androidx.compose.material3.Surface(
                color = badgeColor,
                contentColor = badgeTextColor,
                shape = MaterialTheme.shapes.small
            ) {
                Text(
                    kind,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelMedium
                )
            }
            if (answered && duration > 0L) {
                Text("Duration: $durationText", style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                "Call time: $callDate · $callTime",
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

private fun copyDiagnostics(context: Context, state: InboxUiState) {
    val appInfo = context.packageManager.getPackageInfo(context.packageName, 0)
    val version = appInfo.longVersionCode
    val power = context.getSystemService(android.os.PowerManager::class.java)
    val report = buildString {
        appendLine("PocketMind diagnostics")
        appendLine("App version: ${appInfo.versionName} ($version)")
        appendLine("Android: ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT}")
        appendLine("ABIs: ${Build.SUPPORTED_ABIS.joinToString()}")
        appendLine("READ_SMS: ${state.readSms}")
        appendLine("RECEIVE_SMS: ${context.checkSelfPermission(android.Manifest.permission.RECEIVE_SMS) == android.content.pm.PackageManager.PERMISSION_GRANTED}")
        appendLine("READ_CALL_LOG: ${state.readCalls}")
        appendLine("READ_CONTACTS: ${state.readContacts}")
        appendLine("Notification access: ${state.notificationAccess}")
        appendLine("Battery unrestricted: ${power?.isIgnoringBatteryOptimizations(context.packageName) == true}")
        appendLine("Rows: notifications=${state.notificationCount}, sms=${state.smsCount}, calls=${state.callCount}")
        appendLine("Last sync: ${state.lastSync?.toJson() ?: "never"}")
        val providerStatus = context.getSharedPreferences("agent_settings", Context.MODE_PRIVATE).getString("last_provider_error", null)
        val safeProviderStatus = providerStatus
            ?.replace(Regex("(?i)bearer\\s+[^\\s,]+"), "Bearer [REDACTED]")
            ?.replace(Regex("(?i)(AIza[0-9A-Za-z_-]{20,}|gsk_[0-9A-Za-z_-]{20,}|sk-or-v1-[0-9A-Za-z_-]{20,}|sk-[0-9A-Za-z_-]{20,})"), "[REDACTED KEY]")
            ?.take(180)
        appendLine("Last provider error: ${safeProviderStatus ?: "not recorded"}")
    }
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
        .setPrimaryClip(ClipData.newPlainText("PocketMind diagnostics", report))
    Toast.makeText(context, "Diagnostics copied", Toast.LENGTH_SHORT).show()
}
