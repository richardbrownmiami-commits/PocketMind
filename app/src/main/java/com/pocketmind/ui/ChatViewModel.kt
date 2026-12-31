package com.pocketmind.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocketmind.AgentRunner
import com.pocketmind.AlarmReminderConversation
import com.pocketmind.AlarmReminderFlowResult
import com.pocketmind.DataSync
import com.pocketmind.attention.MakeNotesParser
import com.pocketmind.CaptureSanitizer
import com.pocketmind.EncryptedProviderKeyStore
import com.pocketmind.LocalAnswerEngine
import com.pocketmind.LocalConversationResponder
import com.pocketmind.LocalIntent
import com.pocketmind.LocalIntentKind
import com.pocketmind.LocalQuestionParser
import com.pocketmind.LocalTimeParser
import com.pocketmind.OnlineSearchCommand
import com.pocketmind.SkyFetchService
import com.pocketmind.OnDeckLanguage
import com.pocketmind.PocketMindLearning
import com.pocketmind.ProviderClient
import com.pocketmind.ProviderConfig
import com.pocketmind.ProviderKind
import com.pocketmind.ReminderAlarmScheduler
import com.pocketmind.SmartScheduleTextParser
import com.pocketmind.SmartScheduleLabelSuggester
import com.pocketmind.ParsedSmartSchedule
import com.pocketmind.UniversalScheduleDraft
import com.pocketmind.UniversalScheduleManager
import com.pocketmind.ToolRegistry
import com.pocketmind.WebToolService
import com.pocketmind.data.ChatMessageEntity
import com.pocketmind.data.AttentionItemEntity
import com.pocketmind.data.AttentionTaskEntity
import com.pocketmind.data.NotificationEntity
import com.pocketmind.data.SmsEntity
import com.pocketmind.data.ImportanceCountGroup
import com.pocketmind.data.ActivitySummary
import com.pocketmind.data.SummaryPeriod
import java.util.Calendar
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

data class ChatAttachment(val displayName: String, val textContent: String? = null, val imageDataUri: String? = null)
data class ImportantMessageGroup(val label: String, val count: Int)
data class ImportantMessageItem(val group: String, val body: String, val receivedAt: Long, val keywords: List<String>)
data class ImportantMessagesSnapshot(val kind: String, val totalMatches: Int, val groups: List<ImportantMessageGroup>, val items: List<ImportantMessageItem>)
private data class DeckItem(val kind: String, val id: Long, val title: String, val triggerAt: Long, val isTimer: Boolean = false)
private data class DeckSnapshot(val schedules: List<DeckItem>, val attention: List<AttentionItemEntity>)
private data class PendingDeckDelete(val matches: List<DeckItem>)
private data class PendingSmartSchedule(
    var parsed: ParsedSmartSchedule,
    var name: String = "",
    var startDate: LocalDate? = null,
    var endDate: LocalDate? = null,
    var phase: Phase = Phase.NAME
) {
    enum class Phase { NAME, START, DURATION, CONFIRM, CORRECT }
}

