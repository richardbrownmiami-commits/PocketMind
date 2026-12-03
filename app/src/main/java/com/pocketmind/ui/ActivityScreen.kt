package com.pocketmind.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
fun ActivityScreen() {
    Column(Modifier.fillMaxSize().padding(20.dp).testTag("activity_screen"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Activity", style = androidx.compose.material3.MaterialTheme.typography.headlineMedium)
        Text("Tool activity will appear here.")
    }
}
