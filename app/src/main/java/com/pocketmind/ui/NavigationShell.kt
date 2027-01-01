package com.pocketmind.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PocketMindTopBar(title: String, onMenuClick: () -> Unit = {}) {
    TopAppBar(
        navigationIcon = {
            androidx.compose.material3.IconButton(onClick = onMenuClick, modifier = Modifier.size(48.dp).testTag("hamburger_menu")) {
                PocketIcon(PocketIconKind.MENU, tint = MaterialTheme.colorScheme.onSurface, size = 22.dp)
            }
        },
        title = {
            Text(
                title,
                Modifier.testTag("top_bar_title"),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            titleContentColor = MaterialTheme.colorScheme.onBackground
        ),
        modifier = Modifier.testTag("top_app_bar")
    )
}