class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext: Application = application
    private val dao = PocketMindDatabase.get(application).dao()
    private val settings = application.getSharedPreferences("agent_settings", Application.MODE_PRIVATE)
    private val keyStore = EncryptedProviderKeyStore(application.applicationContext)
    private val onlineSearchService = SkyFetchService()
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
    private var activeSendJob: Job? = null
    private var localConversationContext: LocalIntent? = null
    private val alarmReminderConversation = AlarmReminderConversation()
    private var pendingDeckDelete: PendingDeckDelete? = null
    private var pendingSmartSchedule: PendingSmartSchedule? = null
    private val _scheduleDatePickerRequested = MutableStateFlow(false)
    val scheduleDatePickerRequested: StateFlow<Boolean> = _scheduleDatePickerRequested.asStateFlow()
    private val _dbSessionActive = MutableStateFlow(false)
    val dbSessionActive: StateFlow<Boolean> = _dbSessionActive.asStateFlow()
    private val _pendingMessageReviewCount = MutableStateFlow(0)
    val pendingMessageReviewCount: StateFlow<Int> = _pendingMessageReviewCount.asStateFlow()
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
    private val _summaryPeriod = MutableStateFlow(SummaryPeriod.LAST_2_HOURS)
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
            dao.observePendingMessageAttentionCount().collect { count ->
                _pendingMessageReviewCount.value = count
            }
        }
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

    fun send(rawText: String, attachment: ChatAttachment? = null) {
        val text = rawText.trim().ifBlank { if (attachment?.imageDataUri != null) "Please describe the attached image." else "" }
        val promptText = if (!attachment?.textContent.isNullOrBlank()) text + "\n\nAttached file (" + attachment!!.displayName + "):\n" + attachment.textContent else text
        if ((promptText.isBlank() && attachment?.imageDataUri == null) || promptText.length > 300000 || _sending.value) return
        activeSendJob = viewModelScope.launch {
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

                val smartScheduleResponse = handleSmartScheduleMessage(text)
                if (smartScheduleResponse != null) {
                    saveChatMessage("user", text)
                    saveChatMessage("assistant", smartScheduleResponse)
                    _status.value = if (smartScheduleResponse.startsWith("Saved schedule:")) "Smart schedule saved locally" else "Setting up smart schedule locally"
                    _error.value = false
                    lastFailedMessage = null
                    return@launch
                }

                // YMusic is controlled through its exported MediaSession service, not its UI.
                val musicResponse = com.pocketmind.YMusicIntegration.handle(appContext, text)
                if (musicResponse != null) {
                    saveChatMessage("user", text)
                    saveChatMessage("assistant", musicResponse)
                    _status.value = "YMusic command handled through MediaSession"
                    lastFailedMessage = null
                    return@launch
                }

                // Online search is explicit and Kotlin-only; it bypasses local Q&A and AI routing.
                val onlineSearchRequest = OnlineSearchCommand.parse(text)
                if (onlineSearchRequest != null) {
                    saveChatMessage("user", text)
                    if (onlineSearchRequest.query.isBlank()) {
                        saveChatMessage("assistant", "Use: search online <your question>")
                        _status.value = "Online search command needs a query"
                    } else {
                        _status.value = "Searching the public web…"
                        try {
                            val results = onlineSearchService.research(onlineSearchRequest.query)
                            saveChatMessage("assistant", OnlineSearchCommand.formatResults(onlineSearchRequest.query, results))
                            _status.value = "Online research completed (SkyFetch)"
                            _error.value = false
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            saveChatMessage("assistant", "Online search failed: " + (e.message ?: "SkyFetch could not retrieve results from its public search sources").take(240))
                            _status.value = "Online search unavailable"
                            _error.value = true
                        }
                    }
                    lastFailedMessage = null
                    return@launch
                }

                // "On Deck" is an explicit local command; it lists future active items only.
                if (OnDeckLanguage.isOnDeckRequest(text)) {
                    pendingDeckDelete = null
                    val deck = DeckSnapshot(
                        schedules = loadUpcomingDeckItems(),
                        attention = dao.pendingOnDeckAttentionItems()
                    )
                    saveChatMessage("user", text)
                    saveChatMessage("assistant", formatDeck(deck))
                    _status.value = "Loaded upcoming items from this device"
                    lastFailedMessage = null
                    return@launch
                }

                pendingDeckDelete?.let { pending ->
                    saveChatMessage("user", text)
                    val normalized = text.trim().lowercase()
                    when {
                        normalized.matches(Regex("^(yes|yeah|yep|confirm|delete|do it|okay|ok)$")) && pending.matches.size == 1 -> {
                            val item = pending.matches.single()
                            runCatching {
                                if (item.kind == "reminder") {
                                    ReminderAlarmScheduler.cancel(appContext, ReminderAlarmScheduler.KIND_REMINDER, item.id)
                                    dao.deleteReminder(item.id)
                                } else {
                                    val kind = if (item.isTimer) ReminderAlarmScheduler.KIND_TIMER else ReminderAlarmScheduler.KIND_ALARM
                                    ReminderAlarmScheduler.cancel(appContext, kind, item.id)
                                    if (!item.isTimer) ReminderAlarmScheduler.dismissClockAlarm(appContext, item.id)
                                    dao.deleteAlarm(item.id)
                                }
                            }.onSuccess {
                                saveChatMessage("assistant", "${item.title} ${item.kind} deleted.")
                                _status.value = "Scheduled item deleted"
                            }.onFailure {
                                saveChatMessage("assistant", "I couldn't delete that item. Please try again.")
                                _error.value = true
                            }
                            pendingDeckDelete = null
                        }
                        normalized.matches(Regex("^(no|nope|cancel|stop|never mind|nevermind)$")) -> {
                            pendingDeckDelete = null
                            saveChatMessage("assistant", "Okay, nothing was deleted.")
                            _status.value = "Delete cancelled"
                        }
                        pending.matches.size > 1 -> {
                            val ordinal = Regex("^(?:the\\s+)?(first|1|second|2|third|3|fourth|4)(?:\\s+one)?$").matchEntire(normalized)
                            val index = ordinal?.groupValues?.get(1)?.let {
                                when (it) { "first", "1" -> 0; "second", "2" -> 1; "third", "3" -> 2; else -> 3 }
                            }
                            val chosen = index?.takeIf { it in pending.matches.indices }?.let { pending.matches[it] }
                            if (chosen != null) {
                                pendingDeckDelete = PendingDeckDelete(listOf(chosen))
                                saveChatMessage("assistant", "Delete ${chosen.title} (${chosen.kind}) scheduled for ${formatDeckTime(chosen.triggerAt)}? Reply Yes or No.")
                            } else {
                                saveChatMessage("assistant", "Please choose an item by saying first, second, third, or fourth.")
                            }
                        }
                        else -> saveChatMessage("assistant", "Please reply Yes to delete, or No to cancel.")
                    }
                    return@launch
                }

                // Explicit "make a note(s) for ..." commands are always handled locally.
                // They create checklist tasks, not timed reminders or personal-memory facts.
                val makeNotesCommand = MakeNotesParser.parse(text)
                if (makeNotesCommand != null && alarmReminderConversation.hasPending) {
                    saveChatMessage("user", text)
                    saveChatMessage("assistant", "You have an alarm or reminder setup in progress. Say “cancel” first, then send the make-notes command again.")
                    _status.value = "Finish or cancel the current schedule first"
                    return@launch
                }
                if (makeNotesCommand != null) {
                    saveChatMessage("user", text)
                    val response = when {
                        makeNotesCommand.needsForPhrase ->
                            "Please use “make a note for …” or “make notes for …” so I know which text to save."
                        makeNotesCommand.tasks.isEmpty() ->
                            "I didn't find any task text after “for”. Try: Make a note for to work on this and read a book."
                        else -> {
                            withContext(Dispatchers.IO) {
                                makeNotesCommand.tasks.forEach { task ->
                                    val taskId = dao.insertAttentionTask(AttentionTaskEntity(title = task))
                                    if (taskId > 0L && com.pocketmind.TaskPromptScheduler.hasRepeatedTestKeyword(task)) {
                                        com.pocketmind.TaskPromptScheduler.scheduleTestPrompt(getApplication(), taskId)
                                    }
                                }
                                com.pocketmind.TaskPromptScheduler.scheduleNext(getApplication())
                            }
                            "Saved to Tasks and Attention Center:\n" +
                                makeNotesCommand.tasks.joinToString("\n") { "☐ $it" }
                        }
                    }
                    saveChatMessage("assistant", response)
                    _status.value = if (makeNotesCommand.tasks.isNotEmpty()) "Saved tasks locally" else "Make-notes command needs task text"
                    _error.value = false
                    lastFailedMessage = null
                    return@launch
                }

                if (OnDeckLanguage.isDeleteRequest(text)) {
                    val upcoming = loadUpcomingDeckItems()
                    val matches = findDeckMatches(text, upcoming)
                    saveChatMessage("user", text)
                    when {
                        matches.isEmpty() -> saveChatMessage("assistant", if (upcoming.isEmpty()) "Your deck has no upcoming active alarms or reminders." else "I couldn't find a matching upcoming item. Say “what's on deck?” to see your list.")
                        matches.size == 1 -> {
                            val item = matches.single()
                            pendingDeckDelete = PendingDeckDelete(matches)
                            saveChatMessage("assistant", "I found ${item.title} (${item.kind}) for ${formatDeckTime(item.triggerAt)}. Delete it? Reply Yes or No.")
                        }
                        else -> {
                            pendingDeckDelete = PendingDeckDelete(matches)
                            saveChatMessage("assistant", "I found multiple matching upcoming items:\n" + matches.mapIndexed { index, item -> "${index + 1}. ${item.title} (${item.kind}) — ${formatDeckTime(item.triggerAt)}" }.joinToString("\n") + "\nWhich one should I delete? Say first, second, third, or fourth.")
                        }
                    }
                    _status.value = "Checking upcoming schedule"
                    lastFailedMessage = null
                    return@launch
                }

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
                // Cloud requests intentionally do not receive persisted chat history.
                // Local Kotlin answers can contain phone data and must stay on-device.
                val prior = JSONArray()
                saveChatMessage("user", if (attachment != null) text + "\n[Attachment: " + attachment.displayName + "]" else text)
                _status.value = "Thinking…"
                val runner = AgentRunner(
                    ProviderClient(), toolRegistry,
                    blockPrivateData = settings.getBoolean("block_private_data", true),
                    redactPersonalData = settings.getBoolean("redact_personal_data", true)
                )
                val result = runner.runTurn(prior, promptText, config, confirmWrite = { call ->
                    val deferred = CompletableDeferred<Boolean>()
                    confirmationResult = deferred
                    _confirmation.value = "PocketMind wants to run ‘" + call.name + "’ and change local data.\n\n" + call.arguments.toString().take(700)
                    try { deferred.await() } finally {
                        if (confirmationResult === deferred) confirmationResult = null
                        _confirmation.value = null
                    }
                }, fallback = fallback, onToolStatus = { toolStatus -> _status.value = toolStatus }, imageDataUri = attachment?.imageDataUri)
                saveChatMessage("assistant", result.response)
                lastFailedMessage = null
                _status.value = "Ready"
            } catch (e: CancellationException) {
                _status.value = "Generation stopped"
                throw e
            } catch (e: Exception) {
                lastFailedMessage = text
                _error.value = true
                _status.value = "Request failed: " + (e.message ?: "unknown error").take(180)
                settings.edit().putString("last_provider_error", _status.value).apply()
            } finally {
                _sending.value = false
                activeSendJob = null
            }
        }
    }


    private fun scheduleLabelMessage(message: String, label: String, suffix: String = ""): String =
        "PM_SCHEDULE_LABEL_V1:" + JSONObject()
            .put("message", message)
            .put("label", label)
            .put("suffix", suffix)
            .toString()

    private fun isCalendarDateChoice(answer: String): Boolean {
        val value = answer.trim().lowercase()
        return value in setOf("choose date", "calendar", "pick a date", "select a date", "choose a day", "custom date") ||
            Regex("\\b(open|show)\\s+(the\\s+)?calendar\\b").containsMatchIn(value) ||
            Regex("\\b(choose|pick|select)\\s+(a\\s+)?(date|day|calendar)\\b").containsMatchIn(value)
    }

    /** Understands common conversational answers without requiring an exact one-word reply. */
    private fun parseSmartScheduleStartDate(answer: String): LocalDate? {
        val value = answer.trim()
        val normalized = value.lowercase()
        if (Regex("\\b(today|current day|start now|starting today)\\b").containsMatchIn(normalized)) {
            return LocalDate.now()
        }
        if (Regex("\\b(tomorrow|next day|starting tomorrow)\\b").containsMatchIn(normalized)) {
            return LocalDate.now().plusDays(1)
        }
        val dateText = value.replace(
            Regex("(?i)^(please\\s+)?(start|begin|schedule|set)\\s+(it\\s+)?(on\\s+)?"),
            ""
        ).replace(Regex("(?i)^on\\s+"), "").trim()
        runCatching { LocalDate.parse(dateText) }.getOrNull()?.let { return it }
        val formats = listOf(
            "d/M/uuuu", "d-M-uuuu", "d.M.uuuu",
            "d MMM uuuu", "d MMMM uuuu", "MMM d, uuuu", "MMMM d, uuuu",
            "MMM d uuuu", "MMMM d uuuu"
        )
        return formats.firstNotNullOfOrNull { pattern ->
            runCatching {
                LocalDate.parse(dateText, DateTimeFormatter.ofPattern(pattern, java.util.Locale.ENGLISH))
            }.getOrNull()
        }
    }

    private fun isNaturalYes(answer: String): Boolean {
        val value = answer.trim().lowercase().replace(Regex("[.!?,]+$"), "")
        return value in setOf("yes", "y", "yeah", "yep", "sure", "correct", "that's right",
            "that is right", "confirm", "go ahead", "proceed", "okay", "ok", "start", "start it") ||
            Regex("^(yes|yeah|yep|sure|correct|confirm|go ahead|proceed|okay|ok)\\b").containsMatchIn(value)
    }

    private fun isNaturalNo(answer: String): Boolean {
        val value = answer.trim().lowercase().replace(Regex("[.!?,]+$"), "")
        return value in setOf("no", "n", "nope", "not right", "change it", "change date",
            "choose again", "choose another date", "pick another day", "different day") ||
            Regex("^(no|nope)\\b").containsMatchIn(value) ||
            Regex("\\b(change|choose|pick)\\s+(another|a different|the)\\s+(date|day)\\b").containsMatchIn(value)
    }

    private fun startDateChoicePrompt(prefix: String = ""): String = buildString {
        if (prefix.isNotBlank()) append(prefix).append("\n\n")
        append("From when do you want to start this plan?\n")
        append("Today — starts at the next upcoming activity time in today's schedule.\n")
        append("Tomorrow — starts at the first scheduled activity time tomorrow.\n")
        append("Choose date — opens the calendar so you can select the start date yourself.")
    }

    private fun handleSmartScheduleMessage(message: String): String? {
        val pending = pendingSmartSchedule
        if (pending == null) {
            val payload = SmartScheduleTextParser.extractCommandPayload(message) ?: return null
            val parsed = SmartScheduleTextParser.parse(payload)
            if (!parsed.isValid()) return "I found the schedule command, but couldn't detect valid time-and-activity entries. Include entries such as 7:00 AM - Breakfast and try again."
            val suggestion = SmartScheduleLabelSuggester.suggest(parsed)
            pendingSmartSchedule = PendingSmartSchedule(parsed, name = suggestion.label)
            val suggestedName = if (suggestion.isConfident) suggestion.label else "New Scheduler"
            return scheduleLabelMessage(
                message = "I detected ${parsed.activities.size} activities. Suggested schedule name:",
                label = suggestedName,
                suffix = "Reply OK to use this name, or type your own schedule name."
            )
        }
        val answer = message.trim()
        if (answer.equals("cancel", true) || answer.equals("stop", true)) {
            pendingSmartSchedule = null
            _scheduleDatePickerRequested.value = false
            return "Schedule setup cancelled. No alarms were created."
        }
        return when (pending.phase) {
            PendingSmartSchedule.Phase.NAME -> {
                if (answer.isBlank() || answer.length > 80) "Please enter a schedule name (1–80 characters), or reply OK to use the suggested name."
                else {
                    val acceptSuggestion = answer.equals("ok", true) || answer.equals("okay", true) ||
                        answer.equals("yes", true) || answer.equals("confirm", true) ||
                        answer.equals("use it", true)
                    if (!acceptSuggestion) pending.name = answer
                    pending.phase = PendingSmartSchedule.Phase.START
                    scheduleLabelMessage(
                        message = "Schedule name selected:",
                        label = pending.name,
                        suffix = startDateChoicePrompt()
                    )
                }
            }
            PendingSmartSchedule.Phase.START -> {
                if (isCalendarDateChoice(answer)) {
                    _scheduleDatePickerRequested.value = true
                    return "Choose your start date in the calendar."
                }
                val date = parseSmartScheduleStartDate(answer)
                if (date == null) {
                    startDateChoicePrompt("Actually, I didn't understand your answer. Please choose one of these options: Today, Tomorrow, or Choose date.")
                } else if (date.isBefore(LocalDate.now())) {
                    startDateChoicePrompt("That date has already passed. Please choose Today, Tomorrow, or Choose date.")
                } else {
                    pending.startDate = date
                    val inferredDays = pending.parsed.inferredDurationDays
                    if (inferredDays != null) {
                        if (
                            inferredDays == 1 && date == LocalDate.now() &&
                            pending.parsed.daysOfWeek.isEmpty() &&
                            pending.parsed.activities.all { !it.time.isAfter(java.time.LocalTime.now()) }
                        ) {
                            startDateChoicePrompt("All activities in this one-day plan have already passed today. Please choose Tomorrow or another start date.")
                        } else {
                            val end = date.plusDays((inferredDays - 1).toLong())
                            pending.endDate = end
                            pending.phase = PendingSmartSchedule.Phase.CONFIRM
                            buildSmartSchedulePreview(pending, end)
                        }
                    } else {
                        pending.phase = PendingSmartSchedule.Phase.DURATION
                        "Start date set to $date. How long should this plan run?\nSuggested answers: 1 week, 2 weeks, 1 month, or 3 months. You can also say 10 days, 6 weeks, a custom end date (YYYY-MM-DD), or until I stop it."
                    }
                }
            }
            PendingSmartSchedule.Phase.DURATION -> {
                var start = requireNotNull(pending.startDate)
                if (answer.equals("choose end date", true) || answer.equals("end date", true)) {
                    _scheduleDatePickerRequested.value = true
                    return "Choose the final date for this schedule."
                }
                val end = parseSmartScheduleEndDate(answer, start)
                if (end == null || end.isBefore(start) || end.isAfter(LocalDate.of(2099, 12, 31))) {
                    "Please enter a duration such as 10 days, 2 weeks, 1 month, or a valid end date on/after $start (YYYY-MM-DD), or say “until I stop it”."
                } else if (
                    start == LocalDate.now() && end == start &&
                    pending.parsed.daysOfWeek.isEmpty() &&
                    pending.parsed.activities.all { !it.time.isAfter(java.time.LocalTime.now()) }
                ) {
                    "All activities in this one-day plan have already passed today. Reply “tomorrow” to start tomorrow, or choose a different start date."
                } else if (
                    start == end && pending.parsed.daysOfWeek.isNotEmpty() &&
                    start.dayOfWeek.value !in pending.parsed.daysOfWeek
                ) {
                    "The selected start date is not one of the plan's specified weekdays. Choose a matching date or a longer duration."
                } else {
                    pending.endDate = end
                    pending.phase = PendingSmartSchedule.Phase.CONFIRM
                    buildSmartSchedulePreview(pending, end)
                }
            }
            PendingSmartSchedule.Phase.CONFIRM -> when {
                answer.equals("yes", true) || answer.equals("confirm", true) || answer.equals("save", true) -> {
                    val id = runCatching {
                        UniversalScheduleManager.save(
                            appContext,
                            UniversalScheduleDraft(
                                name = pending.name,
                                activities = pending.parsed.activities,
                                daysOfWeek = pending.parsed.daysOfWeek,
                                startDate = requireNotNull(pending.startDate),
                                endDate = requireNotNull(pending.endDate),
                                specialNotes = pending.parsed.specialNotes
                            )
                        )
                    }.getOrNull()
                    pendingSmartSchedule = null
                    _scheduleDatePickerRequested.value = false
                    if (id == null) "I couldn't save this schedule. Please check its dates and try again."
                    else "Saved schedule: ${pending.name}. Alarms are stored locally on this device."
                }
                answer.equals("no", true) -> {
                    pending.phase = PendingSmartSchedule.Phase.CORRECT
                    "No problem. What would you like to correct?\nYou can paste a corrected plan, or say: change duration to 10 days; change start date to tomorrow; or change schedule name to My Plan. No alarms have been created."
                }
                else -> "Please reply YES to create this schedule, or NO to make corrections."
            }
            PendingSmartSchedule.Phase.CORRECT -> {
                val replacementPlan = SmartScheduleTextParser.extractCommandPayload(answer)
                if (replacementPlan != null) {
                    val corrected = SmartScheduleTextParser.parse(replacementPlan)
                    if (!corrected.isValid()) {
                        "I couldn't detect valid activities in that replacement. Paste the corrected plan with times and activities."
                    } else {
                        pending.parsed = corrected
                        val inferred = corrected.inferredDurationDays
                        if (inferred != null) {
                            val end = requireNotNull(pending.startDate).plusDays((inferred - 1L).toLong())
                            pending.endDate = end
                            pending.phase = PendingSmartSchedule.Phase.CONFIRM
                            buildSmartSchedulePreview(pending, end)
                        } else {
                            pending.phase = PendingSmartSchedule.Phase.DURATION
                            "Updated the plan. How long should it run? Suggested answers: 1 week, 2 weeks, 1 month, or 3 months. You can also enter a custom duration such as 10 days."
                        }
                    }
                } else {
                    val normalized = answer.lowercase()
                    when {
                        normalized.startsWith("change duration to ") || normalized.startsWith("duration ") -> {
                            val value = answer.substringAfter("to ", answer.substringAfter("duration ", "")).trim()
                            val start = requireNotNull(pending.startDate)
                            val end = parseSmartScheduleEndDate(value, start)
                            if (end == null || end.isBefore(start) || end.isAfter(LocalDate.of(2099, 12, 31))) {
                                "I couldn't understand that duration. Try 10 days, 2 weeks, 1 month, or a date like 2027-01-31."
                            } else {
                                pending.endDate = end
                                pending.phase = PendingSmartSchedule.Phase.CONFIRM
                                buildSmartSchedulePreview(pending, end)
                            }
                        }
                        normalized.startsWith("change start date to ") -> {
                            val value = answer.substringAfter("change start date to ").trim()
                            val date = parseSmartScheduleStartDate(value)
                            if (date == null || date.isBefore(LocalDate.now())) {
                                "Please provide a valid start date that is today or later, such as tomorrow or 2027-01-05."
                            } else {
                                val oldStart = requireNotNull(pending.startDate)
                                val oldEnd = requireNotNull(pending.endDate)
                                val span = java.time.temporal.ChronoUnit.DAYS.between(oldStart, oldEnd)
                                pending.startDate = date
                                val end = date.plusDays(span.coerceAtLeast(0L))
                                pending.endDate = end
                                pending.phase = PendingSmartSchedule.Phase.CONFIRM
                                buildSmartSchedulePreview(pending, end)
                            }
                        }
                        normalized.startsWith("change schedule name to ") -> {
                            val name = answer.substringAfter("change schedule name to ").trim()
                            if (name.isBlank() || name.length > 80) "Please enter a schedule name between 1 and 80 characters."
                            else {
                                pending.name = name
                                pending.phase = PendingSmartSchedule.Phase.CONFIRM
                                buildSmartSchedulePreview(pending, requireNotNull(pending.endDate))
                            }
                        }
                        else -> "I didn't recognize that correction. Paste the corrected plan, or use: change duration to 10 days; change start date to tomorrow; change schedule name to My Plan."
                    }
                }
            }
        }
    }

    private fun parseSmartScheduleEndDate(value: String, start: LocalDate): LocalDate? {
        val text = value.trim().lowercase()
        if (text in setOf("until i stop it", "until stopped", "until i stop")) return LocalDate.of(2099, 12, 31)
        val explicitDate = runCatching { LocalDate.parse(value.trim()) }.getOrNull()
        if (explicitDate != null) return explicitDate
        val amount = Regex("^(?:for\\s+)?(\\d{1,4})\\s*(days?|d|weeks?|wks?|months?)$").matchEntire(text)
        if (amount != null) {
            val count = amount.groupValues[1].toLongOrNull() ?: return null
            val unit = amount.groupValues[2]
            val days = when {
                unit.startsWith("w") -> count * 7L
                unit.startsWith("month") -> count * 30L
                else -> count
            }
            if (days !in 1L..3650L) return null
            return start.plusDays(days - 1L)
        }
        return when (text) {
            "once", "one day", "1 day" -> start
            "one week", "a week", "weekly", "1 week", "7 days" -> start.plusDays(6)
            "two weeks", "2 weeks" -> start.plusDays(13)
            "one month", "a month", "1 month" -> start.plusDays(29)
            "three months", "3 months" -> start.plusDays(89)
            else -> null
        }
    }

    private fun buildSmartSchedulePreview(pending: PendingSmartSchedule, end: LocalDate): String {
        val start = requireNotNull(pending.startDate)
        return buildString {
            append("SCHEDULE PREVIEW\nName: ").append(pending.name)
            append("\nStarts: ").append(start)
            append("\nEnds: ").append(if (end.year == 2099) "Until stopped" else end)
            append("\nDays: ").append(if (pending.parsed.hasExplicitDays) {
                pending.parsed.daysOfWeek.sorted().joinToString { day ->
                    listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")[day - 1]
                }
            } else if (start == end) "One day only" else "Every day")
            append("\n\nACTIVITIES\n")
            pending.parsed.activities.forEach { activity ->
                append(activity.time).append(" — ").append(activity.description)
                if (activity.instructions.isNotBlank()) append("\n  Instructions: ").append(activity.instructions)
                append('\n')
            }
            if (pending.parsed.specialNotes.isNotEmpty()) {
                append("\nSPECIAL NOTES\n")
                pending.parsed.specialNotes.forEach { append("• ").append(it).append('\n') }
            }
            append("\nReply YES to create alarms, or NO to cancel.")
        }
    }

    fun submitSmartScheduleStartDate(date: LocalDate) {
        _scheduleDatePickerRequested.value = false
        send(date.toString())
    }

    fun dismissSmartScheduleDatePicker() {
        _scheduleDatePickerRequested.value = false
    }

    fun stopGeneration() {
        activeSendJob?.cancel(CancellationException("Stopped by user"))
        _status.value = "Stopping…"
    }

    private suspend fun loadUpcomingDeckItems(): List<DeckItem> {
        val now = System.currentTimeMillis()
        val reminders = dao.pendingReminders().filter { !it.completed && it.triggerAt > now }
            .map { DeckItem("reminder", it.id, it.title, it.triggerAt) }
        val alarms = dao.enabledAlarms().filter { it.enabled && it.triggerAt > now }
            .map { DeckItem(if (it.isTimer) "timer" else "alarm", it.id, it.label, it.triggerAt, it.isTimer) }
        return (reminders + alarms).sortedBy { it.triggerAt }
    }

    private fun formatDeckTime(at: Long): String =
        java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(at))

    private fun formatDeck(deck: DeckSnapshot): String {
        if (deck.schedules.isEmpty() && deck.attention.isEmpty()) {
            return "Your deck is clear. No upcoming alarms or reminders and no pending calls, SMS, or notification attention items."
        }

        val sections = mutableListOf<String>()
        sections += "ON DECK"

        if (deck.schedules.isNotEmpty()) {
            sections += "Upcoming alarms & reminders"
            sections += deck.schedules.mapIndexed { index, item ->
                val icon = when (item.kind) { "reminder" -> "🔔"; "timer" -> "⏱️"; else -> "⏰" }
                "${index + 1}. $icon ${item.title} — ${item.kind.replaceFirstChar { it.uppercase() }} · ${formatDeckTime(item.triggerAt)}"
            }
        }

        if (deck.attention.isNotEmpty()) {
            sections += "Needs attention"
            sections += deck.attention.mapIndexed { index, item ->
                val source = when (item.sourceType) {
                    AttentionItemEntity.SOURCE_CALL -> "📞 Missed call"
                    AttentionItemEntity.SOURCE_SMS -> "💬 SMS"
                    AttentionItemEntity.SOURCE_NOTIFICATION -> "🔔 Notification"
                    else -> "Attention item"
                }
                val state = if (item.status == AttentionItemEntity.STATUS_REVIEW) "Needs review" else "Needs attention"
                val sender = item.sourceLabel.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                val preview = item.preview.takeIf { it.isNotBlank() }?.let { "\n   $it" }.orEmpty()
                "${index + 1}. $source — ${item.title}$sender · $state · ${formatDeckTime(item.detectedAt)}$preview"
            }
        }

        return sections.joinToString("\n")
    }

    private fun findDeckMatches(command: String, items: List<DeckItem>): List<DeckItem> {
        val lower = command.lowercase()
        val requestedKind = when {
            Regex("\\breminders?\\b").containsMatchIn(lower) -> "reminder"
            Regex("\\btimers?\\b").containsMatchIn(lower) -> "timer"
            Regex("\\balarms?\\b").containsMatchIn(lower) -> "alarm"
            else -> null
        }
        val cleaned = lower
            .replace(Regex("\\b(?:please|delete|remove|cancel|erase|my|the|this|that|one|from|on|deck|alarm|alarms|reminder|reminders|timer|timers)\\b"), " ")
            .replace(Regex("[^a-z0-9: ]"), " ")
            .replace(Regex("\\s+"), " ").trim()
        val timeMatch = Regex("\\b(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)\\b").find(lower)
        val timeNeedle = timeMatch?.let {
            val hour = it.groupValues[1].toIntOrNull() ?: return@let null
            val minute = it.groupValues[2].ifBlank { "00" }
            "${if (hour % 12 == 0) 12 else hour % 12}:${minute} ${it.groupValues[3].uppercase()}"
        }
        val terms = cleaned.split(" ").filter {
            it.length > 1 && it !in setOf("at", "for", "tomorrow", "today", "tonight", "am", "pm") && !it.all(Char::isDigit)
        }
        val datePhrase = Regex("\\b(?:today|tomorrow|tonight)\\b").find(lower)?.value
        val dateRange = datePhrase?.let {
            runCatching { LocalTimeParser.parse(it, java.time.Clock.systemDefaultZone()) }.getOrNull()
        }
        return items.filter { item ->
            if (requestedKind != null && item.kind != requestedKind) return@filter false
            val title = item.title.lowercase()
            val titleHit = terms.any { term -> title.contains(term) }
            val timeHit = timeNeedle?.let { needle ->
                val time = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(java.util.Date(item.triggerAt)).lowercase()
                time == needle.lowercase()
            } ?: false
            val dateHit = dateRange?.let { item.triggerAt >= it.startMillis && item.triggerAt <= it.endMillis } ?: false
            when {
                terms.isEmpty() && timeNeedle == null && dateRange == null -> requestedKind != null
                dateRange != null && timeNeedle == null && terms.isEmpty() -> dateHit
                dateRange != null && timeNeedle != null -> dateHit && timeHit && (titleHit || terms.isEmpty())
                dateRange != null -> dateHit && titleHit
                timeNeedle != null && terms.isEmpty() -> timeHit
                timeNeedle != null -> timeHit && titleHit
                else -> titleHit
            }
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

    fun updateChatMessage(id: Long, content: String) {
        val safe = CaptureSanitizer.safeText(content, 4000)
        if (safe.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) { dao.updateChatMessageContent(id, safe) }
    }

    fun retry() { lastFailedMessage?.let(::send) }
    fun resolveConfirmation(approved: Boolean) { confirmationResult?.takeIf { it.isActive }?.complete(approved); _confirmation.value = null }
    fun clearConversation() {
        if (_sending.value) return
        viewModelScope.launch { dao.clearChatMessages(); lastFailedMessage = null; localConversationContext = null; _error.value = false; _status.value = "Conversation cleared" }
    }
    override fun onCleared() { confirmationResult?.cancel(); super.onCleared() }
}
