package com.pocketmind.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocketmind.AgentRunner
import com.pocketmind.DataSync
import com.pocketmind.CaptureSanitizer
import com.pocketmind.EncryptedProviderKeyStore
import com.pocketmind.LocalAnswerEngine
import com.pocketmind.LocalConversationResponder
import com.pocketmind.LocalIntent
import com.pocketmind.PocketMindLearning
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
    private var localConversationContext: LocalIntent? = null

    init {
        viewModelScope.launch {
            // Scrub legacy chat rows in bounded pages before showing or forwarding them.
            var beforeId = Long.MAX_VALUE
            while (true) {
                val batch = dao.chatMessagesBefore(beforeId, 100)
                if (batch.isEmpty()) break
                batch.forEach { item ->
                    val safe = CaptureSanitizer.safeText(item.content, 8000)
                    if (safe != item.content) dao.updateChatMessageContent(item.id, safe)
                }
                beforeId = batch.minOf { it.id }
                if (batch.size < 100) break
            }
            dao.observeChatMessages().collect { _messages.value = it }
        }
    }

    fun send(rawText: String) {
        val text = rawText.trim()
        if (text.isBlank() || text.length > 4000 || _sending.value) return
        viewModelScope.launch {
            _sending.value = true
            _error.value = false
            _status.value = "Preparing request…"
            try {
                val toolRegistry = createToolRegistry()
                // Handle supported local reads and calculations with the Kotlin engine first.
                // No embedded scripting runtime is required; unsupported requests continue to the provider agent.
                val answerEngine = LocalAnswerEngine(toolRegistry)
                val learning = PocketMindLearning(dao)
                val localResult = answerEngine.answer(text, localConversationContext)
                if (localResult.handled) {
                    localResult.nextContext?.let { learning.learn(text, it.kind) }
                    localConversationContext = localResult.nextContext
                    saveChatMessage("user", text)
                    saveChatMessage("assistant", localResult.response.orEmpty())
                    lastFailedMessage = null
                    _status.value = "Answered locally on this device"
                    return@launch
                }
                // Try learned read-only phrasing only after the deterministic parser declines.
                val learnedIntent = learning.predict(text)
                if (learnedIntent != null) {
                    val learnedResult = answerEngine.answerPlanned(learnedIntent)
                    if (learnedResult.handled) {
                        localConversationContext = learnedResult.nextContext
                        saveChatMessage("user", text)
                        saveChatMessage("assistant", learnedResult.response.orEmpty())
                        lastFailedMessage = null
                        _status.value = "Matched a learned local request"
                        return@launch
                    }
                }
                localConversationContext = null
                val casualReply = LocalConversationResponder.reply(text)
                if (casualReply != null) {
                    saveChatMessage("user", text)
                    saveChatMessage("assistant", casualReply)
                    lastFailedMessage = null
                    _status.value = "Answered locally"
                    return@launch
                }
                val preferred = runCatching { ProviderKind.valueOf(settings.getString("provider", ProviderKind.OPENROUTER.name)!!) }.getOrDefault(ProviderKind.OPENROUTER)
                val order = if (settings.getBoolean("fallback_enabled", true)) listOf(preferred, ProviderKind.GEMINI, ProviderKind.GROQ, ProviderKind.OPENROUTER, ProviderKind.OPENAI).distinct() else listOf(preferred)
                fun defaultModel(kind: ProviderKind) = when (kind) {
                    ProviderKind.GEMINI -> "gemini-2.0-flash"
                    ProviderKind.GROQ -> "llama-3.3-70b-versatile"
                    ProviderKind.OPENROUTER -> "meta-llama/llama-3.3-70b-instruct:free"
                    ProviderKind.OPENAI -> "gpt-4o-mini"
                    ProviderKind.CUSTOM -> settings.getString("model", "").orEmpty()
                }
                val configured = order.mapNotNull { kind ->
                    val key = if (kind == ProviderKind.CUSTOM) keyStore.read("primary").orEmpty() else keyStore.read(kind.name.lowercase()).orEmpty()
                    if (key.isBlank()) null else {
                        val model = if (kind == preferred) settings.getString("model", "").orEmpty().ifBlank { defaultModel(kind) } else defaultModel(kind)
                        val base = if (kind == preferred) settings.getString("base_url", kind.endpoint).orEmpty().ifBlank { kind.endpoint } else kind.endpoint
                        ProviderConfig(kind, base, model, key)
                    }
                }
                val config = configured.firstOrNull()?.validated()
                    ?: throw IllegalStateException("Add at least one Gemini, Groq, OpenRouter or OpenAI API key in Settings.")
                val fallback = configured.drop(1).map { it.validated() }
                val prior = JSONArray()
                dao.recentChatMessages(40).asReversed().forEach { item -> prior.put(JSONObject().put("role", item.role).put("content", item.content)) }
                saveChatMessage("user", text)
                _status.value = "Thinking…"
                val runner = AgentRunner(
                    ProviderClient(), toolRegistry,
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
                }, fallback = fallback, onToolStatus = { toolStatus -> _status.value = toolStatus })
                saveChatMessage("assistant", result.response)
                lastFailedMessage = null
                _status.value = "Ready"
            } catch (e: Exception) {
                lastFailedMessage = text
                _error.value = true
                _status.value = "Request failed: " + (e.message ?: "unknown error").take(180)
                settings.edit().putString("last_provider_error", _status.value).apply()
            } finally { _sending.value = false }
        }
    }

    private suspend fun saveChatMessage(role: String, content: String) {
        dao.insertChatMessage(ChatMessageEntity(role = role, content = CaptureSanitizer.safeText(content, 8000)))
    }

    private fun createToolRegistry(): ToolRegistry = ToolRegistry(
        dao,
        context = appContext,
        beforeInboxRead = { DataSync(appContext, dao).sync("before_inbox_tool") },
        webTools = WebToolService(
            apiKeyProvider = { runCatching { keyStore.read("web_search") }.getOrNull() },
            providerProvider = { settings.getString("web_search_provider", "DUCKDUCKGO") ?: "DUCKDUCKGO" },
            fallbackApiKeyProvider = { provider -> runCatching { keyStore.read("web_" + provider.lowercase()) ?: keyStore.read("web_search") }.getOrNull() }
        ),
        scheduleReminder = { id, triggerAt, title ->
            ReminderAlarmScheduler.schedule(appContext, ReminderAlarmScheduler.KIND_REMINDER, id, triggerAt, title)
        },
        scheduleAlarm = { id, triggerAt, label, isTimer ->
            ReminderAlarmScheduler.schedule(appContext, if (isTimer) ReminderAlarmScheduler.KIND_TIMER else ReminderAlarmScheduler.KIND_ALARM, id, triggerAt, label)
            ReminderAlarmScheduler.launchClockIntent(appContext, triggerAt, label, isTimer)
        }
    )

    fun retry() { lastFailedMessage?.let(::send) }
    fun resolveConfirmation(approved: Boolean) { confirmationResult?.takeIf { it.isActive }?.complete(approved); _confirmation.value = null }
    fun clearConversation() {
        if (_sending.value) return
        viewModelScope.launch { dao.clearChatMessages(); lastFailedMessage = null; localConversationContext = null; _error.value = false; _status.value = "Conversation cleared" }
    }
    override fun onCleared() { confirmationResult?.cancel(); super.onCleared() }
}
