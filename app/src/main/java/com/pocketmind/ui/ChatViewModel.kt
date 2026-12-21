package com.pocketmind.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocketmind.AgentRunner
import com.pocketmind.AlarmReminderConversation
import com.pocketmind.AlarmReminderFlowResult
import com.pocketmind.DataSync
import com.pocketmind.CaptureSanitizer
import com.pocketmind.EncryptedProviderKeyStore
import com.pocketmind.LocalAnswerEngine
import com.pocketmind.LocalConversationResponder
import com.pocketmind.LocalIntent
import com.pocketmind.LocalIntentKind
import com.pocketmind.LocalQuestionParser
import com.pocketmind.PocketMindLearning
import com.pocketmind.ProviderClient
import com.pocketmind.ProviderConfig
import com.pocketmind.ProviderKind
import com.pocketmind.ReminderAlarmScheduler
import com.pocketmind.ToolRegistry
import com.pocketmind.WebToolService
import com.pocketmind.data.ChatMessageEntity
import com.pocketmind.data.NotificationEntity
import com.pocketmind.data.SmsEntity
import com.pocketmind.data.ImportanceCountGroup
import com.pocketmind.data.ActivitySummary
import com.pocketmind.data.SummaryPeriod
import java.util.Calendar
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

data class ImportantMessageGroup(val label: String, val count: Int)
data class ImportantMessageItem(val group: String, val body: String, val receivedAt: Long, val keywords: List<String>)
data class ImportantMessagesSnapshot(val kind: String, val totalMatches: Int, val groups: List<ImportantMessageGroup>, val items: List<ImportantMessageItem>)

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
    private val alarmReminderConversation = AlarmReminderConversation()
    private val _dbSessionActive = MutableStateFlow(false)
    val dbSessionActive: StateFlow<Boolean> = _dbSessionActive.asStateFlow()
    private val _summary = MutableStateFlow<ActivitySummary?>(null)
    val summary: StateFlow<ActivitySummary?> = _summary.asStateFlow()
    private val _summaryLoading = MutableStateFlow(false)
    val summaryLoading: StateFlow<Boolean> = _summaryLoading.asStateFlow()
    private val _summaryError = MutableStateFlow<String?>(null)
    val summaryError: StateFlow<String?> = _summaryError.asStateFlow()
    private val _importantButtonMessageId = MutableStateFlow<Long?>(null)
    val importantButtonMessageId: StateFlow<Long?> = _importantButtonMessageId.asStateFlow()
    private val _importantButtonKind = MutableStateFlow<LocalIntentKind?>(null)
    val importantButtonKind: StateFlow<LocalIntentKind?> = _importantButtonKind.asStateFlow()
    private val _importantMessages = MutableStateFlow<ImportantMessagesSnapshot?>(null)
    val importantMessages: StateFlow<ImportantMessagesSnapshot?> = _importantMessages.asStateFlow()
    private val _importantMessagesLoading = MutableStateFlow(false)
    val importantMessagesLoading: StateFlow<Boolean> = _importantMessagesLoading.asStateFlow()
    private val _summaryPeriod = MutableStateFlow(SummaryPeriod.TODAY)
    val summaryPeriod: StateFlow<SummaryPeriod> = _summaryPeriod.asStateFlow()

    fun loadSummary(period: SummaryPeriod = _summaryPeriod.value) {
        if (!_dbSessionActive.value) {
            _summary.value = null
            _summaryError.value = "Activate the DB session to view device activity."
            return
        }
        _summaryPeriod.value = period
        viewModelScope.launch {
            _summaryLoading.value = true
            _summaryError.value = null
            try {
                val now = System.currentTimeMillis()
                val bounds = when (period) {
                    SummaryPeriod.LAST_2_HOURS -> (now - 2L * 60L * 60L * 1000L) to (now + 1L)
                    SummaryPeriod.LAST_5_HOURS -> (now - 5L * 60L * 60L * 1000L) to (now + 1L)
                    SummaryPeriod.TODAY -> {
                        val start = Calendar.getInstance().apply {
                            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                        }
                        start.timeInMillis to (now + 1L)
                    }
                    SummaryPeriod.YESTERDAY -> {
                        val end = Calendar.getInstance().apply {
                            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                        }
                        val start = (end.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
                        start.timeInMillis to end.timeInMillis
                    }
                }
                val since = bounds.first
                val until = bounds.second
                _summary.value = ActivitySummary(
                    startMillis = since, endMillis = until,
                    notificationTotal = dao.summaryNotificationCount(since, until),
                    notificationsByApp = dao.summaryNotificationsByApp(since, until),
                    smsTotal = dao.summarySmsCount(since, until),
                    smsByCategoryAndSender = dao.summarySmsByCategoryAndSender(since, until),
                    callsTotal = dao.summaryCallCount(since, until),
                    callsByTypeAndCaller = dao.summaryCallsByTypeAndCaller(since, until),
                    alarms = dao.summaryAlarmCount(since, until),
                    reminders = dao.summaryReminderCount(since, until),
                    memories = dao.summaryMemoryCount(since, until)
                )
            } catch (e: Exception) {
                _summaryError.value = e.message ?: "Unable to load summary"
            } finally {
                _summaryLoading.value = false
            }
        }
    }
    fun setDbSessionActive(active: Boolean) {
        val wasActive = _dbSessionActive.value
        _dbSessionActive.value = active
        if (!active) {
            localConversationContext = null
            _importantButtonMessageId.value = null
            _importantButtonKind.value = null
            _importantMessages.value = null
            _summary.value = null
            _summaryError.value = null
        } else if (!wasActive) {
            // Import device history once when the session starts, never inside a chat query.
            // Provider/contacts lookups can be slow on some Android devices, so keep this off
            // the request path and let local Room reads return immediately.
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { DataSync(appContext, dao).sync("db_session_started") }
            }
        }
    }

    init {
        viewModelScope.launch {
            // Scrub all legacy history in bounded pages before exposing it to the UI or providers.
            var beforeId = Long.MAX_VALUE
            while (true) {
                val batch = dao.chatMessagesBefore(beforeId, 100)
                if (batch.isEmpty()) break
                batch.forEach { item ->
                    // Structured local call-history cards intentionally retain the caller number
                    // for the user's on-device view. Provider-bound tool output is still redacted.
                    val safe = if (isLocalCallHistoryCard(item.content)) item.content
                        else CaptureSanitizer.safeText(item.content, 8000)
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
                val dbSessionEnabled = _dbSessionActive.value
                _importantButtonMessageId.value = null
                _importantButtonKind.value = null
                _importantMessages.value = null
                // Notification follow-up context is deliberately unavailable in normal chat.
                // Only an active DB session may continue a prior notification lookup.
                val notificationContext = localConversationContext
                    ?.takeIf { dbSessionEnabled && it.kind == LocalIntentKind.NOTIFICATIONS }
                val toolRegistry = createToolRegistry(dbSessionEnabled)

                // Alarm/reminder command capture runs before every provider route and is fully offline.
                val schedulingResult = if (alarmReminderConversation.hasPending) {
                    alarmReminderConversation.respond(text)
                } else {
                    alarmReminderConversation.begin(text)
                }
                if (schedulingResult != null) {
                    saveChatMessage("user", text)
                    when (schedulingResult) {
                        is AlarmReminderFlowResult.Reply -> {
                            saveChatMessage("assistant", schedulingResult.message)
                            _status.value = "Collecting alarm/reminder details locally"
                        }
                        AlarmReminderFlowResult.Cancelled -> {
                            saveChatMessage("assistant", "Okay, I cancelled it. Nothing was saved.")
                            _status.value = "Alarm/reminder cancelled"
                        }
                        is AlarmReminderFlowResult.Save -> {
                            val draft = schedulingResult.draft
                            val arguments = if (draft.kind == com.pocketmind.ScheduledActionKind.ALARM) {
                                JSONObject().put("label", draft.task).put("when", draft.whenText).put("notes", draft.notes)
                            } else {
                                JSONObject().put("title", draft.task).put("when", draft.whenText).put("notes", draft.notes)
                            }
                            val toolName = if (draft.kind == com.pocketmind.ScheduledActionKind.ALARM) "set_alarm" else "set_reminder"
                            val result = toolRegistry.execute(toolName, arguments, confirmed = true)
                            val response = if (result.succeeded) {
                                val action = if (draft.kind == com.pocketmind.ScheduledActionKind.ALARM) "Alarm" else "Reminder"
                                "PM_SCHEDULE_V1:" + JSONObject()
                                    .put("kind", if (draft.kind == com.pocketmind.ScheduledActionKind.ALARM) "alarm" else "reminder")
                                    .put("task", draft.task)
                                    .put("when", draft.whenText)
                                    .toString()
                            } else {
                                "I couldn't save it: " + JSONObject(result.json).optString("error", "Please check the date and time.")
                            }
                            saveChatMessage("assistant", response)
                            _status.value = if (result.succeeded) "Saved locally" else "Could not save alarm/reminder"
                            _error.value = !result.succeeded
                        }
                    }
                    lastFailedMessage = null
                    return@launch
                }

                val parsedQuery = LocalQuestionParser().parse(text, notificationContext)
                val learning = PocketMindLearning(dao)
                // Phone-data questions and their follow-ups use the local DB only while enabled.
                // Calculations remain local regardless of DB-session state.
                val mayAnswerLocally = parsedQuery?.kind == LocalIntentKind.CALCULATION || dbSessionEnabled
                val localResult = if (mayAnswerLocally) {
                    LocalAnswerEngine(toolRegistry).answer(text, notificationContext)
                } else {
                    com.pocketmind.LocalEngineResult(handled = false)
                }
                if (localResult.handled) {
                    localResult.nextContext?.let { learning.learn(text, it.kind) }
                    localConversationContext = localResult.nextContext
                    saveChatMessage("user", text)
                    val assistantMessageId = saveChatMessage("assistant", localResult.response.orEmpty())
                    if (dbSessionEnabled && parsedQuery?.kind in setOf(LocalIntentKind.NOTIFICATIONS, LocalIntentKind.SMS)) {
                        _importantButtonMessageId.value = assistantMessageId
                        _importantButtonKind.value = parsedQuery?.kind
                    }
                    lastFailedMessage = null
                    _status.value = "Answered on this device (Kotlin)"
                    return@launch
                }
                if (dbSessionEnabled && parsedQuery == null) {
                    val learnedIntent = learning.predict(text)
                    if (learnedIntent != null) {
                        val learnedResult = LocalAnswerEngine(toolRegistry).answerPlanned(learnedIntent)
                        if (learnedResult.handled) {
                            localConversationContext = learnedResult.nextContext
                            saveChatMessage("user", text)
                            saveChatMessage("assistant", learnedResult.response.orEmpty())
                            lastFailedMessage = null
                            _status.value = "Matched a learned local request"
                            return@launch
                        }
                    }
                }
                localConversationContext = null
                val casualReply = LocalConversationResponder.reply(text)
                if (casualReply != null) {
                    saveChatMessage("user", text)
                    saveChatMessage("assistant", casualReply)
                    lastFailedMessage = null
                    _status.value = "Answered locally (Kotlin)"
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

    private fun isLocalCallHistoryCard(content: String): Boolean {
        if (!content.startsWith("PM_EVENT_V1:")) return false
        return runCatching {
            JSONObject(content.removePrefix("PM_EVENT_V1:")).optString("title") == "Call history"
        }.getOrDefault(false)
    }

    private suspend fun saveChatMessage(role: String, content: String): Long {
        val safeContent = if (role == "assistant" && isLocalCallHistoryCard(content)) content.take(8000)
            else CaptureSanitizer.safeText(content, 8000)
        return dao.insertChatMessage(ChatMessageEntity(role = role, content = safeContent))
    }

    fun loadImportantMessages() {
        val kind = _importantButtonKind.value ?: return
        if (!_dbSessionActive.value || _importantMessagesLoading.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _importantMessagesLoading.value = true
            try {
                val now = System.currentTimeMillis()
                val since = now - 24L * 60L * 60L * 1000L
                val keywords = listOf(
                    "otp", "one time password", "verification code", "security code",
                    "important", "urgent", "call me", "please call", "emergency",
                    "asap", "payment", "transaction", "debited", "credited",
                    "bank", "fraud", "suspicious", "action required", "account blocked"
                )
                val items = when (kind) {
                    LocalIntentKind.NOTIFICATIONS -> dao.notificationsForImportance(since, now).mapNotNull { item ->
                        val content = listOf(item.title, item.body).filter { it.isNotBlank() }.joinToString(" — ")
                        val matches = keywords.filter { content.contains(it, ignoreCase = true) }
                        if (matches.isEmpty()) null else ImportantMessageItem(item.appName.ifBlank { item.packageName }, content.take(500), item.receivedAt, matches)
                    }
                    LocalIntentKind.SMS -> dao.smsForImportance(since, now).mapNotNull { item ->
                        val matches = keywords.filter { item.body.contains(it, ignoreCase = true) }
                        if (matches.isEmpty()) null else ImportantMessageItem(item.contactName?.takeIf { it.isNotBlank() } ?: item.address, item.body.take(500), item.receivedAt, matches)
                    }
                    else -> emptyList()
                }
                val groups = when (kind) {
                    LocalIntentKind.NOTIFICATIONS -> dao.importantNotificationCounts(since, now)
                    LocalIntentKind.SMS -> dao.importantSmsCounts(since, now)
                    else -> emptyList()
                }.map { ImportantMessageGroup(it.label, it.count) }
                _importantMessages.value = ImportantMessagesSnapshot(
                    if (kind == LocalIntentKind.NOTIFICATIONS) "Notifications" else "SMS",
                    groups.sumOf { it.count }, groups, items.take(100)
                )
            } catch (_: Exception) {
                _importantMessages.value = ImportantMessagesSnapshot(
                    if (kind == LocalIntentKind.NOTIFICATIONS) "Notifications" else "SMS", 0, emptyList(), emptyList()
                )
            } finally {
                _importantMessagesLoading.value = false
            }
        }
    }

    private fun createToolRegistry(allowInboxReads: Boolean): ToolRegistry = ToolRegistry(
        dao,
        context = appContext,
        beforeInboxRead = {},
        inboxReadsEnabled = allowInboxReads,
        webTools = WebToolService(
            apiKeyProvider = { runCatching { keyStore.read("web_search") }.getOrNull() },
            providerProvider = { settings.getString("web_search_provider", "DUCKDUCKGO") ?: "DUCKDUCKGO" },
            fallbackApiKeyProvider = { provider -> runCatching { keyStore.read("web_" + provider.lowercase()) ?: keyStore.read("web_search") }.getOrNull() }
        ),
        scheduleReminder = { id, triggerAt, title ->
            ReminderAlarmScheduler.schedule(appContext, ReminderAlarmScheduler.KIND_REMINDER, id, triggerAt, title)
        },
        scheduleAlarm = { id, triggerAt, label, isTimer ->
            // Keep scheduling entirely in PocketMind's AlarmManager; do not launch the Clock UI.
            ReminderAlarmScheduler.schedule(appContext, if (isTimer) ReminderAlarmScheduler.KIND_TIMER else ReminderAlarmScheduler.KIND_ALARM, id, triggerAt, label)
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
