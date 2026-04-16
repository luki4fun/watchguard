package me.watchguard.app.bluetooth

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import me.watchguard.app.alarm.EmergencyAlarmHandler

/**
 * Passive BLE presence monitor for advertise-only beacons.
 *
 * Two operating modes (chosen at construction time):
 *
 * **MAC-filter mode** (legacy / generic beacons): scans for the beacon's fixed MAC.
 * Suitable for plain BLE beacons (iBeacon, Eddystone-UID, etc.) whose advertising
 * address does not rotate. Also used for unprovisioned FMDN trackers in the brief
 * window before they go to sleep.
 *
 * **FMDN-EID mode** (provisioned Find Hub trackers — UGREEN FineTrack G, etc.):
 * scans for advertisements under the Eddystone service UUID 0xFEAA. For each result,
 * extracts the FMDN service-data frame and verifies the embedded EID against the one
 * derived from our stored EIK using the current rotation bucket. Necessary because
 * provisioned FMDN trackers rotate their MAC every 1024 seconds — the only stable
 * identifier is the cryptographically-derived EID.
 *
 * Both modes feed the same staleness/grace-period state machine.
 *
 * Power: uses [ScanSettings.SCAN_MODE_LOW_POWER] with hardware-offloaded service-UUID
 * filter in FMDN mode. GuardService is already a foreground service so continuous scan
 * is permitted.
 */
