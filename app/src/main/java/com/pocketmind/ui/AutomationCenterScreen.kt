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

private val detectionSources = listOf("SMS", "App notifications", "Incoming calls", "Missed calls")
private val automationActions = listOf("Create task", "Create reminder", "Send alert", "Morning briefing", "Evening briefing", "Save to history")

@Composable
fun AutomationCenterScreen(viewModel: AutomationCenterViewModel) {
    val state by viewModel.state.collectAsState()
    LaunchedEffect(Unit) { viewModel.refreshHistory() }
    var name by remember { mutableStateOf("") }
    var selectedSources by remember { mutableStateOf(setOf("SMS")) }
    var keywords by remember { mutableStateOf("") }
    var sender by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var matchAll by remember { mutableStateOf(false) }
    var excluded by remember { mutableStateOf("") }
    var actions by remember { mutableStateOf(setOf("Send alert")) }
    var taskTitle by remember { mutableStateOf("") }
    var taskDescription by remember { mutableStateOf("") }
    var priority by remember { mutableStateOf("Normal") }
    var dueDate by remember { mutableStateOf("") }
    var reminderMinutes by remember { mutableStateOf("0") }
    var alertTiming by remember { mutableStateOf("Immediately") }
    var autoCreate by remember { mutableStateOf(false) }
    var ignoreDuplicates by remember { mutableStateOf(true) }
    var pauseAfterMatch by remember { mutableStateOf(false) }
    var maxExecutions by remember { mutableStateOf("0") }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("automation_center"),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Automation Center", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text("Create your own rules using message, notification and call conditions. No AI setup is required.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("1 · BASIC INFORMATION", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth().testTag("automation_name"),
                    label = { Text("Automation name") }, placeholder = { Text("Electricity bill alert") }, singleLine = true)
                Text("2 · DETECTION SOURCE", fontWeight = FontWeight.SemiBold)
                detectionSources.forEach { source ->
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(source in selectedSources, { checked ->
                            selectedSources = if (checked) selectedSources + source else selectedSources - source
                        })
                        Text(source)
                    }
                }
                Text("3 · IF — CONDITIONS", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(keywords, { keywords = it.take(1000) }, Modifier.fillMaxWidth(),
                    label = { Text("Keywords or phrases") },
                    placeholder = { Text("electricity bill, payment due, last date") }, minLines = 2)
                Text("Separate keywords with commas.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !matchAll, onClick = { matchAll = false }, label = { Text("Match ANY") })
                    FilterChip(selected = matchAll, onClick = { matchAll = true }, label = { Text("Match ALL") })
                }
                OutlinedTextField(sender, { sender = it.take(100) }, Modifier.fillMaxWidth(),
                    label = { Text("Sender phone number (optional)") }, singleLine = true)
                OutlinedTextField(contact, { contact = it.take(100) }, Modifier.fillMaxWidth(),
                    label = { Text("Contact name (optional)") }, singleLine = true)
                OutlinedTextField(excluded, { excluded = it.take(500) }, Modifier.fillMaxWidth(),
                    label = { Text("Exclude words or phrases (optional)") }, placeholder = { Text("paid, cancelled, refunded") })

                Text("4 · THEN — ACTIONS", fontWeight = FontWeight.SemiBold)
                automationActions.forEach { action ->
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(action in actions, { checked ->
                            actions = if (checked) actions + action else actions - action
                        })
                        Text(action)
                    }
                }
                if ("Create task" in actions || "Create reminder" in actions) {
                    HorizontalDivider()
                    Text("TASK / REMINDER DETAILS", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    OutlinedTextField(taskTitle, { taskTitle = it.take(120) }, Modifier.fillMaxWidth(),
                        label = { Text("Task title") }, placeholder = { Text("Pay electricity bill") })
                    OutlinedTextField(taskDescription, { taskDescription = it.take(1000) }, Modifier.fillMaxWidth(),
                        label = { Text("Task description") }, minLines = 2)
                    Text("Priority")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Low", "Normal", "High", "Urgent").forEach {
                            FilterChip(selected = priority == it, onClick = { priority = it }, label = { Text(it) })
                        }
                    }
                    OutlinedTextField(dueDate, { dueDate = it.take(40) }, Modifier.fillMaxWidth(),
                        label = { Text("Due date (optional)") }, placeholder = { Text("YYYY-MM-DD") }, singleLine = true)
                    OutlinedTextField(reminderMinutes, { reminderMinutes = it.filter(Char::isDigit).take(5) },
                        Modifier.fillMaxWidth(), label = { Text("Reminder minutes before due date (0 = none)") }, singleLine = true)
                }
                if ("Send alert" in actions) {
                    Text("Alert timing")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Immediately", "At a chosen time", "Daily summary").forEach {
                            FilterChip(selected = alertTiming == it, onClick = { alertTiming = it }, label = { Text(it) })
                        }
                    }
                }
                Text("5 · EXECUTION SETTINGS", fontWeight = FontWeight.SemiBold)
                SettingCheck("Create task automatically", autoCreate) { autoCreate = it }
                SettingCheck("Ignore duplicate detections", ignoreDuplicates) { ignoreDuplicates = it }
                SettingCheck("Pause after first match", pauseAfterMatch) { pauseAfterMatch = it }
                OutlinedTextField(maxExecutions, { maxExecutions = it.filter(Char::isDigit).take(5) },
                    Modifier.fillMaxWidth(), label = { Text("Maximum executions (0 = unlimited)") }, singleLine = true)
                Button(onClick = {
                    viewModel.addManualAutomation(
                        title = name, sources = selectedSources.toList(), keywords = keywords.split(","),
                        senderFilter = sender, contactFilter = contact, matchAll = matchAll,
                        excludedWords = excluded.split(","), actionTypes = actions.toList(), taskTitle = taskTitle,
                        taskDescription = taskDescription, priority = priority, dueDate = dueDate,
                        reminderMinutesBefore = reminderMinutes.toIntOrNull() ?: 0, alertTiming = alertTiming,
                        autoCreate = autoCreate, ignoreDuplicates = ignoreDuplicates,
                        pauseAfterMatch = pauseAfterMatch, maxExecutions = maxExecutions.toIntOrNull() ?: 0
                    )
                    name = ""; keywords = ""; sender = ""; contact = ""; excluded = ""
                    taskTitle = ""; taskDescription = ""; dueDate = ""; reminderMinutes = "0"
                    selectedSources = setOf("SMS"); actions = setOf("Send alert")
                    matchAll = false; priority = "Normal"; alertTiming = "Immediately"
                    autoCreate = false; ignoreDuplicates = true; pauseAfterMatch = false; maxExecutions = "0"
                }, modifier = Modifier.fillMaxWidth().testTag("automation_save")) { Text("Save manual automation") }
                Text(state.status, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("automation_status"))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("MY AUTOMATIONS", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Text("${state.drafts.size}")
        }
        if (state.drafts.isEmpty()) Text("No saved rules yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        state.drafts.forEach { draft ->
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(draft.title, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                        Text("SAVED", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    }
                    RuleLine("SOURCE", draft.sources.joinToString(", "))
                    RuleLine("MATCH", draft.condition)
                    RuleLine("ACTIONS", draft.actionTypes.joinToString(", "))
                    if (draft.taskTitle.isNotBlank()) RuleLine("TASK", draft.taskTitle)
                    if (draft.dueDate.isNotBlank()) RuleLine("DUE DATE", draft.dueDate)
                    OutlinedButton(onClick = { viewModel.deleteDraft(draft.id) }, Modifier.fillMaxWidth()) { Text("Delete rule") }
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
        Text("Saved rules are stored locally. Source matching and automatic task/reminder execution are not connected yet; this form defines the rules for that engine.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SettingCheck(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange)
        Text(label)
    }
}

@Composable
private fun RuleLine(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
