package com.pocketmind.dev

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.room.Room
import com.pocketmind.PrivacyRedactor
import com.pocketmind.LocalAnswerEngine
import com.pocketmind.LocalQuestionParser
import com.pocketmind.ToolRegistry
import com.pocketmind.data.*
import com.pocketmind.ui.PocketMindTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

/**
 * In-app developer laboratory available in debug and release APKs. It owns a separate Room database and never writes fake
 * records into pocketmind.db. No expected answers are stored: every row records what
 * the current local answer architecture actually did.
 */
class DeveloperTestActivity : ComponentActivity() {
    private val busy = AtomicBoolean(false)
    private lateinit var testDb: PocketMindDatabase
    private lateinit var logFile: File

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        testDb = Room.databaseBuilder(applicationContext, PocketMindDatabase::class.java, "pocketmind-dev-lab.db")
            .build()
        logFile = File(cacheDir, "pocketmind-dev-session.jsonl")
        if (!logFile.exists()) logFile.createNewFile()
        setContent {
            PocketMindTheme {
                var status by remember { mutableStateOf("Ready. The test uses an isolated fake Room database.") }
                var completed by remember { mutableIntStateOf(0) }
                var total by remember { mutableIntStateOf(0) }
                var running by remember { mutableStateOf(false) }
                val createDocument = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/x-ndjson")
                ) { uri: Uri? ->
                    if (uri != null) lifecycleScope.launch(Dispatchers.IO) {
                        runCatching { writeExport(uri) }.onSuccess {
                            withContext(Dispatchers.Main) { status = "Export saved. Share this .jsonl file for review." }
                        }.onFailure {
                            withContext(Dispatchers.Main) { status = "Export failed: ${it.message}" }
                        }
                    }
                }
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("PocketMind Dev Test Lab", style = MaterialTheme.typography.headlineSmall)
                    Text("Debug APK only • separate pocketmind-dev-lab.db • synthetic records only")
                    Text("Seeds 10,000 notifications, 10,000 SMS, 10,000 calls, 10,000 reminders and 10,000 alarms. Then it asks 12,000 generated natural-language questions sequentially through LocalAnswerEngine.")
                    if (running) LinearProgressIndicator(progress = if (total == 0) 0f else completed.toFloat() / total, modifier = Modifier.fillMaxWidth())
                    Text("$completed / $total questions processed")
                    Text(status)
                    Button(
                        onClick = {
                            if (busy.compareAndSet(false, true)) {
                                running = true
                                completed = 0
                                total = QUESTION_COUNT
                                status = "Seeding isolated Room database…"
                                lifecycleScope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            runSession(
                                                onStatus = { message ->
                                                    lifecycleScope.launch(Dispatchers.Main) { status = message }
                                                },
                                                onProgress = { done ->
                                                    lifecycleScope.launch(Dispatchers.Main) { completed = done }
                                                }
                                            )
                                        }
                                        status = "Finished. $completed questions logged. Export the JSONL file."
                                    } catch (error: Exception) {
                                        status = "Test stopped: ${error.javaClass.simpleName}: ${error.message}"
                                    } finally {
                                        running = false
                                        busy.set(false)
                                    }
                                }
                            }
                        },
                        enabled = !running,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (running) "Testing…" else "Start test (12,000 questions)") }
                    OutlinedButton(
                        onClick = { createDocument.launch("pocketmind-dev-session.jsonl") },
                        enabled = logFile.exists(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Export log file") }
                    Text("The log contains question, parsed intent, selected local tool (when any), tool arguments/result summary, handled status and PocketMind's actual answer. It contains no expected-answer field. Export also includes recent real Chat screen user/assistant messages and tool execution logs, separately labelled.")
                    Text("The test never deletes or overwrites the live PocketMind database. Clear app data to remove the isolated dev database and its local session file.")
                }
            }
        }
    }

    private suspend fun runSession(onStatus: (String) -> Unit, onProgress: (Int) -> Unit) {
        val dao = testDb.dao()
        dao.clearNotifications()
        dao.clearSms()
        dao.clearCalls()
        dao.clearReminders()
        dao.clearAlarms()
        dao.clearToolLogs()
        seedFakeDatabase(dao)
        val questions = buildQuestionBank()
        logFile.writeText("")
        val parser = LocalQuestionParser()
        val engine = LocalAnswerEngine(ToolRegistry(dao))
        logFile.bufferedWriter().use { writer ->
            questions.forEachIndexed { index, question ->
            val before = dao.recentToolLog(1).firstOrNull()?.id ?: 0L
            val parsed = parser.parse(question)
            val answer = runCatching { engine.answer(question) }
            val after = dao.recentToolLog(1).firstOrNull()
            val tool = after?.takeIf { it.id != before }
            val record = JSONObject()
                .put("record_type", "local_question")
                .put("sequence", index + 1)
                .put("at", Instant.now().toString())
                .put("question", question)
                .put("parsed_intent", parsed?.let {
                    JSONObject()
                        .put("kind", it.kind.name)
                        .put("action", it.action.name)
                        .put("date_phrase", it.datePhrase ?: JSONObject.NULL)
                        .put("contact", it.contact ?: JSONObject.NULL)
                        .put("source", it.source ?: JSONObject.NULL)
                        .put("unread_only", it.unreadOnly)
                        .put("call_type", it.callType ?: JSONObject.NULL)
                } ?: JSONObject.NULL)
                .put("handled_by_local_engine", answer.getOrNull()?.handled ?: false)
                .put("actual_answer", answer.getOrNull()?.response ?: JSONObject.NULL)
                .put("exception", answer.exceptionOrNull()?.let { "${it.javaClass.simpleName}: ${it.message}" } ?: JSONObject.NULL)
                .put("tool", tool?.let {
                    JSONObject()
                        .put("name", it.toolName)
                        .put("arguments", it.arguments)
                        .put("result_summary", it.resultSummary)
                        .put("succeeded", it.succeeded)
                        .put("created_at", it.createdAt)
                } ?: JSONObject.NULL)
            writer.appendLine(record.toString())
            if ((index + 1) % 25 == 0 || index == questions.lastIndex) {
                onProgress(index + 1)
                onStatus("Question ${index + 1}/${questions.size}: ${question.take(90)}")
                }
        }
        }
    }

    private suspend fun seedFakeDatabase(dao: PocketMindDao) {
        val now = System.currentTimeMillis()
        val contacts = listOf("Alex Morgan", "Jamie Lee", "Taylor Smith", "Jordan Patel", "Sam Wilson",
            "Casey Brown", "Riley Davis", "Morgan Chen", "Avery Johnson", "Cameron Clark")
        val apps = listOf("WhatsApp", "Gmail", "Calendar", "Banking", "Instagram", "Teams", "Messages", "Delivery")
        val notificationRows = (0 until DATA_ROWS).map { i ->
            val app = apps[i % apps.size]
            NotificationEntity(packageName = "dev.synthetic.${app.lowercase()}", appName = app,
                title = listOf("Payment received", "Meeting reminder", "New message", "Order update", "Security alert")[i % 5],
                body = "Synthetic notification record $i", receivedAt = now - i * 5 * 60_000L, isRead = i % 3 != 0)
        }
        val smsRows = (0 until DATA_ROWS).map { i ->
            val person = contacts[i % contacts.size]
            SmsEntity(address = "+1555${(1000000 + i).toString()}", contactName = person,
                body = listOf("Are we still meeting?", "Your package is arriving today", "Please call me", "Thanks for the update")[i % 4],
                receivedAt = now - i * 4 * 60_000L, isRead = i % 4 != 0)
        }
        val callRows = (0 until DATA_ROWS).map { i ->
            CallEntity(number = "+1666${(1000000 + i).toString()}", contactName = contacts[i % contacts.size],
                date = now - i * 3 * 60_000L, durationSeconds = if (i % 4 == 0) 0 else 30L + (i % 300),
                callType = when (i % 3) { 0 -> android.provider.CallLog.Calls.MISSED_TYPE; 1 -> android.provider.CallLog.Calls.INCOMING_TYPE; else -> android.provider.CallLog.Calls.OUTGOING_TYPE })
        }
        val reminderRows = (0 until DATA_ROWS).map { i ->
            ReminderEntity(title = listOf("Take medicine", "Call the dentist", "Pay electricity bill", "Team meeting", "Pick up groceries")[i % 5],
                notes = "Synthetic reminder $i", triggerAt = now + (i - 5000) * 60_000L,
                createdAt = now - i * 60_000L, completed = i % 3 == 0)
        }
        val alarmRows = (0 until DATA_ROWS).map { i ->
            AlarmEntity(label = listOf("Wake up", "Workout", "School run", "Focus timer", "Tea break")[i % 5],
                triggerAt = now + (i - 5000) * 60_000L, isTimer = i % 4 == 0, enabled = i % 5 != 0)
        }
        dao.insertNotifications(notificationRows)
        dao.insertSmsBatch(smsRows)
        dao.insertCalls(callRows)
        dao.insertReminders(reminderRows)
        dao.insertAlarms(alarmRows)
    }

    private fun buildQuestionBank(): List<String> {
        val contacts = listOf("Alex", "Jamie", "Taylor", "Jordan", "Sam", "Casey", "Riley", "Morgan", "Avery", "Cameron",
            "Chris", "Robin", "Drew", "Lee", "Shawn", "Skyler", "Parker", "Quinn", "Reese", "Dana")
        val apps = listOf("WhatsApp", "Gmail", "Calendar", "Banking", "Instagram", "Teams", "Messages", "Delivery",
            "YouTube", "Slack", "Maps", "Photos", "Wallet", "Amazon", "Uber", "Spotify", "Clock", "Phone", "Signal", "Zoom")
        val periods = listOf("today", "yesterday", "this morning", "last night", "last hour", "past hour",
            "last 2 hours", "last 3 hours", "last 6 hours", "this week")
        val questions = ArrayList<String>(QUESTION_COUNT)
        val callForms = listOf(
            "Did %s call me %s?", "How many calls did %s make %s?", "Show calls from %s %s",
            "Have I missed any calls from %s %s?", "When did %s last call me %s?",
            "Can you check my call history for %s %s?", "List missed calls from %s %s",
            "Did I speak to %s %s?", "Any recent calls with %s %s?", "Find call records for %s %s"
        )
        val smsForms = listOf(
            "Did %s text me %s?", "Show messages from %s %s", "How many texts from %s %s?",
            "Read my latest SMS from %s %s", "Have I got unread messages from %s %s?",
            "Find the text where %s mentioned meeting %s", "What did %s message me %s?",
            "List SMS from %s %s", "Any messages by %s %s?", "Search texts from %s %s"
        )
        val notificationForms = listOf(
            "How many notifications did I get from %s %s?", "Show alerts from %s %s",
            "Did %s notify me %s?", "What did %s tell me %s?", "List unread notifications from %s %s",
            "Any recent alerts from %s %s?", "Check notifications on %s %s",
            "How many unread alerts came from %s %s?", "Show the latest %s notification %s",
            "Find notifications from %s %s"
        )
        val reminderForms = listOf(
            "What reminders do I have for %s %s?", "Show my %s reminders %s", "Do I have a reminder for %s %s?",
            "When is my %s reminder %s?", "List pending reminders about %s %s", "Have I completed my %s reminder %s?",
            "What should I remember about %s %s?", "Find reminders about %s %s", "Any reminder due for %s %s?",
            "Show overdue reminders about %s %s"
        )
        val alarmForms = listOf(
            "What alarms are set for %s %s?", "Show my %s alarms %s", "Do I have an alarm for %s %s?",
            "When is my %s alarm %s?", "List enabled alarms for %s %s", "Is my %s alarm active %s?",
            "Show %s timers %s", "Do I have a timer for %s %s?", "What time is my %s alarm %s?",
            "List upcoming alarms for %s %s"
        )
        val inboxForms = listOf(
            "Give me my inbox summary for %s %s", "How many items are in my inbox %s %s?",
            "What happened on my phone with %s %s?", "Summarize my recent activity about %s %s",
            "Show my recent messages and calls for %s %s", "What's new in my inbox about %s %s",
            "How busy was my phone with %s %s?", "Show everything captured about %s %s",
            "Any new activity about %s %s?", "What did I miss about %s %s?"
        )
        fun expand(forms: List<String>, values: List<String>) {
            forms.forEachIndexed { formIndex, form ->
                values.forEachIndexed { valueIndex, value ->
                    periods.forEachIndexed { periodIndex, _ ->
                        val period = periods[(periodIndex + formIndex + valueIndex) % periods.size]
                        questions += String.format(form, value, period)
                    }
                }
            }
        }
        expand(callForms, contacts)
        expand(smsForms, contacts)
        expand(notificationForms, apps)
        expand(reminderForms, listOf("medicine", "dentist", "electricity bill", "meeting", "groceries",
            "workout", "school", "birthday", "water plants", "taxi", "appointment", "project", "shopping",
            "laundry", "flight", "car service", "rent", "insurance", "lunch", "delivery"))
        expand(alarmForms, listOf("wake up", "workout", "school", "focus", "tea", "meeting", "meditation",
            "bedtime", "run", "medicine", "train", "flight", "class", "break", "cooking", "reading",
            "gym", "prayer", "lunch", "departure"))
        expand(inboxForms, listOf("calls", "messages", "notifications", "meetings", "deliveries", "payments",
            "appointments", "work", "family", "travel", "shopping", "calendar", "WhatsApp", "Gmail",
            "missed calls", "unread SMS", "new alerts", "reminders", "alarms", "phone activity"))
        val uniqueQuestions = questions.distinct()
        check(uniqueQuestions.size >= QUESTION_COUNT) {
            "Question bank generated only ${uniqueQuestions.size} unique questions; expected at least $QUESTION_COUNT"
        }
        return uniqueQuestions.take(QUESTION_COUNT)
    }

    private suspend fun writeExport(uri: Uri) {
        val liveDao = PocketMindDatabase.get(applicationContext).dao()
        val chat = liveDao.allChatMessages()
        val liveTools = liveDao.allToolLogs()
        contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { writer ->
            if (logFile.exists()) logFile.forEachLine { writer.appendLine(it) }
            chat.forEach { message ->
                writer.appendLine(JSONObject().put("record_type", "chat_screen_message")
                    .put("role", message.role).put("content", PrivacyRedactor.redact(message.content))
                    .put("created_at", message.createdAt).toString())
            }
            liveTools.forEach { tool ->
                writer.appendLine(JSONObject().put("record_type", "chat_screen_tool")
                    .put("tool", tool.toolName).put("arguments", tool.arguments)
                    .put("result_summary", tool.resultSummary).put("succeeded", tool.succeeded)
                    .put("created_at", tool.createdAt).toString())
            }
        } ?: error("Could not open the selected export destination")
    }

    override fun onDestroy() {
        super.onDestroy()
        // Keep the isolated DB and log so the user can export after leaving the lab.
    }

    companion object {
        private const val DATA_ROWS = 10_000
        private const val QUESTION_COUNT = 12_000
    }
}
