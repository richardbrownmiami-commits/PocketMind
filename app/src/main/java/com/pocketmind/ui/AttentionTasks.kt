package com.pocketmind.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.pocketmind.data.AttentionItemEntity
import com.pocketmind.data.AttentionTaskEntity
import java.text.DateFormat
import java.util.Date

@Composable
fun TaskScreen(
    viewModel: AttentionViewModel,
    onOpenSource: (AttentionItemEntity) -> Unit
) {
    val tasks by viewModel.tasks.collectAsState()
    val attentionItems by viewModel.items.collectAsState()
    val pending = tasks.filterNot { it.completed }
    val completed = tasks.filter { it.completed }
    val now = System.currentTimeMillis()
    val briefing = attentionItems.filter { item ->
        val approvedSource = item.status == AttentionItemEntity.STATUS_APPROVED &&
            item.sourceType in setOf(
                AttentionItemEntity.SOURCE_CALL,
                AttentionItemEntity.SOURCE_SMS,
                AttentionItemEntity.SOURCE_NOTIFICATION
            )
        val overdueSchedule = item.status == AttentionItemEntity.STATUS_REVIEW &&
            item.category == AttentionItemEntity.CATEGORY_SCHEDULED_FOLLOW_UP &&
            item.proposedDueAt != null &&
            item.proposedDueAt <= now - 2L * 60L * 60L * 1000L &&
            (item.followUpAt == null || item.followUpAt <= now)
        approvedSource || overdueSchedule
    }.sortedWith(compareBy<AttentionItemEntity> {
        if (it.category == AttentionItemEntity.CATEGORY_SCHEDULED_FOLLOW_UP) 0 else 1
    }.thenByDescending { it.proposedDueAt ?: it.detectedAt })
    var confirmItem by remember { mutableStateOf<AttentionItemEntity?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Column(
                Modifier.padding(top = 18.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("Tasks", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "${pending.size} personal tasks · ${briefing.size} briefing items",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Daily briefing", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Notifications at 10:00 AM and 8:00 PM · local device time",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (briefing.isEmpty()) {
            item { Text("Nothing currently needs attention.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        items(briefing, key = { "briefing-${it.id}" }) { item ->
            BriefingItemRow(
                item = item,
                onOpen = { onOpenSource(item) },
                onDone = { confirmItem = item }
            )
        }
        item { Text("My personal tasks · ${pending.size}", style = MaterialTheme.typography.titleLarge) }
        if (pending.isEmpty()) {
            item { Text("No pending personal tasks.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        items(pending, key = { "task-${it.id}" }) { task ->
            AttentionTaskRow(task) { checked -> viewModel.setTaskCompleted(task, checked) }
        }
        if (completed.isNotEmpty()) {
            item { Text("Completed personal tasks", style = MaterialTheme.typography.titleLarge) }
            items(completed, key = { "completed-task-${it.id}" }) { task ->
                AttentionTaskRow(task) { checked -> viewModel.setTaskCompleted(task, checked) }
            }
        }
    }

    confirmItem?.let { item ->
        AlertDialog(
            onDismissRequest = { confirmItem = null },
            title = { Text("Mark this item as done?") },
            text = { Text("This will mark the item completed and remove it from your Daily Briefing.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.complete(item)
                    confirmItem = null
                }) { Text("Yes, mark done") }
            },
            dismissButton = {
                TextButton(onClick = { confirmItem = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun BriefingItemRow(
    item: AttentionItemEntity,
    onOpen: () -> Unit,
    onDone: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = false, onCheckedChange = { if (it) onDone() })
            Column(
                modifier = Modifier.weight(1f).clickable(onClick = onOpen).padding(start = 6.dp, end = 6.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(item.title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    "${item.sourceType} · ${item.sourceLabel} · ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(item.detectedAt))}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (item.proposedDueAt != null) {
                    Text(
                        "Scheduled: ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(item.proposedDueAt))}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (item.sourceNotes.isNotBlank()) Text("Notes: ${item.sourceNotes}", style = MaterialTheme.typography.bodySmall)
                if (item.preview.isNotBlank() && item.category != AttentionItemEntity.CATEGORY_SCHEDULED_FOLLOW_UP) {
                    Text(item.preview, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                }
                Text(
                    when (item.sourceType) {
                        AttentionItemEntity.SOURCE_CALL -> "Tap to open phone dialer"
                        AttentionItemEntity.SOURCE_ALARM, AttentionItemEntity.SOURCE_REMINDER -> "Tap to review and reschedule"
                        else -> "Tap to open collected message"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
fun AttentionTaskRow(
    task: AttentionTaskEntity,
    onCheckedChange: (Boolean) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = task.completed, onCheckedChange = onCheckedChange)
            Column(
                modifier = Modifier.weight(1f).padding(start = 6.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    task.title,
                    style = MaterialTheme.typography.bodyLarge,
                    textDecoration = if (task.completed) TextDecoration.LineThrough else TextDecoration.None,
                    color = if (task.completed) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(task.createdAt)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
