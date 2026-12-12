package com.pocketmind

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import com.pocketmind.ui.ActivityScreen
import com.pocketmind.ui.ChatScreen
import com.pocketmind.ui.ChatViewModel
import com.pocketmind.ui.InboxScreen
import com.pocketmind.ui.InboxViewModel
import com.pocketmind.ui.PocketMindNavigationBar
import com.pocketmind.ui.PocketMindTheme
import com.pocketmind.ui.PocketMindTopBar
import com.pocketmind.ui.SettingsScreen
import com.pocketmind.ui.SettingsViewModel
import com.pocketmind.ui.SetupScreen

class MainActivity : ComponentActivity() {
    private var resumeRefresh by mutableIntStateOf(0)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val keyStore = EncryptedProviderKeyStore(applicationContext)
        val hasProviderKey = listOf("gemini", "groq", "openrouter", "openai", "primary")
            .any { runCatching { !keyStore.read(it).isNullOrBlank() }.getOrDefault(false) }
        val chatViewModel = ViewModelProvider(this)[ChatViewModel::class.java]
        val settingsViewModel = ViewModelProvider(this)[SettingsViewModel::class.java]
        val inboxViewModel = ViewModelProvider(this)[InboxViewModel::class.java]
        setContent {
            PocketMindTheme {
                // Tab 4 is a saveable setup destination; normal navigation remains tabs 0..3.
                var selectedTab by rememberSaveable { mutableIntStateOf(if (hasProviderKey) 0 else 4) }
                Scaffold(
                    topBar = {
                        PocketMindTopBar(
                            title = if (selectedTab == 4) "Set up PocketMind"
                            else listOf("Chat", "Inbox", "Activity", "Settings")[selectedTab]
                        )
                    },
                    bottomBar = {
                        PocketMindNavigationBar(
                            selectedTab = selectedTab,
                            onSelect = { selectedTab = it }
                        )
                    }
                ) { innerPadding ->
                    Box(Modifier.padding(innerPadding)) {
                        when (selectedTab) {
                            0 -> ChatScreen(chatViewModel)
                            1 -> InboxScreen(inboxViewModel, onFixPermissions = { selectedTab = 4 })
                            2 -> ActivityScreen()
                            3 -> SettingsScreen(settingsViewModel, onOpenSetup = { selectedTab = 4 })
                            else -> SetupScreen(onContinue = { selectedTab = 0 }, refreshKey = resumeRefresh)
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

    }

}