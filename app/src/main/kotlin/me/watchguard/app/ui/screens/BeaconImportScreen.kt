package me.watchguard.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import me.watchguard.app.bluetooth.FmdnEid
import me.watchguard.app.prefs.WatchGuardPrefs

/**
 * Manual import screen for a provisioned FMDN tracker (e.g. UGREEN FineTrack G).
 *
 * Workflow:
 *   1. User pairs the tracker via Google Find Hub on any GMS-equipped phone.
 *   2. User runs GoogleFindMyTools on a laptop, dumps the EIK from their account.
 *   3. User pastes the MAC + EIK hex into this screen.
 *   4. WatchGuard's BeaconPresenceMonitor uses the EIK to recognise the tracker's
 *      rotating FMDN advertisements via on-device EID computation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BeaconImportScreen(
    onSave: (mac: String, name: String, eikHex: String, curveName: String) -> Unit,
    onBack: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var mac by remember { mutableStateOf("") }
    var eik by remember { mutableStateOf("") }
    var curve by remember { mutableStateOf(FmdnEid.CURVE_SECP256R1) }

    val macValid = mac.matches(Regex("([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}"))
    val eikClean = eik.replace(" ", "").replace(":", "").trim()
    val eikValid = eikClean.length == 64 &&
        eikClean.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
    val canSave = macValid && eikValid && name.isNotBlank()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Import Beacon") },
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
                text = "Import a Find Hub-provisioned tracker by pasting its MAC " +
                        "address and Ephemeral Identity Key (EIK). Extract the EIK " +
                        "from your Google account using GoogleFindMyTools on a " +
                        "computer after pairing the tracker via the Find Hub app.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(16.dp))

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name") },
                placeholder = { Text("e.g. Backpack tracker") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = mac,
                onValueChange = { mac = it.uppercase() },
                label = { Text("MAC address") },
                placeholder = { Text("AA:BB:CC:DD:EE:FF") },
                singleLine = true,
                isError = mac.isNotEmpty() && !macValid,
                supportingText = {
                    if (mac.isNotEmpty() && !macValid) {
                        Text("Invalid MAC format")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = eik,
                onValueChange = { eik = it },
                label = { Text("EIK (32-byte hex)") },
                placeholder = { Text("64 hex characters") },
                isError = eik.isNotEmpty() && !eikValid,
                supportingText = {
                    Text(
                        if (eik.isEmpty()) {
                            "Paste the 64-char hex string from GoogleFindMyTools"
                        } else if (!eikValid) {
                            "Need exactly 64 hex characters (got ${eikClean.length})"
                        } else {
                            "Valid"
                        }
                    )
                },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(16.dp))

            Text(
                text = "Curve",
                style = MaterialTheme.typography.labelLarge,
            )
            CurveOption(
                label = "secp256r1 — BLE 5 (default for modern trackers)",
                selected = curve == FmdnEid.CURVE_SECP256R1,
                onClick = { curve = FmdnEid.CURVE_SECP256R1 },
            )
            CurveOption(
                label = "secp160r1 — legacy BLE 4 trackers",
                selected = curve == FmdnEid.CURVE_SECP160R1,
                onClick = { curve = FmdnEid.CURVE_SECP160R1 },
            )

            Spacer(Modifier.height(24.dp))

            Button(
                onClick = {
                    onSave(mac, name.trim(), eikClean.lowercase(), curve)
                },
                enabled = canSave,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Save Beacon")
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun CurveOption(label: String, selected: Boolean, onClick: () -> Unit) {
    androidx.compose.foundation.layout.Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}
