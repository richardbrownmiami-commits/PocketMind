package com.pocketmind

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); setContent { PocketMindApp() } }
}

@Composable private fun PocketMindApp() {
    MaterialTheme {
        var input by remember { mutableStateOf("") }
        var messages by remember { mutableStateOf(listOf("PocketMind is ready. Configure an AI provider in Settings to begin.")) }
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Text("PocketMind", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(12.dp))
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { items(messages.size) { i -> Text(messages[i]) } }
            Row { TextField(input, { input = it }, Modifier.weight(1f), placeholder = { Text("Message PocketMind") }); Button(onClick = { if (input.isNotBlank()) { messages = messages + "You: $input"; input = "" } }) { Text("Send") } }
        }
    }
}
