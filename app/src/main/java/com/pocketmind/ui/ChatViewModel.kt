package com.pocketmind.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocketmind.AgentRunner
import com.pocketmind.EncryptedProviderKeyStore
import com.pocketmind.ProviderClient
import com.pocketmind.ProviderConfig
import com.pocketmind.ProviderKind
import com.pocketmind.PrivacyRedactor
import com.pocketmind.ProviderToolCall
import com.pocketmind.LocalAnswerEngine
import com.pocketmind.LocalConversationResponder
import com.pocketmind.LocalIntent
import com.pocketmind.MicroPythonEngine
import com.pocketmind.MicroPythonPlanValidator
import com.pocketmind.MicroPythonRoute
import com.pocketmind.ReminderAlarmScheduler
import com.pocketmind.ToolRegistry
import com.pocketmind.WebToolService
import com.pocketmind.catalog.CatalogMatch
import com.pocketmind.catalog.CatalogFollowUpResolver
import com.pocketmind.catalog.CatalogCompoundSplitter
import com.pocketmind.catalog.CatalogRouter
import com.pocketmind.catalog.TaskCatalog
import com.pocketmind.catalog.TaskMatcher
import com.pocketmind.catalog.SlotExtractor
import com.pocketmind.catalog.TaskSqlRunner
import com.pocketmind.catalog.AnswerRenderer
import com.pocketmind.catalog.CatalogEmptyResultDiagnoser
import com.pocketmind.data.AppLogEntity
import com.pocketmind.data.ChatMessageEntity
import com.pocketmind.data.TaskExampleEntity
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

data class CatalogUnknownInfo(val question: String, val canAskAi: Boolean)
data class CatalogTeachTask(val id: String, val title: String)

data class CatalogMessageInfo(
    val taskId: String,
    val taskTitle: String,
    val question: String,
    val score: Double,
    val band: String,
    val slotsJson: String,
    val sqlText: String,
    val argCount: Int,
    val rowCount: Long,
    val elapsedMs: Long,
    val missingSlot: String? = null,
    val slotSuggestions: List<String> = emptyList(),
    val followUpButtons: List<String> = emptyList()
)

