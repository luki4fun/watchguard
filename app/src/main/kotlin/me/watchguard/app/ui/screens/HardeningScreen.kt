package me.watchguard.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.watchguard.app.admin.DpmHardeningManager
import me.watchguard.app.prefs.WatchGuardPrefs
import me.watchguard.app.ui.components.RecoveryPinPromptDialog
import me.watchguard.app.ui.theme.StatusRed

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HardeningScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { WatchGuardPrefs(context) }
    val hardening = remember { DpmHardeningManager(context) }

    var verified by remember { mutableStateOf(false) }
    var showNukeConfirm by remember { mutableStateOf(false) }
    // Tick bumped whenever a toggle changes so the UI rereads pref state.
    var tick by remember { mutableStateOf(0) }

    if (!verified) {
        RecoveryPinPromptDialog(
            title = "Advanced Hardening",
            message = "Enter your Recovery PIN to view and modify Device Owner restrictions.",
            verify = { prefs.verifyRecoveryPin(it) },
            onVerified = { verified = true },
            onDismiss = onBack,
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Advanced Hardening") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(Modifier.height(8.dp))

            if (!hardening.isDeviceOwner) {
                Text(
                    text = "WatchGuard is not the Device Owner. Toggles save but will not take effect until provisioning is complete.",
                    style = MaterialTheme.typography.bodySmall,
                    color = StatusRed,
                )
                Spacer(Modifier.height(8.dp))
            }

            Text(
                text = "Safe boot and factory reset are controlled by the Restart Protection toggle on Home.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { hardening.applySafePreset(); tick++ },
                    modifier = Modifier.weight(1f),
                ) { Text("Safe preset") }
                OutlinedButton(
                    onClick = { hardening.clearAll(); tick++ },
                    modifier = Modifier.weight(1f),
                ) { Text("Clear all") }
            }

            Spacer(Modifier.height(8.dp))

            Button(
                onClick = { showNukeConfirm = true },
                modifier = Modifier.fillMaxWidth(),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = StatusRed,
                    contentColor = Color.White,
                ),
            ) { Text("Nuke all (dangerous)") }

            Spacer(Modifier.height(16.dp))

            DpmHardeningManager.Severity.entries.forEach { severity ->
                val rulesInGroup = DpmHardeningManager.RULES.filter { it.severity == severity }
                if (rulesInGroup.isEmpty()) return@forEach

                val header = when (severity) {
                    DpmHardeningManager.Severity.SAFE -> "Anti-theft (safe)"
                    DpmHardeningManager.Severity.FRAGILE -> "Fragile — may affect usage"
                    DpmHardeningManager.Severity.DEV_BREAKING -> "Dev-breaking — red warning"
                }
                val headerColor = when (severity) {
                    DpmHardeningManager.Severity.SAFE -> MaterialTheme.colorScheme.primary
                    DpmHardeningManager.Severity.FRAGILE -> Color(0xFFB58900)
                    DpmHardeningManager.Severity.DEV_BREAKING -> StatusRed
                }

                Text(
                    text = header,
                    style = MaterialTheme.typography.titleMedium,
                    color = headerColor,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(4.dp))
                HorizontalDivider()
                Spacer(Modifier.height(4.dp))

                rulesInGroup.forEach { rule ->
                    // Re-read state on each recomposition driven by `tick`.
                    @Suppress("UNUSED_EXPRESSION") tick
                    val checked = hardening.isEnabled(rule)
                    HardeningRow(
                        title = rule.title,
                        description = rule.description,
                        warning = rule.warning,
                        warningIsRed = severity == DpmHardeningManager.Severity.DEV_BREAKING,
                        checked = checked,
                        onCheckedChange = { enabled ->
                            hardening.setEnabled(rule, enabled)
                            tick++
                        },
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showNukeConfirm) {
        AlertDialog(
            onDismissRequest = { showNukeConfirm = false },
            title = { Text("Nuke all restrictions?") },
            text = {
                Text(
                    "This will enable EVERY hardening toggle, including ones that break " +
                            "ADB, file transfer, app install/uninstall, and force-stop. " +
                            "You will likely need to undo this before further development work."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        hardening.nukeAll()
                        tick++
                        showNukeConfirm = false
                    },
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = StatusRed,
                        contentColor = Color.White,
                    ),
                ) { Text("Nuke") }
            },
            dismissButton = {
                TextButton(onClick = { showNukeConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun HardeningRow(
    title: String,
    description: String,
    warning: String?,
    warningIsRed: Boolean,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (warning != null) {
                Text(
                    text = warning,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (warningIsRed) StatusRed else Color(0xFFB58900),
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
