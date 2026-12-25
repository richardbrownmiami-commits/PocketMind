package com.pocketmind.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.pocketmind.YMusicDownloadFolder
import com.pocketmind.YMusicDownloadFolderActivity

@Composable
fun MediaScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var tracks by remember { mutableStateOf(emptyList<YMusicDownloadFolder.Track>()) }
    var scanning by remember { mutableStateOf(false) }
    var configuredUri by remember { mutableStateOf(YMusicDownloadFolder.uri(context)) }

    fun scan() {
        if (query.isBlank()) return
        scanning = true
        scope.launch {
            tracks = withContext(Dispatchers.IO) {
                runCatching { YMusicDownloadFolder.search(context, query) }.getOrDefault(emptyList())
            }
            scanning = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("YMusic downloads", style = MaterialTheme.typography.titleLarge)
        Text(
            if (configuredUri != null) "A shared download folder is selected."
            else "Select the folder where YMusic saves downloaded music.",
            style = MaterialTheme.typography.bodyMedium
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                context.startActivity(Intent(context, YMusicDownloadFolderActivity::class.java))
            }) { Text(if (configuredUri == null) "Choose folder" else "Change folder") }
            TextButton(onClick = { configuredUri = YMusicDownloadFolder.uri(context); tracks = emptyList() }) {
                Text("Refresh folder")
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Search downloaded media") },
            singleLine = true
        )
        Button(onClick = ::scan, enabled = configuredUri != null && query.isNotBlank() && !scanning) {
            Text(if (scanning) "Searching…" else "Search downloads")
        }
        if (tracks.isEmpty() && !scanning && query.isNotBlank()) {
            Text("No results yet. Search the selected folder.", style = MaterialTheme.typography.bodySmall)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(tracks, key = { it.uri.toString() }) { track ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(track.title, style = MaterialTheme.typography.titleMedium)
                        Text(
                            listOf(track.artist, track.name).filter(String::isNotBlank).distinct().joinToString(" • "),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
        Text(
            "Folder access and media search are available here. Playback handoff to YMusic is being validated separately.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
