package com.pocketmind.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import java.io.ByteArrayOutputStream
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.Image
import com.pocketmind.R
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.pocketmind.data.SummaryPeriod
import com.pocketmind.taskEmojiFor


@Composable
private fun ScheduledActionCard(payload: String) {
    val data = remember(payload) { runCatching { JSONObject(payload) }.getOrNull() }
    if (data == null) { Text("This scheduled item could not be displayed."); return }
    val isAlarm = data.optString("kind") == "alarm"
    val emoji = if (isAlarm) "⏰" else "📝"
    val heading = if (isAlarm) "Alarm saved" else "Reminder saved"
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("$emoji  $heading", style = MaterialTheme.typography.titleMedium)
            Column(
                Modifier.fillMaxWidth().padding(2.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(if (isAlarm) "🎯 Task" else "🗒️ Note / task", style = MaterialTheme.typography.labelMedium)
                val task = data.optString("task")
                Text("${taskEmojiFor(task)} $task", style = MaterialTheme.typography.bodyLarge)
            }
            Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f), shape = RoundedCornerShape(10.dp)) {
                Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("🕒", style = MaterialTheme.typography.titleMedium)
                    Column(Modifier.padding(start = 10.dp)) {
                        Text("Scheduled for", style = MaterialTheme.typography.labelSmall)
                        Text(data.optString("when"), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Text("Saved on this device", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun StructuredEventMessage(payload: String) {
    val data = remember(payload) { runCatching { JSONObject(payload) }.getOrNull() }
    if (data == null) { Text("This activity response could not be displayed."); return }
    var showDetails by remember(payload) { mutableStateOf(false) }
    val events = data.optJSONArray("events")
    val eventCount = events?.length() ?: 0
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // The natural answer and its heads-ups come first; the matching items sit behind ⓘ Details.
        SelectionContainer { Text(data.optString("summary"), style = MaterialTheme.typography.bodyMedium) }
        if (eventCount > 0) {
            androidx.compose.material3.TextButton(onClick = { showDetails = !showDetails }, modifier = Modifier.testTag("event_details_toggle")) {
                Text(if (showDetails) "ⓘ Hide details" else "ⓘ Details ($eventCount)")
            }
        }
        if (showDetails) {
            Text(data.optString("title"), style = MaterialTheme.typography.titleSmall)
            Text(data.optString("period"), style = MaterialTheme.typography.labelSmall)
            for (index in 0 until eventCount) {
                val event = events!!.optJSONObject(index) ?: continue
                Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(event.optString("title"), style = MaterialTheme.typography.titleSmall)
                        Text(event.optString("status"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(event.optString("timestamp"), style = MaterialTheme.typography.bodySmall)
                        event.optString("detail").takeIf { it.isNotBlank() }?.let {
                            SelectionContainer { Text(it, style = MaterialTheme.typography.bodyMedium) }
                        }
                    }
                }
            }
        }
    }
}

/** Plain text for Copy and read-aloud: the natural answer of an activity card, not its raw data. */
internal fun readableMessageText(content: String): String {
    if (!content.startsWith("PM_EVENT_V1:")) return content
    return runCatching { JSONObject(content.removePrefix("PM_EVENT_V1:")).optString("summary") }.getOrNull()?.ifBlank { null } ?: content
}

@Composable
private fun WebResearchMessage(payload: String) {
    val data = remember(payload) { runCatching { JSONObject(payload) }.getOrNull() }
    if (data == null) { Text("This web research response could not be displayed."); return }
    val uriHandler = LocalUriHandler.current
    val sources = data.optJSONArray("sources")
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        Text("RESEARCH ANSWER", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        SelectionContainer { Text(data.optString("answer"), style = MaterialTheme.typography.bodyMedium) }
        Text("SOURCES", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        for (index in 0 until (sources?.length() ?: 0)) {
            val source = sources?.optJSONObject(index) ?: continue
            val title = source.optString("title").ifBlank { "Open source" }
            val url = source.optString("url")
            val publisher = source.optString("publisher")
            val date = source.optString("sourceDate")
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().clickable {
                    if (url.startsWith("https://")) runCatching { uriHandler.openUri(url) }
                }
            ) {
                Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("${index + 1}. $title", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    Text(publisher, style = MaterialTheme.typography.labelMedium)
                    if (date.isNotBlank()) Text(
                        listOf(source.optString("sourceDateType").ifBlank { "Date" }, date).joinToString(": "),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                    Text("Tap to open original article", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(viewModel: ChatViewModel, onNavigate: (Int) -> Unit = {}, onOpenDrawer: () -> Unit = {}) {
    val messages by viewModel.messages.collectAsState()
    val conversations by viewModel.conversations.collectAsState()
    val activeConversationId by viewModel.activeConversationId.collectAsState()
    val sending by viewModel.sending.collectAsState()
    val status by viewModel.status.collectAsState()
    val error by viewModel.error.collectAsState()
    val confirmation by viewModel.confirmation.collectAsState()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var editingMessageId by remember { mutableStateOf<Long?>(null) }
    var editingText by remember { mutableStateOf("") }
    var pinnedIds by remember { mutableStateOf(context.getSharedPreferences("chat_ui", android.content.Context.MODE_PRIVATE).getStringSet("pinned_ids", emptySet())?.toSet() ?: emptySet()) }
    var draft by remember { mutableStateOf("") }
    var selectedAttachment by remember { mutableStateOf<ChatAttachment?>(null) }
    var ttsEngine by remember { mutableStateOf<TextToSpeech?>(null) }
    var attachmentMenuExpanded by remember { mutableStateOf(false) }
    val dbSessionActive by viewModel.dbSessionActive.collectAsState()
    val pendingMessageReviewCount by viewModel.pendingMessageReviewCount.collectAsState()
    val summary by viewModel.summary.collectAsState()
    val summaryLoading by viewModel.summaryLoading.collectAsState()
    val summaryError by viewModel.summaryError.collectAsState()
    val summaryPeriod by viewModel.summaryPeriod.collectAsState()
    val importantButtonMessageId by viewModel.importantButtonMessageId.collectAsState()
    val importantButtonKind by viewModel.importantButtonKind.collectAsState()
    val importantMessages by viewModel.importantMessages.collectAsState()
    val importantMessagesLoading by viewModel.importantMessagesLoading.collectAsState()
    var importantDialogOpen by remember { mutableStateOf(false) }
    var summaryOpen by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }
    var renamingConversationId by remember { mutableStateOf<Long?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) draft = (draft + " " + spoken).trim().take(4000)
        }
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) selectedAttachment = readChatAttachment(context, uri, true)
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) selectedAttachment = readChatAttachment(context, uri, false)
    }
    DisposableEffect(context) {
        val engine = TextToSpeech(context) { state -> if (state == TextToSpeech.SUCCESS) engineLocaleReady(ttsEngine) }
        ttsEngine = engine
        onDispose { engine.stop(); engine.shutdown(); ttsEngine = null }
    }

    LaunchedEffect(dbSessionActive) {
        if (!dbSessionActive) importantDialogOpen = false
    }

    LaunchedEffect(messages.size, sending) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    val wallpaperUri = remember {
        context.getSharedPreferences("agent_settings", Context.MODE_PRIVATE).getString("chat_wallpaper_uri", null)
    }
    val wallpaperBitmap = remember(wallpaperUri) {
        wallpaperUri?.let { decodeChatWallpaper(context, it) }
    }

    Box(Modifier.fillMaxSize().testTag("chat_screen")) {
        if (wallpaperBitmap != null) {
            Image(
                bitmap = wallpaperBitmap.asImageBitmap(),
                contentDescription = "Chat wallpaper",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                alpha = 0.32f
            )
        }
        Column(Modifier.fillMaxSize().imePadding()) {
        androidx.compose.material3.TopAppBar(
            navigationIcon = {
                IconButton(onClick = onOpenDrawer, modifier = Modifier.size(48.dp).testTag("hamburger_menu")) {
                    PocketIcon(PocketIconKind.MENU, tint = Color(0xFFEAF6FF), size = 22.dp)
                }
            },
            title = {
                BoxWithConstraints {
                    val compactHeader = maxWidth < 150.dp
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Image(
                            painter = painterResource(R.drawable.mei_mei_portrait),
                            contentDescription = "Mei Mei",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(if (compactHeader) 32.dp else 36.dp).clip(CircleShape)
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                "PocketMind",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium,
                                color = Color(0xFFEAF6FF)
                            )
                            if (!compactHeader) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Surface(color = Color(0xFF00F0A8), shape = CircleShape, modifier = Modifier.size(6.dp)) {}
                                    Text("Private assistant", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelSmall, color = Color(0xFF9DB2CC))
                                }
                            }
                        }
                    }
                }
            },
            actions = {
                Surface(
                    color = Color(0xFF14243A), shape = RoundedCornerShape(13.dp),
                    border = androidx.compose.foundation.BorderStroke(0.5.dp, Color(0xFF52627A).copy(alpha = 0.42f))
                ) {
                    IconButton(
                        onClick = { historyOpen = true },
                        modifier = Modifier.size(48.dp).testTag("chat_history")
                            .semantics { contentDescription = "Chat history" }
                    ) {
                        Text("◷", color = Color(0xFFEAF6FF), style = MaterialTheme.typography.titleLarge)
                    }
                }
                Surface(
                    color = Color(0xFF14243A), shape = RoundedCornerShape(13.dp),
                    border = androidx.compose.foundation.BorderStroke(0.5.dp, Color(0xFF52627A).copy(alpha = 0.42f))
                ) {
                    IconButton(
                        onClick = { viewModel.setDbSessionActive(!dbSessionActive) },
                        modifier = Modifier.size(48.dp).testTag(if (dbSessionActive) "db_session_active" else "db_session_stopped")
                    ) {
                        PocketIcon(PocketIconKind.DATABASE, tint = if (dbSessionActive) Color(0xFF00E676) else Color(0xFFFF5252), size = 22.dp)
                    }
                }
                Surface(
                    color = Color(0xFF14243A), shape = RoundedCornerShape(13.dp),
                    border = androidx.compose.foundation.BorderStroke(0.5.dp, Color(0xFF52627A).copy(alpha = 0.42f))
                ) {
                    IconButton(
                        onClick = { summaryOpen = true; viewModel.loadSummary(SummaryPeriod.LAST_2_HOURS) },
                        enabled = dbSessionActive,
                        modifier = Modifier.size(48.dp).testTag("chat_db_summary")
                    ) {
                        PocketIcon(PocketIconKind.CLIPBOARD, tint = Color(0xFFE2D8FF), size = 22.dp)
                    }
                }
                Surface(
                    color = Color(0xFF14243A), shape = RoundedCornerShape(13.dp),
                    border = androidx.compose.foundation.BorderStroke(0.5.dp, Color(0xFFFF8A00).copy(alpha = 0.62f))
                ) {
                    IconButton(
                        onClick = { onNavigate(7) },
                        modifier = Modifier.size(48.dp)
                            .testTag("chat_pending_review")
                            .semantics { contentDescription = "Pending review $pendingMessageReviewCount" }
                    ) {
                        Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            PocketIcon(PocketIconKind.MAIL, tint = Color(0xFFFF8A00), size = 22.dp)
                            if (pendingMessageReviewCount > 0) {
                                Surface(
                                    modifier = Modifier.align(Alignment.TopEnd),
                                    color = Color(0xFFFF8A00),
                                    contentColor = Color(0xFF0B1220),
                                    shape = CircleShape
                                ) {
                                    Text(
                                        if (pendingMessageReviewCount > 99) "99+" else pendingMessageReviewCount.toString(),
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }
                    }
                }
            },
            colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF0B1220), titleContentColor = Color(0xFFEAF6FF))
        )
        if (messages.isEmpty()) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("What can I help with?", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Ask a question or choose a suggestion.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                        horizontalAlignment = Alignment.Start
                    ) {
                        Text("TRY ASKING", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        listOf("Any missed calls today?", "Read my latest SMS", "What notifications did I get today?", "Remind me in 2 minutes", "What is 15% of 2400?").forEachIndexed { index, suggestion ->
                            AssistChip(
                                onClick = { draft = suggestion },
                                label = { Text(suggestion, maxLines = 2) },
                                modifier = Modifier.fillMaxWidth().testTag("chat_suggestion_$index")
                            )
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(messages, key = { it.id }) { message ->
                    val isUser = message.role == "user"
                    var actionsExpanded by remember(message.id) { mutableStateOf(false) }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
                    ) {
                        Column(
                            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            val bubbleShape = RoundedCornerShape(
                                topStart = 18.dp, topEnd = 18.dp,
                                bottomEnd = if (isUser) 6.dp else 18.dp,
                                bottomStart = if (isUser) 18.dp else 6.dp
                            )
                            Box {
                                Surface(
                                    color = Color.Transparent,
                                    contentColor = Color(0xFFEAF3FF),
                                    shape = bubbleShape,
                                    modifier = Modifier
                                        .widthIn(max = 320.dp)
                                        .animateContentSize()
                                        .then(
                                            if (isUser) Modifier.background(
                                                androidx.compose.ui.graphics.Brush.linearGradient(
                                                    listOf(Color(0xFF00C9E8), Color(0xFF1675D1))
                                                ), bubbleShape
                                            ) else Modifier
                                                .background(Color(0xD916243D), bubbleShape)
                                                .border(1.dp, Color(0xFF5D8CC0).copy(alpha = 0.28f), bubbleShape)
                                        )
                                        .combinedClickable(
                                            onClick = {},
                                            onLongClick = { actionsExpanded = true }
                                        )
                                        .testTag(if (isUser) "user_message" else "assistant_message")
                                ) {
                                    Column(
                                        Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        if (!isUser && message.content.startsWith(com.pocketmind.OnlineSearchCommand.MESSAGE_PREFIX)) {
                                            WebResearchMessage(message.content.removePrefix(com.pocketmind.OnlineSearchCommand.MESSAGE_PREFIX))
                                        } else if (!isUser && message.content.startsWith("PM_SCHEDULE_V1:")) {
                                            ScheduledActionCard(message.content.removePrefix("PM_SCHEDULE_V1:"))
                                        } else if (!isUser && message.content.startsWith("PM_EVENT_V1:")) {
                                            StructuredEventMessage(message.content.removePrefix("PM_EVENT_V1:"))
                                        } else {
                                            SelectionContainer {
                                                Text(message.content, style = MaterialTheme.typography.bodyMedium)
                                            }
                                        }
                                    }
                                }
                                DropdownMenu(
                                    expanded = actionsExpanded,
                                    onDismissRequest = { actionsExpanded = false },
                                    shape = RoundedCornerShape(14.dp),
                                    containerColor = Color(0xF21A2A43),
                                    tonalElevation = 0.dp,
                                    modifier = Modifier.border(
                                        1.dp, Color(0xFF00DFF5).copy(alpha = 0.55f),
                                        RoundedCornerShape(14.dp)
                                    )
                                ) {
                                    DropdownMenuItem(text = { Text("Copy") }, onClick = {
                                        actionsExpanded = false
                                        clipboard.setText(AnnotatedString(readableMessageText(message.content)))
                                    })
                                    if (!isUser) DropdownMenuItem(text = { Text("Read aloud") }, onClick = {
                                        actionsExpanded = false
                                        ttsEngine?.speak(readableMessageText(message.content), TextToSpeech.QUEUE_FLUSH, null, "pm_message_" + message.id)
                                    })
                                    DropdownMenuItem(text = { Text("Share") }, onClick = {
                                        actionsExpanded = false
                                        val sendIntent = Intent(Intent.ACTION_SEND).setType("text/plain")
                                            .putExtra(Intent.EXTRA_TEXT, message.content)
                                        context.startActivity(Intent.createChooser(sendIntent, "Share message"))
                                    })
                                    if (isUser) DropdownMenuItem(text = { Text("Edit") }, onClick = {
                                        actionsExpanded = false
                                        editingMessageId = message.id
                                        editingText = message.content
                                    })
                                    DropdownMenuItem(text = {
                                        Text(if (message.id.toString() in pinnedIds) "Unpin" else "Pin")
                                    }, onClick = {
                                        actionsExpanded = false
                                        val key = message.id.toString()
                                        pinnedIds = if (key in pinnedIds) pinnedIds - key else pinnedIds + key
                                        context.getSharedPreferences("chat_ui", android.content.Context.MODE_PRIVATE)
                                            .edit().putStringSet("pinned_ids", pinnedIds).apply()
                                    })
                                }
                            }
                            Text(
                                SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(message.createdAt)),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF9DB2CC).copy(alpha = 0.8f),
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                            if (message.id.toString() in pinnedIds) {
                                Text("📌 Pinned", style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary)
                            }
                            if (!isUser && dbSessionActive && message.id == importantButtonMessageId &&
                                importantButtonKind in setOf(com.pocketmind.LocalIntentKind.NOTIFICATIONS, com.pocketmind.LocalIntentKind.SMS)
                            ) {
                                TextButton(
                                    onClick = { importantDialogOpen = true; viewModel.loadImportantMessages() },
                                    modifier = Modifier.testTag("important_messages_button")
                                ) { Text("Important messages · 24h") }
                            }
                        }
                    }
                }
            }
        }
        AnimatedVisibility(visible = sending, enter = fadeIn(), exit = fadeOut()) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).testTag("chat_thinking")
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    androidx.compose.material3.CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Text("PocketMind is thinking…", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        if (status != "Ready" && status != "Conversation cleared") AssistChip(onClick = {}, label = { Text(status) }, modifier = Modifier.padding(horizontal = 16.dp).testTag("chat_tool_status"))
        if (error) Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(status, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer)
                TextButton(onClick = viewModel::retry, modifier = Modifier.testTag("chat_retry")) { Text("Retry") }
            }
        }
        Surface(
            color = Color(0xF20E192B), tonalElevation = 0.dp, shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 7.dp).border(1.dp, Color(0xFF52739A).copy(alpha = 0.45f), RoundedCornerShape(28.dp))
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp, max = 160.dp).padding(horizontal = 7.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box {
                    IconButton(onClick = { attachmentMenuExpanded = true }, enabled = !sending, modifier = Modifier.size(38.dp).testTag("chat_attachment_menu")) {
                        Text("＋", style = MaterialTheme.typography.titleLarge, color = Color(0xFFB8C9E3))
                    }
                    DropdownMenu(
                        expanded = attachmentMenuExpanded,
                        onDismissRequest = { attachmentMenuExpanded = false },
                        shape = RoundedCornerShape(16.dp),
                        containerColor = Color(0xF21A2A43),
                        tonalElevation = 0.dp,
                        shadowElevation = 14.dp,
                        modifier = Modifier.border(0.75.dp, Color(0xFF52627A).copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                    ) {
                        DropdownMenuItem(text = { Text("Image") }, onClick = { attachmentMenuExpanded = false; imagePicker.launch("image/*") })
                        androidx.compose.material3.HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            color = Color(0xFF71829A).copy(alpha = 0.42f),
                            thickness = 0.7.dp
                        )
                        DropdownMenuItem(text = { Text("File") }, onClick = { attachmentMenuExpanded = false; filePicker.launch(arrayOf("text/plain", "text/markdown", "application/json")) })
                    }
                }
                androidx.compose.material3.TextField(
                    value = draft, onValueChange = { if (it.length <= 4000) draft = it },
                    modifier = Modifier.weight(1f).heightIn(min = 40.dp, max = 144.dp).testTag("chat_input"),
                    placeholder = { Text("Message PocketMind…", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF8295B1)) },
                    singleLine = false, minLines = 1, maxLines = 6, enabled = !sending,
                    colors = androidx.compose.material3.TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent, disabledContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                    )
                )
                IconButton(onClick = {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    runCatching { speechLauncher.launch(intent) }
                }, enabled = !sending, modifier = Modifier.size(48.dp).testTag("chat_mic")) {
                    PocketIcon(PocketIconKind.MIC, tint = Color(0xFFB8C9E3), size = 22.dp)
                }
                if (sending) {
                    IconButton(onClick = viewModel::stopGeneration, modifier = Modifier.size(48.dp).testTag("chat_stop").semantics { contentDescription = "Stop response" }) {
                        PocketIcon(PocketIconKind.STOP, tint = Color(0xFF00F0FF), size = 20.dp)
                    }
                } else IconButton(
                    onClick = {
                        val text = draft.trim()
                        draft = ""
                        when {
                            isDbSessionStopPhrase(text) -> viewModel.setDbSessionActive(false)
                            isDbSessionStartPhrase(text) -> { viewModel.setDbSessionActive(true); viewModel.send(text) }
                            else -> viewModel.send(text, selectedAttachment)
                        }
                        selectedAttachment = null
                    },
                    enabled = draft.isNotBlank() || selectedAttachment != null,
                    modifier = Modifier.size(48.dp).testTag("chat_send").semantics { contentDescription = "Send message" }
                ) {
                    Surface(color = Color(0xFF00C9E8), shape = CircleShape, modifier = Modifier.size(36.dp)) {
                        Box(contentAlignment = Alignment.Center) { PocketIcon(PocketIconKind.SEND, tint = Color(0xFF061322), size = 19.dp) }
                    }
                }
            }
        }
    }

    editingMessageId?.let { id ->
        AlertDialog(
            onDismissRequest = { editingMessageId = null },
            title = { Text("Edit message") },
            text = { OutlinedTextField(value = editingText, onValueChange = { editingText = it.take(4000) }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 6) },
            confirmButton = { TextButton(onClick = { viewModel.updateChatMessage(id, editingText); editingMessageId = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editingMessageId = null }) { Text("Cancel") } }
        )
    }

    if (importantDialogOpen) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { importantDialogOpen = false }) {
            Surface(
                color = Color(0xFF0E1A2E).copy(alpha = 0.97f),
                contentColor = Color(0xFFEAF3FF),
                shape = RoundedCornerShape(28.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF526B8B).copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth().widthIn(max = 440.dp)
            ) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 620.dp).padding(18.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(if (importantMessages?.kind == "Notifications") "🔔" else "✉️", style = MaterialTheme.typography.headlineMedium)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Important ${importantMessages?.kind ?: "messages"}", style = MaterialTheme.typography.titleLarge)
                            Text("LAST 24 HOURS", style = MaterialTheme.typography.labelSmall, color = Color(0xFF9DB2CC))
                        }
                        Text(
                            "✕",
                            color = Color(0xFFB8C9E3),
                            modifier = Modifier.clip(CircleShape).clickable { importantDialogOpen = false }.padding(8.dp)
                        )
                    }

                    importantMessages?.let { snapshot ->
                        Surface(
                            color = Color(0xFF14243A),
                            shape = RoundedCornerShape(18.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF00DDF0).copy(alpha = 0.22f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(15.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text("IMPORTANT MATCHES", style = MaterialTheme.typography.labelSmall, color = Color(0xFF9DB2CC))
                                    Text(snapshot.totalMatches.toString(), style = MaterialTheme.typography.headlineMedium, color = Color(0xFF00F0FF))
                                }
                                Surface(color = Color(0xFF00F0FF).copy(alpha = 0.10f), shape = RoundedCornerShape(12.dp)) {
                                    Text("24h", modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp), color = Color(0xFF00F0FF), style = MaterialTheme.typography.titleMedium)
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (snapshot.kind == "Notifications") "BY APP" else "BY SENDER", style = MaterialTheme.typography.labelLarge, color = Color(0xFFB8C9E3))
                            if (snapshot.groups.isEmpty()) {
                                Text("No matching important ${snapshot.kind.lowercase()} in the last 24 hours.", color = Color(0xFF9DB2CC), style = MaterialTheme.typography.bodySmall)
                            } else {
                                snapshot.groups.forEach { group ->
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(7.dp).background(if (snapshot.kind == "Notifications") Color(0xFF00F0FF) else Color(0xFF8B5CF6), CircleShape))
                                        Text(group.label, modifier = Modifier.weight(1f).padding(start = 9.dp), style = MaterialTheme.typography.bodyMedium)
                                        Text(group.count.toString(), color = Color(0xFFB8C9E3), style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        }

                        androidx.compose.material3.HorizontalDivider(color = Color(0xFF526B8B).copy(alpha = 0.35f))

                        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Text("IMPORTANT ACTIVITY", style = MaterialTheme.typography.labelLarge, color = Color(0xFFB8C9E3))
                            if (snapshot.items.isEmpty()) {
                                Surface(color = Color(0xFF14243A), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text("All clear", style = MaterialTheme.typography.titleSmall, color = Color(0xFFEAF3FF))
                                        Text("No messages matched PocketMind's importance keywords in this 24-hour window.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF9DB2CC))
                                    }
                                }
                            } else {
                                snapshot.items.forEach { item ->
                                    Surface(
                                        color = Color(0xFF14243A).copy(alpha = 0.88f),
                                        shape = RoundedCornerShape(15.dp),
                                        border = androidx.compose.foundation.BorderStroke(0.7.dp, Color(0xFF526B8B).copy(alpha = 0.35f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(item.group, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = Color(0xFFB8C9E3))
                                                Text(
                                                    SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(item.receivedAt)),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color(0xFF8295B1)
                                                )
                                            }
                                            Text(highlightImportantText(item.body, item.keywords), style = MaterialTheme.typography.bodyMedium, color = Color(0xFFEAF3FF))
                                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                item.keywords.take(3).forEach { keyword ->
                                                    Surface(color = Color(0xFF8B5CF6).copy(alpha = 0.16f), shape = RoundedCornerShape(7.dp)) {
                                                        Text(keyword, modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall, color = Color(0xFFC4B5FD))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                if (snapshot.totalMatches > snapshot.items.size) {
                                    Text("Showing the latest ${snapshot.items.size} items.", style = MaterialTheme.typography.labelSmall, color = Color(0xFF9DB2CC))
                                }
                            }
                        }
                    }

                    if (importantMessagesLoading) {
                        Text("Checking recent activity…", color = Color(0xFF9DB2CC), style = MaterialTheme.typography.bodySmall)
                    }

                    Text(
                        "Close",
                        color = Color(0xFF00DDF0),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.align(Alignment.End).clip(RoundedCornerShape(12.dp))
                            .clickable { importantDialogOpen = false }.padding(horizontal = 14.dp, vertical = 9.dp)
                    )
                }
            }
        }
    }

    if (summaryOpen) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { summaryOpen = false }) {
            Surface(
                color = Color(0xFF0E1A2E).copy(alpha = 0.97f),
                contentColor = Color(0xFFEAF3FF),
                shape = RoundedCornerShape(28.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF526B8B).copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth().widthIn(max = 440.dp)
            ) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 620.dp).padding(18.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        PocketIcon(PocketIconKind.CHART, tint = Color(0xFFEAF3FF), size = 24.dp)
                        Text("Activity summary", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        androidx.compose.material3.IconButton(onClick = { summaryOpen = false }, modifier = Modifier.size(48.dp)) {
                            PocketIcon(PocketIconKind.CLOSE, tint = Color(0xFFB8C9E3), size = 20.dp)
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            listOf(SummaryPeriod.LAST_2_HOURS, SummaryPeriod.LAST_5_HOURS, SummaryPeriod.TODAY).forEach { period ->
                                FilterPill(
                                    text = period.title,
                                    selected = summaryPeriod == period,
                                    modifier = Modifier.weight(1f),
                                    onClick = { viewModel.loadSummary(period) }
                                )
                            }
                        }
                        Row(Modifier.fillMaxWidth()) {
                            FilterPill(
                                text = SummaryPeriod.YESTERDAY.title,
                                selected = summaryPeriod == SummaryPeriod.YESTERDAY,
                                modifier = Modifier.weight(1f),
                                onClick = { viewModel.loadSummary(SummaryPeriod.YESTERDAY) }
                            )
                            Spacer(Modifier.weight(2f))
                        }
                    }

                    if (summaryLoading) {
                        Text("Loading summary…", color = Color(0xFF9DB2CC))
                    }
                    summaryError?.let {
                        Text("Summary unavailable: $it", color = MaterialTheme.colorScheme.error)
                    }

                    summary?.let { data ->
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("NOTIFICATIONS  ·  ${data.notificationTotal}", style = MaterialTheme.typography.labelLarge, color = Color(0xFFB8C9E3))
                            if (data.notificationsByApp.isEmpty()) {
                                Text("No notifications", color = Color(0xFF9DB2CC), style = MaterialTheme.typography.bodySmall)
                            } else {
                                data.notificationsByApp.forEach { item ->
                                    DotRow(Color(0xFF00F0FF), item.label, item.count.toString())
                                }
                            }
                        }

                        androidx.compose.material3.HorizontalDivider(color = Color(0xFF526B8B).copy(alpha = 0.35f))

                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text("SMS  ·  ${data.smsTotal}", style = MaterialTheme.typography.labelLarge, color = Color(0xFFB8C9E3))
                            if (data.smsByCategoryAndSender.isEmpty()) {
                                Text("No SMS", color = Color(0xFF9DB2CC), style = MaterialTheme.typography.bodySmall)
                            } else {
                                data.smsByCategoryAndSender.groupBy { it.category }.forEach { (category, rows) ->
                                    rows.forEachIndexed { index, item ->
                                        TwoColumnRow(
                                            dotColor = Color(0xFF8B5CF6),
                                            left = if (index == 0) category else "",
                                            right = "${item.sender}: ${item.count}"
                                        )
                                    }
                                }
                            }
                        }

                        androidx.compose.material3.HorizontalDivider(color = Color(0xFF526B8B).copy(alpha = 0.35f))

                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text("CALLS  ·  ${data.callsTotal}", style = MaterialTheme.typography.labelLarge, color = Color(0xFFB8C9E3))
                            if (data.callsByTypeAndCaller.isEmpty()) {
                                Text("No calls", color = Color(0xFF9DB2CC), style = MaterialTheme.typography.bodySmall)
                            } else {
                                data.callsByTypeAndCaller.groupBy { it.category }.forEach { (category, rows) ->
                                    rows.forEachIndexed { index, item ->
                                        TwoColumnRow(
                                            dotColor = Color(0xFFFFB86B),
                                            left = if (index == 0) category else "",
                                            right = "${item.caller}: ${item.count}"
                                        )
                                    }
                                }
                            }
                        }

                        androidx.compose.material3.HorizontalDivider(color = Color(0xFF526B8B).copy(alpha = 0.35f))

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BottomItem("⏰", "Alarms", data.alarms.toString(), Modifier.weight(1f))
                            BottomItem("🔔", "Reminders", data.reminders.toString(), Modifier.weight(1f))
                            BottomItem("📝", "Notes / Memory", data.memories.toString(), Modifier.weight(1f))
                        }
                    }

                    Text(
                        "Close",
                        color = Color(0xFF00DDF0),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.align(Alignment.End).clip(RoundedCornerShape(12.dp))
                            .clickable { summaryOpen = false }.padding(horizontal = 14.dp, vertical = 9.dp)
                    )
                }
            }
        }
    }

    if (historyOpen) {
        AlertDialog(
            onDismissRequest = { historyOpen = false },
            title = { Text("Chat history") },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (conversations.isEmpty()) {
                        Text("No saved conversations yet.", style = MaterialTheme.typography.bodyMedium)
                    }
                    conversations.forEach { conversation ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(if (conversation.id == activeConversationId) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                                .clickable {
                                    viewModel.switchConversation(conversation.id)
                                    historyOpen = false
                                }
                                .padding(start = 12.dp, end = 4.dp, top = 9.dp, bottom = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    conversation.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2
                                )
                                Text(
                                    SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(conversation.updatedAt)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(
                                onClick = {
                                    renameDraft = conversation.title
                                    renamingConversationId = conversation.id
                                    historyOpen = false
                                }
                            ) { Text("Rename") }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !sending,
                    onClick = {
                        historyOpen = false
                        viewModel.startNewConversation()
                    }
                ) { Text("New chat") }
            },
            dismissButton = { TextButton(onClick = { historyOpen = false }) { Text("Close") } }
        )
    }

    renamingConversationId?.let { conversationId ->
        AlertDialog(
            onDismissRequest = { renamingConversationId = null },
            title = { Text("Rename conversation") },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it.take(48) },
                    singleLine = true,
                    label = { Text("Conversation name") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = renameDraft.isNotBlank(),
                    onClick = {
                        viewModel.renameConversation(conversationId, renameDraft)
                        renamingConversationId = null
                    }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renamingConversationId = null }) { Text("Cancel") } }
        )
    }

    confirmation?.let { prompt ->
        AlertDialog(
            onDismissRequest = { viewModel.resolveConfirmation(false) },
            title = { Text("Review local action") },
            text = {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(prompt, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(14.dp))
                }
            },
            confirmButton = { Button(onClick = { viewModel.resolveConfirmation(true) }) { Text("Allow") } },
            dismissButton = { TextButton(onClick = { viewModel.resolveConfirmation(false) }) { Text("Not now") } }
        )
        }
    }
}


