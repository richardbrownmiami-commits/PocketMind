package com.pocketmind.ui

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

private data class SetupPermission(val label: String, val permission: String, val tag: String)

private val setupPermissions = listOf(
    SetupPermission("SMS messages", Manifest.permission.READ_SMS, "setup_permission_sms"),
    SetupPermission("Call history", Manifest.permission.READ_CALL_LOG, "setup_permission_calls"),
    SetupPermission("Contacts", Manifest.permission.READ_CONTACTS, "setup_permission_contacts")
)

@Composable
fun SetupScreen(onContinue: () -> Unit) {
    val context = LocalContext.current
    var permissionRefresh by rememberSaveable { mutableIntStateOf(0) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissionRefresh++ }
    val permissionStates = remember(permissionRefresh) {
        setupPermissions.map { permission ->
            permission to (context.checkSelfPermission(permission.permission) == PackageManager.PERMISSION_GRANTED)
        }
    }
    val missingPermissions = permissionStates.filterNot { it.second }.map { it.first.permission }

    Box(Modifier.fillMaxSize().testTag("navigation_destination_4")) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp).testTag("setup_screen"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Welcome to PocketMind", style = MaterialTheme.typography.headlineMedium)
            Text("Connect an AI provider in Settings to start chatting. Your API key is encrypted on this device.")
            Text("Setup checklist", style = MaterialTheme.typography.titleMedium)
            Text(
                "Grant only the access you want PocketMind to use. You can change permissions later in Android Settings.",
                style = MaterialTheme.typography.bodyMedium
            )
            permissionStates.forEach { (permission, granted) ->
                Row(
                    Modifier.fillMaxWidth().testTag(permission.tag),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(permission.label)
                    Text(if (granted) "Allowed" else "Not allowed")
                }
            }
            OutlinedButton(
                onClick = { if (missingPermissions.isNotEmpty()) permissionLauncher.launch(missingPermissions.toTypedArray()) },
                enabled = missingPermissions.isNotEmpty(),
                modifier = Modifier.testTag("setup_grant_permissions")
            ) {
                Text(if (missingPermissions.isEmpty()) "Permissions complete" else "Grant selected permissions")
            }
            Text(
                "PocketMind imports a bounded recent window after you grant access. You can skip this step and continue.",
                style = MaterialTheme.typography.bodySmall
            )
            Button(onClick = onContinue, modifier = Modifier.testTag("setup_continue")) {
                Text("Continue to Chat")
            }
        }
    }
}
