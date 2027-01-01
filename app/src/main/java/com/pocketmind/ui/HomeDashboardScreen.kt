package com.pocketmind.ui

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pocketmind.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Plum = Color(0xFF542A75)
private val Rose = Color(0xFFE5A1C7)
private val Lilac = Color(0xFFE8D8F5)
private val Ink = Color(0xFF382347)

@Composable
fun HomeDashboardScreen(
    chatViewModel: ChatViewModel,
    settingsViewModel: SettingsViewModel,
    onOpenDrawer: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenChat: () -> Unit
) {
    val context = LocalContext.current
    val conversations by chatViewModel.conversations.collectAsState()
    val settings by settingsViewModel.state.collectAsState()
    var wallpaper by remember(settings.chatWallpaperUri) { mutableStateOf<android.graphics.Bitmap?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            settingsViewModel.setChatWallpaper(uri.toString())
        }.onFailure { error -> settingsViewModel.edit { state -> state.copy(status = "Could not save wallpaper: ${error.message ?: "permission unavailable"}") } }
    }
    LaunchedEffect(settings.chatWallpaperUri) {
        wallpaper = if (settings.chatWallpaperUri.isBlank()) null else withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(Uri.parse(settings.chatWallpaperUri))?.use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (wallpaper != null) {
            Image(wallpaper!!.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Image(painter = androidx.compose.ui.res.painterResource(R.drawable.mei_mei_portrait),
                contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x66432362), Color(0xAA542B70), Color(0xDD2B163F)))))
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 18.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                IconCircle("☰", onOpenDrawer)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("PocketMind", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("Your AI Assistant", color = Color.White.copy(alpha = .82f), style = MaterialTheme.typography.labelMedium)
                }
                IconCircle("▧") { picker.launch(arrayOf("image/*")) }
                Spacer(Modifier.width(8.dp))
                IconCircle("⚙", onOpenSettings)
            }
            Column(Modifier.weight(1f)) {
                Surface(color = Color.White.copy(alpha = .76f), shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp)) {
                        Text("Hello! 👋", color = Plum, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("What would you like to explore today?", color = Ink, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable(onClick = { chatViewModel.startNewConversation(); onOpenChat() }),
                    shape = RoundedCornerShape(24.dp),
                    color = Color.Transparent
                ) {
                    Row(Modifier.background(Brush.linearGradient(listOf(Color(0xFF9D5CC8), Color(0xFFE18DBB)))).padding(19.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("New Chat", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text("Start a fresh conversation", color = Color.White.copy(alpha = .88f), style = MaterialTheme.typography.bodySmall)
                        }
                        Text("✦", color = Color.White, style = MaterialTheme.typography.headlineLarge)
                    }
                }
                Spacer(Modifier.height(18.dp))
                Text("Quick Actions", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    listOf("Ask AI" to "✧", "Summarize" to "▤", "Write" to "✎", "Translate" to "文").forEach { (label, icon) ->
                        Surface(
                            modifier = Modifier.weight(1f).clickable {
                                chatViewModel.startNewConversation()
                                onOpenChat()
                            },
                            color = Color.White.copy(alpha = .78f), shape = RoundedCornerShape(17.dp)
                        ) {
                            Column(Modifier.padding(vertical = 13.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(icon, color = Plum, style = MaterialTheme.typography.titleLarge)
                                Spacer(Modifier.height(5.dp))
                                Text(label, color = Ink, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Recent Conversations", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text("View all  ›", color = Lilac, style = MaterialTheme.typography.labelMedium, modifier = Modifier.clickable(onClick = onOpenChat))
                }
                Spacer(Modifier.height(8.dp))
                if (conversations.isEmpty()) {
                    Surface(color = Color.White.copy(alpha = .72f), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                        Text("Your conversations will appear here.", color = Ink, modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 14.dp)) {
                        items(conversations, key = { it.id }) { conversation ->
                            Surface(
                                color = Color.White.copy(alpha = .78f), shape = RoundedCornerShape(17.dp),
                                modifier = Modifier.fillMaxWidth().clickable { chatViewModel.switchConversation(conversation.id); onOpenChat() }
                            ) {
                                Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("◌", color = Plum, style = MaterialTheme.typography.titleLarge)
                                    Spacer(Modifier.width(11.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(conversation.title.ifBlank { "New chat" }, color = Ink, fontWeight = FontWeight.SemiBold,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(SimpleDateFormat("MMM d · h:mm a", Locale.getDefault()).format(Date(conversation.updatedAt)),
                                            color = Ink.copy(alpha = .65f), style = MaterialTheme.typography.labelSmall)
                                    }
                                    Text("›", color = Plum, style = MaterialTheme.typography.titleLarge)
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = { picker.launch(arrayOf("image/*")) }) { Text("Change wallpaper", color = Color.White) }
                Text("·", color = Color.White)
                TextButton(onClick = { settingsViewModel.setChatWallpaper(null) }) { Text("Restore Mei Mei", color = Color.White) }
            }
        }
    }
}

@Composable
private fun IconCircle(glyph: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = Color.White.copy(alpha = .22f),
        contentColor = Color.White, modifier = Modifier.size(42.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Text(glyph, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
    }
}
