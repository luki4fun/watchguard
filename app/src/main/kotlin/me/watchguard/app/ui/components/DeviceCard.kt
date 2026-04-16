package me.watchguard.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import me.watchguard.app.prefs.WatchGuardPrefs

@Composable
fun DeviceCard(
    deviceName: String?,
    macAddress: String?,
    onChangeDevice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Watch,
                contentDescription = "Watch",
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(12.dp))

            if (macAddress != null) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = deviceName ?: "Unknown Device",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = macAddress,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Text(
                    text = "No device paired",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            TextButton(onClick = onChangeDevice) {
                Text(if (macAddress != null) "Change" else "Pair")
            }
        }
    }
}

@Composable
fun DeviceList(
    devices: List<WatchGuardPrefs.PairedDevice>,
    onAddDevice: () -> Unit,
    onImportBeacon: () -> Unit,
    onRemoveDevice: (String) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (devices.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Watch,
                            contentDescription = "Watch",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "No devices paired",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Row(modifier = Modifier.fillMaxWidth()) {
                        TextButton(
                            onClick = onAddDevice,
                            enabled = enabled,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Scan")
                        }
                        TextButton(
                            onClick = onImportBeacon,
                            enabled = enabled,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Filled.Radar, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Import EIK")
                        }
                    }
                }
            }
        } else {
            devices.forEach { device ->
                key(device.mac) {
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val isBeacon = device.type == WatchGuardPrefs.DeviceType.BEACON
                            Icon(
                                imageVector = if (isBeacon) Icons.Filled.Radar else Icons.Filled.Watch,
                                contentDescription = if (isBeacon) "Beacon" else "Wearable",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = device.name ?: "Unknown Device",
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                Text(
                                    text = "${if (isBeacon) "Beacon" else "Wearable"} · ${device.mac}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (enabled) {
                                IconButton(onClick = { onRemoveDevice(device.mac) }) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Remove",
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Add device buttons — scanner for wearables / generic beacons,
            // import for FMDN-provisioned trackers (UGREEN FineTrack G etc.)
            Row(modifier = Modifier.fillMaxWidth()) {
                TextButton(
                    onClick = onAddDevice,
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Scan")
                }
                TextButton(
                    onClick = onImportBeacon,
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.Radar, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Import EIK")
                }
            }
        }
    }
}
