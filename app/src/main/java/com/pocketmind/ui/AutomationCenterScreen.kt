package com.pocketmind.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
fun AutomationCenterScreen(viewModel: AutomationCenterViewModel = viewModel()) {
    val state by viewModel.state.collectAsState()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 18.dp).testTag("automation_center"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Automation Center", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text("Tell PocketMind what you want handled. AI turns your idea into a clear IF / THEN plan.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("✧  AI AUTOMATION BUILDER", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold)
                Text("Describe it naturally", style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = state.prompt, onValueChange = viewModel::setPrompt,
                    modifier = Modifier.fillMaxWidth().testTag("automation_prompt"),
                    minLines = 4, maxLines = 6,
                    placeholder = { Text("Example: Every weekday at 8 AM, if I have reminders due today, prepare a short morning briefing.") },
                    shape = RoundedCornerShape(16.dp)
                )
                Button(onClick = viewModel::generateDraft, enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth().testTag("automation_generate")) {
                    if (state.busy) CircularProgressIndicator()
                    else Text("Create automation with AI")
                }
                Text(state.status, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.testTag("automation_status"))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("TRY AN IDEA", style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            listOf(
                "Every weekday at 8 AM, prepare a briefing of today's reminders and important notifications.",
                "If my battery drops below 20%, notify me and suggest battery saving steps.",
                "Every evening at 9 PM, summarize my day and list unfinished reminders."
            ).forEachIndexed { index, example ->
                OutlinedButton(onClick = { viewModel.setPrompt(example) },
                    modifier = Modifier.fillMaxWidth().testTag("automation_example_$index")) {
                    Text(example, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("MY AUTOMATION DRAFTS", style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                Text("${state.drafts.size}", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (state.drafts.isEmpty()) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Text("No drafts yet. Describe an automation above and let AI build the first one.",
                        Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            state.drafts.forEach { draft ->
                Card(modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(draft.title, modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("DRAFT", color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                        RuleLine("IF · TRIGGER", draft.trigger)
                        RuleLine("AND · CONDITION", draft.condition)
                        RuleLine("THEN · ACTION", draft.action)
                        OutlinedButton(onClick = { viewModel.deleteDraft(draft.id) },
                            modifier = Modifier.fillMaxWidth().testTag("automation_delete_${draft.id}")) {
                            Text("Delete draft")
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Drafts are stored on this device. AI planning is available now; automatic scheduling and executing rules are not enabled yet. Review every plan before a future activation.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RuleLine(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
