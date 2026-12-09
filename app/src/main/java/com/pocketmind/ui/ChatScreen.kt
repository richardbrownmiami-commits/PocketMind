package com.pocketmind.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(viewModel: ChatViewModel) {
    val messages by viewModel.messages.collectAsState()
    val sending by viewModel.sending.collectAsState()
    val status by viewModel.status.collectAsState()
    val error by viewModel.error.collectAsState()
    val confirmation by viewModel.confirmation.collectAsState()
    val catalogSuggestions by viewModel.catalogSuggestions.collectAsState()
    val catalogMessages by viewModel.catalogMessages.collectAsState()
    val catalogUnknown by viewModel.catalogUnknown.collectAsState()
    val catalogTeachTasks by viewModel.catalogTeachTasks.collectAsState()
    val clipboard = LocalClipboardManager.current
    var draft by remember { mutableStateOf("") }
    var menuExpanded by remember { mutableStateOf(false) }
    var selectedHow by remember { mutableStateOf<CatalogMessageInfo?>(null) }
    var feedbackTarget by remember { mutableStateOf<Long?>(null) }
    var feedbackNote by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, sending) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    Column(Modifier.fillMaxSize().testTag("chat_screen")) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Your private assistant", style = MaterialTheme.typography.titleMedium)
                Text("Local questions are answered on-device; open-ended chat uses your selected AI provider.", style = MaterialTheme.typography.bodySmall)
            }
            Box {
                TextButton(onClick = { menuExpanded = true }, modifier = Modifier.testTag("chat_menu")) { Text("More") }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text("Clear conversation") },
                        onClick = { menuExpanded = false; viewModel.clearConversation() },
                        modifier = Modifier.testTag("chat_clear")
                    )
                }
            }
        }
        if (messages.isEmpty()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("What can I help with?", style = MaterialTheme.typography.headlineSmall)
                Text("Ask a question.", style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(messages, key = { it.id }) { message ->
                    val isUser = message.role == "user"
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
                        Surface(
                            color = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth(0.88f).combinedClickable(onClick = {}, onLongClick = { clipboard.setText(AnnotatedString(message.content)) }).testTag(if (isUser) "user_message" else "assistant_message")
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(if (isUser) "You" else "PocketMind", style = MaterialTheme.typography.labelMedium)
                                SelectionContainer { Text(message.content, style = MaterialTheme.typography.bodyLarge) }
                                catalogMessages[message.id]?.let { info ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        TextButton(onClick = { viewModel.submitCatalogFeedback(message.id, true) }) { Text("✓") }
                                        TextButton(onClick = { feedbackTarget = message.id; feedbackNote = "" }) { Text("✗") }
                                        TextButton(onClick = { selectedHow = info }) { Text("How?") }
                                    }
                                    if (info.followUpButtons.isNotEmpty()) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            info.followUpButtons.forEach { label ->
                                                AssistChip(
                                                    onClick = { viewModel.submitCatalogFollowUp(message.id, label) },
                                                    label = { Text(label) }
                                                )
                                            }
                                        }
                                    }
                                    if (info.slotSuggestions.isNotEmpty()) {
                                        Text(
                                            if (info.missingSlot == "SOURCE") "Choose an app:" else "Choose a contact:",
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            info.slotSuggestions.forEach { candidate ->
                                                AssistChip(
                                                    onClick = { viewModel.chooseCatalogSlotSuggestion(message.id, candidate) },
                                                    label = { Text(candidate) }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (sending) Text("PocketMind is thinking…", Modifier.padding(horizontal = 16.dp).testTag("chat_thinking"), style = MaterialTheme.typography.bodySmall)
        if (status != "Ready" && status != "Conversation cleared") AssistChip(onClick = {}, label = { Text(status) }, modifier = Modifier.padding(horizontal = 16.dp).testTag("chat_tool_status"))
        if (error) Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(status, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer)
                TextButton(onClick = viewModel::retry, modifier = Modifier.testTag("chat_retry")) { Text("Retry") }
            }
        }
        if (catalogSuggestions.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                Text("Did you mean?", style = MaterialTheme.typography.labelLarge)
                catalogSuggestions.forEach { candidate ->
                    TextButton(
                        onClick = { viewModel.chooseCatalogSuggestion(candidate.task.id) },
                        modifier = Modifier.fillMaxWidth().testTag("catalog_suggestion_" + candidate.task.id)
                    ) {
                        Text(candidate.task.title + "  ·  " + (candidate.score * 100).toInt() + "%")
                    }
                }
                TextButton(onClick = viewModel::dismissCatalogSuggestions, modifier = Modifier.testTag("catalog_suggestion_none")) {
                    Text("None")
                }
            }
        }
        catalogUnknown?.let { unknown ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                Text("I couldn't confidently match that to a local task.", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = viewModel::searchWebForUnknown, modifier = Modifier.testTag("catalog_unknown_web")) {
                        Text("Search web")
                    }
                    if (unknown.canAskAi) {
                        TextButton(onClick = viewModel::askAiForUnknown, modifier = Modifier.testTag("catalog_unknown_ai")) {
                            Text("Ask AI")
                        }
                    }
                    TextButton(onClick = viewModel::showTeachMe, modifier = Modifier.testTag("catalog_unknown_teach")) {
                        Text("Teach me")
                    }
                }
            }
        }
        if (catalogTeachTasks.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                Text("Choose the task you meant:", style = MaterialTheme.typography.labelLarge)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    catalogTeachTasks.forEach { task ->
                        AssistChip(
                            onClick = { viewModel.chooseTeachTask(task.id) },
                            label = { Text(task.title) },
                            modifier = Modifier.testTag("catalog_teach_" + task.id)
                        )
                    }
                }
                TextButton(onClick = viewModel::dismissTeachMe, modifier = Modifier.testTag("catalog_teach_cancel")) {
                    Text("Cancel")
                }
            }
        }
        Surface(tonalElevation = 2.dp) {
            Row(
                Modifier.fillMaxWidth().padding(10.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= 4000) draft = it },
                    modifier = Modifier.weight(1f).testTag("chat_input"),
                    placeholder = { Text("Message PocketMind…") },
                    minLines = 1,
                    maxLines = 5,
                    enabled = !sending
                )
                Button(
                    onClick = { val text = draft; draft = ""; viewModel.send(text) },
                    enabled = !sending && draft.isNotBlank(),
                    modifier = Modifier.testTag("chat_send")
                ) { Text("Send") }
            }
        }
    }

    feedbackTarget?.let { messageId ->
        AlertDialog(
            onDismissRequest = { feedbackTarget = null; feedbackNote = "" },
            title = { Text("What was wrong?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Optional note — this is stored in the redacted local decision log.")
                    OutlinedTextField(
                        value = feedbackNote,
                        onValueChange = { feedbackNote = it.take(500) },
                        label = { Text("Feedback note (optional)") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth().testTag("catalog_feedback_note")
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.submitCatalogFeedback(messageId, false, feedbackNote)
                    feedbackTarget = null
                    feedbackNote = ""
                }, modifier = Modifier.testTag("catalog_feedback_submit")) { Text("Send feedback") }
            },
            dismissButton = {
                TextButton(onClick = { feedbackTarget = null; feedbackNote = "" }) { Text("Cancel") }
            }
        )
    }

    selectedHow?.let { info ->
        AlertDialog(
            onDismissRequest = { selectedHow = null },
            title = { Text("How PocketMind answered") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Task: " + info.taskTitle)
                    Text("ID: " + info.taskId)
                    Text("Score: " + String.format("%.3f", info.score) + " · " + info.band)
                    Text("Slots: " + info.slotsJson)
                    Text("SQL arguments: " + info.argCount)
                    Text("Result count: " + info.rowCount)
                    Text("Elapsed: " + info.elapsedMs + " ms")
                    if (info.sqlText.isNotBlank()) {
                        Text("Fixed SQL:")
                        SelectionContainer { Text(info.sqlText, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selectedHow = null }) { Text("Close") } }
        )
    }

    confirmation?.let { prompt ->
        AlertDialog(
            onDismissRequest = { viewModel.resolveConfirmation(false) },
            title = { Text("Confirm local action") },
            text = { Text(prompt) },
            confirmButton = { TextButton(onClick = { viewModel.resolveConfirmation(true) }) { Text("Allow") } },
            dismissButton = { TextButton(onClick = { viewModel.resolveConfirmation(false) }) { Text("Deny") } }
        )
    }
}
