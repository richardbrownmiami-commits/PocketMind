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
import com.pocketmind.ConversationStateStore
import com.pocketmind.question.QuestionPipeline
import com.pocketmind.question.QuestionRoute
import com.pocketmind.question.PipelineResult
import com.pocketmind.data.AppLogEntity
import java.security.MessageDigest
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

data class ChatTurnReport(val question: String, val route: String, val sqlText: String, val sqlParameters: List<String>, val answerSource: String, val answer: String, val status: String, val error: String? = null)

class ChatViewModel(application: Application, testDatabase: PocketMindDatabase? = null, private val testMode: Boolean = false, private val closeTestDatabaseOnClear: Boolean = false) : AndroidViewModel(application) {
    private val appContext: Application = application
    private val database = testDatabase ?: PocketMindDatabase.get(application)
    private val dao = database.dao()
    private val settings = application.getSharedPreferences("agent_settings", Application.MODE_PRIVATE)
    private val keyStore = EncryptedProviderKeyStore(application.applicationContext)
    private val conversationStateStore = ConversationStateStore(application.getSharedPreferences(if (testMode) "question_pipeline_state_test" else "question_pipeline_state", Application.MODE_PRIVATE))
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

    init { viewModelScope.launch { dao.observeChatMessages().collect { _messages.value = it } } }

