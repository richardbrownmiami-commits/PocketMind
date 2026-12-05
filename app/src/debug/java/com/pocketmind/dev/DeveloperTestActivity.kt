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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.pocketmind.DataSync
import com.pocketmind.LocalAnswerEngine
import com.pocketmind.LocalConversationResponder
import com.pocketmind.LocalIntent
import com.pocketmind.LocalQuestionParser
import com.pocketmind.PrivacyRedactor
import com.pocketmind.ToolRegistry
import com.pocketmind.data.PocketMindDatabase
import com.pocketmind.ui.PocketMindTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

/** Debug-only diagnostics using the same production Room singleton and pocketmind.db as ChatViewModel. */
class DeveloperTestActivity : ComponentActivity() {
    private val busy = AtomicBoolean(false)
    private lateinit var logFile: File
    private var previousIntent: LocalIntent? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        logFile = File(cacheDir, "pocketmind-dev-session.jsonl")
        if (!logFile.exists()) logFile.createNewFile()
        val dao = PocketMindDatabase.get(applicationContext).dao()
        setContent {
            PocketMindTheme {
                var question by remember { mutableStateOf("") }
                var status by remember { mutableStateOf("Connected to the live PocketMind database.") }
                var answerText by remember { mutableStateOf("") }
                var traceText by remember { mutableStateOf("") }
                var running by remember { mutableStateOf(false) }
                var rowStats by remember { mutableStateOf("Reading live table counts…") }
                val createDocument = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/x-ndjson")
                ) { uri: Uri? ->
                    if (uri != null) lifecycleScope.launch(Dispatchers.IO) {
                        runCatching { writeExport(uri) }.onSuccess {
                            withContext(Dispatchers.Main) { status = "Diagnostic export saved." }
                        }.onFailure {
                            withContext(Dispatchers.Main) { status = "Export failed: ${it.message}" }
                        }
                    }
                }
                LaunchedEffect(Unit) {
                    rowStats = runCatching {
                        withContext(Dispatchers.IO) {
                            "Live pocketmind.db rows — Calls: ${dao.countCalls()} • SMS: ${dao.countSms()} • Notifications: ${dao.countNotifications()}"
                        }
                    }.getOrElse { "Could not read live database counts: ${it.message}" }
                }
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("PocketMind Dev Test Lab", style = MaterialTheme.typography.headlineSmall)
                    Text("LIVE DATABASE MODE • same pocketmind.db, Room tables, columns and rows as normal PocketMind Chat.")
                    Text(rowStats)
                    Text("Ask about data already captured on this device. The production local-first parser, answer engine and read-only query tools run directly against the live database. No fake rows are inserted and no live rows are deleted or modified.")
                    OutlinedTextField(
                        value = question,
                        onValueChange = { if (it.length <= 4000) question = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Question to test") },
                        placeholder = { Text("e.g. How many missed calls did I get today?") },
                        minLines = 2,
                        maxLines = 5,
                        enabled = !running
                    )
                    Button(
                        onClick = {
                            val submitted = question.trim()
                            if (submitted.isNotBlank() && busy.compareAndSet(false, true)) {
                                running = true
                                status = "Running production local-first path…"
                                lifecycleScope.launch {
                                    try {
                                        val result = withContext(Dispatchers.IO) { runLiveQuestion(submitted) }
                                        answerText = result.first
                                        traceText = result.second
                                        status = "Completed against live pocketmind.db."
                                        question = ""
                                    } catch (error: Exception) {
                                        status = "Test failed: ${error.javaClass.simpleName}: ${error.message}"
                                    } finally {
                                        running = false
                                        busy.set(false)
                                    }
                                }
                            }
                        },
                        enabled = !running && question.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (running) "Testing…" else "Run against real PocketMind data") }
                    if (running) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(status)
                    if (answerText.isNotBlank()) {
                        Text("ACTUAL LOCAL ENGINE OUTPUT", style = MaterialTheme.typography.titleMedium)
                        SelectionContainer { Text(answerText) }
                    }
                    if (traceText.isNotBlank()) {
                        Text("EXECUTION TRACE", style = MaterialTheme.typography.titleMedium)
                        SelectionContainer { Text(traceText, style = MaterialTheme.typography.bodySmall) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { createDocument.launch("pocketmind-live-engine-diagnostics.jsonl") }, modifier = Modifier.weight(1f)) {
                            Text("Export logs")
                        }
                        OutlinedButton(onClick = {
                            answerText = ""; traceText = ""; previousIntent = null
                            status = "Ready. Connected to the live PocketMind database."
                        }, modifier = Modifier.weight(1f)) { Text("Clear view") }
                    }
                    Text("Every run logs the actual question, parsed intent and filters, local answer/unhandled result, elapsed time, live row counts, and actual tool arguments/result/success. The lab does not call online providers; provider-fallback gaps are labelled for improvement.")
                    Text("Debug-only page. It shares the app's production database and never runs destructive tools.")
                }
            }
        }
    }

    private suspend fun runLiveQuestion(question: String): Pair<String, String> {
        val dao = PocketMindDatabase.get(applicationContext).dao()
        val beforeId = dao.recentToolLog(1).firstOrNull()?.id ?: 0L
        val parsed = LocalQuestionParser().parse(question, previousIntent)
        val registry = ToolRegistry(
            dao,
            context = applicationContext,
            beforeInboxRead = { DataSync(applicationContext, dao).sync("before_inbox_tool") }
        )
        val started = System.nanoTime()
        val result = LocalAnswerEngine(registry).answer(question, previousIntent)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L
        previousIntent = if (result.handled) result.nextContext else null
        val tool = dao.recentToolLog(1).firstOrNull()?.takeIf { it.id != beforeId }
        val stats = JSONObject().put("calls", dao.countCalls()).put("sms", dao.countSms())
            .put("notifications", dao.countNotifications())
        val record = JSONObject()
            .put("record_type", "live_local_engine_test")
            .put("at", Instant.now().toString())
            .put("question", PrivacyRedactor.redact(question))
            .put("parsed_intent", parsed?.let {
                JSONObject().put("kind", it.kind.name).put("action", it.action.name)
                    .put("date_phrase", it.datePhrase ?: JSONObject.NULL)
                    .put("contact", it.contact ?: JSONObject.NULL)
                    .put("source", it.source ?: JSONObject.NULL)
                    .put("unread_only", it.unreadOnly).put("call_type", it.callType ?: JSONObject.NULL)
            } ?: JSONObject.NULL)
            .put("handled_by_local_engine", result.handled)
            .put("actual_answer", result.response?.let { PrivacyRedactor.redact(it) } ?: JSONObject.NULL)
            .put("execution_ms", elapsedMs)
            .put("live_database_rows", stats)
            .put("tool", tool?.let {
                JSONObject().put("name", it.toolName).put("arguments", it.arguments)
                    .put("result_summary", PrivacyRedactor.redact(it.resultSummary))
                    .put("succeeded", it.succeeded).put("created_at", it.createdAt)
            } ?: JSONObject.NULL)
        logFile.appendText(record.toString() + "\n")
        val answer = if (result.handled) result.response.orEmpty() else {
            if (LocalConversationResponder.reply(question) != null)
                "NOT A DEVICE-DATA QUERY — normal Chat would use its offline conversation responder."
            else "NOT HANDLED LOCALLY — normal Chat would continue to provider fallback. No provider request was sent by this test."
        }
        val trace = buildString {
            appendLine("Database: pocketmind.db (same production singleton as ChatViewModel)")
            appendLine("Path: LocalQuestionParser → LocalAnswerEngine → ToolRegistry → production Room DAO")
            appendLine("Parsed intent: ${parsed?.kind ?: "none"}")
            appendLine("Action: ${parsed?.action ?: "none"}")
            appendLine("Contact/sender: ${parsed?.contact ?: "none"}")
            appendLine("Source/app: ${parsed?.source ?: "none"}")
            appendLine("Date filter: ${parsed?.datePhrase ?: "none"}")
            appendLine("Unread only: ${parsed?.unreadOnly ?: false}")
            appendLine("Handled locally: ${result.handled}")
            appendLine("Execution: ${elapsedMs} ms")
            appendLine("Live rows: calls=${stats.optInt("calls")}, sms=${stats.optInt("sms")}, notifications=${stats.optInt("notifications")}")
            if (tool != null) {
                appendLine("Tool: ${tool.toolName}")
                appendLine("Tool arguments: ${tool.arguments}")
                appendLine("Tool result: ${tool.resultSummary}")
                appendLine("Tool succeeded: ${tool.succeeded}")
            } else appendLine("Tool: none")
        }
        return answer to trace
    }

    private suspend fun writeExport(uri: Uri) {
        val dao = PocketMindDatabase.get(applicationContext).dao()
        val chat = dao.allChatMessages()
        val tools = dao.allToolLogs()
        contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { writer ->
            if (logFile.exists()) logFile.forEachLine { writer.appendLine(it) }
            chat.forEach { message ->
                writer.appendLine(JSONObject().put("record_type", "chat_screen_message")
                    .put("role", message.role).put("content", PrivacyRedactor.redact(message.content))
                    .put("created_at", message.createdAt).toString())
            }
            tools.forEach { tool ->
                writer.appendLine(JSONObject().put("record_type", "production_tool_log")
                    .put("tool", tool.toolName).put("arguments", tool.arguments)
                    .put("result_summary", PrivacyRedactor.redact(tool.resultSummary))
                    .put("succeeded", tool.succeeded).put("created_at", tool.createdAt).toString())
            }
        } ?: error("Could not open the selected export destination")
    }
}
