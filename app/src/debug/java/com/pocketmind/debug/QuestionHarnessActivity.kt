package com.pocketmind.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.pocketmind.data.AlarmEntity
import com.pocketmind.data.CallEntity
import com.pocketmind.data.MemoryEntity
import com.pocketmind.data.NotificationEntity
import com.pocketmind.data.PocketMindDatabase
import com.pocketmind.data.ReminderEntity
import com.pocketmind.data.SmsEntity
import com.pocketmind.ui.ChatScreen
import com.pocketmind.ui.ChatTurnReport
import com.pocketmind.ui.ChatViewModel
import com.pocketmind.ui.PocketMindTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import kotlin.coroutines.resume

/** Debug-only runner. Questions use the same ChatViewModel.send() path as ChatScreen's Send button. */
class QuestionHarnessActivity : ComponentActivity() {
    private lateinit var chatViewModel: ChatViewModel
    private var running by mutableStateOf(false)
    private var starting by mutableStateOf(false)
    private var testStarted by mutableStateOf(false)
    private var reportText by mutableStateOf("The isolated test database is not created until you start the test.")
    private val questions: List<String> by lazy { buildQuestionSet() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PocketMindTheme {
                Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("PocketMind main-chat integration test", style = MaterialTheme.typography.titleMedium)
                    if (!testStarted) {
                        Text("This debug-only runner uses a separate in-memory Room database. Your normal app and its database are not touched.")
                        Button(onClick = { startTest() }, enabled = !starting && !running, modifier = Modifier.fillMaxWidth()) {
                            Text(if (starting) "Preparing test…" else "Run test (${questions.size} questions)")
                        }
                    } else {
                        Text("The production ChatScreen is connected to the isolated test database. The suite submits through ChatViewModel.send().")
                        Text(reportText, style = MaterialTheme.typography.bodySmall)
                        androidx.compose.foundation.layout.Box(Modifier.weight(1f).fillMaxWidth()) {
                            ChatScreen(chatViewModel)
                        }
                    }
                }
            }
        }
    }

    private fun startTest() {
        if (testStarted || running || starting) return
        starting = true
        reportText = "Creating isolated test database…"
        lifecycleScope.launch {
            try {
                val fakeDatabase = withContext(Dispatchers.IO) { createSeededFakeDatabase() }
                val factory = object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T =
                        ChatViewModel(application, fakeDatabase, testMode = true, closeTestDatabaseOnClear = true) as T
                }
                chatViewModel = ViewModelProvider(this@QuestionHarnessActivity, factory)[ChatViewModel::class.java]
                starting = false
                testStarted = true
                runSuite()
            } catch (error: Exception) {
                starting = false
                reportText = "Could not start test: ${error.message ?: "unknown error"}"
            }
        }
    }

    private suspend fun createSeededFakeDatabase(): PocketMindDatabase {
        val db = PocketMindDatabase.inMemory(applicationContext)
        val dao = db.dao()
        val now = System.currentTimeMillis()
        val apps = listOf("WhatsApp", "Gmail", "Calendar", "Teams", "Messages", "Instagram")
        apps.forEachIndexed { i, app ->
            dao.insertNotification(NotificationEntity(
                packageName = "com.test.${app.lowercase()}", appName = app,
                title = listOf("Invoice ready", "New message", "Meeting reminder")[i % 3],
                body = "Synthetic test notification from $app", receivedAt = now - (i + 1) * 3_600_000L,
                isRead = i % 2 == 0
            ))
        }
        listOf("Alice", "Maya", "Sam", "Jordan", "Dad").forEachIndexed { i, person ->
            dao.insertSms(SmsEntity(
                address = "+1555000${100 + i}", contactName = person,
                body = "Synthetic test SMS from $person", receivedAt = now - (i + 1) * 1_800_000L,
                messageType = 1, isRead = i % 2 == 0
            ))
            dao.insertCall(CallEntity(
                number = "+1555000${100 + i}", contactName = person,
                date = now - (i + 1) * 5_400_000L, durationSeconds = 45L + i * 30L,
                callType = if (i % 2 == 0) 3 else 1
            ))
        }
        dao.insertReminder(ReminderEntity(title = "Test dentist appointment", notes = "Synthetic reminder", triggerAt = now + 86_400_000L))
        dao.insertReminder(ReminderEntity(title = "Test grocery list", notes = "Synthetic reminder", triggerAt = now + 172_800_000L))
        dao.insertAlarm(AlarmEntity(label = "Test morning alarm", triggerAt = now + 28_800_000L, enabled = true))
        dao.insertAlarm(AlarmEntity(label = "Test countdown timer", triggerAt = now + 600_000L, isTimer = true, enabled = true))
        dao.insertMemory(MemoryEntity(key = "test_preference", value = "Prefers concise answers", updatedAt = now))
        dao.insertMemory(MemoryEntity(key = "test_project", value = "PocketMind integration test", updatedAt = now))
        return db
    }

    private fun buildQuestionSet(): List<String> {
        val entities = listOf("notifications", "SMS", "texts", "calls", "missed calls", "reminders", "alarms", "timers")
        val openers = listOf("Show my", "Can you check my", "What are my", "List my", "Did I get any", "I want to see my", "Could you find my", "Tell me about my", "Have I received any", "Please show")
        val periods = listOf("today", "yesterday", "this morning", "this afternoon", "this week", "in the last 4 hours", "since noon", "in the last 30 minutes", "recently", "")
        val qualifiers = listOf("", " from Alice", " from Maya", " from Sam", " from Jordan", " from Dad", " unread", " missed", " latest", " newest", " containing invoice", " from WhatsApp", " from Gmail", " from Calendar", " after lunch", " tonight", " this Monday", " between 5 and 7 pm", " that I received", " please")
        val generated = buildList {
            entities.forEach { entity ->
                openers.forEach { opener ->
                    periods.forEach { period ->
                        qualifiers.forEach { qualifier ->
                            add("$opener $entity$qualifier ${if (period.isBlank()) "" else " $period"}?".replace(Regex("\\s+"), " ").trim())
                        }
                    }
                }
            }
        }
        val conversational = listOf(
            "Hello", "Hey, how are you?", "Thanks for your help", "What is an SMS?",
            "Why does my phone battery drain?", "Tell me a joke", "How can I block spam calls?",
            "What is the difference between an alarm and a timer?", "Can you explain notifications?",
            "I had a rough day, can we talk?", "What is 15% of 2400?", "Calculate 25 times 16",
            "Set a timer for ten minutes", "Remind me to call Alice tomorrow"
        )
        return generated + conversational
    }

    private fun runSuite() {
        if (running) return
        running = true
        reportText = "Submitting questions sequentially through the production chat handler…"
        lifecycleScope.launch {
            val records = JSONArray()
            val report = StringBuilder()
            report.append("POCKETMIND MAIN CHAT TEST REPORT\n")
            report.append("Run: ${Instant.now()}\n")
            report.append("Database: isolated in-memory Room database (synthetic records only)\n")
            report.append("Submission: ChatScreen -> ChatViewModel.send() -> production response handling\n")
            report.append("AI / web / external device actions: blocked and labelled AI_REQUIRED\n")
            report.append("Question count: ${questions.size}\n\n")
            questions.forEachIndexed { index, question ->
                val turn = awaitChatTurn(question)
                records.put(JSONObject()
                    .put("question", turn.question)
                    .put("route", turn.route)
                    .put("answerSource", turn.answerSource)
                    .put("sql", turn.sqlText)
                    .put("sqlParameters", JSONArray(turn.sqlParameters))
                    .put("answer", turn.answer)
                    .put("status", turn.status)
                    .put("error", turn.error))
                report.append("${index + 1}. Q: ${turn.question}\n")
                report.append("   Route: ${turn.route}; source: ${turn.answerSource}; status: ${turn.status}\n")
                if (turn.sqlText.isNotBlank()) report.append("   SQL: ${turn.sqlText}\n   Parameters: ${turn.sqlParameters}\n")
                report.append("   Answer: ${turn.answer.take(320)}\n")
                if (turn.error != null) report.append("   Error: ${turn.error}\n")
                report.append("\n")
                if (index % 25 == 0) reportText = "Processed ${index + 1}/${questions.size} questions…"
            }
            val acceptanceCases = listOf(
                Triple("Show my notifications containing invoice", "2 total", "text filter"),
                Triple("Tell me about notifications", "6 total", "natural retrieval routing"),
                Triple("Show my missed calls", "3 total", "missed-call status"),
                Triple("Show my SMS from Alice", "Alice", "contact resolution")
            )
            var acceptancePassed = 0
            acceptanceCases.forEach { (question, expected, label) ->
                val turn = awaitChatTurn(question)
                val passed = turn.route == "DEVICE_DATA" && turn.answer.contains(expected, ignoreCase = true) &&
                    turn.sqlText.isNotBlank()
                records.put(JSONObject().put("acceptanceCase", label).put("question", question)
                    .put("expected", expected).put("passed", passed).put("route", turn.route)
                    .put("sql", turn.sqlText).put("answer", turn.answer))
                report.append("ACCEPTANCE [$label]: ").append(if (passed) "PASS" else "FAIL")
                    .append(" — expected '").append(expected).append("'; route=").append(turn.route)
                    .append("; answer=").append(turn.answer.take(240)).append("\n")
                if (passed) acceptancePassed++
            }
            report.append("Acceptance checks: ").append(acceptancePassed).append("/")
                .append(acceptanceCases.size).append(" passed\n\n")
            val dir = File(filesDir, "question-harness").apply { mkdirs() }
            File(dir, "latest-chat-report.json").writeText(records.toString(2))
            File(dir, "latest-chat-report.txt").writeText(report.toString())
            reportText = "Completed ${questions.size} questions. Report saved to app files: question-harness/latest-chat-report.txt"
            running = false
        }
    }

    private suspend fun awaitChatTurn(question: String): ChatTurnReport =
        suspendCancellableCoroutine { continuation ->
            chatViewModel.send(question) { result ->
                if (continuation.isActive) continuation.resume(result)
            }
        }
}
