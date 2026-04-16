package me.watchguard.app.bluetooth

import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.IntentSender
import android.os.Build
import android.util.Log

/**
 * Wraps CompanionDeviceManager for associating with a BLE device.
 *
 * CDM provides:
 * - System-level device presence monitoring (battery-efficient)
 * - Background execution exemptions on API 33+
 * - Persistent association that survives app restarts
 */
class CompanionManager(private val context: Context) {

    private val cdm = context.getSystemService(Context.COMPANION_DEVICE_SERVICE) as CompanionDeviceManager

    /**
     * Start the CDM association flow. Returns an IntentSender to launch
     * the system device picker, or null on error.
     */
    fun buildAssociationRequest(callback: CompanionDeviceManager.Callback): IntentSender? {
        val filter = BluetoothLeDeviceFilter.Builder().build()

        val request = AssociationRequest.Builder()
            .addDeviceFilter(filter)
            .setSingleDevice(false)
            .build()

        try {
            cdm.associate(request, callback, null)
        } catch (e: Exception) {
            Log.e(TAG, "CDM association failed: ${e.message}")
        }

        return null
    }

    /**
     * Start observing device presence. When the device goes out of range,
     * CompanionPresenceService.onDeviceDisappeared() will be called.
     */
    fun startObservingPresence(macAddress: String) {
        try {
            // Find the association ID for this MAC
            val associations = cdm.myAssociations
            val association = associations.find { info ->
                info.deviceMacAddress?.toString()?.equals(macAddress, ignoreCase = true) == true
            }
            if (association != null) {
                cdm.startObservingDevicePresence(association.deviceMacAddress.toString())
                Log.i(TAG, "Started observing presence for $macAddress")
            } else {
                Log.w(TAG, "No CDM association found for $macAddress — skipping presence observation")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start presence observation: ${e.message}")
        }
    }

    /**
     * Stop observing and disassociate from the device.
     */
    fun disassociate(macAddress: String) {
        try {
            val associations = cdm.myAssociations
            val association = associations.find { info ->
                info.deviceMacAddress?.toString()?.equals(macAddress, ignoreCase = true) == true
            }
            if (association != null) {
                cdm.stopObservingDevicePresence(association.deviceMacAddress.toString())
                cdm.disassociate(association.id)
                Log.i(TAG, "Disassociated from $macAddress")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Disassociation failed: ${e.message}")
        }
    }

    fun hasAssociation(macAddress: String): Boolean {
        return cdm.myAssociations.any { info ->
            info.deviceMacAddress?.toString()?.equals(macAddress, ignoreCase = true) == true
        }
    }

    companion object {
        private const val TAG = "WatchGuard:CDM"
    }
}
