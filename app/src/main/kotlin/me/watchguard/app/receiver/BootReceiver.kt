package me.watchguard.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import me.watchguard.app.prefs.WatchGuardPrefs
import me.watchguard.app.service.GuardService

/**
 * Auto-starts the guard service on boot if it was previously enabled.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        val prefs = WatchGuardPrefs(context)
        if (prefs.alarmWasActive) {
            // Device was force-restarted during alarm — re-trigger immediately
            Log.w(TAG, "Boot completed — alarm was active, re-triggering immediately")
            if (prefs.hasDevice) {
                GuardService.startGuard(context)
            } else {
                GuardService.startObservation(context)
            }
        } else if (prefs.guardEnabled && prefs.hasDevice) {
            Log.i(TAG, "Boot completed — restarting guard")
            GuardService.startGuard(context)
        } else if (prefs.basicObservationEnabled) {
            Log.i(TAG, "Boot completed — restarting basic observation")
            GuardService.startObservation(context)
        }
    }

    companion object {
        private const val TAG = "WatchGuard:Boot"
    }
}
