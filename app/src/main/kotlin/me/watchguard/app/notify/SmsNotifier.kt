package me.watchguard.app.notify

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.SmsManager
import android.util.Log
import androidx.core.content.ContextCompat
import me.watchguard.app.prefs.WatchGuardPrefs

/**
 * Fire-and-forget SMS sender. SMS dispatch is handled by the platform queue;
 * we rely on that for retry. Returns the list of recipients attempted.
 */
class SmsNotifier(private val context: Context, private val prefs: WatchGuardPrefs) {

    fun send(body: String): List<String> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "SEND_SMS permission not granted; skipping")
            return emptyList()
        }
        val recipients = prefs.smsRecipients
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (recipients.isEmpty()) {
            Log.w(TAG, "No SMS recipients configured")
            return emptyList()
        }

        val smsManager = context.getSystemService(SmsManager::class.java)
        if (smsManager == null) {
            Log.w(TAG, "SmsManager unavailable on this device")
            return emptyList()
        }
        for (number in recipients) {
            try {
                val parts = smsManager.divideMessage(body)
                if (parts.size == 1) {
                    smsManager.sendTextMessage(number, null, body, null, null)
                } else {
                    smsManager.sendMultipartTextMessage(number, null, parts, null, null)
                }
                Log.i(TAG, "SMS queued to $number (${parts.size} part${if (parts.size == 1) "" else "s"})")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to send SMS to $number", e)
            }
        }
        return recipients
    }

    companion object {
        private const val TAG = "WatchGuard:Sms"
    }
}
