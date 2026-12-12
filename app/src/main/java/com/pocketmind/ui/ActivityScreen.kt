package com.pocketmind.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
fun ActivityScreen() {
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp).testTag("activity_screen"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Activity", style = MaterialTheme.typography.headlineMedium)
        Text("Persistent tool activity was removed with the local database.")
    }
}
