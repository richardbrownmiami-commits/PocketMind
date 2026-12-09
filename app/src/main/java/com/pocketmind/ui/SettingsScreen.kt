package com.pocketmind.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

@Composable
fun SettingsScreen(viewModel: SettingsViewModel, onOpenSetup: () -> Unit) {
    val state by viewModel.state.collectAsState()
    val catalogTasks by viewModel.catalogTasks.collectAsState()
    val catalogExamplesJson by viewModel.catalogExamplesJson.collectAsState()
    val catalogStatus by viewModel.catalogStatus.collectAsState()
    var examplesText by remember { mutableStateOf("") }
    LaunchedEffect(catalogExamplesJson) { if (catalogExamplesJson.isNotBlank()) examplesText = catalogExamplesJson }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp).testTag("settings_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("PocketMind runs locally. No AI provider or model is configured here.", style = androidx.compose.material3.MaterialTheme.typography.bodyLarge)
        Text("Web search")
        var webExpanded by remember { mutableStateOf(false) }
        Row {
            OutlinedButton(onClick = { webExpanded = true }, modifier = Modifier.testTag("settings_web_provider")) { Text(state.webSearchProvider) }
            DropdownMenu(expanded = webExpanded, onDismissRequest = { webExpanded = false }) {
                listOf("DUCKDUCKGO", "BRAVE", "TAVILY").forEach { provider ->
                    DropdownMenuItem(text = { Text(provider) }, onClick = {
                        viewModel.edit { it.copy(webSearchProvider = provider) }; webExpanded = false
                    })
                }
            }
        }
        Text("DuckDuckGo is free and needs no key. Configured Brave and Tavily keys are tried automatically if DuckDuckGo is unavailable or has no results.")
        SecretField("Brave Search API key (fallback)", state.braveSearchKey, false, "settings_brave_key", { value -> viewModel.edit { it.copy(braveSearchKey = value) } }, {}, false)
        SecretField("Tavily API key (fallback)", state.tavilySearchKey, false, "settings_tavily_key", { value -> viewModel.edit { it.copy(tavilySearchKey = value) } }, {}, false)
        Button(onClick = viewModel::save, modifier = Modifier.testTag("settings_save")) { Text("Save web settings") }
        Text(state.status, modifier = Modifier.testTag("settings_status"))
        OutlinedButton(onClick = onOpenSetup, modifier = Modifier.testTag("open_setup_button")) { Text("Permissions and setup") }

        Text("Task catalog", style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
        Text("Enable or disable local tasks. Usage counts come from the on-device decision log.")
        catalogTasks.forEach { task ->
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text(task.title, style = androidx.compose.material3.MaterialTheme.typography.titleSmall)
                        Text(task.id + " · " + task.kind + " · used " + task.usageCount + " times",
                            style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                    }
                    Switch(
                        checked = task.enabled,
                        onCheckedChange = { viewModel.setCatalogTaskEnabled(task.id, it) },
                        modifier = Modifier.testTag("catalog_enabled_" + task.id)
                    )
                }
                task.examples.forEach { example ->
                    Text("• " + example, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = viewModel::exportCatalogExamples, modifier = Modifier.testTag("catalog_export_examples")) {
                Text("Export examples")
            }
            Button(onClick = { viewModel.importCatalogExamples(examplesText) }, modifier = Modifier.testTag("catalog_import_examples")) {
                Text("Import examples")
            }
        }
        OutlinedTextField(
            value = examplesText, onValueChange = { examplesText = it },
            label = { Text("User examples JSON") }, modifier = Modifier.fillMaxWidth().testTag("catalog_examples_json"),
            minLines = 4, maxLines = 10
        )
        Text(catalogStatus, modifier = Modifier.testTag("catalog_status"))
    }
}

@Composable
private fun SecretField(label: String, value: String, reveal: Boolean, tag: String,
                        onValue: (String) -> Unit, onReveal: () -> Unit, allowReveal: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(value, onValue, label = { Text(label) }, singleLine = true,
            visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth().testTag(tag))
        if (allowReveal) OutlinedButton(onClick = onReveal, modifier = Modifier.testTag(tag + "_reveal")) {
            Text(if (reveal) "Hide key" else "Reveal key")
        }
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, tag: String, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked, onChecked, modifier = Modifier.testTag(tag))
    }
}
