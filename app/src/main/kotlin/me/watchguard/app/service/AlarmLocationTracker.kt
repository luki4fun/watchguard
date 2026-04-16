package me.watchguard.app.service

import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Tracks device location during an active alarm.
 * Logs GPS coordinates to internal storage for later retrieval.
 */
class AlarmLocationTracker(private val context: Context) : LocationListener {

    private var locationManager: LocationManager? = null
    private var isTracking = false
    private val logFile: File by lazy {
        File(context.filesDir, "location_log.txt").also { it.parentFile?.mkdirs() }
    }

    fun start() {
        if (isTracking) return
        isTracking = true

        locationManager = context.getSystemService(LocationManager::class.java)

        try {
            // Request from GPS provider
            locationManager?.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                INTERVAL_MS,
                MIN_DISTANCE_M,
                this
            )
        } catch (e: SecurityException) {
            Log.w(TAG, "GPS permission denied", e)
        } catch (e: Exception) {
            Log.w(TAG, "GPS provider unavailable", e)
        }

        try {
            // Also request from network provider as fallback
            locationManager?.requestLocationUpdates(
                LocationManager.NETWORK_PROVIDER,
                INTERVAL_MS,
                MIN_DISTANCE_M,
                this
            )
        } catch (e: SecurityException) {
            Log.w(TAG, "Network location permission denied", e)
        } catch (e: Exception) {
            Log.w(TAG, "Network provider unavailable", e)
        }

        // Log last known location immediately
        try {
            val lastKnown = locationManager?.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: locationManager?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            if (lastKnown != null) {
                logLocation(lastKnown, "last_known")
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Cannot get last known location", e)
        }

        Log.i(TAG, "Location tracking started")
    }

    fun stop() {
        if (!isTracking) return
        isTracking = false
        try {
            locationManager?.removeUpdates(this)
        } catch (_: Exception) {}
        locationManager = null
        Log.i(TAG, "Location tracking stopped")
    }

    override fun onLocationChanged(location: Location) {
        logLocation(location, "live")
    }

    private fun logLocation(location: Location, source: String) {
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val entry = "$timestamp [$source] lat=${location.latitude} lon=${location.longitude} " +
                "acc=${location.accuracy}m alt=${location.altitude}m\n"

        try {
            logFile.appendText(entry)
            Log.i(TAG, "Location: ${location.latitude}, ${location.longitude} (${location.accuracy}m)")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write location log", e)
        }
    }

    companion object {
        private const val TAG = "WatchGuard:Location"
        private const val INTERVAL_MS = 30_000L // every 30 seconds
        private const val MIN_DISTANCE_M = 5f
    }
}
