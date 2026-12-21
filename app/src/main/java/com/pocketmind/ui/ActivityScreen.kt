package com.pocketmind.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.pocketmind.data.PocketMindDatabase
import com.pocketmind.data.ToolLogEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Date

@Composable
fun ActivityScreen() {
    val context = LocalContext.current
    var entries by remember { mutableStateOf<List<ToolLogEntity>?>(null) }
    var failed by remember { mutableStateOf(false) }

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
            Text("Activity", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 16.dp))
            Text("A timeline of actions PocketMind has performed.", style = MaterialTheme.typography.bodyMedium)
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
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(entry.toolName, style = MaterialTheme.typography.titleMedium)
            Text(if (entry.succeeded) "✓  Completed" else "✕  Failed", style = MaterialTheme.typography.labelMedium, color = if (entry.succeeded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            if (entry.resultSummary.isNotBlank()) Text(entry.resultSummary, style = MaterialTheme.typography.bodyMedium)
            Text(
                DateFormat.getMediumDateFormat(LocalContext.current).format(Date(entry.createdAt)),
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}
