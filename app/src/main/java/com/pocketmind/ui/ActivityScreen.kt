package com.pocketmind.ui

import android.text.format.DateFormat
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.pocketmind.data.PocketMindDatabase
import com.pocketmind.data.AppLogEntity
import com.pocketmind.data.ToolLogEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.util.Date

@Composable
fun ActivityScreen() {
    val context = LocalContext.current
    var entries by remember { mutableStateOf<List<ToolLogEntity>?>(null) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(context) {
        runCatching {
            withContext(Dispatchers.IO) {
                PocketMindDatabase.get(context).dao().recentToolLog(50)
            }
        }.onSuccess { entries = it }.onFailure { failed = true }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("activity_screen"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text("Activity", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 16.dp))
            Button(onClick = {
                scope.launch {
                    val report = withContext(Dispatchers.IO) {
                        val logs = PocketMindDatabase.get(context).dao().recentAppLogs(5000)
                        buildDecisionReport(logs)
                    }
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "PocketMind redacted decision report")
                        putExtra(Intent.EXTRA_TEXT, report)
                    }
                    context.startActivity(Intent.createChooser(send, "Export PocketMind report"))
                }
            }, modifier = Modifier.testTag("activity_export_catalog_log")) { Text("Export redacted decision log") }
        }
        when {
            entries == null && !failed -> item { Text("Loading activity…") }
            failed -> item { Text("Activity could not be loaded. Reopen this tab to try again.") }
            entries.isNullOrEmpty() -> item { Text("Tool activity will appear here when PocketMind runs an action.") }
            else -> items(entries.orEmpty(), key = { it.id }) { entry ->
                ActivityCard(entry)
            }
        }
    }
}

@Composable
private fun ActivityCard(entry: ToolLogEntity) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(entry.toolName, style = MaterialTheme.typography.titleMedium)
            Text(if (entry.succeeded) "Completed" else "Failed", style = MaterialTheme.typography.labelMedium)
            if (entry.resultSummary.isNotBlank()) Text(entry.resultSummary, style = MaterialTheme.typography.bodyMedium)
            Text(
                DateFormat.getMediumDateFormat(LocalContext.current).format(Date(entry.createdAt)),
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

private fun buildDecisionReport(rows: List<AppLogEntity>): String = buildString {
    appendLine("# PocketMind decision log (redacted)")
    appendLine("Rows: ${rows.size}")
    appendLine("No captured SMS, call, or notification message bodies are included.")
    appendLine()
    rows.forEach { row ->
        appendLine("- Time: ${Date(row.timestamp)}")
        appendLine("  Question: ${row.redactedText.take(500)}")
        appendLine("  Route: ${row.route}; confidence: ${row.confidence}; answer: ${row.answerSource}")
        appendLine("  Decision: ${row.reasons}")
        appendLine("  SQL: ${row.sqlText.take(4000)}")
        appendLine("  Args: ${row.argCount}; results: ${row.resultCount}; elapsed: ${row.elapsedMs} ms")
        row.error?.takeIf { it.isNotBlank() }?.let { appendLine("  Error: ${it.take(500)}") }
        appendLine()
    }
}
