package me.watchguard.app.service

import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.content.Intent
import android.util.Log

/**
 * System-managed service that receives CDM presence callbacks.
 *
 * When the paired device goes out of range, the system calls onDeviceDisappeared().
 * When it comes back, onDeviceAppeared() is called.
 *
 * These callbacks are more battery-efficient than raw GATT polling and survive
 * Doze mode on Android 33+.
 */
class CompanionPresenceService : CompanionDeviceService() {

    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        Log.i(TAG, "CDM: Device appeared — ${associationInfo.deviceMacAddress}")
        val intent = Intent(this, GuardService::class.java).apply {
            action = GuardService.ACTION_DEVICE_FOUND
        }
        startService(intent)
    }

    override fun onDeviceDisappeared(associationInfo: AssociationInfo) {
        Log.w(TAG, "CDM: Device disappeared — ${associationInfo.deviceMacAddress}")
        val intent = Intent(this, GuardService::class.java).apply {
            action = GuardService.ACTION_DEVICE_LOST
        }
        startService(intent)
    }

    companion object {
        private const val TAG = "WatchGuard:CDMPresence"
    }
}
