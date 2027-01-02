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
import com.pocketmind.ToolRegistry
import com.pocketmind.WebToolService
import com.pocketmind.data.ChatMessageEntity
import com.pocketmind.data.ChatConversationEntity
import com.pocketmind.data.AttentionItemEntity
import com.pocketmind.data.AttentionTaskEntity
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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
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
data class DashboardScheduleItem(val kind: String, val id: Long, val title: String, val triggerAt: Long, val isTimer: Boolean = false)
private data class DeckItem(val kind: String, val id: Long, val title: String, val triggerAt: Long, val isTimer: Boolean = false)
private data class DeckSnapshot(val schedules: List<DeckItem>, val attention: List<AttentionItemEntity>)
private data class PendingDeckDelete(val matches: List<DeckItem>)

class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext: Application = application
    private val dao = PocketMindDatabase.get(application).dao()
    private val settings = application.getSharedPreferences("agent_settings", Application.MODE_PRIVATE)
    private val keyStore = EncryptedProviderKeyStore(application.applicationContext)
    private val onlineSearchService = SkyFetchService()
    private val _messages = MutableStateFlow<List<ChatMessageEntity>>(emptyList())
    val messages: StateFlow<List<ChatMessageEntity>> = _messages.asStateFlow()
    private val _conversations = MutableStateFlow<List<ChatConversationEntity>>(emptyList())
    val conversations: StateFlow<List<ChatConversationEntity>> = _conversations.asStateFlow()
    private val _activeConversationId = MutableStateFlow(-1L)
    private val _dashboardMessages = MutableStateFlow<List<ChatMessageEntity>>(emptyList())
    val dashboardMessages: StateFlow<List<ChatMessageEntity>> = _dashboardMessages.asStateFlow()
    val activeConversationId: StateFlow<Long> = _activeConversationId.asStateFlow()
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
    private val replyVariety = com.pocketmind.reply.ReplyVariety()
    private val questionStats = ReplyEngineStore.stats(application)
    private val replyLog = ReplyEngineStore.log(application)

    private fun replyEngineOn() = settings.getBoolean(ReplyEngineSettings.KEY_USUAL_QUESTIONS, true)
    private fun offlineOnly() = settings.getBoolean(ReplyEngineSettings.KEY_OFFLINE_ONLY, false)

    /** English / Hinglish / mix wording (Settings), varied unless "Same wording every time" is chosen. */
    private fun phrasingFor(userText: String, userWroteHinglish: Boolean): com.pocketmind.reply.Phrasing {
        val variety = if (settings.getBoolean(ReplyEngineSettings.KEY_VARIED, true)) replyVariety else com.pocketmind.reply.ReplyVariety(fixed = true)
        val language = com.pocketmind.reply.Phrasing.choose(settings.getString(ReplyEngineSettings.KEY_LANGUAGE, "mix").orEmpty(), userWroteHinglish, variety)
        val mood = if (variety.fixed) com.pocketmind.reply.Mood.NEUTRAL else com.pocketmind.reply.MoodReader.read(userText)
        return com.pocketmind.reply.Phrasing(variety, language, mood)
    }

    private fun logReply(question: String, understood: String, source: String, found: Int, rules: List<String>, reply: String, startedNanos: Long, asked: Int = 0) {
        val ms = (System.nanoTime() - startedNanos) / 1_000_000
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                replyLog.add(com.pocketmind.reply.EngineLogEntry(System.currentTimeMillis(), question, understood, source, found,
                    rules.joinToString(", "), reply.substringAfter("\"summary\":\"", reply).take(400), ms, asked))
            }
        }
    }

    /**
     * Usual questions: when a data session starts, answer up to 3 questions asked 10+ times in 30 days, by themselves.
     * At most once every 30 minutes. Text only.
     */
    private suspend fun answerUsualQuestions() {
        if (!replyEngineOn()) return
        val now = System.currentTimeMillis()
        val habits = withContext(Dispatchers.IO) {
            if (now - questionStats.lastGreetedAt() < 30 * 60_000L) emptyList() else questionStats.habits(now, 3)
        }
        if (habits.isEmpty()) return
        _activeConversationId.first { it > 0L }
        val phrasing = phrasingFor("", false)
        val hour = java.time.LocalTime.now().hour
        val hi = phrasing.hinglish
        val hello = when { hour < 12 -> if (hi) "Good morning!" else "Good morning!"; hour < 17 -> if (hi) "Namaste!" else "Good afternoon!"; else -> if (hi) "Good evening!" else "Good evening!" }
        val intro = phrasing.pick("usual.intro",
            listOf("$hello Here's what you usually ask:", "$hello Your usual questions, already answered:", "$hello I checked your usual questions for you:"),
            listOf("$hello Aap jo roz poochhte ho, wo ye raha:", "$hello Aapke usual sawaalon ke jawab:", "$hello Maine aapke roz ke sawaal check kar liye:"))
        saveChatMessage("assistant", intro)
        val registry = createToolRegistry(true)
        habits.forEach { habit ->
            val started = System.nanoTime()
            val result = runCatching {
                com.pocketmind.LocalAnswerEngine(registry, phrasing = phrasing).answerPlanned(habit.intent)
            }.getOrNull() ?: return@forEach
            if (!result.handled) return@forEach
            val label = com.pocketmind.reply.QuestionShape.label(habit.intent)
            saveChatMessage("assistant", "❓ $label\n" + (result.plainText ?: result.response.orEmpty()))
            logReply("(auto) $label", label, "usual question", result.found, result.rules, result.plainText ?: result.response.orEmpty(), started, habit.count)
        }
        withContext(Dispatchers.IO) { questionStats.markGreeted(now) }
    }

    fun usualQuestionCounts(): List<Triple<String, Int, Int>> = questionStats.all(System.currentTimeMillis())
    fun replyLogEntries(): List<com.pocketmind.reply.EngineLogEntry> = replyLog.entries()
    fun resetQuestionCounts(typed: String): Boolean {
        if (typed.trim() != "YES") return false
        questionStats.reset(); replyLog.clear(); return true
    }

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
                runCatching { withContext(Dispatchers.Main) { if (_dbSessionActive.value) answerUsualQuestions() } }
            }
        }
    }

    init {
        viewModelScope.launch {
            dao.observePendingMessageAttentionCount().collect { count ->
                _pendingMessageReviewCount.value = count
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            // Scrub every saved conversation in bounded pages before exposing history.
            var beforeId = Long.MAX_VALUE
            while (true) {
                val batch = dao.chatMessagesBefore(beforeId, 100)
                if (batch.isEmpty()) break
                batch.forEach { item ->
                    val safe = if (isLocalCallHistoryCard(item.content)) item.content
                        else CaptureSanitizer.safeText(item.content, 8000)
                    if (safe != item.content) dao.updateChatMessageContent(item.id, safe)
                }
                beforeId = batch.minOf { it.id }
                if (batch.size < 100) break
            }
            var saved = dao.allChatConversations()
            if (saved.isEmpty()) {
                val now = System.currentTimeMillis()
                val id = dao.insertChatConversation(ChatConversationEntity(title = "New chat", createdAt = now, updatedAt = now))
                saved = dao.allChatConversations()
                settings.edit().putLong("active_chat_conversation_id", id).apply()
            }
            saved.drop(3).forEach { old ->
                dao.deleteChatMessagesForConversation(old.id)
                dao.deleteChatConversation(old.id)
            }
            saved = dao.allChatConversations()
            val preferredId = settings.getLong("active_chat_conversation_id", saved.first().id)
            val active = saved.firstOrNull { it.id == preferredId } ?: saved.first()
            _activeConversationId.value = active.id
            settings.edit().putLong("active_chat_conversation_id", active.id).apply()
        }
        viewModelScope.launch {
            dao.observeChatConversations().collect { _conversations.value = it.take(3) }
        }
        viewModelScope.launch {
            dao.observeRecentChatMessages().collect { _dashboardMessages.value = it }
        }
        viewModelScope.launch {
            _activeConversationId.collectLatest { id ->
                if (id > 0L) dao.observeChatMessages(id).collect { _messages.value = it }
            }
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
                _activeConversationId.first { it > 0L }
                val dbSessionEnabled = _dbSessionActive.value
                _importantButtonMessageId.value = null
                _importantButtonKind.value = null
                _importantMessages.value = null
                // Notification follow-up context is deliberately unavailable in normal chat.
                // Only an active DB session may continue a prior notification lookup.
                val notificationContext = localConversationContext
                    ?.takeIf { dbSessionEnabled && it.kind == LocalIntentKind.NOTIFICATIONS }
                val toolRegistry = createToolRegistry(dbSessionEnabled)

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
                if (onlineSearchRequest != null && offlineOnly()) {
                    saveChatMessage("user", text)
                    saveChatMessage("assistant", "“Offline only” is on in Settings, so I didn't search the web. Turn it off to use online search.")
                    _status.value = "Offline only: online search skipped"
                    lastFailedMessage = null
                    return@launch
                }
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

                // Reply engine: Hinglish is turned into the English the fixed rules understand; the user's own
                // words are still what is saved in the chat.
                val startedNanos = System.nanoTime()
                val hinglish = com.pocketmind.reply.Hinglish.toEnglish(text)
                val understoodText = hinglish.text
                val phrasing = phrasingFor(text, hinglish.isHinglish)
                val parsedQuery = LocalQuestionParser().parse(understoodText, notificationContext)
                val learning = PocketMindLearning(dao)
                // Phone-data questions and their follow-ups use the local DB only while enabled.
                // Calculations remain local regardless of DB-session state.
                val mayAnswerLocally = parsedQuery?.kind == LocalIntentKind.CALCULATION || dbSessionEnabled
                val engine = LocalAnswerEngine(toolRegistry, phrasing = phrasing)
                val localResult = if (mayAnswerLocally) {
                    engine.answer(understoodText, notificationContext)
                } else {
                    com.pocketmind.LocalEngineResult(handled = false)
                }
                if (localResult.handled) {
                    localResult.nextContext?.let { learning.learn(understoodText, it.kind) }
                    localConversationContext = localResult.nextContext
                    saveChatMessage("user", text)
                    val assistantMessageId = saveChatMessage("assistant", localResult.response.orEmpty())
                    if (dbSessionEnabled && parsedQuery?.kind in setOf(LocalIntentKind.NOTIFICATIONS, LocalIntentKind.SMS)) {
                        _importantButtonMessageId.value = assistantMessageId
                        _importantButtonKind.value = parsedQuery?.kind
                    }
                    val asked = localResult.nextContext?.takeIf { replyEngineOn() && it.kind != LocalIntentKind.CALCULATION }
                        ?.let { intent -> withContext(Dispatchers.IO) { runCatching { questionStats.record(intent, System.currentTimeMillis()) }.getOrDefault(0) } } ?: 0
                    logReply(text, localResult.nextContext?.let(com.pocketmind.reply.QuestionShape::label) ?: understoodText,
                        "fixed rules", localResult.found, localResult.rules, localResult.plainText ?: localResult.response.orEmpty(), startedNanos, asked)
                    lastFailedMessage = null
                    _status.value = "Answered on this device (Kotlin)"
                    return@launch
                }
                if (dbSessionEnabled && parsedQuery == null) {
                    val learnedIntent = learning.predict(understoodText)
                    if (learnedIntent != null) {
                        val learnedResult = engine.answerPlanned(learnedIntent)
                        if (learnedResult.handled) {
                            localConversationContext = learnedResult.nextContext
                            saveChatMessage("user", text)
                            saveChatMessage("assistant", learnedResult.response.orEmpty())
                            logReply(text, com.pocketmind.reply.QuestionShape.label(learnedIntent), "learned guess", learnedResult.found,
                                learnedResult.rules, learnedResult.plainText ?: learnedResult.response.orEmpty(), startedNanos)
                            lastFailedMessage = null
                            _status.value = "Matched a learned local request"
                            return@launch
                        }
                    }
                }
                localConversationContext = null
                val casualReply = LocalConversationResponder.reply(understoodText)?.let { com.pocketmind.reply.SmallTalk.restyle(it, phrasing) }
                if (casualReply != null) {
                    saveChatMessage("user", text)
                    saveChatMessage("assistant", casualReply)
                    logReply(text, understoodText, "small talk", 0, emptyList(), casualReply, startedNanos)
                    lastFailedMessage = null
                    _status.value = "Answered locally (Kotlin)"
                    return@launch
                }
                // Online AI is only the last fallback, and never used while "Offline only" is on.
                if (offlineOnly()) {
                    val reply = com.pocketmind.reply.SmallTalk.notUnderstood(phrasing) +
                        if (!dbSessionEnabled) "\n(" + (if (phrasing.hinglish) "Phone data ke sawaalon ke liye DB session on karo." else "Turn on the DB session for questions about phone data.") + ")" else ""
                    saveChatMessage("user", text)
                    saveChatMessage("assistant", reply)
                    logReply(text, understoodText, "not understood (offline only)", 0, emptyList(), reply, startedNanos)
                    lastFailedMessage = null
                    _status.value = "Offline only: not sent to online AI"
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

    fun stopGeneration() {
        activeSendJob?.cancel(CancellationException("Stopped by user"))
        _status.value = "Stopping…"
    }

    suspend fun dashboardUpcomingItems(): List<DashboardScheduleItem> =
        loadUpcomingDeckItems().map { DashboardScheduleItem(it.kind, it.id, it.title, it.triggerAt, it.isTimer) }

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
        val conversationId = _activeConversationId.value
        val messageId = dao.insertChatMessage(ChatMessageEntity(role = role, content = safeContent, conversationId = conversationId))
        val now = System.currentTimeMillis()
        dao.touchChatConversation(conversationId, now)
        if (role == "user") {
            val title = safeContent.replace(Regex("\\s+"), " ").trim().take(48).ifBlank { "New chat" }
            dao.titleChatConversationIfUntitled(conversationId, title)
        }
        return messageId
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
    fun switchConversation(id: Long) {
        if (_sending.value || id <= 0L || id == _activeConversationId.value) return
        if (_conversations.value.none { it.id == id }) return
        _activeConversationId.value = id
        settings.edit().putLong("active_chat_conversation_id", id).apply()
        resetConversationState()
        _status.value = "Conversation opened"
    }

    fun startNewConversation() {
        if (_sending.value || _activeConversationId.value <= 0L) return
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val newId = dao.insertChatConversation(ChatConversationEntity(title = "New chat", createdAt = now, updatedAt = now))
            val saved = dao.allChatConversations()
            saved.filter { it.id != newId }.drop(2).forEach { old ->
                dao.deleteChatMessagesForConversation(old.id)
                dao.deleteChatConversation(old.id)
            }
            _activeConversationId.value = newId
            settings.edit().putLong("active_chat_conversation_id", newId).apply()
            resetConversationState()
            _status.value = "New chat"
        }
    }

    fun renameConversation(id: Long, title: String) {
        val safeTitle = CaptureSanitizer.safeText(title, 48).replace(Regex("\\s+"), " ").trim()
        if (safeTitle.isBlank() || _conversations.value.none { it.id == id }) return
        viewModelScope.launch(Dispatchers.IO) { dao.renameChatConversation(id, safeTitle) }
    }

    private fun resetConversationState() {
        localConversationContext = null
        pendingDeckDelete = null
        if (alarmReminderConversation.hasPending) alarmReminderConversation.respond("cancel")
        confirmationResult?.cancel()
        confirmationResult = null
        _confirmation.value = null
        _importantButtonMessageId.value = null
        _importantButtonKind.value = null
        _importantMessages.value = null
        lastFailedMessage = null
        _error.value = false
    }

    fun clearConversation() {
        if (_sending.value) return
        val id = _activeConversationId.value
        if (id <= 0L) return
        viewModelScope.launch(Dispatchers.IO) {
            dao.clearChatMessages(id)
            dao.renameChatConversation(id, "New chat")
            dao.touchChatConversation(id, System.currentTimeMillis())
            resetConversationState()
            _status.value = "Conversation cleared"
        }
    }
    override fun onCleared() { confirmationResult?.cancel(); super.onCleared() }
}
