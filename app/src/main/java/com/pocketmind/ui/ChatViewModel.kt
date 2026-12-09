package com.pocketmind.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocketmind.EncryptedProviderKeyStore
import com.pocketmind.LocalAnswerEngine
import com.pocketmind.LocalConversationResponder
import com.pocketmind.LocalIntent
import com.pocketmind.MicroPythonEngine
import com.pocketmind.MicroPythonPlanValidator
import com.pocketmind.MicroPythonRoute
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
                val memoryKey = Regex("(?:recall|what do you remember about|what did i ask you to remember|what did i save about|my saved memory about)\\s+(.+)", RegexOption.IGNORE_CASE)
                    .find(text)?.groupValues?.get(1)?.trim()?.trimEnd('?', '.')?.takeIf { it.isNotBlank() && it.length <= 80 }
                if (memoryKey != null) {
                    val result = toolRegistry.execute("memory_recall", JSONObject().put("key", memoryKey))
                    val data = JSONObject(result.json).optJSONObject("data") ?: JSONObject()
                    val reply = if (result.succeeded && data.optBoolean("found")) "I remember: " + data.optString("value")
                        else if (result.succeeded) "I don't have a saved memory for ‘" + memoryKey + "’."
                        else "I couldn't read that saved memory."
                    dao.insertChatMessage(ChatMessageEntity(role = "user", source = "user", content = text))
                    dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "local", content = reply))
                    lastFailedMessage = null
                    _status.value = "Recalled local memory"
                    return@launch
                }
                val fetchUrl = Regex("(?:fetch|read|open)\\s+(https://[^\\s]+)", RegexOption.IGNORE_CASE)
                    .find(text)?.groupValues?.get(1)?.trimEnd('.', ',', ')', ']')
                val searchQuery = Regex("(?:search(?: the)? web for|search for|look up)\\s+(.+)", RegexOption.IGNORE_CASE)
                    .find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() && it.length <= 200 }
                if (fetchUrl != null || searchQuery != null) {
                    val result = if (fetchUrl != null) toolRegistry.execute("web_fetch", JSONObject().put("url", fetchUrl))
                        else toolRegistry.execute("web_search", JSONObject().put("query", searchQuery))
                    val data = JSONObject(result.json).optJSONObject("data") ?: JSONObject()
                    val reply = if (!result.succeeded) {
                        "I couldn't complete that web request: " + JSONObject(result.json).optString("error", "web service unavailable")
                    } else if (fetchUrl != null) {
                        "Fetched " + data.optString("url", fetchUrl) + ".\n" + data.optString("content", "No readable page text was returned.").take(5000)
                    } else {
                        val rows = data.optJSONArray("results") ?: JSONArray()
                        if (rows.length() == 0) "The web search returned no results."
                        else (0 until rows.length()).joinToString("\n\n") { index ->
                            val row = rows.getJSONObject(index)
                            (index + 1).toString() + ". " + row.optString("title") + "\n" + row.optString("url") + "\n" + row.optString("snippet", row.optString("description"))
                        }
                    }
                    dao.insertChatMessage(ChatMessageEntity(role = "user", source = "user", content = text))
                    dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "local", content = reply))
                    lastFailedMessage = null
                    _status.value = if (result.succeeded) "Web request completed locally" else "Web request failed"
                    return@launch
                }
                if (Regex("\\b(?:what|show|list|check|read|any|do i have|how many|are|is|can you|could you|tell me about)\\b.*\\breminders?\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
                    val rows = dao.pendingReminders()
                    val reply = if (rows.isEmpty()) "You have no pending reminders saved in PocketMind."
                    else "You have " + rows.size + " pending reminder(s): " + rows.joinToString("; ") { it.title + " (at " + java.time.Instant.ofEpochMilli(it.triggerAt) + ")" }
                    dao.insertChatMessage(ChatMessageEntity(role = "user", source = "user", content = text))
                    dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "local", content = reply))
                    lastFailedMessage = null
                    _status.value = "Read saved reminders"
                    return@launch
                }
                if (Regex("\\b(?:what|show|list|check|read|any|do i have|how many)\\b.*\\b(?:alarms?|timers?)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
                    val rows = dao.enabledAlarms()
                    val reply = if (rows.isEmpty()) "You have no enabled alarms or timers saved in PocketMind."
                    else "You have " + rows.size + " enabled alarm(s) or timer(s): " + rows.joinToString("; ") { it.label + " (at " + java.time.Instant.ofEpochMilli(it.triggerAt) + ")" }
                    dao.insertChatMessage(ChatMessageEntity(role = "user", source = "user", content = text))
                    dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "local", content = reply))
                    lastFailedMessage = null
                    _status.value = "Read saved alarms and timers"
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
                        dao.insertChatMessage(ChatMessageEntity(role = "user", source = "user", content = text))
                        dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "local", content = localResult.response.orEmpty()))
                        lastFailedMessage = null
                        _status.value = "Answered on this device (Kotlin fallback)"
                        return@launch
                    }
                    localConversationContext = null
                    val casualReply = LocalConversationResponder.reply(text)
                    if (casualReply != null) {
                        dao.insertChatMessage(ChatMessageEntity(role = "user", source = "user", content = text))
                        dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "local", content = casualReply))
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
                                dao.insertChatMessage(ChatMessageEntity(role = "user", source = "user", content = text))
                                dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "local", content = localResult.response.orEmpty()))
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
                                dao.insertChatMessage(ChatMessageEntity(role = "user", source = "user", content = text))
                                dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "local", content = result.response.orEmpty()))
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
                            dao.insertChatMessage(ChatMessageEntity(role = "user", source = "user", content = text))
                            dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "local", content = reply))
                            lastFailedMessage = null
                            _status.value = "Recalled local memory"
                            return@launch
                        }
                        is MicroPythonRoute.DeviceAction -> {
                            microPythonContext = null
                            localConversationContext = null
                            dao.insertChatMessage(ChatMessageEntity(role = "user", source = "user", content = text))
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
                            dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "local", content = reply))
                            lastFailedMessage = null
                            _status.value = if (approved) "Change saved locally after confirmation" else "Action cancelled"
                            return@launch
                        }
                        MicroPythonRoute.Conversation -> {
                            microPythonContext = null
                            localConversationContext = null
                            val casualReply = LocalConversationResponder.reply(text)
                            if (casualReply != null) {
                                dao.insertChatMessage(ChatMessageEntity(role = "user", source = "user", content = text))
                                dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "local", content = casualReply))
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
                microPythonContext = null
                localConversationContext = null
                val localReply = LocalConversationResponder.reply(text)
                    ?: "I can work offline with PocketMind's saved SMS, calls, notifications, reminders, alarms, timers and memories. I can also search the web or fetch a public HTTPS page. I don't have an AI model enabled, so this request isn't supported by the local command handlers yet."
                dao.insertChatMessage(ChatMessageEntity(role = "user", source = "user", content = text))
                dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "local", content = localReply))
                lastFailedMessage = null
                _status.value = "Answered locally; no AI provider used"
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
