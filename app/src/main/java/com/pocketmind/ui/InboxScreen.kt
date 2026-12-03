package com.pocketmind.ui

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.pocketmind.data.CallEntity
import com.pocketmind.data.NotificationEntity
import com.pocketmind.data.PocketMindDatabase
import com.pocketmind.data.SmsEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Date

private data class InboxContent(
    val notifications: List<NotificationEntity> = emptyList(),
    val messages: List<SmsEntity> = emptyList(),
    val calls: List<CallEntity> = emptyList()
)

@Composable
fun InboxScreen() {
    val context = LocalContext.current
    var content by remember { mutableStateOf<InboxContent?>(null) }
    var failed by remember { mutableStateOf(false) }

    LaunchedEffect(context) {
        runCatching {
            withContext(Dispatchers.IO) {
                val dao = PocketMindDatabase.get(context).dao()
                InboxContent(
                    notifications = dao.recentNotifications(20),
                    messages = dao.recentSms(20),
                    calls = dao.recentCalls(20)
                )
            }
        }.onSuccess { content = it }.onFailure { failed = true }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("inbox_screen"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text("Inbox", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 16.dp))
        }
        if (content == null && !failed) {
            item { Text("Loading inbox…") }
        } else if (failed) {
            item { Text("Inbox could not be loaded. Reopen this tab to try again.") }
        } else {
            val data = content ?: InboxContent()
            item { InboxSectionTitle("Notifications") }
            if (data.notifications.isEmpty()) item { Text("No notifications captured yet.") }
            items(data.notifications, key = { "notification-${it.id}" }) { item ->
                InboxCard(item.appName.ifBlank { item.packageName }, item.title, item.body, item.receivedAt)
            }
            item { InboxSectionTitle("Messages") }
            if (data.messages.isEmpty()) item { Text("No SMS messages imported yet.") }
            items(data.messages, key = { "sms-${it.id}" }) { item ->
                InboxCard(item.contactName?.takeIf(String::isNotBlank) ?: item.address, "SMS", item.body, item.receivedAt)
            }
            item { InboxSectionTitle("Calls") }
            if (data.calls.isEmpty()) item { Text("No calls imported yet.") }
            items(data.calls, key = { "call-${it.id}" }) { item ->
                val label = item.contactName?.takeIf(String::isNotBlank) ?: item.number
                val kind = when (item.callType) {
                    1 -> "Incoming call"
                    2 -> "Outgoing call"
                    3 -> "Missed call"
                    5 -> "Rejected call"
                    6 -> "Blocked call"
                    else -> "Call"
                }
                InboxCard(label, kind, "Duration: ${item.durationSeconds}s", item.date)
            }
        }
    }
}

@Composable
private fun InboxSectionTitle(title: String) {
    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun InboxCard(title: String, subtitle: String, body: String, timestamp: Long) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(DateFormat.getMediumDateFormat(LocalContext.current).format(Date(timestamp)), style = MaterialTheme.typography.labelSmall)
            }
            Text(subtitle, style = MaterialTheme.typography.labelMedium)
            if (body.isNotBlank()) Text(body, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
