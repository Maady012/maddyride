package dev.tvsopen.ui.more

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.tvsopen.analytics.CloudSyncManager
import dev.tvsopen.analytics.SupabaseCloudSync
import dev.tvsopen.ui.SectionLabel
import kotlinx.coroutines.launch

/** Cloud Sync & Login section in MoreScreen: syncs all screens, rides, refills, and settings. */
internal fun LazyListScope.cloudSyncSection() {
    item { SectionLabel("Cloud Sync & Account") }
    item { CloudSyncCard() }
}

@Composable
internal fun CloudSyncCard(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cloudState by CloudSyncManager.stateFlow.collectAsState()
    val isSyncing by CloudSyncManager.isSyncingFlow.collectAsState()

    var email by remember(cloudState.email) { mutableStateOf(cloudState.email) }
    var password by remember { mutableStateOf("") }
    var supabaseUrl by remember(cloudState.supabaseUrl) { mutableStateOf(cloudState.supabaseUrl) }
    var anonKey by remember(cloudState.anonKey) { mutableStateOf(cloudState.anonKey) }
    var showConfig by remember { mutableStateOf(!cloudState.hasConfig) }
    var authBusy by remember { mutableStateOf(false) }

    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (cloudState.isSignedIn) {
                Text(
                    text = "Signed in as ${cloudState.email}",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = if (isSyncing) "Syncing all screens..." else cloudState.status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Always sync all screens", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Auto-syncs rides, refills, settings, theme & parked pin",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = cloudState.autoSyncEnabled,
                        onCheckedChange = { SupabaseCloudSync.setAutoSyncEnabled(ctx, it) },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { scope.launch { CloudSyncManager.syncNow(ctx, force = true) } },
                        enabled = !isSyncing,
                    ) {
                        Text(if (isSyncing) "Syncing..." else "Sync Now")
                    }
                    OutlinedButton(
                        onClick = { SupabaseCloudSync.signOut(ctx) },
                        enabled = !isSyncing,
                    ) {
                        Text("Sign Out")
                    }
                }
            } else {
                Text(
                    text = "Sign in to continuously sync rides, fuel logs, settings, and parked location across devices.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (cloudState.status.isNotBlank() && cloudState.status != "Not signed in") {
                    Text(
                        text = cloudState.status,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Email") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (email.isNotBlank() && password.isNotBlank()) {
                                authBusy = true
                                scope.launch {
                                    SupabaseCloudSync.saveConfig(ctx, supabaseUrl, anonKey)
                                    SupabaseCloudSync.signIn(ctx, email, password, isSignUp = false)
                                    authBusy = false
                                }
                            }
                        },
                        enabled = !authBusy && email.isNotBlank() && password.isNotBlank(),
                    ) {
                        Text(if (authBusy) "Signing in..." else "Sign In")
                    }
                    OutlinedButton(
                        onClick = {
                            if (email.isNotBlank() && password.isNotBlank()) {
                                authBusy = true
                                scope.launch {
                                    SupabaseCloudSync.saveConfig(ctx, supabaseUrl, anonKey)
                                    SupabaseCloudSync.signIn(ctx, email, password, isSignUp = true)
                                    authBusy = false
                                }
                            }
                        },
                        enabled = !authBusy && email.isNotBlank() && password.isNotBlank(),
                    ) {
                        Text("Create Account")
                    }
                }
                TextButton(onClick = { showConfig = !showConfig }) {
                    Text(if (showConfig) "Hide Supabase Config" else "Supabase Project Config")
                }
                if (showConfig) {
                    OutlinedTextField(
                        value = supabaseUrl,
                        onValueChange = { supabaseUrl = it },
                        label = { Text("Supabase URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = anonKey,
                        onValueChange = { anonKey = it },
                        label = { Text("Supabase Anon Key") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(
                        onClick = { SupabaseCloudSync.saveConfig(ctx, supabaseUrl, anonKey) },
                    ) {
                        Text("Save Config")
                    }
                }
            }
        }
    }
}
