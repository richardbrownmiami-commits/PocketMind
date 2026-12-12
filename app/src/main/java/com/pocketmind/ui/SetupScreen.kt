package com.pocketmind.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
fun SetupScreen(onContinue: () -> Unit, refreshKey: Int = 0) {
    Column(
        modifier = Modifier.fillMaxSize().padding(20.dp).testTag("setup_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Welcome to PocketMind", style = MaterialTheme.typography.headlineMedium)
        Text("Connect an AI provider in Settings to enable hosted responses.")
        Text("Local database storage and device-data capture have been removed.")
        Button(onClick = onContinue, modifier = Modifier.fillMaxWidth().testTag("setup_continue")) {
            Text("Continue to Chat")
        }
    }
}
