package com.pocketmind
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
class MainActivity:ComponentActivity(){override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);setContent{PocketMindApp()}}}
@Composable fun PocketMindApp(){MaterialTheme{var draft by remember{mutableStateOf("")};var entries by remember{mutableStateOf(listOf("PocketMind foundation is running. AI provider setup is coming next."))};Column(Modifier.fillMaxSize().padding(16.dp)){Text("PocketMind",style=MaterialTheme.typography.headlineMedium);LazyColumn(Modifier.weight(1f)){items(entries.size){Text(entries[it],Modifier.padding(vertical=8.dp))}};Row{TextField(draft,{draft=it},Modifier.weight(1f),placeholder={Text("Message")});Button(onClick={if(draft.isNotBlank()){entries=entries+"You: $draft";draft=""}}){Text("Send")}}}}}
