package com.pocketmind.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Divider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Tab
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.pocketmind.data.AlarmEntity
import com.pocketmind.data.MemoryEntity
import com.pocketmind.data.ReminderEntity
import java.text.DateFormat
import java.util.Date

@Composable
fun ManagementScreen(viewModel: ManagementViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsState()
    LaunchedEffect(Unit) { viewModel.refreshSmartSchedules() }
    var confirmClear by remember { mutableStateOf(false) }
    var selectedSection by remember { mutableStateOf(0) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)
            .testTag("management_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Your saved items", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
            TextButton(onClick = onBack, modifier = Modifier.testTag("management_back")) { Text("Back") }
        }
        Text("Manage reminders, alarms and memories stored locally on this device.")
        Card(Modifier.fillMaxWidth()) { Text(state.status, modifier = Modifier.padding(14.dp).testTag("management_status"), style = MaterialTheme.typography.bodyMedium) }
        ScrollableTabRow(selectedTabIndex = selectedSection, modifier = Modifier.fillMaxWidth().testTag("management_sections")) {
            listOf("Reminders", "Alarms", "Memories", "Smart schedules").forEachIndexed { index, label ->
                Tab(selected = selectedSection == index, onClick = { selectedSection = index },
                    text = { Text(label + " · " + when (index) { 0 -> state.reminders.size; 1 -> state.alarms.size; 2 -> state.memories.size; else -> state.smartSchedules.size }) },
                    modifier = Modifier.testTag("management_section_$index"))
            }
        }
        when (selectedSection) {
            0 -> {
                Text("Things you asked PocketMind to remind you about.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (state.reminders.isEmpty()) EmptySection("No reminders saved.")
                state.reminders.forEach { item -> ReminderRow(item, viewModel) }
            }
            1 -> {
                Text("Scheduled alarms and timers on this device.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (state.alarms.isEmpty()) EmptySection("No alarms or timers saved.")
                state.alarms.forEach { item -> AlarmRow(item, viewModel) }
            }
            2 -> {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("Saved memories", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                        Text("Facts PocketMind can use in future conversations.", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (state.memories.isNotEmpty()) {
                        TextButton(onClick = { confirmClear = true }, modifier = Modifier.testTag("management_clear_memories")) {
                            Text("Clear all")
                        }
                    }
                }
                if (state.memories.isEmpty()) EmptySection("No saved memories.")
                state.memories.forEach { item -> MemoryRow(item, viewModel) }
            }
            else -> {
                Text("Plans created with “set schedule below for”.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (state.smartSchedules.isEmpty()) EmptySection("No smart schedules saved.")
                state.smartSchedules.forEach { item ->
                    Card(Modifier.fillMaxWidth().testTag("management_smart_schedule_" + item.id)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(item.name, style = MaterialTheme.typography.titleMedium)
                            Text("${item.activityCount} activities · ${item.startDate} to ${if (item.endDate.year == 2099) "Until stopped" else item.endDate}")
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(if (item.enabled) "Active" else "Paused or completed")
                                Switch(
                                    checked = item.enabled,
                                    onCheckedChange = { viewModel.setSmartScheduleEnabled(item, it) },
                                    modifier = Modifier.testTag("management_smart_schedule_enabled_" + item.id)
                                )
                            }
                            TextButton(onClick = { viewModel.deleteSmartSchedule(item) }) { Text("Delete schedule") }
                        }
                    }
                }
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Delete all saved memories?") },
            text = { Text("This permanently removes every saved memory from this device. This does not delete chats.") },
            confirmButton = {
                TextButton(onClick = { viewModel.clearMemories(); confirmClear = false }) { Text("Delete all") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ReminderRow(item: ReminderEntity, viewModel: ManagementViewModel) {
    Card(Modifier.fillMaxWidth().testTag("management_reminder_" + item.id)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium)
            if (item.notes.isNotBlank()) Text(item.notes)
            Text(DateFormat.getDateTimeInstance().format(Date(item.triggerAt)))
            Text(if (item.completed) "Completed" else if (item.triggerAt <= System.currentTimeMillis()) "Due" else "Upcoming")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (item.completed) {
                    OutlinedButton(onClick = { viewModel.setReminderCompleted(item, false) }) { Text("Reopen") }
                } else {
                    OutlinedButton(onClick = { viewModel.setReminderCompleted(item, true) }) { Text("Complete") }
                }
                TextButton(onClick = { viewModel.deleteReminder(item) }) { Text("Delete") }
            }
        }
    }
}

@Composable
private fun AlarmRow(item: AlarmEntity, viewModel: ManagementViewModel) {
    Card(Modifier.fillMaxWidth().testTag("management_alarm_" + item.id)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(item.label, style = MaterialTheme.typography.titleMedium)
            Text((if (item.isTimer) "Timer · " else "Alarm · ") + DateFormat.getDateTimeInstance().format(Date(item.triggerAt)))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (item.enabled) "Enabled" else "Disabled")
                Switch(
                    checked = item.enabled,
                    onCheckedChange = { viewModel.setAlarmEnabled(item, it) },
                    modifier = Modifier.testTag("management_alarm_enabled_" + item.id)
                )
            }
            TextButton(onClick = { viewModel.deleteAlarm(item) }) { Text("Delete") }
        }
    }
}

@Composable
private fun MemoryRow(item: MemoryEntity, viewModel: ManagementViewModel) {
    Card(Modifier.fillMaxWidth().testTag("management_memory_" + item.id)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(item.key, style = MaterialTheme.typography.titleMedium)
            Text(item.value)
            Text("Updated " + DateFormat.getDateTimeInstance().format(Date(item.updatedAt)), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { viewModel.deleteMemory(item) }) { Text("Delete memory") }
        }
    }
}

@Composable
private fun EmptySection(message: String) {
    Text(message, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
}
