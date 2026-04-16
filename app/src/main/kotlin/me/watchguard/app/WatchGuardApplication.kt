package me.watchguard.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.util.Log
import me.watchguard.app.admin.DeviceOwnerManager
import me.watchguard.app.prefs.WatchGuardPrefs

class WatchGuardApplication : Application() {

    lateinit var deviceOwnerManager: DeviceOwnerManager
        private set

    companion object {
        const val CHANNEL_SERVICE = "watchguard_service"
        const val CHANNEL_ALARM = "watchguard_alarm_v2"
        private const val CHANNEL_ALARM_LEGACY = "watchguard_alarm"
        private const val TAG = "WatchGuard:App"
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        deviceOwnerManager = DeviceOwnerManager(this)
        initDeviceOwner()
    }

    private fun initDeviceOwner() {
        if (!deviceOwnerManager.isDeviceOwner) {
            Log.w(TAG, "App is NOT Device Owner — Lock Task Mode and PIN lock unavailable")
            return
        }
        Log.i(TAG, "App is Device Owner — initializing")

        // Whitelist this app for Lock Task Mode
        deviceOwnerManager.enableLockTaskMode()

        // Ensure password reset token is set
        // GrapheneOS disables escrow tokens — handle gracefully
        try {
            val prefs = WatchGuardPrefs(this)
            val token = prefs.getOrCreatePasswordToken()
            deviceOwnerManager.setResetPasswordToken(token)

            if (deviceOwnerManager.isResetPasswordTokenActive()) {
                Log.i(TAG, "Password reset token is active")
            } else {
                Log.w(TAG, "Password reset token not yet active — user must unlock device once")
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Escrow tokens disabled (GrapheneOS) — PIN lock unavailable, Lock Task Mode still works", e)
        }
    }

    private fun createNotificationChannels() {
        val serviceChannel = NotificationChannel(
            CHANNEL_SERVICE,
            "Guard Service",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Persistent notification while guarding your device"
            setShowBadge(false)
        }

        val alarmChannel = NotificationChannel(
            CHANNEL_ALARM,
            "Disconnect Alarm",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Alert when your watched device disconnects"
            setSound(null, null) // Audio handled by MediaPlayer on STREAM_ALARM
            enableVibration(false) // Vibration handled by EmergencyAlarmHandler
        }

        val manager = getSystemService(NotificationManager::class.java)
        // Delete legacy channel whose sound/vibration settings are baked in
        manager.deleteNotificationChannel(CHANNEL_ALARM_LEGACY)
        manager.createNotificationChannel(serviceChannel)
        manager.createNotificationChannel(alarmChannel)
    }
}
