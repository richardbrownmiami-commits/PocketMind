package com.pocketmind.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocketmind.AgentRunner
import com.pocketmind.DataSync
import com.pocketmind.EncryptedProviderKeyStore
import com.pocketmind.LocalAnswerEngine
import com.pocketmind.LocalConversationResponder
import com.pocketmind.LocalIntent
import com.pocketmind.MicroPythonEngine
import com.pocketmind.MicroPythonPlanValidator
import com.pocketmind.MicroPythonRoute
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
    private var microPythonContext: JSONObject? = null

    init { viewModelScope.launch { dao.observeChatMessages().collect { _messages.value = it } } }

    fun send(rawText: String) {
        val text = rawText.trim()
        if (text.isBlank() || text.length > 4000 || _sending.value) return
        viewModelScope.launch {
            _sending.value = true
            _error.value = false
            _status.value = "Preparing request…"
            try {
                val toolRegistry = createToolRegistry()
                // Route recognized local-data questions through the step-by-step Kotlin
                // column/filter flow before any planner can execute a device-data lookup.
                val localFirst = LocalAnswerEngine(toolRegistry).answer(text, localConversationContext)
                if (localFirst.handled) {
                    localConversationContext = localFirst.nextContext
                    microPythonContext = null
                    dao.insertChatMessage(ChatMessageEntity(role = "user", content = text))
                    dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = localFirst.response.orEmpty()))
                    lastFailedMessage = null
                    _status.value = "Answered on this device (step-by-step local lookup)"
                    return@launch
                }
                _status.value = "Running on-device MicroPython planner…"
                val pythonResponse = runCatching { MicroPythonEngine.plan(appContext, text, microPythonContext) }.getOrNull()
                if (pythonResponse == null) {
                    microPythonContext = null
                    _status.value = "MicroPython unavailable; using Kotlin local fallback…"
                    val localResult = LocalAnswerEngine(toolRegistry).answer(text, localConversationContext)
                    if (localResult.handled) {
                        localConversationContext = localResult.nextContext
                        dao.insertChatMessage(ChatMessageEntity(role = "user", content = text))
                        dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = localResult.response.orEmpty()))
                        lastFailedMessage = null
                        _status.value = "Answered on this device (Kotlin fallback)"
                        return@launch
                    }
                    localConversationContext = null
                    val casualReply = LocalConversationResponder.reply(text)
                    if (casualReply != null) {
                        dao.insertChatMessage(ChatMessageEntity(role = "user", content = text))
                        dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = casualReply))
                        lastFailedMessage = null
                        _status.value = "Answered locally (Kotlin fallback)"
                        return@launch
                    }
                } else {
                    when (val route = MicroPythonPlanValidator.validate(pythonResponse)) {
                        is MicroPythonRoute.DeviceData -> {
                            microPythonContext = route.plan
                            localConversationContext = route.intent
                            val localResult = LocalAnswerEngine(toolRegistry).answerPlanned(route.intent)
                            if (localResult.handled) {
                                dao.insertChatMessage(ChatMessageEntity(role = "user", content = text))
                                dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = localResult.response.orEmpty()))
                                lastFailedMessage = null
                                _status.value = "Answered on this device (MicroPython plan)"
                                return@launch
                            }
                            microPythonContext = null
                            localConversationContext = null
                        }
                        is MicroPythonRoute.Calculation -> {
                            microPythonContext = null
                            localConversationContext = null
                            val result = LocalAnswerEngine(toolRegistry).answerPlanned(
                                LocalIntent(kind = com.pocketmind.LocalIntentKind.CALCULATION, expression = route.expression)
                            )
                            if (result.handled) {
                                dao.insertChatMessage(ChatMessageEntity(role = "user", content = text))
                                dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = result.response.orEmpty()))
                                lastFailedMessage = null
                                _status.value = "Calculated on this device (MicroPython plan)"
                                return@launch
                            }
                        }
                        is MicroPythonRoute.MemoryRecall -> {
                            microPythonContext = null
                            localConversationContext = null
                            val result = toolRegistry.execute("memory_recall", JSONObject().put("key", route.key))
                            val data = JSONObject(result.json).optJSONObject("data") ?: JSONObject()
                            val reply = if (result.succeeded && data.optBoolean("found")) {
                                "I remember: " + data.optString("value")
                            } else if (result.succeeded) {
                                "I don't have a saved memory for ‘" + route.key + "’."
                            } else {
                                "I couldn't read that saved memory."
                            }
                            dao.insertChatMessage(ChatMessageEntity(role = "user", content = text))
                            dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = reply))
                            lastFailedMessage = null
                            _status.value = "Recalled local memory"
                            return@launch
                        }
                        is MicroPythonRoute.DeviceAction -> {
                            microPythonContext = null
                            localConversationContext = null
                            dao.insertChatMessage(ChatMessageEntity(role = "user", content = text))
                            val deferred = CompletableDeferred<Boolean>()
                            confirmationResult = deferred
                            _confirmation.value = "PocketMind wants to make this change:\n\n" + route.confirmationText
                            val approved = try {
                                deferred.await()
                            } finally {
                                if (confirmationResult === deferred) confirmationResult = null
                                _confirmation.value = null
                            }
                            val reply = if (!approved) {
                                "Cancelled. No changes were made."
                            } else {
                                val result = toolRegistry.execute(route.toolName, route.arguments, confirmed = true)
                                if (result.succeeded) {
                                    route.confirmationText.removeSuffix("?") + "."
                                } else {
                                    "I couldn't schedule that: " + JSONObject(result.json).optString("error", "invalid time or details")
                                }
                            }
                            dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = reply))
                            lastFailedMessage = null
                            _status.value = if (approved) "Change saved locally after confirmation" else "Action cancelled"
                            return@launch
                        }
                        MicroPythonRoute.Conversation -> {
                            microPythonContext = null
                            localConversationContext = null
                            val casualReply = LocalConversationResponder.reply(text)
                            if (casualReply != null) {
                                dao.insertChatMessage(ChatMessageEntity(role = "user", content = text))
                                dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = casualReply))
                                lastFailedMessage = null
                                _status.value = "Answered locally (MicroPython route)"
                                return@launch
                            }
                        }
                        MicroPythonRoute.AiFallback -> {
                            microPythonContext = null
                            localConversationContext = null
                        }
                    }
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
                if (config == null) {
                    // A provider is an optional enhancement, never a prerequisite
                    // for using PocketMind's local chat and on-device tools.
                    val localReply = LocalConversationResponder.reply(text)
                        ?: "I can help with local calculations, reminders, and questions about your captured calls, SMS, and notifications. I don't have an offline generative model for that open-ended question, but you can still use those local features without setting up an AI key."
                    dao.insertChatMessage(ChatMessageEntity(role = "user", content = text))
                    dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = localReply))
                    lastFailedMessage = null
                    _status.value = "Answered locally — no AI key required"
                    return@launch
                }
                val fallback = configured.drop(1).map { it.validated() }
                val prior = JSONArray()
                dao.recentChatMessages(40).asReversed().forEach { item -> prior.put(JSONObject().put("role", item.role).put("content", item.content)) }
                dao.insertChatMessage(ChatMessageEntity(role = "user", content = text))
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
                dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = result.response))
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
        viewModelScope.launch { dao.clearChatMessages(); lastFailedMessage = null; localConversationContext = null; microPythonContext = null; _error.value = false; _status.value = "Conversation cleared" }
    }
    override fun onCleared() { confirmationResult?.cancel(); super.onCleared() }
}
