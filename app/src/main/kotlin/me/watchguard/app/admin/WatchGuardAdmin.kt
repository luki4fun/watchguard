package me.watchguard.app.admin

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import me.watchguard.app.prefs.WatchGuardPrefs
import me.watchguard.app.service.GuardService

class WatchGuardAdmin : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        Log.i(TAG, "Device admin enabled")
    }

    override fun onDisabled(context: Context, intent: Intent) {
        Log.w(TAG, "Device admin disabled — anti-theft protection lost")
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        Log.w(TAG, "Device admin disable requested — possible tampering")
        return "Disabling WatchGuard will remove anti-theft protection. " +
                "The device will no longer be protected against theft."
    }

    override fun onPasswordFailed(context: Context, intent: Intent, userHandle: android.os.UserHandle) {
        val prefs = WatchGuardPrefs(context)
        val attempts = prefs.failedPasswordAttempts + 1
        prefs.failedPasswordAttempts = attempts
        Log.w(TAG, "Password attempt failed (#$attempts) — possible tampering")

        // After too many failed attempts, ensure alarm is active
        if (attempts >= MAX_FAILED_ATTEMPTS && prefs.anyProtectionEnabled) {
            Log.w(TAG, "Too many failed password attempts — ensuring alarm is active")
            val i = Intent(context, GuardService::class.java)
                .setAction(GuardService.ACTION_TRIGGER_ALARM)
                .putExtra(GuardService.EXTRA_ALARM_REASON, "repeated failed password attempts")
            ContextCompat.startForegroundService(context, i)
        }
    }

    override fun onPasswordSucceeded(context: Context, intent: Intent, userHandle: android.os.UserHandle) {
        Log.i(TAG, "Password entered successfully")
        WatchGuardPrefs(context).failedPasswordAttempts = 0
    }

    companion object {
        private const val TAG = "WatchGuard:Admin"
        private const val MAX_FAILED_ATTEMPTS = 5
    }
}
