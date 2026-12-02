package com.pocketmind
import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
class MainActivity:ComponentActivity(){
 private var confirmationContinuation:CancellableContinuation<Boolean>?=null
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
  val settings=getSharedPreferences("agent_settings",MODE_PRIVATE)
  val keyStore=EncryptedProviderKeyStore(applicationContext)
  setContent {
   val inboxItems=remember{mutableStateListOf<String>()};val toolLogItems=remember{mutableStateListOf<String>()};val chatLines=remember{mutableStateListOf<ChatLine>()}
   var history by remember{mutableStateOf(JSONArray())}
   var inboxSummary by remember{mutableStateOf("Inbox has not been loaded yet.")};var inboxLoaded by remember{mutableStateOf(false)};var logsLoaded by remember{mutableStateOf(false)}
   var providerName by remember{mutableStateOf(settings.getString("provider",ProviderKind.OPENROUTER.name)?:ProviderKind.OPENROUTER.name)}
   var model by remember{mutableStateOf(settings.getString("model","")?:"")};var apiKey by remember{mutableStateOf(runCatching{keyStore.read("primary")}.getOrNull().orEmpty())};var webSearchProvider by remember{mutableStateOf(settings.getString("web_search_provider","BRAVE")?:"BRAVE")};var webSearchKey by remember{mutableStateOf(runCatching{keyStore.read("web_search")}.getOrNull().orEmpty())}
   var message by remember{mutableStateOf("")};var sending by remember{mutableStateOf(false)};var status by remember{mutableStateOf("Configure a provider to start chatting.")};var pendingConfirmation by remember{mutableStateOf<ProviderToolCall?>(null)}
   MaterialTheme {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
     Text("PocketMind",style=MaterialTheme.typography.headlineLarge);Text("Private Android assistant · API 30+ · ARMv7 friendly")
     Text("Chat",style=MaterialTheme.typography.titleLarge)
     chatLines.forEach{line->Surface(Modifier.fillMaxWidth(),color=if(line.role=="user")MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,shape=MaterialTheme.shapes.medium){Column(Modifier.padding(10.dp)){Text(if(line.role=="user")"You" else "PocketMind",style=MaterialTheme.typography.labelMedium);Text(line.content)}}}
     OutlinedTextField(message,{if(it.length<=4000)message=it},label={Text("Message")},modifier=Modifier.fillMaxWidth(),minLines=2,maxLines=5,enabled=!sending)
     Button(onClick={
      val text=message.trim();val kind=runCatching{ProviderKind.valueOf(providerName)}.getOrNull()
      val config=kind?.let{runCatching{ProviderConfig(it,model=model.trim(),apiKey=apiKey.trim()).validated()}.getOrNull()}
      if(text.isBlank())status="Enter a message first." else if(config==null)status="Choose a valid provider, model, and API key."
      else {message="";chatLines.add(ChatLine("user",text));sending=true;status="Thinking…"
       lifecycleScope.launch { try {
        val webTools=WebToolService(apiKeyProvider={runCatching{keyStore.read("web_search")}.getOrNull()},providerProvider={settings.getString("web_search_provider","BRAVE")?:"BRAVE"})
        val runner=AgentRunner(ProviderClient(),ToolRegistry(PocketMindDatabase.get(applicationContext).dao(),webTools=webTools))
        val result=runner.runTurn(history,text,config){call->suspendCancellableCoroutine{cont->
         confirmationContinuation=cont;pendingConfirmation=call
         cont.invokeOnCancellation{if(confirmationContinuation===cont){confirmationContinuation=null;pendingConfirmation=null}}
        }}
        history=result.messages;chatLines.add(ChatLine("assistant",result.response));status="Ready"
       }catch(e:Exception){status="Request failed: ${(e.message?:"unknown error").take(180)}"}finally{sending=false} }
      }
     },enabled=!sending,modifier=Modifier.fillMaxWidth()){Text(if(sending)"Working…" else "Send")}
     Text(status,style=MaterialTheme.typography.bodySmall)
     HorizontalDivider();Text("Provider settings",style=MaterialTheme.typography.titleMedium);Text("API keys are encrypted with Android Keystore on this device.")
     OutlinedTextField(providerName,{providerName=it.uppercase().take(24)},label={Text("Provider: OPENROUTER / GEMINI / GROQ")},modifier=Modifier.fillMaxWidth())
     OutlinedTextField(model,{model=it.take(160)},label={Text("Model ID")},modifier=Modifier.fillMaxWidth())
     OutlinedTextField(apiKey,{apiKey=it.take(512)},label={Text("API key")},visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
     Text("Optional web search (Brave Search or Tavily)")
     OutlinedTextField(webSearchProvider,{webSearchProvider=it.uppercase().take(12)},label={Text("Search provider: BRAVE or TAVILY")},modifier=Modifier.fillMaxWidth())
     OutlinedTextField(webSearchKey,{webSearchKey=it.take(512)},label={Text("Brave/Tavily API key")},visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
     OutlinedButton(onClick={
      val kind=runCatching{ProviderKind.valueOf(providerName)}.getOrNull()
      val config=kind?.let{runCatching{ProviderConfig(it,model=model.trim(),apiKey=apiKey.trim()).validated()}.getOrNull()}
      if(config==null)status="Provider settings are incomplete or invalid." else runCatching{
       require(webSearchProvider in setOf("BRAVE","TAVILY")){"Search provider must be BRAVE or TAVILY"};keyStore.save("primary",apiKey.trim());if(webSearchKey.isNotBlank())keyStore.save("web_search",webSearchKey.trim()) else keyStore.delete("web_search");settings.edit().putString("provider",kind.name).putString("model",model.trim()).putString("web_search_provider",webSearchProvider).apply();status="Provider and web search settings saved securely."
      }.onFailure{status="Could not save provider settings: ${it.message}"}
     },modifier=Modifier.fillMaxWidth()){Text("Save provider settings")}
     HorizontalDivider();Text("Inbox summary",style=MaterialTheme.typography.titleMedium);Text(inboxSummary)
     OutlinedButton(onClick={lifecycleScope.launch{val dao=PocketMindDatabase.get(applicationContext).dao()
      inboxSummary="Notifications: ${dao.countNotifications()} (unread ${dao.countUnreadNotifications()}) · SMS: ${dao.countSms()} · Calls: ${dao.countCalls()}"
      inboxItems.clear();inboxItems.addAll(dao.recentNotifications(5).map{"Notification · ${it.appName}: ${CaptureSanitizer.safeText(it.title,90)}"}+dao.recentSms(5).map{"SMS · ${CaptureSanitizer.safeText(it.contactName?:it.address,60)}: ${CaptureSanitizer.safeText(it.body,120)}"}+dao.recentCalls(5).map{"Call · ${CaptureSanitizer.safeText(it.contactName?:it.number,60)} · ${it.durationSeconds}s"});inboxLoaded=true}},modifier=Modifier.fillMaxWidth()){Text("Refresh inbox")}
     if(inboxLoaded){inboxItems.forEach{Text(it,style=MaterialTheme.typography.bodySmall)};if(inboxItems.isEmpty())Text("No captured items yet.")}
     Text("Recent tool activity",style=MaterialTheme.typography.titleMedium)
     OutlinedButton(onClick={lifecycleScope.launch{val dao=PocketMindDatabase.get(applicationContext).dao();toolLogItems.clear();toolLogItems.addAll(dao.recentToolLog(10).map{"${if(it.succeeded)"✓" else "✕"} ${it.toolName} · ${PrivacyRedactor.redact(it.resultSummary).take(100)}"});logsLoaded=true}},modifier=Modifier.fillMaxWidth()){Text("Refresh tool log")}
     if(logsLoaded){toolLogItems.forEach{Text(it,style=MaterialTheme.typography.bodySmall)};if(toolLogItems.isEmpty())Text("No tool executions yet.")}
     Text("Choose which device data PocketMind may access. Permissions can be revoked in Android Settings.")
     Button(onClick={permissionLauncher.launch(arrayOf(Manifest.permission.RECEIVE_SMS,Manifest.permission.READ_SMS,Manifest.permission.READ_CALL_LOG))},modifier=Modifier.fillMaxWidth()){Text("Grant SMS and call-log permissions")}
     OutlinedButton(onClick={runCatching{startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}},modifier=Modifier.fillMaxWidth()){Text("Enable notification access")}
     OutlinedButton(onClick={importDeviceData()},modifier=Modifier.fillMaxWidth()){Text("Import recent SMS and calls")}
     Button(onClick={ContextCompat.startForegroundService(this@MainActivity,Intent(this@MainActivity,PocketMindForegroundService::class.java).setAction(PocketMindForegroundService.ACTION_START))},modifier=Modifier.fillMaxWidth()){Text("Start background service")}
     OutlinedButton(onClick={startService(Intent(this@MainActivity,PocketMindForegroundService::class.java).setAction(PocketMindForegroundService.ACTION_STOP))},modifier=Modifier.fillMaxWidth()){Text("Stop background service")}
     Spacer(Modifier.height(24.dp))
    }
    pendingConfirmation?.let{call->AlertDialog(onDismissRequest={pendingConfirmation=null;resolveConfirmation(false)},
     title={Text("Confirm local action")},text={Text("PocketMind wants to run '${call.name}' and change local data.\n\n${call.arguments.toString().take(700)}\n\nAllow this action?")},
     confirmButton={TextButton(onClick={pendingConfirmation=null;resolveConfirmation(true)}){Text("Allow")}},
     dismissButton={TextButton(onClick={pendingConfirmation=null;resolveConfirmation(false)}){Text("Deny")}})}
   }
  }
 }
 private val permissionLauncher=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){}
 private fun resolveConfirmation(approved:Boolean){val c=confirmationContinuation;confirmationContinuation=null;if(c?.isActive==true)c.resume(approved)}
 private fun importDeviceData(){lifecycleScope.launch{val dao=PocketMindDatabase.get(applicationContext).dao()
  val sms=if(checkSelfPermission(Manifest.permission.READ_SMS)==android.content.pm.PackageManager.PERMISSION_GRANTED)DeviceDataImporter.importRecentSms(this@MainActivity,dao)else 0
  val calls=if(checkSelfPermission(Manifest.permission.READ_CALL_LOG)==android.content.pm.PackageManager.PERMISSION_GRANTED)DeviceDataImporter.importRecentCalls(this@MainActivity,dao)else 0
  android.widget.Toast.makeText(this@MainActivity,"Imported $sms SMS and $calls calls",android.widget.Toast.LENGTH_LONG).show()}}
}
private data class ChatLine(val role:String,val content:String)