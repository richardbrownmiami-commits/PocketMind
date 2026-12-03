package com.pocketmind

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import com.pocketmind.ui.ActivityScreen
import com.pocketmind.ui.ChatScreen
import com.pocketmind.ui.ChatViewModel
import com.pocketmind.ui.InboxScreen
import com.pocketmind.ui.PocketMindTheme
import com.pocketmind.ui.SettingsScreen
import com.pocketmind.ui.SetupScreen
import com.pocketmind.ui.PocketMindTopBar
import com.pocketmind.ui.PocketMindNavigationBar

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val keyStore = EncryptedProviderKeyStore(applicationContext)
        val hasProviderKey = runCatching { !keyStore.read("primary").isNullOrBlank() }.getOrDefault(false)
        val chatViewModel = ViewModelProvider(this)[ChatViewModel::class.java]
        setContent {
            PocketMindTheme {
                var selectedTab by rememberSaveable { mutableIntStateOf(0) }
                var showSetup by rememberSaveable { mutableStateOf(!hasProviderKey) }
                Scaffold(
                    topBar = { PocketMindTopBar(title = if (showSetup) "Set up PocketMind" else listOf("Chat", "Inbox", "Activity", "Settings")[selectedTab]) },
                    bottomBar = {
                        PocketMindNavigationBar(
                            selectedTab = selectedTab,
                            onSelect = { selectedTab = it; if (it != 3) showSetup = false }
                        )
                    }
                ) { innerPadding ->
                    androidx.compose.foundation.layout.Box(Modifier.padding(innerPadding)) {
                        if (showSetup) {
                            SetupScreen(onContinue = { showSetup = false; selectedTab = 0 })
                        } else {
                            when (selectedTab) {
                                0 -> ChatScreen(chatViewModel)
                                1 -> InboxScreen()
                                2 -> ActivityScreen()
                                else -> SettingsScreen(onOpenSetup = { showSetup = true })
                            }
                        }
                    }
                }
            }
        }
    }
}
