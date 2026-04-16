package me.watchguard.app.admin

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.UserManager
import android.util.Log

class DeviceOwnerManager(private val context: Context) {

    private val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    private val adminComponent = ComponentName(context, WatchGuardAdmin::class.java)

    val isDeviceOwner: Boolean
        get() = dpm.isDeviceOwnerApp(context.packageName)

    /** Whitelist this app for Lock Task Mode and lock down all features. */
    fun enableLockTaskMode() {
        if (!isDeviceOwner) return
        dpm.setLockTaskPackages(adminComponent, arrayOf(context.packageName))

        // Disable everything in Lock Task Mode:
        // - No status bar (no notifications, no quick settings)
        // - No home button
        // - No recents
        // - No global actions (power menu) — THIS blocks shutdown
        // - No keyguard (lock screen — we manage our own)
        // Pass 0 to disable ALL features
        dpm.setLockTaskFeatures(adminComponent, DevicePolicyManager.LOCK_TASK_FEATURE_NONE)
        Log.i(TAG, "Lock task packages set, all features disabled (power menu blocked)")
    }

    /** Store a password reset token. Call once while device is unlocked. */
    fun setResetPasswordToken(token: ByteArray): Boolean {
        if (!isDeviceOwner) return false
        val result = dpm.setResetPasswordToken(adminComponent, token)
        Log.i(TAG, "Reset password token set: $result")
        return result
    }

    /** Check if the stored token is active (user has authenticated since it was set). */
    fun isResetPasswordTokenActive(): Boolean {
        if (!isDeviceOwner) return false
        return dpm.isResetPasswordTokenActive(adminComponent)
    }

    /** Set device PIN using the stored token. */
    fun lockWithPin(pin: String, token: ByteArray): Boolean {
        if (!isDeviceOwner) return false
        return try {
            val result = dpm.resetPasswordWithToken(adminComponent, pin, token, 0)
            if (result) {
                dpm.lockNow()
                Log.i(TAG, "Device locked with PIN")
            } else {
                Log.e(TAG, "Failed to set PIN")
            }
            result
        } catch (e: SecurityException) {
            Log.w(TAG, "Escrow tokens disabled — cannot set PIN, locking device instead", e)
            dpm.lockNow()
            false
        }
    }

    /** Clear device PIN using the stored token. */
    fun clearPin(token: ByteArray): Boolean {
        if (!isDeviceOwner) return false
        return try {
            val result = dpm.resetPasswordWithToken(adminComponent, "", token, 0)
            Log.i(TAG, "PIN cleared: $result")
            result
        } catch (e: SecurityException) {
            Log.w(TAG, "Escrow tokens disabled — cannot clear PIN", e)
            false
        }
    }

    /** Lock the device immediately. */
    fun lockNow() {
        if (!isDeviceOwner) return
        dpm.lockNow()
    }

    /** Block factory reset and safe boot during alarm. */
    fun setFactoryResetProtection(enabled: Boolean) {
        if (!isDeviceOwner) return
        if (enabled) {
            dpm.addUserRestriction(adminComponent, UserManager.DISALLOW_FACTORY_RESET)
            dpm.addUserRestriction(adminComponent, UserManager.DISALLOW_SAFE_BOOT)
            Log.i(TAG, "Factory reset and safe boot blocked")
        } else {
            dpm.clearUserRestriction(adminComponent, UserManager.DISALLOW_FACTORY_RESET)
            dpm.clearUserRestriction(adminComponent, UserManager.DISALLOW_SAFE_BOOT)
            Log.i(TAG, "Factory reset and safe boot unblocked")
        }
    }

    /**
     * Persistent restart protection (survives reboot). Shares restriction keys with
     * [setFactoryResetProtection]; caller is responsible for not clearing these while
     * the persistent flag is on.
     */
    fun setRestartProtection(enabled: Boolean) {
        if (!isDeviceOwner) return
        if (enabled) {
            dpm.addUserRestriction(adminComponent, UserManager.DISALLOW_SAFE_BOOT)
            dpm.addUserRestriction(adminComponent, UserManager.DISALLOW_FACTORY_RESET)
            Log.i(TAG, "Restart protection: restrictions applied")
        } else {
            dpm.clearUserRestriction(adminComponent, UserManager.DISALLOW_SAFE_BOOT)
            dpm.clearUserRestriction(adminComponent, UserManager.DISALLOW_FACTORY_RESET)
            Log.i(TAG, "Restart protection: restrictions cleared")
        }
    }

    companion object {
        private const val TAG = "WatchGuard:DeviceOwner"
    }
}
