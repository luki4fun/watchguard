package me.watchguard.app.receiver

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log
import me.watchguard.app.prefs.WatchGuardPrefs
import me.watchguard.app.service.GuardService

/**
 * Watchdog that ensures GuardService restarts if killed during an active alarm.
 * Scheduled via AlarmManager every 15s while alarm is active. Self-cancels when
 * alarmWasActive is false (alarm was dismissed normally).
 */
class WatchdogReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val prefs = WatchGuardPrefs(context)
        if (!prefs.alarmWasActive) {
            Log.i(TAG, "Alarm no longer active — watchdog stopping")
            return
        }

        // Defence-in-depth: if there are no paired devices and basic observation
        // is also off, the watchdog can never bring the service back up — every
        // restart will hit the "No watch configured" branch and stopSelf.
        // Self-cancel and clear the stale alarmWasActive flag.
        if (prefs.pairedDevices.isEmpty() && !prefs.basicObservationEnabled) {
            Log.w(TAG, "Watchdog fired but no devices and no observation — stopping watchdog and clearing alarm flag")
            prefs.alarmWasActive = false
            return
        }

        Log.w(TAG, "Watchdog fired — restarting GuardService")
        if (prefs.pairedDevices.isNotEmpty()) {
            GuardService.startGuard(context)
        } else {
            GuardService.startObservation(context)
        }

        // Reschedule next check (setExactAndAllowWhileIdle is one-shot)
        scheduleNext(context)
    }

    companion object {
        private const val TAG = "WatchGuard:Watchdog"
        const val WATCHDOG_INTERVAL_MS = 15_000L

        fun scheduleNext(context: Context, delayMs: Long = WATCHDOG_INTERVAL_MS) {
            val intent = Intent(context, WatchdogReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                context, 0, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val am = context.getSystemService(AlarmManager::class.java)
            val triggerAt = SystemClock.elapsedRealtime() + delayMs

            // Try exact-while-idle first (best for watchdog responsiveness in Doze).
            // Falls back to inexact-while-idle if the system denies the permission —
            // e.g. user revoked SCHEDULE_EXACT_ALARM via Settings, or OEM gating.
            // CRITICAL: this MUST NOT throw — scheduleNext is called from onTaskRemoved
            // and onDestroy, where an uncaught exception kills the process and triggers
            // a restart loop while alarmWasActive=true.
            val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
            } else {
                true
            }

            try {
                if (canExact) {
                    am.setExactAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi
                    )
                } else {
                    am.setAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi
                    )
                    Log.w(TAG, "Exact alarms unavailable — using inexact watchdog")
                }
            } catch (e: SecurityException) {
                Log.e(TAG, "Failed to schedule exact watchdog — falling back to inexact", e)
                runCatching {
                    am.setAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi
                    )
                }.onFailure { Log.e(TAG, "Inexact watchdog also failed", it) }
            } catch (e: Exception) {
                Log.e(TAG, "Watchdog scheduling failed", e)
            }
        }

        fun cancel(context: Context) {
            val intent = Intent(context, WatchdogReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                context, 0, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
            )
            if (pi != null) {
                val am = context.getSystemService(AlarmManager::class.java)
                am.cancel(pi)
                pi.cancel()
                Log.i(TAG, "Watchdog cancelled")
            }
        }
    }
}
