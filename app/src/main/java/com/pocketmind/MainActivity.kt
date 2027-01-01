package com.pocketmind

import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.lifecycle.ViewModelProvider
import com.pocketmind.ui.ActivityScreen
import com.pocketmind.ui.AttentionScreen
import com.pocketmind.ui.AttentionViewModel
import com.pocketmind.ui.AutomationCenterScreen
import com.pocketmind.ui.AutomationCenterViewModel
import com.pocketmind.ui.ChatScreen
import com.pocketmind.ui.ChatViewModel
import com.pocketmind.ui.DocumentsScreen
import com.pocketmind.ui.InboxScreen
import com.pocketmind.ui.ManagementScreen
import com.pocketmind.ui.ManagementViewModel
import com.pocketmind.ui.HomeDashboardScreen
import com.pocketmind.ui.InboxViewModel
import com.pocketmind.ui.PocketMindTheme
import com.pocketmind.ui.AdaptiveContentFrame
import com.pocketmind.ui.PocketMindTopBar
import com.pocketmind.ui.PocketIcon
import com.pocketmind.ui.PocketIconKind
import com.pocketmind.ui.SettingsScreen
import com.pocketmind.ui.SettingsViewModel
import com.pocketmind.ui.TaskScreen
import com.pocketmind.ui.SetupScreen

