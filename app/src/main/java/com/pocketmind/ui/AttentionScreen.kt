package com.pocketmind.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.pocketmind.data.AttentionItemEntity
import java.text.DateFormat
import java.util.Date

@Composable
fun AttentionScreen(viewModel: AttentionViewModel) {
    val items by viewModel.items.collectAsState()
    val review = items.filter { it.status == AttentionItemEntity.STATUS_REVIEW }
    val approved = items.filter { it.status == AttentionItemEntity.STATUS_APPROVED }
    val completed = items.filter { it.status == AttentionItemEntity.STATUS_COMPLETED }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Column(Modifier.padding(top = 18.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Attention Center", style = MaterialTheme.typography.headlineMedium)
                Text("Local suggestions from messages, notifications and missed calls. Nothing is approved automatically.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item { Text("Needs your review · ${review.size}", style = MaterialTheme.typography.titleLarge) }
        if (review.isEmpty()) item { Text("No new candidates to review.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(review, key = { "review-${it.id}" }) { item ->
            AttentionCard(item,
                primary = if (item.category == AttentionItemEntity.CATEGORY_CALLBACK) "I need to call back" else "Add to attention",
                onPrimary = { viewModel.approve(item) },
                onSecondary = { viewModel.dismiss(item) },
                secondary = "Not relevant")
        }
        if (approved.isNotEmpty()) {
            item { Text("Approved · ${approved.size}", style = MaterialTheme.typography.titleLarge) }
            items(approved, key = { "approved-${it.id}" }) { item ->
                AttentionCard(item, primary = "Mark completed", onPrimary = { viewModel.complete(item) },
                    onSecondary = { viewModel.dismiss(item) }, secondary = "Dismiss")
            }
        }
        if (completed.isNotEmpty()) {
            item { Text("Completed · ${completed.size}", style = MaterialTheme.typography.titleLarge) }
            items(completed, key = { "completed-${it.id}" }) { item ->
                AttentionCard(item, primary = null, onPrimary = {}, onSecondary = {}, secondary = null)
            }
        }
    }
}

@Composable
private fun AttentionCard(
    item: AttentionItemEntity,
    primary: String?,
    onPrimary: () -> Unit,
    onSecondary: () -> Unit,
    secondary: String?
) {
    val uriHandler = LocalUriHandler.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium)
            Text("${item.sourceType} · ${item.sourceLabel} · ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(item.detectedAt))}",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val sender = item.senderName?.takeIf(String::isNotBlank) ?: item.sourceLabel
            Text("From: $sender", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (item.preview.isNotBlank()) Text(item.preview, style = MaterialTheme.typography.bodyMedium)
            if (item.proposedDueAt != null) Text(
                "Due: ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.proposedDueAt))}",
                style = MaterialTheme.typography.bodyMedium
            )
            item.extractedAmount?.takeIf(String::isNotBlank)?.let {
                Text("Amount: $it", style = MaterialTheme.typography.bodyMedium)
            }
            item.paymentUrl?.takeIf(String::isNotBlank)?.let { link ->
                Text("Payment link: $link", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { runCatching { uriHandler.openUri(link) } })
            }
            if (item.matchedTerms.isNotBlank()) Text("Matched: ${item.matchedTerms}", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary)
            if (primary != null || secondary != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (primary != null) Button(onClick = onPrimary) { Text(primary) }
                    if (secondary != null) OutlinedButton(onClick = onSecondary) { Text(secondary) }
                }
            } else {
                Text("Completed by user", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
