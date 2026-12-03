package com.pocketmind.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PocketMindTopBar(title: String) {
    TopAppBar(
        title = { Text(title, Modifier.testTag("top_bar_title")) },
        modifier = Modifier.testTag("top_app_bar")
    )
}

@Composable
fun PocketMindNavigationBar(selectedTab: Int, onSelect: (Int) -> Unit) {
    val labels = listOf("Chat", "Inbox", "Activity", "Settings")
    val symbols = listOf("●", "▤", "◷", "⚙")
    NavigationBar(modifier = Modifier.testTag("bottom_navigation")) {
        labels.forEachIndexed { index, label ->
            NavigationBarItem(
                selected = selectedTab == index,
                onClick = { onSelect(index) },
                icon = { Text(symbols[index]) },
                label = { Text(label) },
                modifier = Modifier.testTag("nav_${label.lowercase()}")
            )
        }
    }
}
