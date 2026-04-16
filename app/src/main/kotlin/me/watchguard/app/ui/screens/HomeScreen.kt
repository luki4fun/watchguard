package me.watchguard.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File
import me.watchguard.app.WatchGuardApplication
import me.watchguard.app.prefs.WatchGuardPrefs
import me.watchguard.app.service.GuardService
import me.watchguard.app.service.GuardState
import me.watchguard.app.ui.components.DeviceList
import me.watchguard.app.ui.components.RecoveryPinPromptDialog
import me.watchguard.app.ui.components.StatusIndicator
import me.watchguard.app.ui.theme.StatusGreen
import me.watchguard.app.ui.theme.StatusRed

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    guardState: GuardState,
    onNavigateToScanner: () -> Unit,
    onNavigateToImportBeacon: () -> Unit,
    onNavigateToCaptures: () -> Unit,
    onNavigateToSettings: () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember { WatchGuardPrefs(context) }
    val app = context.applicationContext as WatchGuardApplication

    val pairedDevices by prefs.observePairedDevices().collectAsStateWithLifecycle(initialValue = prefs.pairedDevices)
    val basicObservationEnabled by prefs.observeBasicObservation().collectAsStateWithLifecycle(initialValue = prefs.basicObservationEnabled)
    val restartProtectionEnabled by prefs.observeRestartProtection().collectAsStateWithLifecycle(initialValue = prefs.restartProtectionEnabled)

    var showRestartProtectionPinPrompt by remember { mutableStateOf(false) }

    val isGuardRunning = guardState !is GuardState.Idle && guardState !is GuardState.Observing
    val isAlarmActive = guardState is GuardState.AlarmActive
    val isDeviceOwner = app.deviceOwnerManager.isDeviceOwner
    val hasRecoveryPin = prefs.hasRecoveryPin
    val isObservationActive = guardState is GuardState.Observing || basicObservationEnabled

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("WatchGuard") },
                actions = {
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                },
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(32.dp))

            // Status indicator
            StatusIndicator(state = guardState)

            Spacer(Modifier.height(32.dp))

            // Basic Observation toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Basic Observation",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = "SIM & password monitoring",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = isObservationActive,
                    onCheckedChange = { enabled ->
                        if (enabled && hasRecoveryPin) {
                            GuardService.startObservation(context)
                        } else if (!enabled && !isAlarmActive) {
                            GuardService.stopObservation(context)
                        }
                    },
                    enabled = hasRecoveryPin && !isAlarmActive,
                )
            }

            Spacer(Modifier.height(16.dp))

            // Restart Protection toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Restart Protection",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = "Blocks safe boot & factory reset. PIN to disable.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = restartProtectionEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled && hasRecoveryPin) {
                            prefs.restartProtectionEnabled = true
                            app.deviceOwnerManager.setRestartProtection(true)
                        } else if (!enabled && !isAlarmActive) {
                            showRestartProtectionPinPrompt = true
                        }
                    },
                    enabled = hasRecoveryPin && !isAlarmActive,
                )
            }

            Spacer(Modifier.height(16.dp))

            // Device Owner status
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Anti-Theft Protection",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = if (isDeviceOwner) "Active" else "Not provisioned",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isDeviceOwner) StatusGreen else StatusRed,
                )
            }

            Spacer(Modifier.height(16.dp))

            // Paired devices
            DeviceList(
                devices = pairedDevices,
                onAddDevice = onNavigateToScanner,
                onImportBeacon = onNavigateToImportBeacon,
                onRemoveDevice = { mac -> prefs.removePairedDevice(mac) },
                enabled = !isGuardRunning,
            )

            Spacer(Modifier.height(8.dp))

            // Thief captures
            val captureCount = remember {
                File(context.filesDir, "captures").listFiles { f ->
                    f.isFile && f.name.startsWith("thief_") && f.name.endsWith(".jpg")
                }?.size ?: 0
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Thief Captures",
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = onNavigateToCaptures) {
                    Text(if (captureCount > 0) "View ($captureCount)" else "View")
                }
            }

            Spacer(Modifier.height(16.dp))

            // Bluetooth Guard toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Bluetooth Guard",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Switch(
                    checked = isGuardRunning,
                    onCheckedChange = { enabled ->
                        if (enabled && pairedDevices.isNotEmpty() && hasRecoveryPin) {
                            GuardService.startGuard(context)
                        } else if (!enabled && !isAlarmActive) {
                            GuardService.stopGuard(context)
                        }
                    },
                    enabled = pairedDevices.isNotEmpty() && hasRecoveryPin && !isAlarmActive,
                )
            }

            if (!hasRecoveryPin) {
                Text(
                    text = "Set a recovery PIN in Settings before enabling protection",
                    style = MaterialTheme.typography.bodySmall,
                    color = StatusRed,
                )
            }
        }
    }

    if (showRestartProtectionPinPrompt) {
        RecoveryPinPromptDialog(
            title = "Disable Restart Protection",
            message = "Enter your Recovery PIN to turn off restart protection.",
            verify = { prefs.verifyRecoveryPin(it) },
            onVerified = {
                prefs.restartProtectionEnabled = false
                app.deviceOwnerManager.setRestartProtection(false)
                showRestartProtectionPinPrompt = false
            },
            onDismiss = { showRestartProtectionPinPrompt = false },
        )
    }
}
