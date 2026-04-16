package me.watchguard.app.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.SignalCellular4Bar
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.SignalCellularAlt1Bar
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import me.watchguard.app.bluetooth.BleScanner
import me.watchguard.app.bluetooth.DiscoveredDevice
import me.watchguard.app.prefs.WatchGuardPrefs.DeviceType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScannerScreen(
    onDeviceSelected: (mac: String, name: String?, type: DeviceType) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scanner = remember { BleScanner(context) }
    val devices = remember { mutableStateListOf<DiscoveredDevice>() }
    var isScanning by remember { mutableStateOf(false) }

    fun startScan() {
        devices.clear()
        isScanning = true
        scanner.startScan(
            onResult = { device ->
                devices.add(device)
            },
            onError = {
                isScanning = false
            }
        )
    }

    DisposableEffect(Unit) {
        startScan()
        onDispose { scanner.stopScan() }
    }

    // Track scanning state from scanner
    if (!scanner.isScanning && isScanning) {
        isScanning = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Select Device") },
                navigationIcon = {
                    IconButton(onClick = {
                        scanner.stopScan()
                        onBack()
                    }) {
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
                .padding(horizontal = 16.dp),
        ) {
            // Scan button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isScanning) {
                    val transition = rememberInfiniteTransition(label = "scan")
                    val alpha by transition.animateFloat(
                        initialValue = 1f,
                        targetValue = 0.3f,
                        animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
                        label = "scanAlpha"
                    )
                    CircularProgressIndicator(
                        modifier = Modifier.alpha(alpha),
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text("Scanning...")
                } else {
                    FilledTonalButton(onClick = { startScan() }) {
                        Icon(Icons.Filled.Bluetooth, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Scan Again")
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            if (devices.isEmpty() && !isScanning) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "No devices found. Make sure your watch is nearby and discoverable.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(devices, key = { it.mac }) { device ->
                        DeviceRow(
                            device = device,
                            onAddAs = { type ->
                                scanner.stopScan()
                                onDeviceSelected(device.mac, device.name, type)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceRow(device: DiscoveredDevice, onAddAs: (DeviceType) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.Bluetooth,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = device.name ?: "Unknown Device",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = device.mac,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // Signal strength icon
                val signalIcon = when {
                    device.rssi > -50 -> Icons.Filled.SignalCellular4Bar
                    device.rssi > -70 -> Icons.Filled.SignalCellularAlt
                    else -> Icons.Filled.SignalCellularAlt1Bar
                }
                Icon(
                    imageVector = signalIcon,
                    contentDescription = "Signal: ${device.rssi} dBm",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = { onAddAs(DeviceType.WEARABLE) },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.Watch, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Wearable")
                }
                FilledTonalButton(
                    onClick = { onAddAs(DeviceType.BEACON) },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.Radar, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Beacon")
                }
            }
        }
    }
}
