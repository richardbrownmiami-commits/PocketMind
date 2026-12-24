package com.pocketmind.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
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
    val callReview = otherReview.filter {
        it.sourceType != AttentionItemEntity.SOURCE_SMS &&
            it.sourceType != AttentionItemEntity.SOURCE_NOTIFICATION
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Column(Modifier.padding(top = 18.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Attention Center", style = MaterialTheme.typography.headlineMedium)
                Text("Local suggestions from messages, notifications and missed calls. Nothing is approved automatically.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Your tasks · ${pendingTasks.size}", style = MaterialTheme.typography.titleLarge)
                if (pendingTasks.isEmpty()) {
                    Text("No pending personal tasks.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    pendingTasks.forEach { task ->
                        AttentionTaskRow(task) { checked -> viewModel.setTaskCompleted(task, checked) }
                    }
                }
            }
        }
        item { Text("Overdue alarms & reminders · ${dueScheduled.size}", style = MaterialTheme.typography.titleLarge) }
        if (dueScheduled.isEmpty()) item { Text("No overdue alarms or reminders need confirmation.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(dueScheduled, key = { "scheduled-${it.id}" }) { item ->
            AttentionCard(item, primary = "Done", onPrimary = { viewModel.complete(item) },
                onSecondary = { rescheduleItem = item }, secondary = "Not done · reschedule",
                onLater = { viewModel.later(item) }, onSaveNote = { viewModel.saveNote(item, it) }, scheduled = true)
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("SMS & notification review · ${messageReview.size}", style = MaterialTheme.typography.titleLarge)
                if (messageReview.isNotEmpty()) {
                    TextButton(onClick = viewModel::clearAllPendingMessageCandidates) {
                        Text("Clear All")
                    }
                }
            }
        }
        if (messageReview.isEmpty()) item {
            Text("No new SMS or notification candidates to review.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(messageReview, key = { "message-review-${it.id}" }) { item ->
            AttentionCard(item,
                primary = if (item.category == AttentionItemEntity.CATEGORY_CALLBACK) "I need to call back" else "Add to attention",
                onPrimary = { viewModel.approve(item) },
                onSecondary = { viewModel.dismiss(item) },
                secondary = "Not relevant")
        }
        item { Text("Call candidates · ${callReview.size}", style = MaterialTheme.typography.titleLarge) }
        if (callReview.isEmpty()) item {
            Text("No call candidates to review.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(callReview, key = { "call-review-${it.id}" }) { item ->
            AttentionCard(item,
                primary = if (item.category == AttentionItemEntity.CATEGORY_CALLBACK) "I need to call back" else "Add to attention",
                onPrimary = { viewModel.approve(item) },
                onSecondary = { viewModel.dismiss(item) },
                secondary = "Not relevant")
        }
        if (approved.isNotEmpty()) {
            item { Text("Approved · ${approved.size}", style = MaterialTheme.typography.titleLarge) }
            items(approved, key = { "approved-${it.id}" }) { item ->
                AttentionCard(item, primary = "Mark completed", onPrimary = { viewModel.complete(item) },
                    onSecondary = { viewModel.dismiss(item) }, secondary = "Dismiss")
            }
        }
        if (completed.isNotEmpty()) {
            item { Text("Completed · ${completed.size}", style = MaterialTheme.typography.titleLarge) }
            items(completed, key = { "completed-${it.id}" }) { item ->
                AttentionCard(item, primary = null, onPrimary = {}, onSecondary = {}, secondary = null)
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
