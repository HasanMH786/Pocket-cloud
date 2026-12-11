package com.example.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.local.PocketCloudSettings
import com.example.ui.components.PocketCard
import com.example.ui.components.SectionHeader
import com.example.ui.theme.ThemeMode
import com.example.updater.UpdateInfo
import com.example.updater.UpdaterUiState
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

@Composable
fun SettingsScreen(
    settings: PocketCloudSettings,
    updaterState: UpdaterUiState,
    onUpdateTheme: (ThemeMode) -> Unit,
    onUpdatePort: (Int) -> Unit,
    onUpdateAdminPin: (String) -> Unit,
    onUpdateGuestReadOnly: (Boolean) -> Unit,
    onUpdateBiometricLock: (Boolean) -> Unit,
    onUpdateRelayUrl: (String) -> Unit,
    onUpdateManifestUrl: (String) -> Unit,
    onCheckUpdates: () -> Unit,
    onInstallUpdate: (UpdateInfo) -> Unit,
    onSignOut: () -> Unit
) {
    val user = Firebase.auth.currentUser
    var portInput by remember(settings.serverPort) { mutableStateOf(settings.serverPort.toString()) }
    var pinInput by remember(settings.adminPin) { mutableStateOf(settings.adminPin) }
    var relayInput by remember(settings.relayUrl) { mutableStateOf(settings.relayUrl) }
    var manifestInput by remember(settings.updateManifestUrl) { mutableStateOf(settings.updateManifestUrl) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Settings",
                subtitle = "Appearance, Server Security, Relay & In-App Updates"
            )
        }

        // Appearance
        item {
            PocketCard {
                Text("Appearance", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        val label = when (mode) {
                            ThemeMode.OLED_DARK -> "OLED Dark"
                            ThemeMode.PURE_LIGHT -> "Pure Light"
                            ThemeMode.SYSTEM -> "System"
                        }
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { onUpdateTheme(mode) },
                            label = { Text(label) },
                            modifier = Modifier.testTag("theme_${mode.name.lowercase()}")
                        )
                    }
                }
            }
        }

        // Security & Guest Mode
        item {
            PocketCard {
                Text("Access & Vault Security", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Guest Read-Only Mode", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Web & Guest connections can browse public folders only and cannot view locked items.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.guestReadOnlyEnabled,
                        onCheckedChange = onUpdateGuestReadOnly,
                        modifier = Modifier.testTag("guest_readonly_switch")
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Biometric Vault Prompt", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Prefer fingerprint or device credential when unlocking private folders.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.biometricLockEnabled,
                        onCheckedChange = onUpdateBiometricLock,
                        modifier = Modifier.testTag("biometric_lock_switch")
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { pinInput = it },
                        label = { Text("Admin PIN / Portal Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { onUpdateAdminPin(pinInput) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("save_admin_pin_button")
                    ) {
                        Text("Save")
                    }
                }
            }
        }

        // Server & Relay
        item {
            PocketCard {
                Text("Server & Internet Relay", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { portInput = it.filter(Char::isDigit) },
                        label = { Text("HTTP Port") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { portInput.toIntOrNull()?.let(onUpdatePort) },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Apply")
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = relayInput,
                    onValueChange = { relayInput = it },
                    label = { Text("WebSocket Relay Tunnel URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { onUpdateRelayUrl(relayInput) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Save Relay Endpoint")
                }
            }
        }

        // Built-in App Updater
        item {
            PocketCard {
                Text("App Updater (v${BuildConfig.VERSION_NAME})", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = manifestInput,
                    onValueChange = { manifestInput = it },
                    label = { Text("Release Manifest JSON URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            onUpdateManifestUrl(manifestInput)
                            onCheckUpdates()
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("check_updates_button")
                    ) {
                        Icon(Icons.Filled.SystemUpdate, null)
                        Spacer(Modifier.width(6.dp))
                        Text("Check Updates")
                    }
                }

                Spacer(Modifier.height(10.dp))
                when (updaterState) {
                    UpdaterUiState.Idle -> Unit
                    UpdaterUiState.Checking -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    is UpdaterUiState.UpToDate -> Text(
                        "You are running the latest build (${updaterState.currentVersion}).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    is UpdaterUiState.Available -> {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Update v${updaterState.info.versionName} available!", style = MaterialTheme.typography.titleSmall)
                            Text(updaterState.info.changelog, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Button(
                                onClick = { onInstallUpdate(updaterState.info) },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Filled.Download, null)
                                Spacer(Modifier.width(6.dp))
                                Text("Download & Install APK")
                            }
                        }
                    }
                    is UpdaterUiState.Downloading -> {
                        LinearProgressIndicator(progress = { updaterState.progressPct / 100f }, modifier = Modifier.fillMaxWidth())
                    }
                    is UpdaterUiState.Ready -> Text(updaterState.message, style = MaterialTheme.typography.bodySmall)
                    is UpdaterUiState.Error -> Text(updaterState.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }

        // Google Account & Sign Out
        item {
            PocketCard {
                Text("Google Cloud Identity", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    user?.displayName ?: user?.email ?: "Authenticated Host",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onSignOut,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sign_out_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Logout, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Sign Out")
                }
            }
        }
    }
}
