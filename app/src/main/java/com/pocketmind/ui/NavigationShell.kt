package com.pocketmind.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PocketMindTopBar(title: String) {
    TopAppBar(
        title = { Text(title, Modifier.testTag("top_bar_title"), style = MaterialTheme.typography.titleLarge) },
        modifier = Modifier.testTag("top_app_bar")
    )
}

@Composable
fun PocketMindNavigationBar(selectedTab: Int, onSelect: (Int) -> Unit) {
    val labels = listOf("Chat", "Inbox", "Activity", "Automate", "Settings")
    val symbols = listOf("◉", "▣", "◷", "✧", "⚙")
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 8.dp,
        modifier = Modifier.testTag("bottom_navigation")
    ) {
        labels.forEachIndexed { index, label ->
            val selected = selectedTab == index
            val iconScale by animateFloatAsState(if (selected) 1.12f else 1f, label = "nav_icon_scale")
            val iconColor by animateColorAsState(
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                label = "nav_icon_color"
            )
            NavigationBarItem(
                selected = selected,
                onClick = { onSelect(index) },
                icon = {
                    Text(
                        symbols[index],
                        color = iconColor,
                        modifier = Modifier.scale(iconScale),
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                modifier = Modifier.testTag("nav_${label.lowercase()}")
            )
        }
    }
}