    fun send(rawText: String, onComplete: ((ChatTurnReport) -> Unit)? = null) {
        val text = rawText.trim()
        if (text.isBlank() || text.length > 4000 || _sending.value) return
        viewModelScope.launch {
            _sending.value = true
            _error.value = false
            _status.value = "Preparing request…"
            var pipelineResult: PipelineResult? = null
            try {
                val startedAt = System.currentTimeMillis()
                val pipelineState = conversationStateStore.load()
                val result = QuestionPipeline(dao, markNotificationsReported = !testMode).handle(text, pipelineState)
                pipelineResult = result
                conversationStateStore.save(pipelineState)
                val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
                val redacted = text.replace(Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"), "[email]")
                    .replace(Regex("\\+?\\d[\\d ()-]{6,}\\d"), "[number]").take(500)
                dao.insertAppLog(AppLogEntity(
                    timestamp = System.currentTimeMillis(), questionHash = digest, redactedText = redacted,
                    route = result.route.name, confidence = result.confidence,
                    reasons = "question-pipeline classifier", querySpecsJson = pipelineState.lastQuerySpecs.lastOrNull().orEmpty(),
                    sqlText = result.sqlText, argCount = result.argumentCount,
                    resultCount = result.facts?.count ?: 0,
                    answerSource = if (pipelineResult.route == QuestionRoute.DEVICE_DATA) "local" else "pipeline",
                    elapsedMs = System.currentTimeMillis() - startedAt
                ))
                dao.trimAppLog()
                if (pipelineResult.route == QuestionRoute.DEVICE_DATA) {
                    dao.insertChatMessage(ChatMessageEntity(role = "user", content = text, source = "local"))
                    dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = result.answer, source = "local"))
                    lastFailedMessage = null
                    _status.value = "Answered from on-device data"
                    return@launch
                }
                val toolRegistry = createToolRegistry()
                if (pipelineResult.route == QuestionRoute.CONVERSATION) {
                    val casualReply = LocalConversationResponder.reply(text)
                    if (casualReply != null) {
                        dao.insertChatMessage(ChatMessageEntity(role = "user", content = text, source = "local"))
                        dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = casualReply, source = "local"))
                        lastFailedMessage = null
                        _status.value = "Answered locally"
                        return@launch
                    }
                }
                if (pipelineResult.route == QuestionRoute.CONVERSATION) {
                    val casualReply = LocalConversationResponder.reply(text)
                    if (casualReply != null) {
                        dao.insertChatMessage(ChatMessageEntity(role = "user", content = text, source = "local"))
                        dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = casualReply, source = "local"))
                        lastFailedMessage = null
                        _status.value = "Answered locally"
                        return@launch
                    }
                }
                if (pipelineResult.route == QuestionRoute.CONVERSATION && !hasConfiguredProviderKey()) {
                    val response = when {
                        text.trim().equals("hi", true) || text.trim().startsWith("hello", true) || text.trim().startsWith("hey", true) -> "Hello! What would you like to work on?"
                        text.contains("thank", true) -> "You're welcome."
                        text.contains("how are you", true) -> "I'm here and ready to help."
                        else -> "I'm here. Tell me what you'd like help with."
                    }
                    dao.insertChatMessage(ChatMessageEntity(role = "user", content = text, source = "local"))
                    dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = response, source = "local"))
                    _status.value = "Ready"
                    return@launch
                }
                if (testMode && pipelineResult.route in setOf(QuestionRoute.KNOWLEDGE, QuestionRoute.DEVICE_ACTION, QuestionRoute.CONVERSATION)) {
                    dao.insertChatMessage(ChatMessageEntity(role = "user", content = text, source = "local"))
                    dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = "AI_REQUIRED — external AI, web, and device actions are blocked in this test.", source = "local"))
                    _status.value = "AI_REQUIRED — external calls blocked in test"
                    return@launch
                }
                if (pipelineResult.route == QuestionRoute.KNOWLEDGE && !hasConfiguredProviderKey()) {
                    _status.value = "Searching public sources…"
                    val answer = answerKnowledgeWithoutKey(text)
                    dao.insertChatMessage(ChatMessageEntity(role = "user", content = text, source = "web"))
                    dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = answer, source = "web"))
                    _status.value = "Answered from public web results"
                    return@launch
                }
                _status.value = "Checking on-device data…"
                val isCalculation = Regex("""^(?:what is|what's|whats|calculate|compute|work out|how much is)\s+""").containsMatchIn(text.lowercase())
                val localResult = if (pipelineResult.route == QuestionRoute.UNSURE && isCalculation)
                    LocalAnswerEngine(toolRegistry).answer(text, localConversationContext)
                else com.pocketmind.LocalEngineResult(handled = false)
                if (localResult.handled) {
                    localConversationContext = localResult.nextContext
                    dao.insertChatMessage(ChatMessageEntity(role = "user", content = text, source = "local"))
                    dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = localResult.response.orEmpty(), source = "local"))
                    lastFailedMessage = null
                    _status.value = "Answered on this device"
                    return@launch
                }
                if (pipelineResult.route == QuestionRoute.UNSURE && (testMode || !hasConfiguredProviderKey())) {
                    dao.insertChatMessage(ChatMessageEntity(role = "user", content = text, source = "local"))
                    dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = pipelineResult.answer, source = "local"))
                    _status.value = "Clarification needed"
                    return@launch
                }
                localConversationContext = null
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
                dao.recentChatMessages(100).asReversed().filter { it.source != "local" }.takeLast(40).forEach { item -> prior.put(JSONObject().put("role", item.role).put("content", item.content)) }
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
            } finally {
                _sending.value = false
                if (onComplete != null) {
                    val recent = runCatching { dao.recentChatMessages(2).asReversed() }.getOrDefault(emptyList())
                    val assistant = recent.lastOrNull { it.role == "assistant" }
                    val completed = pipelineResult
                    onComplete(ChatTurnReport(text, completed?.route?.name ?: "ERROR", completed?.sqlText.orEmpty(), completed?.sqlParameters.orEmpty(), assistant?.source ?: "none", assistant?.content.orEmpty(), _status.value, if (_error.value) _status.value else null))
                }
            }
        }
    }

    private fun hasConfiguredProviderKey(): Boolean {
        val preferred = runCatching { ProviderKind.valueOf(settings.getString("provider", ProviderKind.OPENROUTER.name)!!) }.getOrDefault(ProviderKind.OPENROUTER)
        val order = if (settings.getBoolean("fallback_enabled", true))
            listOf(preferred, ProviderKind.GEMINI, ProviderKind.GROQ, ProviderKind.OPENROUTER, ProviderKind.OPENAI).distinct()
        else listOf(preferred)
        return order.any { kind ->
            val keyName = if (kind == ProviderKind.CUSTOM) "primary" else kind.name.lowercase()
            runCatching { keyStore.read(keyName) }.getOrNull().orEmpty().isNotBlank()
        }
    }

    private suspend fun answerKnowledgeWithoutKey(question: String): String {
        val web = WebToolService(
            apiKeyProvider = { runCatching { keyStore.read("web_search") }.getOrNull() },
            providerProvider = { settings.getString("web_search_provider", "DUCKDUCKGO") ?: "DUCKDUCKGO" },
            fallbackApiKeyProvider = { provider -> runCatching { keyStore.read("web_" + provider.lowercase()) ?: keyStore.read("web_search") }.getOrNull() }
        )
        fun format(results: org.json.JSONArray, source: String): String {
            if (results.length() == 0) return ""
            val items = (0 until minOf(results.length(), 3)).mapNotNull { i ->
                results.optJSONObject(i)?.let { item ->
                    val title = item.optString("title").take(180)
                    val snippet = item.optString("snippet").take(420)
                    val url = item.optString("url").take(500)
                    if (title.isBlank()) null else "$title: $snippet\n$url"
                }
            }
            return "$source results for: $question\n\n" + items.joinToString("\n\n")
        }
        val primary = runCatching { web.search(question) }.getOrNull()
        val primaryRows = primary?.optJSONArray("results") ?: org.json.JSONArray()
        if (primaryRows.length() > 0) return format(primaryRows, "Web")
        val wiki = runCatching { web.search("site:en.wikipedia.org " + question) }.getOrNull()
        val wikiRows = wiki?.optJSONArray("results") ?: org.json.JSONArray()
        if (wikiRows.length() > 0) return format(wikiRows, "Wikipedia-indexed")
        return "I couldn't retrieve reliable public results for that question right now. Please try again when an internet connection is available."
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
        viewModelScope.launch { dao.clearChatMessages(); conversationStateStore.save(com.pocketmind.ConversationState()); lastFailedMessage = null; localConversationContext = null; _error.value = false; _status.value = "Conversation cleared" }
    }
    override fun onCleared() { confirmationResult?.cancel(); super.onCleared(); if (closeTestDatabaseOnClear && testMode) runCatching { database.close() } }
}