class BeaconPresenceMonitor(
    private val context: Context,
    private val alarmHandler: EmergencyAlarmHandler,
    private val gracePeriodMs: Long = 30_000L,
    private val listener: PresenceListener? = null,
    /** When non-null, switch to FMDN-EID mode using this 32-byte key. */
    private val eik: ByteArray? = null,
    /** EC curve for FMDN EID derivation. Ignored in MAC-filter mode. */
    private val curveName: String = FmdnEid.CURVE_SECP256R1,
) : PresenceMonitor {

    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager.adapter
    private var scanner: BluetoothLeScanner? = null

    private val handler = Handler(Looper.getMainLooper())
    private var isEnabled = false
    private var beaconConnected = false
    private var lastSeenAt = 0L
    private var targetMac: String? = null

    private var gracePeriodRunnable: Runnable? = null
    private var countdownRunnable: Runnable? = null
    private var staleCheckRunnable: Runnable? = null
    private var gracePeriodEndTime: Long = 0

    private val isFmdnMode: Boolean get() = eik != null

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handleScanResult(result)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach { handleScanResult(it) }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.e(TAG, "Scan failed: $errorCode")
        }
    }

    private fun handleScanResult(result: ScanResult) {
        if (!isEnabled) return
        if (isFmdnMode) {
            if (matchesFmdn(result)) onBeaconSeen()
        } else {
            // MAC mode — the scan filter already constrained to our target MAC.
            onBeaconSeen()
        }
    }

    /**
     * Parse FMDN service data from a scan result and check whether the EID matches
     * one derivable from our EIK in the current rotation window.
     *
     * Service data layout (Android strips the leading 16-bit UUID):
     *   byte 0       : frame type (0x40 normal, 0x41 unwanted-tracking-protection)
     *   bytes 1..N   : EID (20 bytes for secp160r1, 32 for secp256r1)
     *   byte N+1     : hashed flags
     */
    private fun matchesFmdn(result: ScanResult): Boolean {
        val key = eik ?: return false
        val sd = result.scanRecord?.serviceData?.get(EDDYSTONE_SERVICE_UUID) ?: return false
        if (sd.isEmpty()) return false

        val frameType = sd[0].toInt() and 0xFF
        if (frameType != FRAME_TYPE_NORMAL && frameType != FRAME_TYPE_UTP) return false

        val eidLen = if (curveName == FmdnEid.CURVE_SECP160R1) 20 else 32
        if (sd.size < 1 + eidLen) return false

        val advertisedEid = sd.copyOfRange(1, 1 + eidLen)
        val nowSeconds = System.currentTimeMillis() / 1000L
        return try {
            FmdnEid.matches(key, advertisedEid, nowSeconds, curveName)
        } catch (e: Exception) {
            Log.e(TAG, "EID match failed", e)
            false
        }
    }

    override fun start(macAddress: String) {
        if (bluetoothAdapter == null) {
            Log.e(TAG, "Bluetooth not available")
            return
        }
        if (isEnabled) {
            Log.w(TAG, "Already started for $targetMac — ignoring duplicate start")
            return
        }

        isEnabled = true
        targetMac = macAddress
        beaconConnected = false
        lastSeenAt = 0L

        scanner = bluetoothAdapter.bluetoothLeScanner
        if (scanner == null) {
            Log.e(TAG, "BluetoothLeScanner not available")
            return
        }

        val filter = if (isFmdnMode) {
            // Filter by Eddystone service UUID — hardware-offloaded on most devices.
            ScanFilter.Builder()
                .setServiceUuid(EDDYSTONE_SERVICE_UUID)
                .build()
        } else {
            // Plain MAC filter for non-rotating beacons.
            ScanFilter.Builder()
                .setDeviceAddress(macAddress)
                .build()
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .build()

        try {
            scanner?.startScan(listOf(filter), settings, scanCallback)
            Log.i(TAG, "Beacon scan started (${if (isFmdnMode) "FMDN-EID" else "MAC"}) for $macAddress")
        } catch (e: SecurityException) {
            Log.e(TAG, "Bluetooth scan permission denied: ${e.message}")
            isEnabled = false
            return
        }

        // Start periodic staleness check — also handles the initial-discovery timeout.
        // First tick fires at PRESENCE_TIMEOUT_MS; if no beacon seen by then, trigger
        // Disconnected and grace period.
        startStaleCheck()
    }

    override fun stop() {
        isEnabled = false
        cancelGracePeriod()
        stopStaleCheck()
        try {
            scanner?.stopScan(scanCallback)
        } catch (e: SecurityException) {
            Log.e(TAG, "Bluetooth permission denied during scan stop: ${e.message}")
        }
        scanner = null
        beaconConnected = false
        targetMac = null
        Log.i(TAG, "Beacon monitor stopped")
    }

    override val isActive: Boolean get() = isEnabled
    override val isConnected: Boolean get() = beaconConnected

    private fun onBeaconSeen() {
        if (!isEnabled) return
        lastSeenAt = System.currentTimeMillis()
        if (!beaconConnected) {
            Log.i(TAG, "Beacon $targetMac in range")
            beaconConnected = true
            cancelGracePeriod()
            alarmHandler.stopAlarm()
            listener?.onConnectionStateChanged(true)
        }
    }

    private fun startStaleCheck() {
        stopStaleCheck()
        staleCheckRunnable = object : Runnable {
            override fun run() {
                if (!isEnabled) return
                val now = System.currentTimeMillis()
                // Never-seen (lastSeenAt == 0) also counts as stale — first tick fires
                // at PRESENCE_TIMEOUT_MS so initial discovery window is respected.
                val stale = lastSeenAt == 0L || now - lastSeenAt > PRESENCE_TIMEOUT_MS

                if (stale) {
                    if (beaconConnected) {
                        Log.w(TAG, "Beacon $targetMac stale (last seen ${(now - lastSeenAt) / 1000}s ago)")
                        beaconConnected = false
                        listener?.onConnectionStateChanged(false)
                        startGracePeriod()
                    } else if (gracePeriodRunnable == null) {
                        // Initial discovery timeout — never saw beacon since start.
                        Log.w(TAG, "Beacon $targetMac not discovered within initial window")
                        listener?.onConnectionStateChanged(false)
                        startGracePeriod()
                    }
                }

                if (isEnabled) {
                    handler.postDelayed(this, STALE_CHECK_INTERVAL_MS)
                }
            }
        }
        handler.postDelayed(staleCheckRunnable!!, PRESENCE_TIMEOUT_MS)
    }

    private fun stopStaleCheck() {
        staleCheckRunnable?.let {
            handler.removeCallbacks(it)
            staleCheckRunnable = null
        }
    }

    private fun startGracePeriod() {
        if (!isEnabled) return
        if (gracePeriodRunnable != null) return // already running

        gracePeriodEndTime = System.currentTimeMillis() + gracePeriodMs

        gracePeriodRunnable = Runnable {
            if (isEnabled && !beaconConnected) {
                Log.w(TAG, "Beacon grace period expired — TRIGGERING ALARM")
                stopCountdown()
                alarmHandler.startAlarm()
                listener?.onGracePeriodExpired()
            }
        }
        handler.postDelayed(gracePeriodRunnable!!, gracePeriodMs)

        startCountdown()
        Log.i(TAG, "Beacon grace period started (${gracePeriodMs / 1000}s)")
    }

    private fun startCountdown() {
        countdownRunnable = object : Runnable {
            override fun run() {
                val remaining = gracePeriodEndTime - System.currentTimeMillis()
                if (remaining > 0 && isEnabled && !beaconConnected) {
                    listener?.onGracePeriodTick(remaining)
                    handler.postDelayed(this, 1000)
                }
            }
        }
        handler.post(countdownRunnable!!)
    }

    private fun stopCountdown() {
        countdownRunnable?.let {
            handler.removeCallbacks(it)
            countdownRunnable = null
        }
    }

    private fun cancelGracePeriod() {
        gracePeriodRunnable?.let {
            handler.removeCallbacks(it)
            gracePeriodRunnable = null
            Log.d(TAG, "Beacon grace period cancelled")
        }
        stopCountdown()
    }

    companion object {
        private const val TAG = "WatchGuard:BeaconMon"

        /** Time without a scan result before we consider the beacon out of range. */
        private const val PRESENCE_TIMEOUT_MS = 15_000L

        /** How often the staleness check runs after the initial window. */
        private const val STALE_CHECK_INTERVAL_MS = 3_000L

        /**
         * Eddystone / FMDN BLE service UUID (0xFEAA expanded to 128-bit form using
         * the Bluetooth SIG base UUID).
         */
        private val EDDYSTONE_SERVICE_UUID =
            ParcelUuid.fromString("0000feaa-0000-1000-8000-00805f9b34fb")

        private const val FRAME_TYPE_NORMAL = 0x40
        private const val FRAME_TYPE_UTP = 0x41
    }
}
