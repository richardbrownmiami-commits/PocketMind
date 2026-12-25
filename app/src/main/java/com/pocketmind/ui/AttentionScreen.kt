package com.pocketmind.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.pocketmind.data.AttentionItemEntity
import java.text.DateFormat
import java.util.Date

@Composable
fun AttentionScreen(viewModel: AttentionViewModel) {
    val items by viewModel.items.collectAsState()
    val tasks by viewModel.tasks.collectAsState()
    val pendingTasks = tasks.filterNot { it.completed }
    val review = items.filter { it.status == AttentionItemEntity.STATUS_REVIEW }
    val approved = items.filter { it.status == AttentionItemEntity.STATUS_APPROVED }
    val completed = items.filter { it.status == AttentionItemEntity.STATUS_COMPLETED }
    val approvedMessages = approved.filter {
        it.sourceType == AttentionItemEntity.SOURCE_SMS ||
            it.sourceType == AttentionItemEntity.SOURCE_NOTIFICATION
    }
    val approvedCalls = approved.filter { it.sourceType == AttentionItemEntity.SOURCE_CALL }
    var rescheduleItem by remember { mutableStateOf<AttentionItemEntity?>(null) }
    var newDateTime by remember { mutableStateOf("") }
    val now = System.currentTimeMillis()
    val dueScheduled = review.filter { it.category == AttentionItemEntity.CATEGORY_SCHEDULED_FOLLOW_UP && it.proposedDueAt != null && it.proposedDueAt <= now - 2L * 60L * 60L * 1000L && (it.followUpAt == null || it.followUpAt <= now) }
    val otherReview = review.filter {
        it.category != AttentionItemEntity.CATEGORY_SCHEDULED_FOLLOW_UP &&
            it.category != AttentionItemEntity.CATEGORY_CONTACT_MESSAGE
    }
    val messageReview = otherReview.filter {
        it.sourceType == AttentionItemEntity.SOURCE_SMS ||
            it.sourceType == AttentionItemEntity.SOURCE_NOTIFICATION
    }
    val callReview = otherReview.filter { it.sourceType == AttentionItemEntity.SOURCE_CALL }
    val messageCount = messageReview.size + approvedMessages.size
    val callCount = callReview.size + approvedCalls.size
    val outstandingCount = pendingTasks.size + dueScheduled.size + messageReview.size + callReview.size + approved.size
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(Modifier.padding(top = 18.dp, bottom = 2.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("Attention Center", style = MaterialTheme.typography.headlineMedium)
                Text("A clear view of tasks, overdue alarms, messages and calls.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            val clear = outstandingCount == 0
            Surface(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                shape = CircleShape,
                color = Color(0xFF101B2C),
                border = androidx.compose.foundation.BorderStroke(2.dp, if (clear) Color(0xFF45D6A0) else Color(0xFF00CFE8))
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 25.dp),
                    horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(outstandingCount.toString(), style = MaterialTheme.typography.displayLarge,
                        color = MaterialTheme.colorScheme.onSurface)
                    Text(if (clear) "All clear" else "Needs attention", style = MaterialTheme.typography.titleLarge)
                    Text(if (clear) "✓ Nothing needs review" else "Items waiting for you",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (clear) Color(0xFF72DDB5) else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AttentionMetricCard("Tasks", pendingTasks.size, "No pending tasks", "✓", Color(0xFF65D6C0),
                        Modifier.weight(1f)) { scope.launch { listState.animateScrollToItem(3) } }
                    AttentionMetricCard("Alarms", dueScheduled.size, "No overdue reminders", "◷", Color(0xFFE7B45D),
                        Modifier.weight(1f)) { scope.launch { listState.animateScrollToItem(4) } }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AttentionMetricCard("Messages", messageCount, "No messages to review", "▤", Color(0xFF8B8CFB),
                        Modifier.weight(1f)) { scope.launch { listState.animateScrollToItem(5) } }
                    AttentionMetricCard("Calls", callCount, "No calls to review", "☎", Color(0xFFB17CF2),
                        Modifier.weight(1f)) { scope.launch { listState.animateScrollToItem(6) } }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Your tasks · ${pendingTasks.size}", style = MaterialTheme.typography.titleLarge)
                if (pendingTasks.isEmpty()) Text("No pending personal tasks.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                else pendingTasks.forEach { task ->
                    AttentionTaskRow(task) { checked -> viewModel.setTaskCompleted(task, checked) }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Overdue alarms & reminders · ${dueScheduled.size}", style = MaterialTheme.typography.titleLarge)
                if (dueScheduled.isEmpty()) Text("No overdue alarms or reminders need confirmation.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                else dueScheduled.forEach { item ->
                    AttentionCard(item, primary = "Done", onPrimary = { viewModel.complete(item) },
                        onSecondary = { rescheduleItem = item }, secondary = "Not done · reschedule",
                        onLater = { viewModel.later(item) }, onSaveNote = { viewModel.saveNote(item, it) }, scheduled = true)
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Messages · ${messageCount}", style = MaterialTheme.typography.titleLarge)
                Text("SMS and notifications are collected together here.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (messageReview.isNotEmpty()) {
                    TextButton(onClick = viewModel::clearAllPendingMessageCandidates) { Text("Clear All pending review") }
                    messageReview.forEach { item ->
                        AttentionCard(item,
                            primary = if (item.category == AttentionItemEntity.CATEGORY_CALLBACK) "I need to call back" else "Add to attention",
                            onPrimary = { viewModel.approve(item) },
                            onSecondary = { viewModel.dismiss(item) },
                            secondary = "Not relevant")
                    }
                } else {
                    Text("No new SMS or notification candidates to review.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (approvedMessages.isNotEmpty()) {
                    Text("Already approved", style = MaterialTheme.typography.titleMedium)
                    approvedMessages.forEach { item ->
                        AttentionCard(item, primary = "Mark completed", onPrimary = { viewModel.complete(item) },
                            onSecondary = { viewModel.dismiss(item) }, secondary = "Dismiss")
                    }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Calls · ${callCount}", style = MaterialTheme.typography.titleLarge)
                if (callReview.isEmpty()) Text("No call candidates to review.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                else callReview.forEach { item ->
                    AttentionCard(item,
                        primary = if (item.category == AttentionItemEntity.CATEGORY_CALLBACK) "I need to call back" else "Add to attention",
                        onPrimary = { viewModel.approve(item) },
                        onSecondary = { viewModel.dismiss(item) },
                        secondary = "Not relevant")
                }
                if (approvedCalls.isNotEmpty()) {
                    Text("Already approved", style = MaterialTheme.typography.titleMedium)
                    approvedCalls.forEach { item ->
                        AttentionCard(item, primary = "Mark completed", onPrimary = { viewModel.complete(item) },
                            onSecondary = { viewModel.dismiss(item) }, secondary = "Dismiss")
                    }
                }
            }
        }
        if (completed.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Completed · ${completed.size}", style = MaterialTheme.typography.titleLarge)
                    completed.forEach { item ->
                        AttentionCard(item, primary = null, onPrimary = {}, onSecondary = {}, secondary = null)
                    }
                }
            }
        }
    }
    rescheduleItem?.let { item ->
        AlertDialog(
            onDismissRequest = { rescheduleItem = null },
            title = { Text("Choose a new date and time") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("The existing item will be rescheduled only after you confirm.")
                    OutlinedTextField(value = newDateTime, onValueChange = { newDateTime = it },
                        label = { Text("yyyy-MM-dd HH:mm") }, singleLine = true)
                    if (item.sourceNotes.isNotBlank()) Text("Notes: ${item.sourceNotes}")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val parsed = runCatching {
                        LocalDateTime.parse(newDateTime.trim(), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    }.getOrNull()
                    if (parsed != null && parsed > System.currentTimeMillis()) {
                        viewModel.reschedule(item, parsed)
                        rescheduleItem = null
                        newDateTime = ""
                    }
                }) { Text("Confirm reschedule") }
            },
            dismissButton = { TextButton(onClick = { rescheduleItem = null; newDateTime = "" }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun AttentionMetricCard(
    title: String,
    count: Int,
    emptyLabel: String,
    icon: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xE6152238)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Surface(shape = RoundedCornerShape(13.dp), color = accent.copy(alpha = 0.13f)) {
                Text(icon, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    color = accent, style = MaterialTheme.typography.titleLarge)
            }
            Text(title, style = MaterialTheme.typography.titleMedium, color = Color(0xFFF0F4FC))
            Text(count.toString(), style = MaterialTheme.typography.headlineMedium, color = Color(0xFFF0F4FC))
            Text(if (count == 0) emptyLabel else "Open items",
                style = MaterialTheme.typography.bodySmall, color = Color(0xFFAAB8CC))
        }
    }
}

@Composable
private fun AttentionCard(
    item: AttentionItemEntity,
    primary: String?,
    onPrimary: () -> Unit,
    onSecondary: () -> Unit,
    secondary: String?,
    onLater: (() -> Unit)? = null,
    scheduled: Boolean = false,
    onSaveNote: ((String) -> Unit)? = null
) {
    val uriHandler = LocalUriHandler.current
    var noteDraft by remember(item.id) { mutableStateOf(item.userNote) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium)
            Text("${item.sourceType} · ${item.sourceLabel} · ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(item.detectedAt))}",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val sender = item.senderName?.takeIf(String::isNotBlank) ?: item.sourceLabel
            Text("From: $sender", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (item.preview.isNotBlank() && !scheduled) Text(item.preview, style = MaterialTheme.typography.bodyMedium)
            if (scheduled && item.proposedDueAt != null) Text("Scheduled: ${DateFormat.getDateTimeInstance().format(Date(item.proposedDueAt))}", style = MaterialTheme.typography.bodyMedium)
            if (item.sourceNotes.isNotBlank()) Text("Notes: ${item.sourceNotes}", style = MaterialTheme.typography.bodyMedium)
            if (item.userNote.isNotBlank()) Text("Your note: ${item.userNote}", style = MaterialTheme.typography.bodyMedium)
            if (onSaveNote != null) {
                OutlinedTextField(value = noteDraft, onValueChange = { noteDraft = it }, label = { Text("Add a note") }, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = { onSaveNote(noteDraft) }) { Text("Save note") }
            }
            if (item.proposedDueAt != null) Text(
                "Due: ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.proposedDueAt))}",
                style = MaterialTheme.typography.bodyMedium
            )
            item.extractedAmount?.takeIf(String::isNotBlank)?.let {
                Text("Amount: $it", style = MaterialTheme.typography.bodyMedium)
            }
            item.paymentUrl?.takeIf(String::isNotBlank)?.let { link ->
                Text("Payment link: $link", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { runCatching { uriHandler.openUri(link) } })
            }
            if (item.matchedTerms.isNotBlank()) Text("Matched: ${item.matchedTerms}", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary)
            if (primary != null || secondary != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (primary != null) Button(onClick = onPrimary) { Text(primary) }
                    if (secondary != null) OutlinedButton(onClick = onSecondary) { Text(secondary) }
                    if (onLater != null) OutlinedButton(onClick = onLater) { Text("Later (+1 hour)") }
                }
            } else {
                Text("Completed by user", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
