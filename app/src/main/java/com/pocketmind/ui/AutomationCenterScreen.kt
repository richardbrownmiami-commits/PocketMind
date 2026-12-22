package com.pocketmind.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val automationDays = listOf(1 to "M", 2 to "T", 3 to "W", 4 to "T", 5 to "F", 6 to "S", 7 to "S")

@Composable
fun AutomationCenterScreen(viewModel: AutomationCenterViewModel) {
    val state by viewModel.state.collectAsState()
    LaunchedEffect(Unit) { viewModel.refreshHistory() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("automation_center"),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Automation Center", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text("Build an IF / THEN plan with AI, then schedule supported checks locally on your phone.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("✧  AI AUTOMATION BUILDER", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                OutlinedTextField(state.prompt, viewModel::setPrompt, Modifier.fillMaxWidth().testTag("automation_prompt"),
                    minLines = 4, maxLines = 6, placeholder = { Text("Example: Every weekday at 8 AM, if my battery is below 20%, remind me to charge.") })
                Button(onClick = viewModel::generateDraft, enabled = !state.busy, modifier = Modifier.fillMaxWidth().testTag("automation_generate")) {
                    if (state.busy) CircularProgressIndicator() else Text("Create automation with AI")
                }
                Text(state.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.testTag("automation_status"))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("TRY AN IDEA", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            listOf("Every weekday at 8 AM, prepare a briefing of today's reminders.",
                "If my battery drops below 20%, notify me.",
                "Every evening at 9 PM, remind me to review unfinished tasks.").forEachIndexed { index, example ->
                OutlinedButton(onClick = { viewModel.setPrompt(example) }, modifier = Modifier.fillMaxWidth().testTag("automation_example_$index")) {
                    Text(example, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("MY AUTOMATIONS", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Text("${state.drafts.size}")
        }
        if (state.drafts.isEmpty()) Text("No automations yet. Describe one above and let AI build the first draft.",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        state.drafts.forEach { draft ->
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(draft.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(if (draft.enabled) "ACTIVE" else "DRAFT", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    }
                    RuleLine("IF · TRIGGER", draft.trigger)
                    RuleLine("AND · AI CONDITION", draft.condition)
                    RuleLine("THEN · PLAN", draft.action)
                    Text("LOCAL SCHEDULE", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    OutlinedTextField(value = draft.scheduleTime,
                        onValueChange = { viewModel.updateSchedule(draft.id, time = it.filter { c -> c.isDigit() || c == ':' }.take(5)) },
                        label = { Text("Time (24-hour HH:mm)") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("automation_time_${draft.id}"))
                    Text("Repeat on", style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        automationDays.forEach { (day, label) ->
                            val selected = day in draft.daysOfWeek
                            OutlinedButton(onClick = { viewModel.setDayEnabled(draft.id, day) },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp)) {
                                Text(label, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }
                    OutlinedTextField(value = if (draft.batteryBelowPercent == 0) "" else draft.batteryBelowPercent.toString(),
                        onValueChange = { viewModel.updateSchedule(draft.id,
                            batteryBelowPercent = it.filter(Char::isDigit).take(3).toIntOrNull()?.coerceIn(0, 100) ?: 0) },
                        label = { Text("Battery below % (optional)") },
                        placeholder = { Text("Empty = no battery condition") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth())
                    Text("Offline action: at the selected time PocketMind checks the day and optional battery threshold, then posts a local notification containing this plan. It does not run AI summaries or perform other actions automatically.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { viewModel.setDraftEnabled(draft.id, !draft.enabled) }, Modifier.weight(1f).testTag("automation_toggle_${draft.id}")) {
                            Text(if (draft.enabled) "Pause" else "Activate offline")
                        }
                        OutlinedButton(onClick = { viewModel.runNow(draft.id) }, enabled = draft.enabled,
                            modifier = Modifier.weight(1f).testTag("automation_run_now_${draft.id}")) { Text("Run now") }
                        OutlinedButton(onClick = { viewModel.deleteDraft(draft.id) }, Modifier.weight(1f).testTag("automation_delete_${draft.id}")) {
                            Text("Delete")
                        }
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("EXECUTION HISTORY", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            if (state.history.isEmpty()) Text("No automation runs recorded yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            state.history.take(20).forEach { item ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(item.title, fontWeight = FontWeight.SemiBold)
                        Text("${item.source} · ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(item.executedAt))}",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(item.result, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        Text("AI planning requires internet. The supported action is a local notification. Time/day/battery checks run on-device; PocketMind does not yet execute task summaries or arbitrary AI-generated actions. Android battery restrictions and force-stop behavior can affect delivery.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RuleLine(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