class MainActivity : ComponentActivity() {
    companion object { const val EXTRA_OPEN_TASKS = "com.pocketmind.extra.OPEN_TASKS" }
    private var requestedTab by mutableIntStateOf(-1)
    private var resumeRefresh by mutableIntStateOf(0)
    private var dataObservers: DeviceDataObservers? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra(EXTRA_OPEN_TASKS, false)) requestedTab = 8
        val keyStore = EncryptedProviderKeyStore(applicationContext)
        val hasProviderKey = listOf("gemini", "groq", "openrouter", "openai", "primary")
            .any { runCatching { !keyStore.read(it).isNullOrBlank() }.getOrDefault(false) }
        val chatViewModel = ViewModelProvider(this)[ChatViewModel::class.java]
        val settingsViewModel = ViewModelProvider(this)[SettingsViewModel::class.java]
        val inboxViewModel = ViewModelProvider(this)[InboxViewModel::class.java]
        val managementViewModel = ViewModelProvider(this)[ManagementViewModel::class.java]
        val attentionViewModel = ViewModelProvider(this)[AttentionViewModel::class.java]
        val automationViewModel = ViewModelProvider(this)[AutomationCenterViewModel::class.java]
        TaskPromptScheduler.scheduleNext(applicationContext)
        DailyBriefingScheduler.scheduleNext(applicationContext)
        lifecycleScope.launch(Dispatchers.IO) {
            DataSync(applicationContext, com.pocketmind.data.PocketMindDatabase.get(applicationContext).dao()).sync("app_start")
        }
        if (getSharedPreferences("device_sync", MODE_PRIVATE).getBoolean("service_enabled", false)) {
            runCatching { ContextCompat.startForegroundService(this, android.content.Intent(this, PocketMindForegroundService::class.java).setAction(PocketMindForegroundService.ACTION_START)) }
        }
        setContent {
            PocketMindTheme {
                // Tabs 0..4 are the main destinations; setup and management use 5 and 6.
                var selectedTab by rememberSaveable { mutableIntStateOf(requestedTab.takeIf { it >= 0 } ?: if (hasProviderKey) 10 else 5) }
                var inboxInitialTab by rememberSaveable { mutableIntStateOf(0) }
                var attentionInitialCard by rememberSaveable { mutableStateOf<String?>(null) }
                val tabHistory = remember { mutableStateListOf<Int>() }
                fun navigateTo(tab: Int) {
                    if (tab == selectedTab) return
                    tabHistory.add(selectedTab)
                    selectedTab = tab
                }
                val drawerState = rememberDrawerState(DrawerValue.Closed)
                val scope = rememberCoroutineScope()
                BackHandler(enabled = drawerState.isOpen || tabHistory.isNotEmpty() || selectedTab != 10) {
                    scope.launch {
                        when {
                            drawerState.isOpen -> drawerState.close()
                            tabHistory.isNotEmpty() -> selectedTab = tabHistory.removeAt(tabHistory.lastIndex)
                            else -> selectedTab = 10
                        }
                    }
                }
                LaunchedEffect(requestedTab) {
                    if (requestedTab >= 0) {
                        navigateTo(requestedTab)
                        requestedTab = -1
                    }
                }
                val destinations = listOf("Chat", "Inbox", "Activity", "Agents", "Settings", "Setup", "Saved items", "Attention", "Tasks", "Documents", "Home")
                // Tasks remains reachable from Attention Center, but is intentionally not a drawer destination.
                val drawerDestinations = destinations.mapIndexed { index, label -> index to label }
                    .filter { (index, _) -> index != 8 }
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    drawerContent = {
                        BoxWithConstraints {
                            val textMeasurer = rememberTextMeasurer()
                            val density = LocalDensity.current
                            val labelStyle = androidx.compose.material3.MaterialTheme.typography.labelLarge
                            val widestLabel = with(density) {
                                drawerDestinations.maxOf { (_, label) ->
                                    textMeasurer.measure(AnnotatedString(label), style = labelStyle).size.width.toDp()
                                }
                            }
                            // Reserve room for the icon slot, item padding, and a small visual margin.
                            val drawerWidth = (widestLabel + 112.dp).coerceAtMost(maxWidth - 24.dp)
                            ModalDrawerSheet(
                                modifier = Modifier.width(drawerWidth)
                                    .border(1.dp, androidx.compose.ui.graphics.Color(0xFF40516A).copy(alpha = 0.65f), androidx.compose.foundation.shape.RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp)),
                                drawerContainerColor = androidx.compose.ui.graphics.Color(0xE6112036),
                                drawerShape = androidx.compose.foundation.shape.RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp)
                            ) {
                                Text("PocketMind", style = androidx.compose.material3.MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 18.dp, top = 20.dp, bottom = 14.dp))
                                androidx.compose.material3.HorizontalDivider(color = androidx.compose.ui.graphics.Color(0xFF52627A).copy(alpha = 0.45f), thickness = 0.7.dp)
                                val destinationIcons = listOf(PocketIconKind.HOME, PocketIconKind.INBOX, PocketIconKind.CLOCK, PocketIconKind.SPARKLES, PocketIconKind.SETTINGS, PocketIconKind.WAND, PocketIconKind.BOOKMARK, PocketIconKind.ATTENTION, PocketIconKind.CHECK, PocketIconKind.DOCUMENTS, PocketIconKind.HOME)
                                drawerDestinations.forEach { (index, label) ->
                                    NavigationDrawerItem(
                                        label = { Text(label, maxLines = 1, softWrap = false) },
                                        icon = { PocketIcon(destinationIcons[index], tint = if (selectedTab == index) androidx.compose.ui.graphics.Color(0xFF00F0FF) else androidx.compose.ui.graphics.Color(0xFF9EB4D0), size = 22.dp) },
                                        selected = selectedTab == index,
                                        onClick = {
                                            navigateTo(index)
                                            scope.launch { drawerState.close() }
                                        },
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
                                    )
                                    if (index != drawerDestinations.last().first) androidx.compose.material3.HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 18.dp),
                                        color = androidx.compose.ui.graphics.Color(0xFF52627A).copy(alpha = 0.28f),
                                        thickness = 0.6.dp
                                    )
                                }
                            }
                        }
                    }
                ) {
                Scaffold(
                    topBar = {
                        if (selectedTab != 0 && selectedTab != 10) PocketMindTopBar(
                            title = when (selectedTab) { 5 -> "Set up PocketMind"; 6 -> "Saved items"; else -> destinations[selectedTab] },
                            onMenuClick = { scope.launch { drawerState.open() } }
                        )
                    }
                ) { innerPadding ->
                    Box(Modifier.padding(innerPadding)) {
                        AdaptiveContentFrame {
                        when (selectedTab) {
                            0 -> ChatScreen(chatViewModel, onNavigate = { navigateTo(it) }, onOpenDrawer = { scope.launch { drawerState.open() } })
                            10 -> HomeDashboardScreen(chatViewModel, settingsViewModel, attentionViewModel, onOpenDrawer = { scope.launch { drawerState.open() } }, onOpenSettings = { navigateTo(4) }, onOpenChat = { navigateTo(0) }, onOpenAttention = { navigateTo(7) }, onOpenDeck = { navigateTo(8) }, onOpenPlanner = { navigateTo(3) })
                            1 -> InboxScreen(inboxViewModel, onFixPermissions = { navigateTo(5) }, initialSelectedTab = inboxInitialTab)
                            2 -> ActivityScreen()
                            3 -> AutomationCenterScreen(automationViewModel)
                            4 -> SettingsScreen(settingsViewModel, onOpenSetup = { navigateTo(5) }, onOpenManagement = { navigateTo(6) })
                            6 -> ManagementScreen(managementViewModel, onBack = { navigateTo(4) })
                            7 -> AttentionScreen(attentionViewModel, onOpenTasks = { navigateTo(8) }, initialExpandedCard = attentionInitialCard, onInitialCardConsumed = { attentionInitialCard = null })
                            8 -> TaskScreen(
                                attentionViewModel,
                                onOpenSource = { item ->
                                    when (item.sourceType) {
                                        com.pocketmind.data.AttentionItemEntity.SOURCE_CALL -> {
                                            attentionViewModel.loadCallNumber(item) { number ->
                                                if (!number.isNullOrBlank()) {
                                                    val dial = android.content.Intent(
                                                        android.content.Intent.ACTION_DIAL,
                                                        android.net.Uri.parse("tel:" + android.net.Uri.encode(number))
                                                    )
                                                    runCatching { startActivity(dial) }
                                                }
                                            }
                                        }
                                        com.pocketmind.data.AttentionItemEntity.SOURCE_ALARM,
                                        com.pocketmind.data.AttentionItemEntity.SOURCE_REMINDER -> { attentionInitialCard = "alarms"; navigateTo(7) }
                                        com.pocketmind.data.AttentionItemEntity.SOURCE_SMS -> {
                                            inboxInitialTab = 1
                                            navigateTo(1)
                                        }
                                        com.pocketmind.data.AttentionItemEntity.SOURCE_NOTIFICATION -> {
                                            inboxInitialTab = 0
                                            navigateTo(1)
                                        }
                                    }
                                }
                            )
                            9 -> DocumentsScreen()
                            else -> SetupScreen(onContinue = { navigateTo(10) }, refreshKey = resumeRefresh)
                        }
                        }
                    }
                }
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_TASKS, false)) requestedTab = 8
    }

    override fun onResume() {
        super.onResume()
        resumeRefresh++
        ViewModelProvider(this)[InboxViewModel::class.java].refreshStatus()
        ViewModelProvider(this)[AttentionViewModel::class.java].reconcileScheduledItems()
        dataObservers?.unregister()
        dataObservers = DeviceDataObservers(this) {
            lifecycleScope.launch(Dispatchers.IO) {
                DataSync(applicationContext, com.pocketmind.data.PocketMindDatabase.get(applicationContext).dao()).sync("activity_content_observer")
            }
        }.also { it.register() }
        lifecycleScope.launch(Dispatchers.IO) {
            DataSync(applicationContext, com.pocketmind.data.PocketMindDatabase.get(applicationContext).dao()).sync("activity_resume")
        }
    }

    override fun onPause() {
        dataObservers?.unregister()
        dataObservers = null
        super.onPause()
    }
}