@Composable
private fun FilterPill(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        color = if (selected) Color(0xFF123C50) else Color(0xFF17263B),
        shape = RoundedCornerShape(18.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (selected) Color(0xFF00DDF0) else Color(0xFF526B8B).copy(alpha = 0.45f)
        ),
        modifier = modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick)
    ) {
        Row(
            Modifier.padding(horizontal = 7.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (selected) {
                Surface(color = Color(0xFF00F0FF), shape = CircleShape, modifier = Modifier.size(6.dp)) {}
                Spacer(Modifier.size(5.dp))
            }
            Text(
                text,
                color = if (selected) Color(0xFF7DEEFF) else Color(0xFFB8C9E3),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun DotRow(dotColor: Color, label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Surface(color = dotColor, shape = CircleShape, modifier = Modifier.size(7.dp)) {}
        Text(label, color = Color(0xFFDCE8F8), style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f).padding(start = 9.dp))
        Text(value, color = Color(0xFF9DB2CC), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun TwoColumnRow(dotColor: Color, left: String, right: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Surface(color = dotColor, shape = CircleShape, modifier = Modifier.size(6.dp)) {}
        Text(left, color = Color(0xFF9DB2CC), style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.width(92.dp).padding(start = 8.dp))
        Text(right, color = Color(0xFFDCE8F8), style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f))
    }
}

@Composable
private fun BottomItem(icon: String, label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        color = Color(0xFF17263B),
        shape = RoundedCornerShape(15.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF526B8B).copy(alpha = 0.35f)),
        modifier = modifier
    ) {
        Column(
            Modifier.padding(horizontal = 5.dp, vertical = 10.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(icon, style = MaterialTheme.typography.titleMedium)
            Text(value, color = Color(0xFF7DEEFF), style = MaterialTheme.typography.titleMedium)
            Text(label, color = Color(0xFF9DB2CC), style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

private fun decodeChatWallpaper(context: Context, uriString: String): Bitmap? {
    return runCatching {
        val uri = Uri.parse(uriString)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sampleSize = 1
        while (maxOf(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize) > 1600) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
    }.getOrNull()
}

private fun highlightImportantText(text: String, keywords: List<String>): AnnotatedString = buildAnnotatedString {
    val ranges = keywords.flatMap { keyword ->
        Regex(Regex.escape(keyword), RegexOption.IGNORE_CASE).findAll(text).map { it.range }
    }.sortedBy { it.first }
    var cursor = 0
    ranges.forEach { range ->
        if (range.first >= cursor) {
            append(text.substring(cursor, range.first))
            withStyle(SpanStyle(background = Color(0xFFFFE08A), color = Color(0xFF3D2B00))) {
                append(text.substring(range.first, range.last + 1))
            }
            cursor = range.last + 1
        }
    }
    if (cursor < text.length) append(text.substring(cursor))
}

private fun isDbSessionStartPhrase(text: String): Boolean {
    val normalized = text.lowercase().replace(Regex("\\s+"), " ").trim()
    val actionAtStart = Regex("^(?:please\\s+)?(?:check|tell\\s+me|show(?:\\s+me)?|find|list|read)\\b")
    val localDataEvent = Regex("\\b(?:notifications?|sms|texts?|text\\s+messages?|messages?|calls?|call\\s+history|call\\s+log|reminders?|alarms?)\\b")
    return actionAtStart.containsMatchIn(normalized) && localDataEvent.containsMatchIn(normalized)
}

private fun isDbSessionStopPhrase(text: String): Boolean {
    val normalized = text.lowercase().replace(Regex("\\s+"), " ").trim()
    return normalized.matches(Regex("(?:stop|end|deactivate)(?: the)? (?:db|database)(?: query)? session[.!?]*")) ||
        normalized.matches(Regex("stop (?:db|database)[.!?]*"))
}

private fun engineLocaleReady(engine: TextToSpeech?) { engine?.language = Locale.getDefault() }

private fun readChatAttachment(context: android.content.Context, uri: Uri, image: Boolean): ChatAttachment? {
    return runCatching {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: if (image) "image" else "attachment.txt"
        context.contentResolver.openInputStream(uri)?.use { input ->
            val bytes = input.readBytes()
            require(bytes.isNotEmpty() && bytes.size <= 5 * 1024 * 1024) { "Attachment must be smaller than 5 MB." }
            if (!image) {
                require(bytes.size <= 256 * 1024) { "Text files must be smaller than 256 KB." }
                ChatAttachment(name, textContent = String(bytes, Charsets.UTF_8))
            } else {
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("Unsupported image.")
                val scale = minOf(1f, 1600f / maxOf(bitmap.width, bitmap.height))
                val resized = if (scale < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true) else bitmap
                val output = ByteArrayOutputStream()
                resized.compress(Bitmap.CompressFormat.JPEG, 82, output)
                if (resized !== bitmap) resized.recycle()
                bitmap.recycle()
                ChatAttachment(name, imageDataUri = "data:image/jpeg;base64," + Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP))
            }
        }
    }.getOrNull()
}
