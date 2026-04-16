package me.watchguard.app.bluetooth

/**
 * Common contract for per-device presence monitoring.
 *
 * Two implementations:
 * - [BluetoothTetherMonitor] — GATT-based, used for connectable wearables.
 * - [BeaconPresenceMonitor] — passive BLE scan, used for advertise-only beacons
 *   (e.g. Google Find Hub trackers like UGREEN FineTrack G).
 *
 * Both feed the same listener callbacks so GuardService can treat them uniformly.
 */
interface PresenceMonitor {
    fun start(macAddress: String)
    fun stop()
    val isActive: Boolean
    val isConnected: Boolean
}

interface PresenceListener {
    fun onConnectionStateChanged(connected: Boolean)
    fun onGracePeriodTick(remainingMs: Long)
    fun onGracePeriodExpired()
    fun onAlarmDismissed()
}
