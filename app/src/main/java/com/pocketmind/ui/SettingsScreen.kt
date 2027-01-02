package com.pocketmind.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.pocketmind.ProviderKind

@Composable
fun SettingsScreen(viewModel: SettingsViewModel, onOpenSetup: () -> Unit, onOpenManagement: () -> Unit = {}) {
    val state by viewModel.state.collectAsState()
    var modelSearch by remember { mutableStateOf("") }
    var confirmCacheClear by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val wallpaperPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                viewModel.setChatWallpaper(uri.toString())
            }.onFailure { error ->
                viewModel.edit { it.copy(status = "Could not use this wallpaper: ${error.message ?: "permission unavailable"}") }
            }
        }
    }
    LaunchedEffect(viewModel) { viewModel.refreshStorage() }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 18.dp)
            .testTag("settings_screen"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Settings", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Tune your AI workspace, privacy and connected services.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.primaryContainer
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("POCKETMIND CONTROL CENTER", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold)
                Text(state.provider.name.replace('_', ' '), style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold)
                Text("Your active AI provider", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f))
                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)) {
                    Text("🔒  Keys are encrypted on this device", modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        SettingsSection("AI PROVIDER", "Choose the model that powers your assistant.") {
            ProviderPicker("Primary provider", state.provider, "settings_provider") { viewModel.selectProvider(it) }
            Text("Provider credentials", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text("Add keys for any providers you want available for automatic fallback.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SecretField("Gemini API key", state.geminiApiKey, state.revealKey, "settings_gemini_key",
                { value -> viewModel.edit { it.copy(geminiApiKey = value, apiKey = if (it.provider == ProviderKind.GEMINI) value else it.apiKey) } },
                { viewModel.edit { it.copy(revealKey = !it.revealKey) } }, true)
            SecretField("Groq API key", state.groqApiKey, state.revealKey, "settings_groq_key",
                { value -> viewModel.edit { it.copy(groqApiKey = value, apiKey = if (it.provider == ProviderKind.GROQ) value else it.apiKey) } },
                { viewModel.edit { it.copy(revealKey = !it.revealKey) } }, true)
            SecretField("OpenRouter API key", state.openrouterApiKey, state.revealKey, "settings_openrouter_key",
                { value -> viewModel.edit { it.copy(openrouterApiKey = value, apiKey = if (it.provider == ProviderKind.OPENROUTER) value else it.apiKey) } },
                { viewModel.edit { it.copy(revealKey = !it.revealKey) } }, true)
            SecretField("OpenAI API key", state.openaiApiKey, state.revealKey, "settings_openai_key",
                { value -> viewModel.edit { it.copy(openaiApiKey = value, apiKey = if (it.provider == ProviderKind.OPENAI) value else it.apiKey) } },
                { viewModel.edit { it.copy(revealKey = !it.revealKey) } }, true)
            if (state.provider == ProviderKind.CUSTOM) {
                SecretField("Custom provider API key", state.apiKey, state.revealKey, "settings_api_key",
                    { value -> viewModel.edit { it.copy(apiKey = value, customApiKey = if (it.provider == ProviderKind.CUSTOM) value else it.customApiKey) } },
                    { viewModel.edit { it.copy(revealKey = !it.revealKey) } }, true)
            }
            Text("Gemini, Groq and OpenRouter may offer free-tier models subject to quotas. OpenAI API usage generally requires billing.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(state.model, { value -> viewModel.edit { it.copy(model = value) } },
                label = { Text("Model ID") }, modifier = Modifier.fillMaxWidth().testTag("settings_model"),
                shape = RoundedCornerShape(16.dp), singleLine = true)
            val suggestedModels = when (state.provider) {
                ProviderKind.OPENROUTER -> listOf("meta-llama/llama-3.3-70b-instruct:free", "qwen/qwen-2.5-72b-instruct:free", "deepseek/deepseek-r1:free")
                ProviderKind.GEMINI -> listOf("gemini-2.0-flash")
                ProviderKind.GROQ -> listOf("llama-3.3-70b-versatile")
                ProviderKind.OPENAI -> listOf("gpt-4o-mini")
                ProviderKind.CUSTOM -> emptyList()
            }
            if (suggestedModels.isNotEmpty()) {
                Text("QUICK MODEL PICKS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    suggestedModels.forEachIndexed { index, model ->
                        OutlinedButton(onClick = { viewModel.edit { it.copy(model = model) } },
                            modifier = Modifier.fillMaxWidth().testTag("settings_suggested_model_" + index)) {
                            Text(model, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (state.provider == ProviderKind.OPENROUTER) {
                OutlinedButton(onClick = viewModel::loadOpenRouterModels, enabled = !state.loadingModels,
                    modifier = Modifier.fillMaxWidth().testTag("settings_load_models")) {
                    Text(if (state.loadingModels) "Loading models…" else "Discover tool-capable models")
                }
                if (state.models.isNotEmpty()) {
                    Text("MODEL LIBRARY · ${state.models.size} RESULTS", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = modelSearch, onValueChange = { modelSearch = it },
                        modifier = Modifier.fillMaxWidth().testTag("settings_model_search"),
                        label = { Text("Search model IDs") }, singleLine = true,
                        shape = RoundedCornerShape(14.dp)
                    )
                    val visibleModels = state.models.filter { it.contains(modelSearch.trim(), ignoreCase = true) }
                    Text("${visibleModels.size} matching models", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    visibleModels.forEachIndexed { index, model ->
                        OutlinedButton(onClick = { viewModel.edit { it.copy(model = model) } },
                            modifier = Modifier.fillMaxWidth().testTag("settings_model_option_" + index)) {
                            Text(model, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (visibleModels.isEmpty()) Text("No models match this search.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                Text("Free model availability and rate limits can change.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (state.provider == ProviderKind.CUSTOM) {
                OutlinedTextField(state.baseUrl, { value -> viewModel.edit { it.copy(baseUrl = value, customBaseUrl = if (it.provider == ProviderKind.CUSTOM) value else it.customBaseUrl) } },
                    label = { Text("HTTPS base URL") }, modifier = Modifier.fillMaxWidth().testTag("settings_base_url"),
                    shape = RoundedCornerShape(16.dp), singleLine = true)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = viewModel::save, modifier = Modifier.weight(1f).testTag("settings_save")) { Text("Save changes") }
                OutlinedButton(onClick = viewModel::testConnection, modifier = Modifier.weight(1f).testTag("settings_test_connection")) {
                    Text("Test connection")
                }
            }
        }

        SettingsSection("RELIABILITY", "Keep your assistant available when a provider is busy.") {
            SettingSwitch("Automatic provider fallback",
                "Try another configured provider if the primary one fails.", state.fallbackEnabled, "settings_fallback_enabled") {
                value -> viewModel.edit { it.copy(fallbackEnabled = value) }
            }
            Text("PocketMind tries your selected provider first, then other configured providers.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SettingsSection("WEB SEARCH", "Choose how PocketMind looks up current information.") {
            var webExpanded by remember { mutableStateOf(false) }
            OutlinedButton(onClick = { webExpanded = true }, modifier = Modifier.fillMaxWidth().testTag("settings_web_provider")) {
                Text("Search provider: ${state.webSearchProvider}")
            }
            DropdownMenu(expanded = webExpanded, onDismissRequest = { webExpanded = false }) {
                listOf("DUCKDUCKGO", "BRAVE", "TAVILY").forEach { provider ->
                    DropdownMenuItem(text = { Text(provider) }, onClick = {
                        viewModel.edit { it.copy(webSearchProvider = provider) }; webExpanded = false
                    })
                }
            }
            Text("DuckDuckGo needs no key. Brave and Tavily keys can be used as fallbacks when configured.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SecretField("Brave Search API key", state.braveSearchKey, false, "settings_brave_key",
                { value -> viewModel.edit { it.copy(braveSearchKey = value) } }, {}, false)
            SecretField("Tavily API key", state.tavilySearchKey, false, "settings_tavily_key",
                { value -> viewModel.edit { it.copy(tavilySearchKey = value) } }, {}, false)
        }

        SettingsSection("PRIVACY & DATA", "Control what personal information is shared with online AI.") {
            SettingSwitch("Block private data",
                "Mask email addresses and phone numbers before provider requests.", state.blockPrivateData,
                "settings_block_private_data") { value -> viewModel.edit { it.copy(blockPrivateData = value) } }
            SettingSwitch("Redact personal data",
                "Apply PocketMind's personal-data redaction before sending.", state.redactPersonalData,
                "settings_redact_personal_data") { value -> viewModel.edit { it.copy(redactPersonalData = value) } }
            Text("OTPs, PINs, payment-card numbers and account numbers are always masked. Turning off private-data blocking allows full phone numbers and email addresses to reach the AI provider.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        PresentationLanguagePreview()

        SettingsSection("CHAT APPEARANCE", "Choose a personal image to display behind your chat messages.") {
            Text(
                if (state.chatWallpaperUri.isNotBlank()) "A custom wallpaper is selected."
                else "No custom wallpaper selected. PocketMind's default chat background is active.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = { wallpaperPicker.launch(arrayOf("image/png", "image/jpeg")) },
                modifier = Modifier.fillMaxWidth().testTag("chat_wallpaper_choose")
            ) {
                Text(if (state.chatWallpaperUri.isBlank()) "Choose PNG or JPG wallpaper" else "Change chat wallpaper")
            }
            if (state.chatWallpaperUri.isNotBlank()) {
                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.contentResolver.releasePersistableUriPermission(
                                Uri.parse(state.chatWallpaperUri), Intent.FLAG_GRANT_READ_URI_PERMISSION
                            )
                        }
                        viewModel.setChatWallpaper(null)
                    },
                    modifier = Modifier.fillMaxWidth().testTag("chat_wallpaper_remove")
                ) { Text("Remove wallpaper") }
            }
            Text("The image stays in its original location on your device. PocketMind keeps read access so it remains available after restarting the app.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SettingsSection("APP & DATA", "Manage device permissions, saved information and local storage.") {
            OutlinedButton(onClick = onOpenSetup, modifier = Modifier.fillMaxWidth().testTag("open_setup_button")) {
                Text("Permissions and setup")
            }
            OutlinedButton(onClick = onOpenManagement, modifier = Modifier.fillMaxWidth().testTag("open_management_button")) {
                Text("Manage saved items")
            }
        }

        SettingsSection("STORAGE", "See what PocketMind stores on this device. Your database and saved conversations are never cleared by cache cleanup.") {
            StorageMetric("Database", state.databaseBytes, "pocketmind.db + SQLite journal")
            StorageMetric("Attachments", state.attachmentBytes,
                if (state.attachmentBytes == 0L) "No persistent attachment files" else "Files in PocketMind attachment storage")
            StorageMetric("Temporary cache", state.cacheBytes, "Safe to clear; temporary files only")
            OutlinedButton(onClick = viewModel::refreshStorage, enabled = !state.refreshingStorage,
                modifier = Modifier.fillMaxWidth().testTag("storage_refresh")) {
                Text(if (state.refreshingStorage) "Refreshing…" else "Refresh storage")
            }
            Button(onClick = { confirmCacheClear = true }, enabled = state.cacheBytes > 0L,
                modifier = Modifier.fillMaxWidth().testTag("storage_clear_cache")) {
                Text("Clear temporary cache")
            }
            Text(state.storageStatus, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("storage_status"))
        }

        if (confirmCacheClear) {
            AlertDialog(
                onDismissRequest = { confirmCacheClear = false },
                title = { Text("Clear temporary cache?") },
                text = { Text("Only temporary files in PocketMind's cache will be deleted. Your database, chats, settings, API keys and attachments will remain untouched.") },
                confirmButton = {
                    TextButton(onClick = { confirmCacheClear = false; viewModel.clearCache() }) { Text("Clear cache") }
                },
                dismissButton = { TextButton(onClick = { confirmCacheClear = false }) { Text("Cancel") }
                }
            )
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("SETTINGS STATUS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold)
                Text(state.status, modifier = Modifier.testTag("settings_status"), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Text("PocketMind · Private by design", modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun StorageMetric(label: String, bytes: Long, detail: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(formatStorageSize(bytes), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
}

internal fun formatStorageSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val units = listOf("KB", "MB", "GB", "TB")
    var size = bytes.toDouble()
    var unit = -1
    do { size /= 1024.0; unit++ } while (size >= 1024.0 && unit < units.lastIndex)
    return String.format(java.util.Locale.US, "%.1f %s", size, units[unit])
}

@Composable
private fun SettingsSection(title: String, subtitle: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content()
        }
    }
}

@Composable
private fun ProviderPicker(label: String, selected: ProviderKind, tag: String, onSelected: (ProviderKind) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.testTag(tag)) {
            Text(selected.name.replace('_', ' '))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            ProviderKind.values().forEach { kind ->
                DropdownMenuItem(text = { Text(kind.name.replace('_', ' ')) }, onClick = { onSelected(kind); expanded = false })
            }
        }
    }
}

@Composable
private fun SecretField(label: String, value: String, reveal: Boolean, tag: String,
                        onValue: (String) -> Unit, onReveal: () -> Unit, allowReveal: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        OutlinedTextField(value, onValue, label = { Text(label) }, singleLine = true,
            visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth().testTag(tag), shape = RoundedCornerShape(15.dp))
        if (allowReveal) {
            TextButton(onClick = onReveal, modifier = Modifier.testTag(tag + "_reveal")) {
                Text(if (reveal) "Hide key" else "Reveal key")
            }
        }
    }
}

@Composable
private fun SettingSwitch(label: String, supportingText: String, checked: Boolean, tag: String,
                          onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(supportingText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChecked, modifier = Modifier.testTag(tag))
    }
}
