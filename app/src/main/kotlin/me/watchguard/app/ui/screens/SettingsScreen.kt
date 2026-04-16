package me.watchguard.app.ui.screens

import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.watchguard.app.alarm.EmergencyAlarmHandler
import me.watchguard.app.prefs.WatchGuardPrefs
import me.watchguard.app.service.GuardState
import me.watchguard.app.ui.components.GracePeriodPicker

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    guardState: GuardState,
    onBack: () -> Unit,
    onNavigateToNotifications: () -> Unit = {},
    onNavigateToHardening: () -> Unit = {},
) {
    val context = LocalContext.current
    val prefs = remember { WatchGuardPrefs(context) }

    val gracePeriodMs by prefs.observeGracePeriod().collectAsStateWithLifecycle(initialValue = prefs.gracePeriodMs)

    val isGuardRunning = guardState !is GuardState.Idle && guardState !is GuardState.Observing
    val isAlarmActive = guardState is GuardState.AlarmActive

    var showPinDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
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
                .padding(horizontal = 24.dp),
        ) {
            Spacer(Modifier.height(16.dp))

            // Recovery PIN
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Recovery PIN",
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(
                    onClick = { showPinDialog = true },
                    enabled = !isAlarmActive,
                ) {
                    Text(if (prefs.hasRecoveryPin) "Change" else "Set up")
                }
            }

            Spacer(Modifier.height(16.dp))

            // Alarm tone picker
            val alarmToneUriStr by prefs.observe(
                "alarm_tone_uri"
            ) { prefs.alarmToneUri }.collectAsStateWithLifecycle(initialValue = prefs.alarmToneUri)
            val currentToneUri = alarmToneUriStr?.let { Uri.parse(it) }
            val currentToneName = remember(currentToneUri) {
                if (currentToneUri != null) {
                    RingtoneManager.getRingtone(context, currentToneUri)?.getTitle(context) ?: "Custom"
                } else {
                    "Default alarm"
                }
            }
            val tonePickerLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult()
            ) { result ->
                if (result.data != null) {
                    val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
                    }
                    prefs.alarmToneUri = uri?.toString()
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Alarm Tone",
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(
                    onClick = {
                        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Select Alarm Tone")
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                            putExtra(
                                RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,
                                currentToneUri ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                            )
                        }
                        tonePickerLauncher.launch(intent)
                    },
                    enabled = !isAlarmActive,
                ) {
                    Text(currentToneName)
                }
            }

            Spacer(Modifier.height(16.dp))

            // Grace period picker
            GracePeriodPicker(
                currentMs = gracePeriodMs,
                onSelected = { prefs.gracePeriodMs = it },
                enabled = !isGuardRunning,
            )

            Spacer(Modifier.height(24.dp))

            // Test alarm button
            val testAlarm = remember { EmergencyAlarmHandler(context) }
            var testActive by remember { mutableStateOf(false) }
            DisposableEffect(testAlarm) { onDispose { testAlarm.stopAlarm() } }

            OutlinedButton(
                onClick = {
                    if (testActive) return@OutlinedButton
                    testActive = true
                    testAlarm.startAlarm()
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        testAlarm.stopAlarm()
                        testActive = false
                    }, 3000)
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !isAlarmActive && !testActive,
            ) {
                Text("Test Alarm (3s)")
            }

            Spacer(Modifier.height(24.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Alarm Notifications",
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = onNavigateToNotifications, enabled = prefs.hasRecoveryPin) {
                    Text("Configure")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Advanced Hardening",
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = onNavigateToHardening, enabled = prefs.hasRecoveryPin) {
                    Text("Open")
                }
            }
        }
    }

    if (showPinDialog) {
        RecoveryPinDialog(
            onDismiss = { showPinDialog = false },
            onConfirm = { pin ->
                prefs.setRecoveryPin(pin)
                showPinDialog = false
            }
        )
    }
}

@Composable
private fun RecoveryPinDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    val pinsMatch = pin.length >= 4 && pin == confirmPin

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Set Recovery PIN") },
        text = {
            Column {
                Text(
                    text = "This PIN lets you dismiss the alarm if your watch is unavailable. " +
                            "Keep it secret — anyone with this PIN can disable the alarm.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it },
                    label = { Text("PIN (min 4 digits)") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = { confirmPin = it },
                    label = { Text("Confirm PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    isError = confirmPin.isNotEmpty() && pin != confirmPin,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(pin) },
                enabled = pinsMatch,
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
