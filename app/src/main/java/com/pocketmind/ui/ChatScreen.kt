package com.pocketmind.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp

@Composable
fun ChatScreen(viewModel: ChatViewModel) {
    val messages by viewModel.messages.collectAsState()
    val sending by viewModel.sending.collectAsState()
    val status by viewModel.status.collectAsState()
    val error by viewModel.error.collectAsState()
    val confirmation by viewModel.confirmation.collectAsState()
    var draft by remember { mutableStateOf("") }
    var menuExpanded by remember { mutableStateOf(false) }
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
                Text("Messages stay on this device", style = MaterialTheme.typography.bodySmall)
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
                Text("Ask a question or choose a suggestion.", style = MaterialTheme.typography.bodyMedium)
                listOf("Summarize my recent notifications", "Help me plan my day", "Calculate 18% of 250").forEach { suggestion ->
                    TextButton(onClick = { draft = suggestion }, modifier = Modifier.testTag("chat_suggestion")) {
                        Text(suggestion)
                    }
                }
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
                            modifier = Modifier.fillMaxWidth(0.88f).testTag(if (isUser) "user_message" else "assistant_message")
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(if (isUser) "You" else "PocketMind", style = MaterialTheme.typography.labelMedium)
                                SelectionContainer { Text(message.content, style = MaterialTheme.typography.bodyLarge) }
                            }
                        }
                    }
                }
            }
        }
        if (sending) Text("PocketMind is thinking…", Modifier.padding(horizontal = 16.dp).testTag("chat_thinking"), style = MaterialTheme.typography.bodySmall)
        Text(status, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("chat_status"), style = MaterialTheme.typography.bodySmall)
        if (error) TextButton(onClick = viewModel::retry, modifier = Modifier.testTag("chat_retry")) { Text("Retry") }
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
