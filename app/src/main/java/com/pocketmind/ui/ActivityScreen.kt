package com.pocketmind.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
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

    val completed = entries.orEmpty().count { it.succeeded }
    val issues = entries.orEmpty().count { !it.succeeded }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp).testTag("activity_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(Modifier.padding(top = 18.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("Agent activity", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                Text("A transparent history of PocketMind tool runs.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (entries != null) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActivityMetric("RECENT RUNS", entries!!.size.toString(), Modifier.weight(1f))
                        ActivityMetric("COMPLETED", completed.toString(), Modifier.weight(1f))
                    }
                    ActivityMetric("NEEDS ATTENTION", issues.toString(), Modifier.fillMaxWidth())
                }
            }
        }
        item {
            Text("EXECUTION TIMELINE", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
        }
        when {
            entries == null && !failed -> item { Text("Loading agent activity…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            failed -> item { Text("Activity could not be loaded. Reopen this tab to try again.") }
            entries.isNullOrEmpty() -> item {
                Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("No executions yet", style = MaterialTheme.typography.titleMedium)
                        Text("When PocketMind uses a tool, its result and status will appear here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            else -> items(entries.orEmpty(), key = { it.id }) { entry -> ActivityTimelineItem(entry) }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun ActivityMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(modifier, color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(horizontal = 11.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ActivityTimelineItem(entry: ToolLogEntity) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.padding(top = 5.dp).size(10.dp).background(
                if (entry.succeeded) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
                CircleShape
            ))
            Box(Modifier.padding(top = 5.dp).width(1.dp).height(62.dp).background(MaterialTheme.colorScheme.outlineVariant))
        }
        Surface(
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(entry.toolName, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Surface(color = if (entry.succeeded) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(50)) {
                        Text(if (entry.succeeded) "Completed" else "Failed",
                            color = if (entry.succeeded) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
                    }
                }
                if (entry.resultSummary.isNotBlank()) Text(entry.resultSummary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(DateFormat.getMediumDateFormat(LocalContext.current).format(Date(entry.createdAt)),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
