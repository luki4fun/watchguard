package me.watchguard.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.ContextCompat
import me.watchguard.app.prefs.WatchGuardPrefs
import me.watchguard.app.service.GuardService

/**
 * Detects SIM card removal/change while the guard is active.
 * A thief might remove the SIM to prevent tracking — treat this as a threat.
 */
class SimChangeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SIM_CARD_STATE_CHANGED) return

        val simState = intent.getIntExtra(EXTRA_SIM_STATE, TelephonyManager.SIM_STATE_UNKNOWN)
        val prefs = WatchGuardPrefs(context)

        if (!prefs.anyProtectionEnabled) return

        when (simState) {
            TelephonyManager.SIM_STATE_ABSENT -> {
                Log.w(TAG, "SIM card removed while guard is active — possible tampering")
                if (!prefs.alarmWasActive) {
                    Log.w(TAG, "Triggering alarm due to SIM removal")
                    val i = Intent(context, GuardService::class.java)
                        .setAction(GuardService.ACTION_TRIGGER_ALARM)
                        .putExtra(GuardService.EXTRA_ALARM_REASON, "SIM card removed")
                    ContextCompat.startForegroundService(context, i)
                }
            }
            TelephonyManager.SIM_STATE_NOT_READY -> {
                Log.w(TAG, "SIM card not ready — monitoring")
            }
            TelephonyManager.SIM_STATE_READY -> {
                Log.i(TAG, "SIM card ready")
            }
        }
    }

    companion object {
        private const val TAG = "WatchGuard:SIM"
        private const val ACTION_SIM_CARD_STATE_CHANGED = "android.telephony.action.SIM_CARD_STATE_CHANGED"
        private const val EXTRA_SIM_STATE = "android.telephony.extra.SIM_STATE"
    }
}
