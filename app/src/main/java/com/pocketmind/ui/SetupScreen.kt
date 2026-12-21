package com.pocketmind.ui

import android.Manifest
import android.app.AlarmManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.pocketmind.DataSync
import com.pocketmind.PocketMindForegroundService
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SetupScreen(onContinue: () -> Unit, refreshKey: Int = 0) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by rememberSaveable { mutableIntStateOf(0) }
    var importing by remember { mutableStateOf(false) }
    var importResult by remember { mutableStateOf("") }
    var serviceEnabled by remember { mutableStateOf(context.getSharedPreferences("device_sync", 0).getBoolean("service_enabled", false)) }
    // POST_NOTIFICATIONS is a runtime permission only on Android 13+.
    // Keep it out of the request on Android 11/12 where the permission is unknown.
    val permissions = buildList {
        add(Manifest.permission.READ_SMS)
        add(Manifest.permission.RECEIVE_SMS)
        add(Manifest.permission.READ_CALL_LOG)
        add(Manifest.permission.READ_CONTACTS)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh++
        scope.launch { withContext(Dispatchers.IO) {
            DataSync(context, PocketMindDatabase.get(context).dao()).sync("setup_permission_result", force = true)
        } }
    }
    val granted = remember(refresh, refreshKey) { permissions.associateWith { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED } }
    val notificationEnabled = remember(refresh, refreshKey) {
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    }
    val power = context.getSystemService(PowerManager::class.java)
    val batteryAllowed = remember(refresh, refreshKey) { power?.isIgnoringBatteryOptimizations(context.packageName) == true }
    fun launchSettings(action: String, fallback: String = Settings.ACTION_SETTINGS) {
        try { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: Exception) { runCatching { context.startActivity(Intent(fallback).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }
    LaunchedEffect(refreshKey) { refresh++ }

    Box(Modifier.fillMaxSize().testTag("navigation_destination_4")) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("setup_screen"),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Welcome to PocketMind", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
            Text("Connect an AI provider in Settings. Grant only the device access you want PocketMind to use.", style = MaterialTheme.typography.bodyMedium)
            Text("DEVICE ACCESS", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Card(Modifier.fillMaxWidth().testTag("setup_card_sms")) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("SMS messages", style = MaterialTheme.typography.titleMedium)
                    Text("Import recent messages and receive new SMS broadcasts.")
                    Text(if (granted[Manifest.permission.READ_SMS] == true && granted[Manifest.permission.RECEIVE_SMS] == true) "Allowed" else "Not allowed",
                        modifier = Modifier.testTag("setup_permission_sms"))
                    Button(onClick = { launcher.launch(arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)) },
                        modifier = Modifier.testTag("setup_allow_sms")) { Text("Allow") }
                }
            }
            Card(Modifier.fillMaxWidth().testTag("setup_card_calls")) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Call history", style = MaterialTheme.typography.titleMedium)
                    Text("Import recent incoming, outgoing, missed and rejected calls.")
                    Text(if (granted[Manifest.permission.READ_CALL_LOG] == true) "Allowed" else "Not allowed",
                        modifier = Modifier.testTag("setup_permission_calls"))
                    Button(onClick = { launcher.launch(arrayOf(Manifest.permission.READ_CALL_LOG)) },
                        modifier = Modifier.testTag("setup_allow_calls")) { Text("Allow") }
                }
            }
            Card(Modifier.fillMaxWidth().testTag("setup_card_contacts")) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Contacts", style = MaterialTheme.typography.titleMedium)
                    Text("Resolve phone numbers to saved contact names.")
                    Text(if (granted[Manifest.permission.READ_CONTACTS] == true) "Allowed" else "Not allowed",
                        modifier = Modifier.testTag("setup_permission_contacts"))
                    Button(onClick = { launcher.launch(arrayOf(Manifest.permission.READ_CONTACTS)) },
                        modifier = Modifier.testTag("setup_allow_contacts")) { Text("Allow") }
                }
            }
            Card(Modifier.fillMaxWidth().testTag("setup_card_notification_access")) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Notification access", style = MaterialTheme.typography.titleMedium)
                    Text(if (notificationEnabled) "Enabled" else "Not enabled")
                    Text("Android only allows this from a special settings screen. Find PocketMind in the list and turn it on.")
                    Button(onClick = { launchSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) },
                        modifier = Modifier.testTag("setup_notification_settings")) { Text("Open Notification access settings") }
                }
            }
            if (Build.VERSION.SDK_INT >= 33) {
                Card(Modifier.fillMaxWidth().testTag("setup_card_post_notifications")) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("App notifications", style = MaterialTheme.typography.titleMedium)
                        Text("Allow PocketMind to show reminder, timer and background-service notifications.")
                        val notificationsAllowed = remember(refresh, refreshKey) {
                            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                        }
                        Text(if (notificationsAllowed) "Allowed" else "Not allowed",
                            modifier = Modifier.testTag("setup_permission_post_notifications"))
                        Button(onClick = { launcher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) },
                            modifier = Modifier.testTag("setup_allow_post_notifications")) { Text("Allow notifications") }
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Card(Modifier.fillMaxWidth().testTag("setup_card_exact_alarms")) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Exact reminders and alarms", style = MaterialTheme.typography.titleMedium)
                        val exactAlarmsAllowed = remember(refresh, refreshKey) {
                            context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
                        }
                        Text(if (exactAlarmsAllowed) "Allowed" else "Not allowed — reminders may be delayed",
                            modifier = Modifier.testTag("setup_permission_exact_alarms"))
                        Text("Android 12 and later require special access for exact alarm delivery.")
                        Button(onClick = {
                            launchSettings(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Settings.ACTION_SETTINGS)
                        }, modifier = Modifier.testTag("setup_exact_alarms_settings")) {
                            Text("Open exact alarm access settings")
                        }
                    }
                }
            }
            Card(Modifier.fillMaxWidth().testTag("setup_card_battery")) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Battery optimization", style = MaterialTheme.typography.titleMedium)
                    Text(if (batteryAllowed) "Allowed" else "Not allowed")
                    Text("Allow background imports and reminders to run more reliably.")
                    Button(onClick = {
                        try { context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + context.packageName))) }
                        catch (_: Exception) { launchSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) }
                    }, modifier = Modifier.testTag("setup_battery_allow")) { Text("Allow unrestricted battery") }
                }
            }
            Card(Modifier.fillMaxWidth().testTag("setup_card_service")) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Background service", style = MaterialTheme.typography.titleMedium)
                    Text("Keep a visible local background-service notification while enabled.")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(if (serviceEnabled) "Active" else "Off")
                        Switch(checked = serviceEnabled, onCheckedChange = { enabled ->
                            serviceEnabled = enabled
                            context.getSharedPreferences("device_sync", 0).edit().putBoolean("service_enabled", enabled).apply()
                            val intent = Intent(context, PocketMindForegroundService::class.java)
                                .setAction(if (enabled) PocketMindForegroundService.ACTION_START else PocketMindForegroundService.ACTION_STOP)
                            if (enabled) ContextCompat.startForegroundService(context, intent) else context.startService(intent)
                        }, modifier = Modifier.testTag("setup_service_switch"))
                    }
                }
            }
            Card(Modifier.fillMaxWidth().testTag("setup_card_unused_permissions")) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Remove permissions if app is unused", style = MaterialTheme.typography.titleMedium)
                    Text("Android may revoke permissions automatically. Open app details, choose Permissions, then turn off Remove permissions if app is unused.")
                    OutlinedButton(onClick = {
                        try { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))) }
                        catch (_: Exception) { launchSettings(Settings.ACTION_SETTINGS) }
                    }, modifier = Modifier.testTag("setup_unused_permissions")) { Text("Open app details") }
                }
            }
            Card(Modifier.fillMaxWidth().testTag("setup_card_import")) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Import now", style = MaterialTheme.typography.titleMedium)
                    Text("Read up to 300 recent SMS messages and calls into the local Inbox.")
                    Button(enabled = !importing, onClick = {
                        importing = true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                DataSync(context, PocketMindDatabase.get(context).dao()).sync("setup_import", force = true)
                            }
                            importResult = if (result.errors.isEmpty()) "Imported ${result.smsImported} SMS, ${result.callsImported} calls"
                                else "Imported ${result.smsImported} SMS, ${result.callsImported} calls. " + result.errors.joinToString("; ")
                            importing = false
                            refresh++
                        }
                    }, modifier = Modifier.testTag("setup_import_now")) { Text("Import now") }
                    if (importing) CircularProgressIndicator()
                    if (importResult.isNotBlank()) Text(importResult, modifier = Modifier.testTag("setup_import_result"))
                }
            }
            Text("Android may automatically revoke permissions when an app is unused.")
            OutlinedButton(onClick = { launcher.launch(permissions.toTypedArray()) },
                modifier = Modifier.testTag("setup_grant_permissions")) { Text("Allow selected permissions") }
            Button(onClick = onContinue, modifier = Modifier.fillMaxWidth().testTag("setup_continue")) { Text("Continue to Chat") }
        }
    }
}
