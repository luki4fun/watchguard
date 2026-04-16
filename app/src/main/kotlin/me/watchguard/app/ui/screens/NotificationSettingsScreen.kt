package me.watchguard.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.watchguard.app.notify.EmailNotifier
import me.watchguard.app.notify.SmsNotifier
import me.watchguard.app.prefs.WatchGuardPrefs
import me.watchguard.app.ui.components.RecoveryPinPromptDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { WatchGuardPrefs(context) }
    val scope = rememberCoroutineScope()

    var verified by remember { mutableStateOf(false) }

    if (!verified) {
        RecoveryPinPromptDialog(
            title = "Alarm Notifications",
            message = "Enter your Recovery PIN to view and modify notification settings.",
            verify = { prefs.verifyRecoveryPin(it) },
            onVerified = { verified = true },
            onDismiss = onBack,
        )
        return
    }

    // --- SMTP state ---
    var smtpEnabled by remember { mutableStateOf(prefs.smtpEnabled) }
    var smtpHost by remember { mutableStateOf(prefs.smtpHost) }
    var smtpPort by remember { mutableStateOf(prefs.smtpPort.toString()) }
    var smtpSecurity by remember { mutableStateOf(prefs.smtpSecurity) }
    var smtpUsername by remember { mutableStateOf(prefs.smtpUsername) }
    var smtpPassword by remember { mutableStateOf(prefs.smtpPassword) }
    var smtpFrom by remember { mutableStateOf(prefs.smtpFrom) }
    var smtpTo by remember { mutableStateOf(prefs.smtpTo) }
    var smtpSecurityMenu by remember { mutableStateOf(false) }
    var smtpStatus by remember { mutableStateOf<String?>(null) }

    // --- SMS state ---
    var smsEnabled by remember { mutableStateOf(prefs.smsEnabled) }
    var smsRecipients by remember { mutableStateOf(prefs.smsRecipients) }
    var smsStatus by remember { mutableStateOf<String?>(null) }

    val smsPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        smsStatus = if (granted) "SMS permission granted" else "SMS permission denied — enable in system settings"
    }

    LaunchedEffect(smsEnabled) {
        if (smsEnabled && ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS)
            != PackageManager.PERMISSION_GRANTED) {
            smsPermLauncher.launch(Manifest.permission.SEND_SMS)
        }
    }

    // Persist on changes — simple model: every field edit writes through.
    LaunchedEffect(smtpEnabled) { prefs.smtpEnabled = smtpEnabled }
    LaunchedEffect(smsEnabled) { prefs.smsEnabled = smsEnabled }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Alarm Notifications") },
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
            Text(
                text = "Both channels are optional. If both are configured, both fire on alarm.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("SMTP (email)", style = MaterialTheme.typography.titleMedium)
                        Switch(checked = smtpEnabled, onCheckedChange = { smtpEnabled = it })
                    }
                    Spacer(Modifier.height(8.dp))

                    OutlinedTextField(
                        value = smtpHost,
                        onValueChange = { smtpHost = it; prefs.smtpHost = it },
                        label = { Text("Host (smtp.example.com)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = smtpPort,
                            onValueChange = {
                                smtpPort = it.filter { c -> c.isDigit() }
                                smtpPort.toIntOrNull()?.let { p -> prefs.smtpPort = p }
                            },
                            label = { Text("Port") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            OutlinedButton(
                                onClick = { smtpSecurityMenu = true },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("Security: $smtpSecurity") }
                            DropdownMenu(
                                expanded = smtpSecurityMenu,
                                onDismissRequest = { smtpSecurityMenu = false },
                            ) {
                                listOf("starttls", "ssl", "none").forEach { opt ->
                                    DropdownMenuItem(
                                        text = { Text(opt) },
                                        onClick = {
                                            smtpSecurity = opt
                                            prefs.smtpSecurity = opt
                                            smtpSecurityMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = smtpUsername,
                        onValueChange = { smtpUsername = it; prefs.smtpUsername = it },
                        label = { Text("Username") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = smtpPassword,
                        onValueChange = { smtpPassword = it; prefs.smtpPassword = it },
                        label = { Text("Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = smtpFrom,
                        onValueChange = { smtpFrom = it; prefs.smtpFrom = it },
                        label = { Text("From address (defaults to username)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = smtpTo,
                        onValueChange = { smtpTo = it; prefs.smtpTo = it },
                        label = { Text("To (comma-separated)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            smtpStatus = "Sending test…"
                            scope.launch {
                                val result = runCatching {
                                    withContext(Dispatchers.IO) {
                                        EmailNotifier(prefs).send(
                                            subject = "WatchGuard test",
                                            body = "This is a test email from WatchGuard.",
                                            attachment = null,
                                        )
                                    }
                                }
                                smtpStatus = result.fold(
                                    onSuccess = { "Test sent" },
                                    onFailure = {
                                        Log.e("WatchGuard:NotifyUI", "SMTP test failed", it)
                                        "Failed: ${it.message}"
                                    }
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Send test email") }
                    smtpStatus?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("SMS", style = MaterialTheme.typography.titleMedium)
                        Switch(checked = smsEnabled, onCheckedChange = { smsEnabled = it })
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Text-only. Contains reason + OpenStreetMap location link. Photo attachment only via SMTP.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = smsRecipients,
                        onValueChange = { smsRecipients = it; prefs.smsRecipients = it },
                        label = { Text("Recipients (comma-separated, +491234...)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS)
                                != PackageManager.PERMISSION_GRANTED
                            ) {
                                smsPermLauncher.launch(Manifest.permission.SEND_SMS)
                                smsStatus = "Requesting SMS permission…"
                                return@Button
                            }
                            val sent = SmsNotifier(context, prefs).send("WatchGuard test SMS")
                            smsStatus = if (sent.isEmpty()) "No recipients or permission" else "Queued to ${sent.size} number(s)"
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Send test SMS") }
                    smsStatus?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Credentials are stored in app-private storage (device-encrypted at rest). Anyone who unlocks the device can read them.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
