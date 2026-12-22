package com.pocketmind

import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import com.pocketmind.ui.ActivityScreen
import com.pocketmind.ui.AutomationCenterScreen
import com.pocketmind.ui.AutomationCenterViewModel
import com.pocketmind.ui.ChatScreen
import com.pocketmind.ui.ChatViewModel
import com.pocketmind.ui.InboxScreen
import com.pocketmind.ui.ManagementScreen
import com.pocketmind.ui.ManagementViewModel
import com.pocketmind.ui.InboxViewModel
import com.pocketmind.ui.PocketMindTheme
import com.pocketmind.ui.PocketMindTopBar
import com.pocketmind.ui.SettingsScreen
import com.pocketmind.ui.SettingsViewModel
import com.pocketmind.ui.SetupScreen

class MainActivity : ComponentActivity() {
    private var resumeRefresh by mutableIntStateOf(0)
    private var dataObservers: DeviceDataObservers? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val keyStore = EncryptedProviderKeyStore(applicationContext)
        val hasProviderKey = listOf("gemini", "groq", "openrouter", "openai", "primary")
            .any { runCatching { !keyStore.read(it).isNullOrBlank() }.getOrDefault(false) }
        val chatViewModel = ViewModelProvider(this)[ChatViewModel::class.java]
        val settingsViewModel = ViewModelProvider(this)[SettingsViewModel::class.java]
        val inboxViewModel = ViewModelProvider(this)[InboxViewModel::class.java]
        val managementViewModel = ViewModelProvider(this)[ManagementViewModel::class.java]
        val automationViewModel = ViewModelProvider(this)[AutomationCenterViewModel::class.java]
        lifecycleScope.launch(Dispatchers.IO) {
            DataSync(applicationContext, com.pocketmind.data.PocketMindDatabase.get(applicationContext).dao()).sync("app_start")
        }
        if (getSharedPreferences("device_sync", MODE_PRIVATE).getBoolean("service_enabled", false)) {
            runCatching { ContextCompat.startForegroundService(this, android.content.Intent(this, PocketMindForegroundService::class.java).setAction(PocketMindForegroundService.ACTION_START)) }
        }
        setContent {
            PocketMindTheme {
                // Tabs 0..4 are the main destinations; setup and management use 5 and 6.
                var selectedTab by rememberSaveable { mutableIntStateOf(if (hasProviderKey) 0 else 5) }
                val drawerState = rememberDrawerState(DrawerValue.Closed)
                val scope = rememberCoroutineScope()
                val destinations = listOf("Chat", "Inbox", "Activity", "Agents", "Settings", "Setup", "Saved items")
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    drawerContent = {
                        ModalDrawerSheet(modifier = Modifier.fillMaxWidth(0.88f).widthIn(max = 340.dp)) {
                            Text("PocketMind", style = androidx.compose.material3.MaterialTheme.typography.titleLarge, modifier = Modifier.padding(20.dp))
                            destinations.forEachIndexed { index, label ->
                                NavigationDrawerItem(
                                    label = { Text(label) },
                                    selected = selectedTab == index,
                                    onClick = {
                                        selectedTab = index
                                        scope.launch { drawerState.close() }
                                    },
                                    modifier = Modifier.padding(horizontal = 12.dp)
                                )
                            }
                        }
                    }
                ) {
                Scaffold(
                    topBar = {
                        if (selectedTab != 0) PocketMindTopBar(
                            title = when (selectedTab) { 5 -> "Set up PocketMind"; 6 -> "Saved items"; else -> destinations[selectedTab] },
                            onMenuClick = { scope.launch { drawerState.open() } }
                        )
                    }
                ) { innerPadding ->
                    Box(Modifier.padding(innerPadding)) {
                        when (selectedTab) {
                            0 -> ChatScreen(chatViewModel, onNavigate = { selectedTab = it }, onOpenDrawer = { scope.launch { drawerState.open() } })
                            1 -> InboxScreen(inboxViewModel, onFixPermissions = { selectedTab = 5 })
                            2 -> ActivityScreen()
                            3 -> AutomationCenterScreen(automationViewModel)
                            4 -> SettingsScreen(settingsViewModel, onOpenSetup = { selectedTab = 5 }, onOpenManagement = { selectedTab = 6 })
                            6 -> ManagementScreen(managementViewModel, onBack = { selectedTab = 4 })
                            else -> SetupScreen(onContinue = { selectedTab = 0 }, refreshKey = resumeRefresh)
                        }
                    }
                }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeRefresh++
        ViewModelProvider(this)[InboxViewModel::class.java].refreshStatus()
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
