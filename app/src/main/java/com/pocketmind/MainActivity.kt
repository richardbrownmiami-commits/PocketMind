package com.pocketmind

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { PocketMindScreen() } }
    }
}

@Composable
private fun PocketMindScreen() {
    var draft by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("PocketMind", style = MaterialTheme.typography.headlineLarge)
        Text("Step 1 · Android agent foundation")
        Text("Android 11+ · pure Kotlin · no native libraries")
        TextField(value = draft, onValueChange = { draft = it }, label = { Text("Draft message") })
        Button(onClick = { draft = "" }, enabled = draft.isNotBlank()) { Text("Clear") }
    }
}
