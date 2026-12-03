package com.pocketmind.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocketmind.AgentRunner
import com.pocketmind.EncryptedProviderKeyStore
import com.pocketmind.ProviderClient
import com.pocketmind.ProviderConfig
import com.pocketmind.ProviderKind
import com.pocketmind.ReminderAlarmScheduler
import com.pocketmind.ToolRegistry
import com.pocketmind.WebToolService
import com.pocketmind.data.ChatMessageEntity
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext: Application = application
    private val dao = PocketMindDatabase.get(application).dao()
    private val settings = application.getSharedPreferences("agent_settings", Application.MODE_PRIVATE)
    private val keyStore = EncryptedProviderKeyStore(application.applicationContext)
    private val _messages = MutableStateFlow<List<ChatMessageEntity>>(emptyList())
    val messages: StateFlow<List<ChatMessageEntity>> = _messages.asStateFlow()
    private val _sending = MutableStateFlow(false)
    val sending: StateFlow<Boolean> = _sending.asStateFlow()
    private val _status = MutableStateFlow("Ready")
    val status: StateFlow<String> = _status.asStateFlow()
    private val _error = MutableStateFlow(false)
    val error: StateFlow<Boolean> = _error.asStateFlow()
    private val _confirmation = MutableStateFlow<String?>(null)
    val confirmation: StateFlow<String?> = _confirmation.asStateFlow()
    private var confirmationResult: CompletableDeferred<Boolean>? = null
    private var lastFailedMessage: String? = null

    init { viewModelScope.launch { dao.observeChatMessages().collect { _messages.value = it } } }

    fun send(rawText: String) {
        val text = rawText.trim()
        if (text.isBlank() || text.length > 4000 || _sending.value) return
        viewModelScope.launch {
            _sending.value = true
            _error.value = false
            _status.value = "Preparing request…"
            try {
                val kind = runCatching { ProviderKind.valueOf(settings.getString("provider", ProviderKind.OPENROUTER.name)!!) }.getOrDefault(ProviderKind.OPENROUTER)
                val key = keyStore.read("primary").orEmpty()
                val model = settings.getString("model", "").orEmpty()
                val baseUrl = settings.getString("base_url", kind.endpoint).orEmpty().ifBlank { kind.endpoint }
                val config = ProviderConfig(kind, baseUrl, model, key).validated()
                val fallback = if (settings.getBoolean("fallback_enabled", false)) {
                    val fallbackKind = runCatching { ProviderKind.valueOf(settings.getString("fallback_provider", "GROQ")!!) }.getOrDefault(ProviderKind.GROQ)
                    val fallbackKey = keyStore.read("fallback").orEmpty()
                    val fallbackModel = settings.getString("fallback_model", "").orEmpty()
                    if (fallbackKey.isNotBlank() && fallbackModel.isNotBlank())
                        ProviderConfig(fallbackKind, settings.getString("fallback_base_url", fallbackKind.endpoint).orEmpty(), fallbackModel, fallbackKey).validated()
                    else null
                } else null
                val prior = JSONArray()
                dao.recentChatMessages(40).asReversed().forEach { item -> prior.put(JSONObject().put("role", item.role).put("content", item.content)) }
                dao.insertChatMessage(ChatMessageEntity(role = "user", content = text))
                _status.value = "Thinking…"
                val webTools = WebToolService(
                    apiKeyProvider = { runCatching { keyStore.read("web_search") }.getOrNull() },
                    providerProvider = { settings.getString("web_search_provider", "BRAVE") ?: "BRAVE" }
                )
                val runner = AgentRunner(
                    ProviderClient(), ToolRegistry(
                        dao,
                        webTools = webTools,
                        scheduleReminder = { id, triggerAt, title ->
                            ReminderAlarmScheduler.schedule(appContext, ReminderAlarmScheduler.KIND_REMINDER, id, triggerAt, title)
                        },
                        scheduleAlarm = { id, triggerAt, label, isTimer ->
                            ReminderAlarmScheduler.schedule(appContext, if (isTimer) ReminderAlarmScheduler.KIND_TIMER else ReminderAlarmScheduler.KIND_ALARM, id, triggerAt, label)
                            ReminderAlarmScheduler.launchClockIntent(appContext, triggerAt, label, isTimer)
                        }
                    ),
                    blockPrivateData = settings.getBoolean("block_private_data", true),
                    redactPersonalData = settings.getBoolean("redact_personal_data", true)
                )
                val result = runner.runTurn(prior, text, config, confirmWrite = { call ->
                    val deferred = CompletableDeferred<Boolean>()
                    confirmationResult = deferred
                    _confirmation.value = "PocketMind wants to run ‘" + call.name + "’ and change local data.\n\n" + call.arguments.toString().take(700)
                    try { deferred.await() } finally {
                        if (confirmationResult === deferred) confirmationResult = null
                        _confirmation.value = null
                    }
                }, fallback = fallback)
                dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = result.response))
                lastFailedMessage = null
                _status.value = "Ready"
            } catch (e: Exception) {
                lastFailedMessage = text
                _error.value = true
                _status.value = "Request failed: " + (e.message ?: "unknown error").take(180)
            } finally { _sending.value = false }
        }
    }
    fun retry() { lastFailedMessage?.let(::send) }
    fun resolveConfirmation(approved: Boolean) { confirmationResult?.takeIf { it.isActive }?.complete(approved); _confirmation.value = null }
    fun clearConversation() {
        if (_sending.value) return
        viewModelScope.launch { dao.clearChatMessages(); lastFailedMessage = null; _error.value = false; _status.value = "Conversation cleared" }
    }
    override fun onCleared() { confirmationResult?.cancel(); super.onCleared() }
}