class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext: Application = application
    private val database = PocketMindDatabase.get(application)
    private val dao = database.dao()
    private val microPythonSqlGateway by lazy { com.pocketmind.MicroPythonSqlGateway(database) }
    private val settings = application.getSharedPreferences("agent_settings", Application.MODE_PRIVATE)
    private val keyStore = EncryptedProviderKeyStore(application.applicationContext)
    private val catalog by lazy { TaskCatalog.fromAssets(appContext) }
    private val taskMatcher by lazy { TaskMatcher(catalog) }
    private val catalogRouter by lazy {
        CatalogRouter(catalog, taskMatcher, SlotExtractor(dao), TaskSqlRunner(dao), AnswerRenderer(), CatalogEmptyResultDiagnoser(appContext, dao))
    }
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
    private val _catalogSuggestions = MutableStateFlow<List<CatalogMatch>>(emptyList())
    val catalogSuggestions: StateFlow<List<CatalogMatch>> = _catalogSuggestions.asStateFlow()
    private val _catalogMessages = MutableStateFlow<Map<Long, CatalogMessageInfo>>(emptyMap())
    val catalogMessages: StateFlow<Map<Long, CatalogMessageInfo>> = _catalogMessages.asStateFlow()
    private val _catalogUnknown = MutableStateFlow<CatalogUnknownInfo?>(null)
    val catalogUnknown: StateFlow<CatalogUnknownInfo?> = _catalogUnknown.asStateFlow()
    private val _catalogTeachTasks = MutableStateFlow<List<CatalogTeachTask>>(emptyList())
    val catalogTeachTasks: StateFlow<List<CatalogTeachTask>> = _catalogTeachTasks.asStateFlow()
    private var pendingTeachQuestion: String? = null
    private var pendingCatalogQuestion: String? = null
    private var confirmationResult: CompletableDeferred<Boolean>? = null
    private var lastFailedMessage: String? = null
    private var localConversationContext: LocalIntent? = null
    private var microPythonContext: JSONObject? = null
    private var pythonCatalogPendingQuestion: String? = null
    private var pythonCatalogPendingTaskId: String? = null

    init {
        viewModelScope.launch {
            dao.observeChatMessages().collect { _messages.value = it }
        }
        viewModelScope.launch {
            runCatching {
                dao.allTaskExamples().filter { it.source == "user" && it.failCount < 3 && it.successCount > it.failCount }
                    .groupBy { it.taskId }.mapValues { (_, rows) -> rows.map { it.normalizedText } }
            }.onSuccess { taskMatcher.setLearnedExamples(it) }
        }
    }

    fun send(rawText: String) = processText(rawText, selectedTaskId = null, bypassCatalog = false)

    fun searchWebForUnknown() {
        val question = _catalogUnknown.value?.question ?: return
        clearCatalogUnknown()
        processText("search web for " + question.take(180), selectedTaskId = null, bypassCatalog = true)
    }

    fun askAiForUnknown() {
        val question = _catalogUnknown.value?.question ?: return
        clearCatalogUnknown()
        processText(question, selectedTaskId = null, bypassCatalog = true, forceProvider = true)
    }

    fun showTeachMe() {
        val question = _catalogUnknown.value?.question ?: return
        pendingTeachQuestion = question
        _catalogTeachTasks.value = catalog.tasks
            .filter { settings.getBoolean("catalog_enabled_" + it.id, true) }
            .map { CatalogTeachTask(it.id, it.title) }
    }

    fun chooseTeachTask(taskId: String) {
        val question = pendingTeachQuestion ?: return
        if (catalog.task(taskId) == null || !settings.getBoolean("catalog_enabled_" + taskId, true)) return
        pendingTeachQuestion = null
        clearCatalogUnknown()
        processText(question, selectedTaskId = taskId, bypassCatalog = false)
    }

    fun dismissTeachMe() {
        pendingTeachQuestion = null
        _catalogTeachTasks.value = emptyList()
    }

    private fun clearCatalogUnknown() {
        _catalogUnknown.value = null
        _catalogTeachTasks.value = emptyList()
        pendingTeachQuestion = null
    }

    fun chooseCatalogSuggestion(taskId: String) {
        val question = pendingCatalogQuestion ?: return
        pendingCatalogQuestion = null
        _catalogSuggestions.value = emptyList()
        processText(question, selectedTaskId = taskId, bypassCatalog = false)
    }

    fun dismissCatalogSuggestions() {
        val question = pendingCatalogQuestion ?: return
        pendingCatalogQuestion = null
        _catalogSuggestions.value = emptyList()
        processText(question, selectedTaskId = null, bypassCatalog = true)
    }

    fun submitCatalogFollowUp(messageId: Long, buttonText: String) {
        val info = _catalogMessages.value[messageId] ?: return
        val followUp = CatalogFollowUpResolver.expand(
            info.question, info.taskId, info.missingSlot, buttonText
        )
        processText(
            followUp?.question ?: (info.question + " " + buttonText),
            selectedTaskId = followUp?.taskId ?: info.taskId,
            bypassCatalog = false
        )
    }

    fun chooseCatalogSlotSuggestion(messageId: Long, candidate: String) {
        val info = _catalogMessages.value[messageId] ?: return
        val safeCandidate = candidate.trim().take(60)
        if (safeCandidate.isBlank()) return
        val prefix = if (info.missingSlot == "SOURCE") "from" else "from"
        val replacement = Regex("(?i)\\b(from|by|with|via|on)\\s+[^?.!,]+?(?=\\s+(?:last|past|today|yesterday|tonight|this|between)\\b|[?.!,]|$)")
        val question = replacement.find(info.question)?.let { match ->
            info.question.replaceRange(match.range, match.groupValues[1] + " " + safeCandidate)
        } ?: (info.question.trimEnd('?', '.', '!', ',') + " " + prefix + " " + safeCandidate)
        processText(question, selectedTaskId = info.taskId, bypassCatalog = false)
    }

    private fun processText(rawText: String, selectedTaskId: String?, bypassCatalog: Boolean, forceProvider: Boolean = false) {
        val text = rawText.trim()
        if (text.isBlank() || text.length > 4000 || _sending.value) return
        if (forceProvider || bypassCatalog) {
            pythonCatalogPendingQuestion = null
            pythonCatalogPendingTaskId = null
        }
        if (!forceProvider) clearCatalogUnknown()
        viewModelScope.launch {
            _sending.value = true
            _error.value = false
            _status.value = "Preparing request…"
            try {
                val toolRegistry = createToolRegistry()
                if (forceProvider) {
                    val providerAnswer = runProviderFallback(text, toolRegistry)
                    if (providerAnswer != null) {
                        dao.insertChatMessage(ChatMessageEntity(role = "user", source = "user", content = text))
                        dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "provider", content = providerAnswer))
                        dao.updateLatestAppLogAnswerSource(hashQuestion(text), "provider")
                        lastFailedMessage = null
                        _status.value = "Answered by configured AI provider"
                    } else {
                        dao.insertChatMessage(ChatMessageEntity(role = "user", source = "user", content = text))
                        dao.insertChatMessage(ChatMessageEntity(
                            role = "assistant", source = "local",
                            content = "No AI provider key and model are configured. Add one in Settings to ask the AI provider."
                        ))
                        _status.value = "AI provider is not configured"
                    }
                    return@launch
                }
                if (!bypassCatalog) {
                    val pythonSqlAnswer = runPythonSqlCatalog(text, selectedTaskId)
                    if (pythonSqlAnswer != null) {
                        val plan = pythonSqlAnswer.optJSONObject("plan") ?: JSONObject()
                        val reply = pythonSqlAnswer.optString("reply")
                        dao.insertChatMessage(ChatMessageEntity(role = "user", source = "local", content = text))
                        val assistantId = dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "local", content = reply))
                        val taskId = plan.optString("task_id")
                        if (taskId.isNotBlank()) {
                            val slots = plan.optJSONObject("slots") ?: JSONObject()
                            val buttons = plan.optJSONArray("buttons")?.let { array ->
                                (0 until array.length()).map { array.optString(it) }
                            }.orEmpty()
                            _catalogMessages.value = _catalogMessages.value + (assistantId to CatalogMessageInfo(
                                taskId = taskId,
                                taskTitle = plan.optString("title", taskId),
                                question = pythonSqlAnswer.optString("question", text),
                                score = plan.optDouble("confidence", 0.0),
                                band = if (plan.optString("route") == "ASK") "ask" else "auto",
                                slotsJson = slots.toString(),
                                sqlText = plan.optString("sql"),
                                argCount = plan.optJSONArray("args")?.length() ?: 0,
                                rowCount = pythonSqlAnswer.optLong("total", 0L),
                                elapsedMs = pythonSqlAnswer.optLong("elapsed_ms", 0L),
                                missingSlot = plan.optString("missing_slot").takeIf { it.isNotBlank() },
                                followUpButtons = buttons
                            ))
                        }
                        runCatching { logPythonCatalogDecision(text, plan, pythonSqlAnswer) }
                        lastFailedMessage = null
                        _status.value = if (plan.optString("route") == "ASK")
                            "MicroPython needs one more detail"
                        else "Answered by MicroPython SQL catalogue"
                        return@launch
                    }
                    taskMatcher.setDisabledTasks(
                        catalog.tasks.filter { it.kind == "sql" || !settings.getBoolean("catalog_enabled_" + it.id, true) }
                            .map { it.id }.toSet()
                    )
                    val followUp = if (selectedTaskId == null) CatalogFollowUpResolver.expand(
                        settings.getString("catalog_last_question", null),
                        settings.getString("catalog_last_task", null),
                        settings.getString("catalog_last_missing_slot", null),
                        text
                    ) else null
                    val routedText = followUp?.question ?: text
                    val routedTaskId = selectedTaskId ?: followUp?.taskId
                    val startedAt = System.nanoTime()
                    val compoundParts = if (selectedTaskId == null && followUp == null) CatalogCompoundSplitter.split(text) else emptyList()
                    val resolution = try {
                        val compoundRoutes = if (compoundParts.size >= 2) compoundParts.map { catalogRouter.route(it) } else emptyList()
                        val resolvedRoute = if (compoundRoutes.size >= 2 && compoundRoutes.all { it.handled && it.match?.task?.kind == "sql" }) {
                            val first = compoundRoutes.first()
                            first.copy(reply = compoundRoutes.mapNotNull { it.reply }.joinToString("\\n\\n"))
                        } else catalogRouter.route(routedText, routedTaskId)
                        resolvedRoute to compoundRoutes
                    } catch (failure: Exception) {
                        if (failure is kotlinx.coroutines.CancellationException) throw failure
                        val elapsed = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(0)
                        logCatalogDecision(
                            routedText, taskMatcher.match(routedText, 1).firstOrNull(),
                            com.pocketmind.catalog.CatalogRouteResult(false, unknown = true),
                            elapsed, "catalog_error", error = failure.message ?: failure.javaClass.simpleName
                        )
                        throw failure
                    }
                    val route = resolution.first
                    val compoundRoutes = resolution.second
                    val match = route.match ?: route.suggestions.firstOrNull()
                        ?: taskMatcher.match(routedText, 1).firstOrNull()
                    val elapsed = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(0)
                    if (route.suggestions.isNotEmpty() && selectedTaskId == null) {
                        pendingCatalogQuestion = routedText
                        _catalogSuggestions.value = route.suggestions.take(3)
                        logCatalogDecision(routedText, match, route, elapsed, "catalog_suggestion")
                        _status.value = "Choose a matching local task, or select None"
                        return@launch
                    }
                    if (route.unknown && selectedTaskId == null) {
                        _catalogUnknown.value = CatalogUnknownInfo(routedText, hasConfiguredProvider())
                    }
                    if (route.handled) {
                        dao.insertChatMessage(ChatMessageEntity(role = "user", source = "local", content = text))
                        val assistantId = dao.insertChatMessage(
                            ChatMessageEntity(role = "assistant", source = "local", content = route.reply.orEmpty())
                        )
                        val isCompound = compoundRoutes.size >= 2 && compoundRoutes.all { it.handled && it.match?.task?.kind == "sql" }
                        val lastRoute = if (isCompound) compoundRoutes.last() else route
                        val lastQuestion = if (isCompound) compoundParts.last() else routedText
                        if (isCompound) {
                            compoundParts.zip(compoundRoutes).forEach { (part, partRoute) ->
                                logCatalogDecision(part, partRoute.match, partRoute, (elapsed / compoundRoutes.size).coerceAtLeast(0), "catalog_compound")
                            }
                        } else {
                            logCatalogDecision(routedText, route.match, route, elapsed, "catalog")
                        }
                        lastRoute.match?.let { best ->
                            settings.edit().putString("catalog_last_question", lastQuestion)
                                .putString("catalog_last_task", best.task.id)
                                .putString("catalog_last_missing_slot", lastRoute.slots?.missing)
                                .apply()
                        }
                        val info = route.match?.let { best ->
                            CatalogMessageInfo(
                                taskId = best.task.id, taskTitle = best.task.title, question = if (isCompound) compoundParts.first() else routedText,
                                score = best.score, band = best.band,
                                slotsJson = JSONObject().apply {
                                    route.slots?.let { slots ->
                                        put("since", slots.since); put("until", slots.until); put("timeText", slots.timeText)
                                        put("actor", slots.actor); put("source", slots.source); put("text", slots.text)
                                        put("durationMinutes", slots.durationMinutes); put("missing", slots.missing)
                                        put("suggestions", JSONArray(slots.suggestions))
                                    }
                                }.toString(),
                                sqlText = route.query?.sql.orEmpty(), argCount = route.query?.argCount ?: 0,
                                rowCount = route.query?.total ?: 0L, elapsedMs = elapsed,
                                missingSlot = route.slots?.missing,
                                slotSuggestions = route.slots?.suggestions.orEmpty(),
                                followUpButtons = best.task.buttons
                            )
                        }
                        if (info != null) _catalogMessages.value = _catalogMessages.value + (assistantId to info)
                        lastFailedMessage = null
                        _status.value = "Answered from local task catalog"
                        return@launch
                    }
                    if (match?.task?.kind == "tool" && (selectedTaskId != null || match.score >= catalog.autoRunThreshold)) {
                        val (arguments, missing) = com.pocketmind.catalog.CatalogToolArguments.build(match.task.id, routedText)
                        if (missing != null) {
                            dao.insertChatMessage(ChatMessageEntity(role = "user", source = "local", content = text))
                            dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "local", content = missing))
                            _status.value = "More information needed for " + match.task.title.lowercase()
                            logCatalogDecision(routedText, match, route, elapsed, "catalog_tool_needs_input")
                            return@launch
                        }
                        val toolName = match.task.tool ?: error("Catalog tool name is missing")
                        val permission = toolRegistry.permissionFor(toolName)
                            ?: error("Catalog tool is not registered: " + toolName)
                        val requiresConfirmation = permission == com.pocketmind.ToolPermission.LOCAL_WRITE
                        val approved = if (requiresConfirmation) {
                            val deferred = CompletableDeferred<Boolean>()
                            confirmationResult = deferred
                            _confirmation.value = "PocketMind wants to run " + match.task.title + ":\n\n" + arguments.toString(2)
                            try { deferred.await() } finally {
                                if (confirmationResult === deferred) confirmationResult = null
                                _confirmation.value = null
                            }
                        } else true
                        val result = if (approved) toolRegistry.execute(toolName, arguments, confirmed = requiresConfirmation)
                            else com.pocketmind.ToolResult.failure("Cancelled by user")
                        val data = JSONObject(result.json).optJSONObject("data") ?: JSONObject()
                        val reply = when {
                            !approved -> "Cancelled. No changes were made."
                            !result.succeeded -> "I couldn't complete " + match.task.title.lowercase() + ": " +
                                JSONObject(result.json).optString("error", "invalid details")
                            match.task.id == "calculator" -> "The answer is " + data.optString("result", "unavailable") + "."
                            match.task.id == "memory_recall" -> if (data.optBoolean("found")) "I remember: " + data.optString("value")
                                else "I don't have a saved note matching that phrase."
                            match.task.id == "memory_save" -> "Saved that note on this device."
                            match.task.id == "timer_create" -> "Timer started for " + arguments.optInt("minutes") + " minute(s)."
                            match.task.id == "alarm_create" -> "Alarm saved on this device."
                            match.task.id == "reminder_create" -> "Reminder saved on this device."
                            else -> match.task.title + " completed."
                        }
                        dao.insertChatMessage(ChatMessageEntity(role = "user", source = "local", content = text))
                        val assistantId = dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "local", content = reply))
                        _catalogMessages.value = _catalogMessages.value + (assistantId to CatalogMessageInfo(
                            taskId = match.task.id, taskTitle = match.task.title, question = routedText,
                            score = match.score, band = match.band, slotsJson = arguments.toString(),
                            sqlText = "", argCount = arguments.length(), rowCount = if (result.succeeded) 1L else 0L,
                            elapsedMs = elapsed, followUpButtons = match.task.buttons
                        ))
                        logCatalogDecision(
                            routedText, match, route, elapsed,
                            if (result.succeeded) "catalog_tool" else "catalog_tool_error",
                            argCountOverride = arguments.length(),
                            resultCountOverride = if (result.succeeded) 1 else 0
                        )
                        lastFailedMessage = null
                        _status.value = if (result.succeeded) "Catalog tool completed locally" else "Catalog tool failed"
                        return@launch
                    }
                    if (match?.task?.kind == "web" && (selectedTaskId != null || match.score >= catalog.autoRunThreshold)) {
                        val query = if (match.task.id == "wikipedia") "Wikipedia " + routedText else routedText
                        val webResult = toolRegistry.execute("web_search", JSONObject().put("query", query))
                        val data = JSONObject(webResult.json).optJSONObject("data") ?: JSONObject()
                        val rows = data.optJSONArray("results") ?: JSONArray()
                        val reply = if (!webResult.succeeded) {
                            "I couldn't complete the web lookup: " + JSONObject(webResult.json).optString("error", "search unavailable")
                        } else if (rows.length() == 0) {
                            "The web lookup returned no results for: " + query
                        } else {
                            (0 until rows.length()).joinToString("\n\n") { index ->
                                val row = rows.getJSONObject(index)
                                (index + 1).toString() + ". " + row.optString("title") + "\n" +
                                    row.optString("url") + "\n" + row.optString("snippet")
                            }
                        }
                        dao.insertChatMessage(ChatMessageEntity(role = "user", source = "local", content = text))
                        val assistantId = dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "local", content = reply))
                        _catalogMessages.value = _catalogMessages.value + (assistantId to CatalogMessageInfo(
                            taskId = match.task.id, taskTitle = match.task.title, question = routedText,
                            score = match.score, band = match.band,
                            slotsJson = JSONObject().put("query", query).toString(),
                            sqlText = "", argCount = 1, rowCount = rows.length().toLong(),
                            elapsedMs = elapsed, followUpButtons = match.task.buttons
                        ))
                        logCatalogDecision(
                            routedText, match, route, elapsed, "catalog_web", answerSource = "web",
                            argCountOverride = 1, resultCountOverride = rows.length()
                        )
                        lastFailedMessage = null
                        _status.value = "Completed catalog-routed web lookup"
                        return@launch
                    }
                    logCatalogDecision(
                        routedText, match, route, elapsed,
                        if (route.unknown) "catalog_unknown" else "catalog_fallback"
                    )
                }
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
                val providerAnswer = runProviderFallback(text, toolRegistry)
                if (providerAnswer != null) {
                    dao.insertChatMessage(ChatMessageEntity(role = "user", source = "user", content = text))
                    dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "provider", content = providerAnswer))
                    dao.updateLatestAppLogAnswerSource(hashQuestion(text), "provider")
                    lastFailedMessage = null
                    _status.value = "Answered by configured AI provider"
                    return@launch
                }
                val localReply = LocalConversationResponder.reply(text)
                    ?: "I can work offline with PocketMind's saved SMS, calls, notifications, reminders, alarms, timers and memories. Add an AI provider key in Settings for open-ended chat."
                dao.insertChatMessage(ChatMessageEntity(role = "user", source = "user", content = text))
                dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "local", content = localReply))
                lastFailedMessage = null
                _status.value = "Answered locally; no AI provider configured"
            } catch (e: Exception) {
                lastFailedMessage = text
                _error.value = true
                _status.value = "Request failed: " + (e.message ?: "unknown error").take(180)
                settings.edit().putString("last_provider_error", _status.value).apply()
            } finally { _sending.value = false }
        }
    }

    private suspend fun runPythonSqlCatalog(text: String, selectedTaskId: String?): JSONObject? {
        val started = System.nanoTime()
        val pending = pythonCatalogPendingQuestion
        val greeting = Regex("(?i)^(hi|hello|hey|thanks|thank you|good morning|good evening)[!. ]*$").matches(text.trim())
        val looksLikeSlotAnswer = pending != null && text.length <= 80 && !greeting &&
            !Regex("(?i)\\b(show|list|find|search|how many|what happened|timeline|notifications?|messages?|sms|calls?|reminders?|alarms?|timers?|who|why|explain|calculate|remind me|set alarm)\\b").containsMatchIn(text)
        val routedText = if (selectedTaskId == null && looksLikeSlotAnswer) {
            val pendingObject = JSONObject(pending!!)
            val slot = pendingObject.optString("missing_slot")
            val priorSlots = pendingObject.optJSONObject("slots") ?: JSONObject()
            val slotSchema = pendingObject.optJSONArray("slot_schema")?.let { array ->
                (0 until array.length()).map { array.optString(it) }.toSet()
            }.orEmpty()
            val connector = when (slot) {
                "ACTOR" -> "from|by|with|of"
                "SOURCE" -> "from|on|via"
                "TEXT" -> "containing|about|with the word|regarding"
                else -> "from|by|with|via|on|containing|about"
            }
            val alreadyHasConnector = Regex("(?i)^\\s*(?:" + connector + ")\\s+").containsMatchIn(text)
            val timeAnswer = Regex("(?i)\\b(today|yesterday|tonight|last|past|this week|this month|morning|afternoon|evening|since)\\b").containsMatchIn(text)
            val prefix = when {
                alreadyHasConnector || timeAnswer -> ""
                slot == "ACTOR" || slot == "SOURCE" ||
                    ("ACTOR" in slotSchema && priorSlots.optString("actor").isBlank()) ||
                    ("SOURCE" in slotSchema && priorSlots.optString("source").isBlank()) -> "from "
                slot == "TEXT" || ("TEXT" in slotSchema && priorSlots.optString("text").isBlank()) -> "containing "
                else -> ""
            }
            pythonCatalogPendingQuestion = null
            pendingObject.optString("question") + " " + prefix + text
        } else {
            if (pending != null && !looksLikeSlotAnswer) {
                pythonCatalogPendingQuestion = null
                pythonCatalogPendingTaskId = null
            }
            text
        }
        val forcedTask = selectedTaskId ?: if (looksLikeSlotAnswer) pythonCatalogPendingTaskId else null
        val disabledTaskIds = catalog.tasks.filterNot {
            settings.getBoolean("catalog_enabled_" + it.id, true)
        }.map { it.id }.toSet()
        val request = microPythonSqlGateway.buildPlannerRequest(routedText, forcedTask, disabledTaskIds)
        val response = MicroPythonEngine.catalogPlan(appContext, request)
        val route = response.optString("route")
        if (route == "NO_MATCH" || route == "SCHEMA_UNAVAILABLE") {
            pythonCatalogPendingQuestion = null
            pythonCatalogPendingTaskId = null
            return null
        }
        if (route == "CATALOG_INFO") {
            pythonCatalogPendingQuestion = null
            pythonCatalogPendingTaskId = null
            return JSONObject()
                .put("plan", response)
                .put("reply", response.optString("answer", "I could not describe the local catalogue."))
                .put("question", routedText)
                .put("elapsed_ms", ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0))
        }
        if (route == "ASK") {
            pythonCatalogPendingQuestion = JSONObject()
                .put("question", routedText)
                .put("missing_slot", response.optString("missing_slot"))
                .put("slots", response.optJSONObject("slots") ?: JSONObject())
                .put("slot_schema", response.optJSONArray("slot_schema") ?: JSONArray())
                .toString()
            pythonCatalogPendingTaskId = response.optString("task_id")
            return JSONObject()
                .put("plan", response)
                .put("reply", response.optString("answer", "Could you clarify that?"))
                .put("question", routedText)
                .put("elapsed_ms", ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0))
        }
        if (route != "SQL_QUERY") return null
        val result = microPythonSqlGateway.execute(response)
        val reply = MicroPythonEngine.catalogAnswer(appContext, response, result)
        microPythonSqlGateway.saveLearnedTemplate(response)
        val taskId = response.optString("task_id")
        pythonCatalogPendingQuestion = JSONObject()
            .put("question", routedText)
            .put("missing_slot", "")
            .put("slots", response.optJSONObject("slots") ?: JSONObject())
            .put("slot_schema", response.optJSONArray("slot_schema") ?: JSONArray())
            .toString()
        pythonCatalogPendingTaskId = taskId
        settings.edit()
            .putString("catalog_last_question", routedText)
            .putString("catalog_last_task", taskId)
            .putString("catalog_last_missing_slot", "")
            .apply()
        return JSONObject()
            .put("plan", response)
            .put("reply", reply)
            .put("question", routedText)
            .put("total", result.optLong("total", 0L))
            .put("elapsed_ms", ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0))
    }

    private suspend fun logPythonCatalogDecision(question: String, plan: JSONObject, outcome: JSONObject) {
        val redactPrivate = settings.getBoolean("block_private_data", true) ||
            settings.getBoolean("redact_personal_data", true)
        fun redact(value: String?): String? {
            if (value == null) return null
            val redacted = PrivacyRedactor.redact(value)
            return if (redactPrivate) PrivacyRedactor.redactPrivateData(redacted) else redacted
        }
        val slots = plan.optJSONObject("slots") ?: JSONObject()
        val taskId = plan.optString("task_id", "none")
        val sql = plan.optString("sql")
        val args = plan.optJSONArray("args")?.length() ?: 0
        val route = plan.optString("route", "python_catalog")
        val querySpecs = JSONObject()
            .put("taskId", taskId)
            .put("since", if (slots.isNull("since")) JSONObject.NULL else slots.opt("since"))
            .put("until", if (slots.isNull("until")) JSONObject.NULL else slots.opt("until"))
            .put("actor", redact(slots.optString("actor").takeIf { it.isNotBlank() }))
            .put("source", redact(slots.optString("source").takeIf { it.isNotBlank() }))
            .put("text", redact(slots.optString("text").takeIf { it.isNotBlank() }))
            .put("missing", plan.optString("missing_slot").takeIf { it.isNotBlank() } ?: JSONObject.NULL)
        val elapsed = outcome.optLong("elapsed_ms", 0L)
        dao.insertAppLog(
            AppLogEntity(
                timestamp = System.currentTimeMillis(),
                questionHash = hashQuestion(question),
                redactedText = redact(question).orEmpty().take(500),
                route = "python_$route",
                confidence = plan.optDouble("confidence", 0.0),
                reasons = "task=$taskId; engine=micropython",
                querySpecsJson = querySpecs.toString(),
                sqlText = sql.take(4000),
                argCount = args,
                resultCount = outcome.optLong("total", 0L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
                answerSource = "local",
                elapsedMs = elapsed,
                error = null
            )
        )
        dao.trimAppLog()
    }

    private fun hasConfiguredProvider(): Boolean {
        val kind = runCatching {
            ProviderKind.valueOf(settings.getString("provider", "OPENROUTER") ?: "OPENROUTER")
        }.getOrNull() ?: return false
        val key = runCatching {
            keyStore.read(kind.name.lowercase()) ?: keyStore.read("primary")
        }.getOrNull().orEmpty()
        return key.isNotBlank() && settings.getString("model", "").orEmpty().isNotBlank()
    }

    private suspend fun runProviderFallback(text: String, toolRegistry: ToolRegistry): String? {
        val primaryKind = runCatching {
            ProviderKind.valueOf(settings.getString("provider", "OPENROUTER") ?: "OPENROUTER")
        }.getOrNull() ?: return null
        val primaryKey = runCatching {
            keyStore.read(primaryKind.name.lowercase()) ?: keyStore.read("primary")
        }.getOrNull().orEmpty()
        val primaryModel = settings.getString("model", "").orEmpty()
        if (primaryKey.isBlank() || primaryModel.isBlank()) return null
        val primary = runCatching {
            ProviderConfig(
                primaryKind, settings.getString("base_url", primaryKind.endpoint).orEmpty(),
                primaryModel, primaryKey
            ).validated()
        }.getOrNull() ?: return null

        val fallback = if (settings.getBoolean("fallback_enabled", true)) {
            val kind = runCatching {
                ProviderKind.valueOf(settings.getString("fallback_provider", "GROQ") ?: "GROQ")
            }.getOrNull()
            val key = runCatching {
                keyStore.read("fallback") ?: kind?.let { keyStore.read(it.name.lowercase()) }
            }.getOrNull().orEmpty()
            val model = settings.getString("fallback_model", "").orEmpty()
            if (kind != null && key.isNotBlank() && model.isNotBlank()) {
                runCatching {
                    ProviderConfig(kind, settings.getString("fallback_base_url", kind.endpoint).orEmpty(), model, key).validated()
                }.getOrNull()
            } else null
        } else null

        val history = JSONArray()
        dao.recentChatMessages(18).asReversed().forEach { message ->
            // Local catalog answers and their local-only prompts must never enter provider context.
            if (message.source != "local" && (message.role == "user" || message.role == "assistant")) {
                history.put(JSONObject().put("role", message.role).put("content", message.content))
            }
        }
        val runner = AgentRunner(
            provider = ProviderClient(), registry = toolRegistry,
            blockPrivateData = settings.getBoolean("block_private_data", true),
            redactPersonalData = settings.getBoolean("redact_personal_data", true)
        )
        val turn = runner.runTurn(
            previousMessages = history, userText = text, config = primary,
            fallback = listOfNotNull(fallback),
            onToolStatus = { label -> _status.value = label },
            confirmWrite = { call -> confirmProviderTool(call) }
        )
        return turn.response.take(8000)
    }

    private suspend fun confirmProviderTool(call: ProviderToolCall): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        confirmationResult = deferred
        _confirmation.value = "Allow this local action?\n\n" + call.name + "\n" + call.arguments.toString(2)
        return try {
            deferred.await()
        } finally {
            if (confirmationResult === deferred) confirmationResult = null
            _confirmation.value = null
        }
    }

    private suspend fun logCatalogDecision(
        question: String,
        match: CatalogMatch?,
        route: com.pocketmind.catalog.CatalogRouteResult,
        elapsedMs: Long,
        routeName: String,
        answerSource: String = "local",
        error: String? = null,
        argCountOverride: Int? = null,
        resultCountOverride: Int? = null
    ) {
        val slots = route.slots
        val redactPrivate = settings.getBoolean("block_private_data", true) ||
            settings.getBoolean("redact_personal_data", true)
        fun redact(value: String?): String? {
            if (value == null) return null
            val secrets = PrivacyRedactor.redact(value)
            return if (redactPrivate) PrivacyRedactor.redactPrivateData(secrets) else secrets
        }
        val querySpecs = JSONObject().apply {
            put("taskId", match?.task?.id ?: JSONObject.NULL)
            put("since", slots?.since ?: JSONObject.NULL)
            put("until", slots?.until ?: JSONObject.NULL)
            put("actor", redact(slots?.actor) ?: JSONObject.NULL)
            put("source", redact(slots?.source) ?: JSONObject.NULL)
            put("text", redact(slots?.text) ?: JSONObject.NULL)
            put("missing", slots?.missing ?: JSONObject.NULL)
        }
        val digest = hashQuestion(question)
        val redacted = redact(question).orEmpty().take(500)
        dao.insertAppLog(
            AppLogEntity(
                timestamp = System.currentTimeMillis(), questionHash = digest, redactedText = redacted,
                route = routeName, confidence = match?.score ?: 0.0,
                reasons = "task=${match?.task?.id ?: "none"}; band=${match?.band ?: "unknown"}",
                querySpecsJson = querySpecs.toString(), sqlText = route.query?.sql.orEmpty().take(4000),
                argCount = argCountOverride ?: route.query?.argCount ?: 0,
                resultCount = resultCountOverride ?: (route.query?.total ?: 0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                answerSource = answerSource, elapsedMs = elapsedMs, error = redact(error)?.take(5000)
            )
        )
        dao.trimAppLog()
    }

    private fun hashQuestion(question: String): String =
        MessageDigest.getInstance("SHA-256").digest(question.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun submitCatalogFeedback(messageId: Long, positive: Boolean, note: String? = null) {
        val info = _catalogMessages.value[messageId] ?: return
        viewModelScope.launch {
            val normalized = taskMatcher.normalizeForLearning(info.taskId, info.question, info.slotsJson)
            val existing = dao.findTaskExample(normalized)
            if (positive) {
                if (existing == null) {
                    dao.insertTaskExample(TaskExampleEntity(
                        taskId = info.taskId, normalizedText = normalized, source = "user",
                        createdAt = System.currentTimeMillis(), successCount = 1, failCount = 0
                    ))
                } else {
                    dao.incrementTaskExampleSuccess(existing.id)
                }
            } else if (existing == null) {
                dao.insertTaskExample(TaskExampleEntity(
                    taskId = info.taskId, normalizedText = normalized, source = "user",
                    createdAt = System.currentTimeMillis(), successCount = 0, failCount = 1
                ))
            } else {
                dao.incrementTaskExampleFailure(existing.id)
            }
            val updated = dao.findTaskExample(normalized)
            val learned = dao.allTaskExamples()
                .filter { it.source == "user" && it.failCount < 3 && it.successCount > it.failCount }
                .groupBy { it.taskId }.mapValues { (_, rows) -> rows.map { it.normalizedText } }
            taskMatcher.setLearnedExamples(learned)
            val feedbackNote = note?.trim()?.take(500).orEmpty()
            if (!positive && feedbackNote.isNotBlank()) {
                val redactedNote = PrivacyRedactor.redact(feedbackNote).let {
                    if (settings.getBoolean("block_private_data", true) || settings.getBoolean("redact_personal_data", true))
                        PrivacyRedactor.redactPrivateData(it) else it
                }
                val questionHash = hashQuestion(info.question)
                dao.insertAppLog(AppLogEntity(
                    timestamp = System.currentTimeMillis(), questionHash = questionHash,
                    redactedText = redactedNote, route = "catalog_feedback", confidence = info.score,
                    reasons = "task=${info.taskId}; verdict=wrong", querySpecsJson = JSONObject().put("taskId", info.taskId).toString(),
                    sqlText = "", argCount = 0, resultCount = 0, answerSource = "local", elapsedMs = 0, error = null
                ))
                dao.trimAppLog()
            }
            _status.value = when {
                positive -> "Thanks — saved as a local example"
                (updated?.failCount ?: 0) >= 3 -> "Thanks — this learned example is disabled after three incorrect matches"
                else -> "Thanks — feedback applied to this local example"
            }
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
        viewModelScope.launch {
            dao.clearChatMessages()
            lastFailedMessage = null
            localConversationContext = null
            microPythonContext = null
            pendingCatalogQuestion = null
            settings.edit().remove("catalog_last_question").remove("catalog_last_task")
                .remove("catalog_last_missing_slot").apply()
            _catalogSuggestions.value = emptyList()
            _catalogMessages.value = emptyMap()
            _error.value = false
            _status.value = "Conversation cleared"
        }
    }
    override fun onCleared() { confirmationResult?.cancel(); super.onCleared() }
}
