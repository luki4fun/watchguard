package me.watchguard.app.bluetooth

import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log

data class DiscoveredDevice(
    val name: String?,
    val mac: String,
    val rssi: Int,
)

/**
 * BLE device scanner for the device picker UI.
 *
 * TrackMe lacked this — it required manual MAC address entry.
 * This provides a proper scan-and-select experience.
 */
class BleScanner(context: Context) {

    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val scanner: BluetoothLeScanner? = bluetoothManager.adapter?.bluetoothLeScanner
    private val handler = Handler(Looper.getMainLooper())
    private var scanCallback: ScanCallback? = null
    private val seen = mutableSetOf<String>()

    var isScanning = false
        private set

    fun startScan(onResult: (DiscoveredDevice) -> Unit, onError: ((Int) -> Unit)? = null) {
        if (scanner == null) {
            Log.e(TAG, "BLE scanner not available")
            return
        }
        if (isScanning) return

        seen.clear()
        isScanning = true

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val mac = result.device.address
                if (mac in seen) return
                seen.add(mac)

                val name = try {
                    result.device.name
                } catch (e: SecurityException) {
                    null
                }

                onResult(DiscoveredDevice(name, mac, result.rssi))
            }

            override fun onScanFailed(errorCode: Int) {
                Log.e(TAG, "Scan failed: errorCode=$errorCode")
                isScanning = false
                onError?.invoke(errorCode)
            }
        }

        try {
            scanner.startScan(null, settings, scanCallback!!)
            // Auto-stop after 15 seconds
            handler.postDelayed({ stopScan() }, SCAN_TIMEOUT_MS)
            Log.i(TAG, "BLE scan started")
        } catch (e: SecurityException) {
            Log.e(TAG, "Scan permission denied: ${e.message}")
            isScanning = false
        }
    }

    fun stopScan() {
        if (!isScanning) return
        isScanning = false

        scanCallback?.let {
            try {
                scanner?.stopScan(it)
            } catch (e: SecurityException) {
                Log.e(TAG, "Stop scan permission denied: ${e.message}")
            }
        }
        scanCallback = null
        handler.removeCallbacksAndMessages(null)
        Log.i(TAG, "BLE scan stopped")
    }

    companion object {
        private const val TAG = "WatchGuard:Scanner"
        private const val SCAN_TIMEOUT_MS = 15_000L
    }
}
