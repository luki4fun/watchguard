package me.watchguard.app.notify

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.watchguard.app.prefs.WatchGuardPrefs
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Fires SMTP + SMS notifications when the alarm starts.
 *
 * Lifecycle: [onAlarmTriggered] starts a self-contained scope. [cancel] tears it
 * down when the alarm is dismissed. Retries while offline via ConnectivityManager
 * callback; the retry loop ends when the alarm is dismissed.
 */
class AlarmNotifier(private val context: Context) {

    private val prefs = WatchGuardPrefs(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var connectivityCallback: ConnectivityManager.NetworkCallback? = null

    fun onAlarmTriggered(reason: String, deviceName: String?) {
        cancel()
        job = scope.launch {
            // Give photo + GPS a moment to materialize before sending.
            val photo = waitForLatestPhoto(timeoutMs = 10_000)
            val location = resolveBestLocation(waitMs = 15_000)
            val gpsLine = formatLocation(location)

            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date())
            val displayName = deviceName?.takeIf { it.isNotBlank() } ?: "WatchGuard device"

            val subject = "WatchGuard alarm: $displayName"
            val body = buildString {
                append("WatchGuard alarm triggered.\n")
                append("Device: ").append(displayName).append('\n')
                append("Reason: ").append(reason).append('\n')
                append("Time: ").append(timestamp).append('\n')
                append("Location: ").append(gpsLine).append('\n')
            }
            val smsBody = buildString {
                append("WatchGuard: ").append(displayName).append(" alarm. ")
                append(reason).append(". ")
                append(gpsLine)
            }.take(320)

            val tasks = mutableListOf<kotlinx.coroutines.Deferred<Unit>>()
            if (prefs.smtpEnabled) {
                tasks += async { sendEmailWithRetry(subject, body, photo) }
            }
            if (prefs.smsEnabled) {
                tasks += async { sendSms(smsBody) }
            }
            tasks.awaitAll()
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        unregisterConnectivity()
    }

    private suspend fun sendEmailWithRetry(subject: String, body: String, photo: File?) {
        if (prefs.smtpHost.isBlank() || prefs.smtpTo.isBlank()) {
            Log.w(TAG, "SMTP host/recipient empty — skipping email")
            return
        }
        val emailNotifier = EmailNotifier(prefs)
        var attempt = 0
        // Use the coroutine's own active flag — `job` may be unset on this
        // thread when the launch block first dispatches.
        while (currentCoroutineContext().isActive) {
            try {
                emailNotifier.send(subject, body, photo)
                Log.i(TAG, "Email sent (attempt ${attempt + 1})")
                return
            } catch (e: Exception) {
                attempt++
                Log.w(TAG, "Email attempt $attempt failed: ${e.message}")
                // Wait for connectivity or exponential backoff, whichever trips first.
                val backoffMs = (1000L * (1L shl attempt.coerceAtMost(6))).coerceAtMost(60_000L)
                awaitConnectivityOrDelay(backoffMs)
            }
        }
    }

    private fun sendSms(body: String) {
        SmsNotifier(context, prefs).send(body)
    }

    private suspend fun awaitConnectivityOrDelay(maxDelayMs: Long) {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: run {
            delay(maxDelayMs); return
        }
        // Fast-path: already online.
        val active = cm.activeNetwork?.let(cm::getNetworkCapabilities)
        if (active != null && active.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            delay(2000)
            return
        }
        // Register one-shot callback + bounded delay.
        var completed = false
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { completed = true }
        }
        try {
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(req, cb)
            connectivityCallback = cb
            val deadline = System.currentTimeMillis() + maxDelayMs
            while (!completed && System.currentTimeMillis() < deadline && scope.isActive) {
                delay(500)
            }
        } finally {
            try { cm.unregisterNetworkCallback(cb) } catch (_: Exception) {}
            connectivityCallback = null
        }
    }

    private fun unregisterConnectivity() {
        val cb = connectivityCallback ?: return
        try {
            context.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb)
        } catch (_: Exception) {}
        connectivityCallback = null
    }

    private suspend fun waitForLatestPhoto(timeoutMs: Long): File? = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "captures")
        val deadline = System.currentTimeMillis() + timeoutMs
        val cutoff = System.currentTimeMillis() - 5 * 60_000L // only fresh captures
        while (System.currentTimeMillis() < deadline) {
            val latest = dir.listFiles { f ->
                f.isFile && f.name.startsWith("thief_") && f.name.endsWith(".jpg") && f.lastModified() >= cutoff
            }?.maxByOrNull { it.lastModified() }
            if (latest != null) return@withContext latest
            delay(500)
        }
        null
    }

    private suspend fun resolveBestLocation(waitMs: Long): Location? = withContext(Dispatchers.IO) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) return@withContext null
        val lm = context.getSystemService(LocationManager::class.java) ?: return@withContext null
        val deadline = System.currentTimeMillis() + waitMs
        while (System.currentTimeMillis() < deadline) {
            val loc = try {
                lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            } catch (_: SecurityException) {
                null
            }
            if (loc != null) return@withContext loc
            delay(1000)
        }
        null
    }

    private fun formatLocation(loc: Location?): String {
        if (loc == null) return "unavailable"
        val lat = "%.6f".format(Locale.US, loc.latitude)
        val lon = "%.6f".format(Locale.US, loc.longitude)
        val acc = if (loc.hasAccuracy()) " (±${loc.accuracy.toInt()}m)" else ""
        val link = "https://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=17/$lat/$lon"
        return "$lat, $lon$acc — $link"
    }

    companion object {
        private const val TAG = "WatchGuard:Notify"
    }
}
