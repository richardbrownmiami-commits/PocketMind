package com.pocketmind.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
fun SetupScreen(onContinue: () -> Unit) {
    Box(Modifier.fillMaxSize().testTag("navigation_destination_4")) {
        Column(
            Modifier.fillMaxSize().padding(24.dp).testTag("setup_screen"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Welcome to PocketMind", style = MaterialTheme.typography.headlineMedium)
            Text("Connect an AI provider in Settings to start chatting. Your API key is encrypted on this device.")
            Button(onClick = onContinue, modifier = Modifier.testTag("setup_continue")) {
                Text("Continue to Chat")
            }
        }
    }
}
