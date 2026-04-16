package me.watchguard.app.bluetooth

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import me.watchguard.app.alarm.EmergencyAlarmHandler

/**
 * Bluetooth tether monitor — watches for BLE disconnection from a paired device.
 *
 * Extracted from TrackMe. Adaptations:
 * - Configurable grace period (was hardcoded 30s)
 * - TetherListener callback for UI state updates + countdown
 * - 1-second countdown ticker during grace period
 *
 * If the paired device loses connection for more than [gracePeriodMs],
 * the emergency alarm triggers automatically. Runs entirely on-device.
 */
class BluetoothTetherMonitor(
    private val context: Context,
    private val alarmHandler: EmergencyAlarmHandler,
    private val gracePeriodMs: Long = 30_000L,
    private val listener: PresenceListener? = null,
) : PresenceMonitor {

    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager.adapter
    private var gatt: BluetoothGatt? = null
    private var isEnabled = false
    private var isWatchConnected = false
    private val handler = Handler(Looper.getMainLooper())
    private var gracePeriodRunnable: Runnable? = null
    private var countdownRunnable: Runnable? = null
    private var gracePeriodEndTime: Long = 0

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    Log.i(TAG, "Watch connected")
                    isWatchConnected = true
                    cancelGracePeriod()
                    // If alarm was triggered by disconnect, stop it
                    alarmHandler.stopAlarm()
                    listener?.onConnectionStateChanged(true)
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    Log.w(TAG, "Watch disconnected — starting grace period")
                    isWatchConnected = false
                    listener?.onConnectionStateChanged(false)
                    startGracePeriod()
                }
            }
        }
    }

    /**
     * Start monitoring the BLE connection to the paired device.
     * @param watchMacAddress The MAC address of the device to monitor.
     */
    override fun start(macAddress: String) {
        if (bluetoothAdapter == null) {
            Log.e(TAG, "Bluetooth not available")
            return
        }

        isEnabled = true
        val device: BluetoothDevice = bluetoothAdapter.getRemoteDevice(macAddress)

        try {
            gatt = device.connectGatt(context, true, gattCallback) // autoConnect=true
            Log.i(TAG, "Guard started for device: $macAddress")
        } catch (e: SecurityException) {
            Log.e(TAG, "Bluetooth permission denied: ${e.message}")
        }
    }

    override fun stop() {
        isEnabled = false
        cancelGracePeriod()
        try {
            gatt?.disconnect()
            gatt?.close()
        } catch (e: SecurityException) {
            Log.e(TAG, "Bluetooth permission denied during cleanup: ${e.message}")
        }
        gatt = null
        isWatchConnected = false
        Log.i(TAG, "Guard stopped")
    }

    override val isActive: Boolean get() = isEnabled
    override val isConnected: Boolean get() = isWatchConnected

    private fun startGracePeriod() {
        if (!isEnabled) return

        cancelGracePeriod()
        gracePeriodEndTime = System.currentTimeMillis() + gracePeriodMs

        // Main timer — triggers alarm after grace period
        gracePeriodRunnable = Runnable {
            if (isEnabled && !isWatchConnected) {
                Log.w(TAG, "Grace period expired — TRIGGERING ALARM")
                stopCountdown()
                alarmHandler.startAlarm()
                listener?.onGracePeriodExpired()
            }
        }
        handler.postDelayed(gracePeriodRunnable!!, gracePeriodMs)

        // Countdown ticker — updates UI every second
        startCountdown()

        Log.i(TAG, "Grace period started (${gracePeriodMs / 1000}s)")
    }

    private fun startCountdown() {
        countdownRunnable = object : Runnable {
            override fun run() {
                val remaining = gracePeriodEndTime - System.currentTimeMillis()
                if (remaining > 0 && isEnabled && !isWatchConnected) {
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
            Log.d(TAG, "Grace period cancelled")
        }
        stopCountdown()
    }

    companion object {
        private const val TAG = "WatchGuard:BLETether"
    }
}
