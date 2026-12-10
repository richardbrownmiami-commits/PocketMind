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
import com.pocketmind.ProviderKind

@Composable
fun SettingsScreen(viewModel: SettingsViewModel, onOpenSetup: () -> Unit) {
    val state by viewModel.state.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp).testTag("settings_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Provider settings", style = androidx.compose.material3.MaterialTheme.typography.headlineMedium)
        Text("Optional AI provider keys (encrypted on this device). Not required for local chat, calculations, reminders, or phone-data queries.")
        SecretField("Gemini API key", state.geminiApiKey, state.revealKey, "settings_gemini_key", { value -> viewModel.edit { it.copy(geminiApiKey = value, apiKey = if (it.provider == ProviderKind.GEMINI) value else it.apiKey) } }, { viewModel.edit { it.copy(revealKey = !it.revealKey) } }, true)
        SecretField("Groq API key", state.groqApiKey, state.revealKey, "settings_groq_key", { value -> viewModel.edit { it.copy(groqApiKey = value, apiKey = if (it.provider == ProviderKind.GROQ) value else it.apiKey) } }, { viewModel.edit { it.copy(revealKey = !it.revealKey) } }, true)
        SecretField("OpenRouter API key", state.openrouterApiKey, state.revealKey, "settings_openrouter_key", { value -> viewModel.edit { it.copy(openrouterApiKey = value, apiKey = if (it.provider == ProviderKind.OPENROUTER) value else it.apiKey) } }, { viewModel.edit { it.copy(revealKey = !it.revealKey) } }, true)
        SecretField("OpenAI API key", state.openaiApiKey, state.revealKey, "settings_openai_key", { value -> viewModel.edit { it.copy(openaiApiKey = value, apiKey = if (it.provider == ProviderKind.OPENAI) value else it.apiKey) } }, { viewModel.edit { it.copy(revealKey = !it.revealKey) } }, true)
        Text("Gemini, Groq and OpenRouter may offer free-tier models subject to quotas. OpenAI API usage generally requires billing.")
        ProviderPicker("Primary provider", state.provider, "settings_provider") { selected ->
            viewModel.selectProvider(selected)
        }
        if (state.provider == ProviderKind.CUSTOM) {
            SecretField("Custom provider API key", state.apiKey, state.revealKey, "settings_api_key",
                { value -> viewModel.edit { it.copy(apiKey = value) } },
                { viewModel.edit { it.copy(revealKey = !it.revealKey) } }, true)
        }
        OutlinedTextField(state.model, { value -> viewModel.edit { it.copy(model = value) } },
            label = { Text("Model ID") }, modifier = Modifier.fillMaxWidth().testTag("settings_model"))
        val suggestedModels = when (state.provider) {
            ProviderKind.OPENROUTER -> listOf("meta-llama/llama-3.3-70b-instruct:free", "qwen/qwen-2.5-72b-instruct:free", "deepseek/deepseek-r1:free")
            ProviderKind.GEMINI -> listOf("gemini-2.0-flash")
            ProviderKind.GROQ -> listOf("llama-3.3-70b-versatile")
            ProviderKind.OPENAI -> listOf("gpt-4o-mini")
            ProviderKind.CUSTOM -> emptyList()
        }
        if (suggestedModels.isNotEmpty()) {
            Text("Suggested models")
            suggestedModels.forEachIndexed { index, model ->
                OutlinedButton(onClick = { viewModel.edit { it.copy(model = model) } },
                    modifier = Modifier.fillMaxWidth().testTag("settings_suggested_model_" + index)) {
                    Text(model)
                }
            }
        }
        if (state.provider == ProviderKind.OPENROUTER) {
            OutlinedButton(onClick = viewModel::loadOpenRouterModels, enabled = !state.loadingModels,
                modifier = Modifier.testTag("settings_load_models")) { Text(if (state.loadingModels) "Loading models…" else "Load tool-capable OpenRouter models") }
            state.models.take(30).forEachIndexed { index, model ->
                OutlinedButton(onClick = { viewModel.edit { it.copy(model = model) } },
                    modifier = Modifier.fillMaxWidth().testTag("settings_model_option_" + index)) { Text(model) }
            }
            Text("Free-provider notice: OpenRouter free model availability and rate limits vary.")
        }
        if (state.provider == ProviderKind.CUSTOM) {
            OutlinedTextField(state.baseUrl, { value -> viewModel.edit { it.copy(baseUrl = value) } },
                label = { Text("HTTPS base URL") }, modifier = Modifier.fillMaxWidth().testTag("settings_base_url"))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = viewModel::save, modifier = Modifier.testTag("settings_save")) { Text("Save settings") }
            OutlinedButton(onClick = viewModel::testConnection, modifier = Modifier.testTag("settings_test_connection")) { Text("Test connection") }
        }
        SettingSwitch("Automatic provider fallback", state.fallbackEnabled, "settings_fallback_enabled") { value -> viewModel.edit { it.copy(fallbackEnabled = value) } }
        Text("When enabled, PocketMind tries the selected provider first, then every other configured provider.")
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
        Text("Privacy")
        SettingSwitch("Private data: don’t send to online AI", state.blockPrivateData, "settings_block_private_data") { value ->
            viewModel.edit { it.copy(blockPrivateData = value) }
        }
        Text("When enabled, email addresses and phone numbers are masked before provider requests. OTPs, PINs, payment-card and account numbers are always masked. Turning this off lets the AI see full phone numbers and emails.")
        SettingSwitch("Redact personal data before sending", state.redactPersonalData, "settings_redact_personal_data") { value ->
            viewModel.edit { it.copy(redactPersonalData = value) }
        }
        Text("Doctor", style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
        OutlinedButton(onClick = viewModel::runDoctor, modifier = Modifier.testTag("settings_doctor_run")) {
            Text("Run live Doctor")
        }
        Text(state.doctorStatus, modifier = Modifier.testTag("settings_doctor_status"))
        Text("Python runtime self-test")
        OutlinedButton(onClick = viewModel::runPythonSelfTest, modifier = Modifier.testTag("settings_python_selftest")) {
            Text("Run isolated Python + SQLite self-test")
        }
        Text(state.pythonStatus, modifier = Modifier.testTag("settings_python_status"))
        Text(state.status, modifier = Modifier.testTag("settings_status"))
        OutlinedButton(onClick = onOpenSetup, modifier = Modifier.testTag("open_setup_button")) { Text("Permissions and setup") }
    }
}

@Composable
private fun ProviderPicker(label: String, selected: ProviderKind, tag: String, onSelected: (ProviderKind) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row {
        Text(label + ": ")
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.testTag(tag)) { Text(selected.name) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            ProviderKind.values().forEach { kind ->
                DropdownMenuItem(text = { Text(kind.name) }, onClick = { onSelected(kind); expanded = false })
            }
        }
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
