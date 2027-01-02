package com.pocketmind.ui

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pocketmind.R
import com.pocketmind.data.AttentionItemEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

private val Plum = Color(0xFF542A75)
private val Rose = Color(0xFFE5A1C7)
private val Lilac = Color(0xFFE8D8F5)
private val Ink = Color(0xFF382347)
private val Glass = Color(0xDDF8F0FF)

private data class DailyHomeContent(val day: String, val fact: String, val holiday: String)

@Composable
fun HomeDashboardScreen(
    chatViewModel: ChatViewModel,
    settingsViewModel: SettingsViewModel,
    attentionViewModel: AttentionViewModel,
    onOpenDrawer: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenChat: () -> Unit,
    onOpenAttention: () -> Unit,
    onOpenDeck: () -> Unit,
    onOpenPlanner: () -> Unit
) {
    val context = LocalContext.current
    val conversations by chatViewModel.conversations.collectAsState()
    val recentMessages by chatViewModel.dashboardMessages.collectAsState()
    val activeId by chatViewModel.activeConversationId.collectAsState()
    val attentionItems by attentionViewModel.items.collectAsState()
    val attentionTasks by attentionViewModel.tasks.collectAsState()
    val settings by settingsViewModel.state.collectAsState()
    var wallpaper by remember(settings.chatWallpaperUri) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var renameId by remember { mutableStateOf<Long?>(null) }
    var renameText by remember { mutableStateOf("") }
    var dailyContent by remember { mutableStateOf(fallbackDailyContent()) }
    var upcoming by remember { mutableStateOf<List<DashboardScheduleItem>>(emptyList()) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            settingsViewModel.setChatWallpaper(uri.toString())
        }.onFailure { error -> settingsViewModel.edit { state -> state.copy(status = "Could not save wallpaper: ${error.message ?: "permission unavailable"}") } }
    }
    LaunchedEffect(settings.chatWallpaperUri) {
        wallpaper = if (settings.chatWallpaperUri.isBlank()) null else withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.openInputStream(Uri.parse(settings.chatWallpaperUri))?.use { BitmapFactory.decodeStream(it) } }.getOrNull()
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            dailyContent = withContext(Dispatchers.IO) { loadDailyHomeContent(context) }
            upcoming = runCatching { chatViewModel.dashboardUpcomingItems() }.getOrDefault(emptyList())
            delay(60_000L)
        }
    }

    val reviewItems = attentionItems.filter { it.status == AttentionItemEntity.STATUS_REVIEW }
    val approvedFollowUps = attentionItems.filter {
        it.status == AttentionItemEntity.STATUS_APPROVED &&
            it.sourceType in listOf(AttentionItemEntity.SOURCE_CALL, AttentionItemEntity.SOURCE_SMS, AttentionItemEntity.SOURCE_NOTIFICATION)
    }
    val pendingTasks = attentionTasks.count { !it.completed }
    val attentionCount = reviewItems.size + approvedFollowUps.size + pendingTasks
    val latestMessageByConversation = recentMessages.groupBy { it.conversationId }.mapValues { (_, messages) ->
        messages.maxByOrNull { it.createdAt }
    }
    val now = System.currentTimeMillis()
    val next = upcoming.firstOrNull { it.triggerAt > now }
    val countdown = next?.let { formatRemaining(it.triggerAt - now) } ?: "Nothing scheduled"

    Box(Modifier.fillMaxSize()) {
        if (wallpaper != null) Image(wallpaper!!.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Image(painter = androidx.compose.ui.res.painterResource(R.drawable.mei_mei_portrait), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x66432362), Color(0xAA542B70), Color(0xF02B163F)))))
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                IconCircle("☰", "Open navigation", onOpenDrawer)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("PocketMind", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("Your day, thoughtfully organized", color = Color.White.copy(alpha = .82f), style = MaterialTheme.typography.labelMedium)
                }
                IconCircle("▧", "Change wallpaper") { picker.launch(arrayOf("image/*")) }
                Spacer(Modifier.width(8.dp))
                IconCircle("⚙", "Settings", onOpenSettings)
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                color = Color(0xB82C183F),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = .26f))
            ) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
                    val greeting = when (hour) { in 5..11 -> "Good morning"; in 12..16 -> "Good afternoon"; in 17..20 -> "Good evening"; else -> "Good night" }
                    Text(greeting, color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text(SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(Date()), color = Lilac, style = MaterialTheme.typography.titleSmall)
                    if (dailyContent.holiday.isNotBlank()) {
                        Text("✦ ${dailyContent.holiday}", color = Rose, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    HorizontalDivider(color = Color.White.copy(alpha = .22f), modifier = Modifier.padding(vertical = 3.dp))
                    Text("A little thought for today", color = Rose, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Text(dailyContent.fact, color = Color.White, style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }

            Spacer(Modifier.height(14.dp))
            Surface(
                onClick = onOpenAttention,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = Color(0xEAF7EFFF),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = .55f))
            ) {
                Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(shape = RoundedCornerShape(13.dp), color = Plum.copy(alpha = .12f)) {
                            Text("◈", color = Plum, modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
                        }
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Your Attention", color = Ink, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text(if (attentionCount == 0) "You're all caught up" else "$attentionCount item${if (attentionCount == 1) "" else "s"} need your review", color = Ink.copy(alpha = .72f), style = MaterialTheme.typography.bodySmall)
                        }
                        Text(attentionCount.toString(), color = Plum, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        MiniPill("Messages ${(reviewItems + approvedFollowUps).count { it.sourceType == AttentionItemEntity.SOURCE_SMS || it.sourceType == AttentionItemEntity.SOURCE_NOTIFICATION }}")
                        MiniPill("Calls ${(reviewItems + approvedFollowUps).count { it.sourceType == AttentionItemEntity.SOURCE_CALL }}")
                        MiniPill("Overdue ${reviewItems.count { it.category == AttentionItemEntity.CATEGORY_SCHEDULED_FOLLOW_UP }}")
                        MiniPill("Tasks $pendingTasks")
                    }
                }
            }

            Spacer(Modifier.height(19.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Your Chats", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { chatViewModel.startNewConversation(); onOpenChat() }) { Text("+ New chat", color = Lilac) }
            }
            if (conversations.isEmpty()) {
                GlassPanel { Text("Your conversations will appear here.", color = Ink, modifier = Modifier.padding(16.dp)) }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    conversations.take(3).forEach { conversation ->
                        val last = latestMessageByConversation[conversation.id]
                        val preview = last?.let { (if (it.role.equals("assistant", true)) "PocketMind: " else "You: ") + it.content } ?: "No messages yet"
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(19.dp),
                            color = if (conversation.id == activeId) Color(0xF5F3E7FF) else Glass,
                            border = if (conversation.id == activeId) androidx.compose.foundation.BorderStroke(1.5.dp, Rose) else null
                        ) {
                            Row(Modifier.padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).clickable { chatViewModel.switchConversation(conversation.id); onOpenChat() }.padding(vertical = 3.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(conversation.title.ifBlank { "New chat" }, color = Ink, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        if (conversation.id == activeId) Text("ACTIVE", color = Plum, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                    }
                                    Text(preview, color = Ink.copy(alpha = .72f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                TextButton(onClick = { renameId = conversation.id; renameText = conversation.title }) { Text("Rename", color = Plum) }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            val sideBySide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600
            if (sideBySide) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DashboardInfoCard("What's on Deck", "${upcoming.size} upcoming", next?.title ?: "No upcoming items", countdown, "Open schedule", onOpenDeck, Modifier.weight(1f))
                    DashboardInfoCard("Scheduler Planner", if (upcoming.isEmpty()) "Ready when you are" else "${upcoming.size} scheduled", next?.title ?: "Plan your next reminder", if (next == null) "Create a reminder" else "Next alert in $countdown", "Open planner", onOpenPlanner, Modifier.weight(1f))
                }
            } else {
                DashboardInfoCard("What's on Deck", "${upcoming.size} upcoming", next?.title ?: "No upcoming items", countdown, "Open schedule", onOpenDeck, Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                DashboardInfoCard("Scheduler Planner", if (upcoming.isEmpty()) "Ready when you are" else "${upcoming.size} scheduled", next?.title ?: "Plan your next reminder", if (next == null) "Create a reminder" else "Next alert in $countdown", "Open planner", onOpenPlanner, Modifier.fillMaxWidth())
            }

            Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp), horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = { picker.launch(arrayOf("image/*")) }) { Text("Change wallpaper", color = Color.White) }
                Text("·", color = Color.White)
                TextButton(onClick = { settingsViewModel.setChatWallpaper(null) }) { Text("Restore Mei Mei", color = Color.White) }
            }
        }
    }

    if (renameId != null) {
        AlertDialog(
            onDismissRequest = { renameId = null },
            title = { Text("Rename conversation") },
            text = { OutlinedTextField(value = renameText, onValueChange = { renameText = it.take(48) }, singleLine = true, label = { Text("Chat name") }) },
            confirmButton = { TextButton(onClick = { renameId?.let { chatViewModel.renameConversation(it, renameText) }; renameId = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renameId = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun IconCircle(glyph: String, description: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = Color.White.copy(alpha = .22f), contentColor = Color.White, modifier = Modifier.size(44.dp)) {
        Box(contentAlignment = Alignment.Center) { Text(glyph, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun MiniPill(label: String) {
    Surface(shape = CircleShape, color = Plum.copy(alpha = .10f)) {
        Text(label, color = Ink, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), maxLines = 1)
    }
}

@Composable
private fun GlassPanel(content: @Composable ColumnScope.() -> Unit) {
    Surface(color = Glass, shape = RoundedCornerShape(19.dp), modifier = Modifier.fillMaxWidth()) {
        Column(content = content)
    }
}

@Composable
private fun DashboardInfoCard(title: String, count: String, detail: String, time: String, action: String, onClick: () -> Unit, modifier: Modifier) {
    Surface(onClick = onClick, modifier = modifier, color = Color(0xEAF7EFFF), shape = RoundedCornerShape(22.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = .55f))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, color = Plum, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(count, color = Ink, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(detail, color = Ink, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(time, color = Ink.copy(alpha = .72f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(action + "  ›", color = Plum, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        }
    }
}

private fun formatRemaining(millis: Long): String {
    if (millis <= 0L) return "Due now"
    val minutes = millis / 60_000L
    val days = minutes / 1440L
    val hours = (minutes % 1440L) / 60L
    val mins = minutes % 60L
    return when {
        days > 0 -> "${days}d ${hours}h left"
        hours > 0 -> "${hours}h ${mins}m left"
        else -> "${mins.coerceAtLeast(1)}m left"
    }
}

private fun fallbackDailyContent(): DailyHomeContent {
    val date = java.time.LocalDate.now()
    val fact = when (date.dayOfWeek) {
        java.time.DayOfWeek.MONDAY -> "Monday takes its name from the Moon in many languages. A fresh week, a fresh start."
        java.time.DayOfWeek.TUESDAY -> "Tuesday is named after Tiw, a Germanic god associated with courage."
        java.time.DayOfWeek.WEDNESDAY -> "Wednesday is named for Woden, a figure from Germanic mythology."
        java.time.DayOfWeek.THURSDAY -> "Thursday takes its name from Thor, the Norse god associated with thunder."
        java.time.DayOfWeek.FRIDAY -> "Friday is named after Frigg or Freyja in Germanic tradition."
        java.time.DayOfWeek.SATURDAY -> "Saturday keeps the name of the Roman god Saturn."
        java.time.DayOfWeek.SUNDAY -> "Sunday is named for the Sun in English."
    }
    return DailyHomeContent(date.toString(), fact, "")
}

private fun loadDailyHomeContent(context: android.content.Context): DailyHomeContent {
    val date = java.time.LocalDate.now()
    val prefs = context.getSharedPreferences("home_daily_content", android.content.Context.MODE_PRIVATE)
    val cache = runCatching { JSONArray(prefs.getString("entries", "[]")) }.getOrDefault(JSONArray())
    for (i in 0 until cache.length()) {
        val item = cache.optJSONObject(i) ?: continue
        if (item.optString("day") == date.toString()) return DailyHomeContent(date.toString(), item.optString("fact"), item.optString("holiday"))
    }
    var fact = fallbackDailyContent().fact
    var holiday = ""
    fun get(url: String): String? {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 3500; readTimeout = 3500; requestMethod = "GET" }
        return try { connection.inputStream.bufferedReader().use { it.readText() } } finally { connection.disconnect() }
    }
    runCatching {
        val response = JSONObject(get("https://uselessfacts.jsph.pl/api/v2/facts/random?language=en") ?: "")
        fact = response.optString("text").takeIf { it.isNotBlank() } ?: fact
    }
    runCatching {
        val country = Locale.getDefault().country.ifBlank { "US" }
        val holidays = JSONArray(get("https://date.nager.at/api/v3/PublicHolidays/${date.year}/$country") ?: "[]")
        for (i in 0 until holidays.length()) {
            val item = holidays.optJSONObject(i) ?: continue
            if (item.optString("date") == date.toString()) {
                holiday = item.optString("localName").ifBlank { item.optString("name") }
                break
            }
        }
    }
    val updated = JSONArray()
    val entry = JSONObject().put("day", date.toString()).put("fact", fact).put("holiday", holiday).put("usedAt", System.currentTimeMillis())
    updated.put(entry)
    for (i in 0 until cache.length()) {
        val item = cache.optJSONObject(i) ?: continue
        if (item.optString("day") != date.toString() && updated.length() < 30) updated.put(item)
    }
    prefs.edit().putString("entries", updated.toString()).apply()
    return DailyHomeContent(date.toString(), fact, holiday)
}
