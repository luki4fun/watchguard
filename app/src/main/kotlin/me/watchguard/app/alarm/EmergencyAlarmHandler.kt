package me.watchguard.app.alarm

import android.content.Context
import android.database.ContentObserver
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.Log
import me.watchguard.app.prefs.WatchGuardPrefs

/**
 * Emergency alarm handler — plays a loud alarm that resists silencing.
 *
 * Anti-silencing measures:
 * - Uses STREAM_ALARM (not affected by DND/silent mode on most devices)
 * - Continuously resets volume to maximum if someone tries to lower it
 * - Re-requests audio focus if another app takes it
 * - Holds a PARTIAL_WAKE_LOCK to survive screen off / Doze
 * - Runs continuous vibration as secondary alert
 * - Periodic health-check restarts playback if it stops unexpectedly
 */
class EmergencyAlarmHandler(
    private val context: Context,
    private val onAlarmStateChanged: ((Boolean) -> Unit)? = null,
) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var mediaPlayer: MediaPlayer? = null
    private var volumeObserver: ContentObserver? = null
    @Volatile private var isAlarmActive = false
    @Volatile private var isStartingPlayback = false
    private var lastRestartAt = 0L
    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var vibrator: Vibrator? = null
    private var flashCameraId: String? = null
    private var flashOn = false

    val isActive: Boolean get() = isAlarmActive

    /**
     * Audio focus listener.
     *
     * Important: do NOT use `setWillPauseWhenDucked(true)`. That converts every duck
     * request (soft keyboard taps, Bixby blips, system sonification) into AUDIOFOCUS_LOSS.
     * Each loss triggered a re-request which release+recreated the MediaPlayer. Two
     * MediaPlayers in flight at once → audible doubling and a leaked native handle if
     * the previous prepare() hadn't returned yet.
     *
     * Strategy now: ignore TRANSIENT and TRANSIENT_CAN_DUCK entirely (the alarm just
     * keeps playing — USAGE_ALARM is allowed to override ducking on most OEMs). Only
     * react to *full* AUDIOFOCUS_LOSS, and even then debounce to one restart per 2s.
     */
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .setOnAudioFocusChangeListener { focusChange ->
            if (!isAlarmActive) return@setOnAudioFocusChangeListener
            if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
                val now = SystemClock.uptimeMillis()
                if (now - lastRestartAt < FOCUS_RESTART_DEBOUNCE_MS) {
                    Log.d(TAG, "Audio focus LOSS — debounced (last restart ${now - lastRestartAt}ms ago)")
                    return@setOnAudioFocusChangeListener
                }
                lastRestartAt = now
                Log.w(TAG, "Audio focus LOSS — re-requesting after debounce")
                handler.postDelayed({
                    if (isAlarmActive) requestFocusAndPlay()
                }, 500)
            }
            // TRANSIENT and TRANSIENT_CAN_DUCK: ignore. Alarm keeps playing through them.
        }
        .build()

    /** Flashlight strobe — toggles torch on/off to draw visual attention. */
    private val strobeRunnable = object : Runnable {
        override fun run() {
            if (!isAlarmActive) return
            val camId = flashCameraId ?: return
            try {
                val cameraManager = context.getSystemService(CameraManager::class.java)
                flashOn = !flashOn
                cameraManager.setTorchMode(camId, flashOn)
            } catch (e: Exception) {
                Log.w(TAG, "Strobe toggle failed", e)
            }
            handler.postDelayed(this, STROBE_INTERVAL_MS)
        }
    }

    /** Periodic check that ensures audio is still playing. */
    private val healthCheckRunnable = object : Runnable {
        override fun run() {
            if (!isAlarmActive) return
            val player = mediaPlayer
            if (player == null || !player.isPlaying) {
                Log.w(TAG, "Health check: audio stopped — restarting")
                requestFocusAndPlay()
            }
            setMaxVolume()
            handler.postDelayed(this, HEALTH_CHECK_INTERVAL_MS)
        }
    }

    fun startAlarm() {
        if (isAlarmActive) return
        isAlarmActive = true
        Log.i(TAG, "ALARM ACTIVATED — watch disconnected")

        // Acquire wake lock to survive screen off / Doze
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WatchGuard::AlarmAudio").apply {
            acquire()
        }

        // Start continuous vibration
        vibrator = (context.getSystemService(Vibrator::class.java)).apply {
            vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 400), 0))
        }

        // Set volume to maximum
        setMaxVolume()

        // Register volume observer to detect and revert volume changes
        volumeObserver = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                if (isAlarmActive) {
                    val currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
                    val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                    if (currentVolume < maxVolume) {
                        Log.w(TAG, "Volume lowered — resetting to max")
                        setMaxVolume()
                    }
                }
            }
        }
        context.contentResolver.registerContentObserver(
            Settings.System.CONTENT_URI,
            true,
            volumeObserver!!
        )

        // Request audio focus and start playback
        requestFocusAndPlay()

        // Start flashlight strobe
        startStrobe()

        // Start periodic health check
        handler.postDelayed(healthCheckRunnable, HEALTH_CHECK_INTERVAL_MS)

        onAlarmStateChanged?.invoke(true)
    }

    fun stopAlarm() {
        if (!isAlarmActive) return
        isAlarmActive = false
        Log.i(TAG, "Alarm stopped")

        // CRITICAL: nuke ALL pending handler messages — not just healthCheckRunnable.
        // Focus-loss listener and OnError/OnCompletion callbacks post delayed
        // requestFocusAndPlay runnables. If any of them fired after this point they
        // could spin up a new MediaPlayer that nothing tracks, leaking audio
        // playback into a "ghost" alarm even after dismissal.
        handler.removeCallbacksAndMessages(null)

        // Drop focus first so the listener can no longer fire on this instance.
        audioManager.abandonAudioFocusRequest(focusRequest)

        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {}
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null

        volumeObserver?.let {
            context.contentResolver.unregisterContentObserver(it)
        }
        volumeObserver = null

        vibrator?.cancel()
        vibrator = null

        stopStrobe()

        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null

        isStartingPlayback = false
        lastRestartAt = 0L
        onAlarmStateChanged?.invoke(false)
    }

    /**
     * Request audio focus and (re)start playback. Reentrancy-safe — if a previous
     * call is already in flight, this is a no-op. That prevents two MediaPlayers
     * being created in parallel when focus events arrive faster than prepare()
     * returns.
     *
     * MediaPlayer creation uses an explicit local variable so a failure path can
     * release the partially-initialised instance instead of leaking the native
     * audio handle (the previous `MediaPlayer().apply { prepare() }` pattern lost
     * the reference if `prepare()` threw).
     */
    private fun requestFocusAndPlay() {
        if (!isAlarmActive) return
        if (isStartingPlayback) {
            Log.d(TAG, "requestFocusAndPlay: already starting — skipping")
            return
        }
        isStartingPlayback = true
        try {
            audioManager.requestAudioFocus(focusRequest)
            setMaxVolume()

            // Tear down the existing player FIRST so we never have two playing.
            try {
                mediaPlayer?.stop()
            } catch (_: Exception) {}
            try {
                mediaPlayer?.release()
            } catch (_: Exception) {}
            mediaPlayer = null

            mediaPlayer = createPlayer(useFallback = false)
                ?: createPlayer(useFallback = true)
            if (mediaPlayer == null) {
                Log.e(TAG, "Both primary and fallback alarm audio failed")
            }
        } finally {
            isStartingPlayback = false
        }
    }

    /**
     * Build, prepare, and start one MediaPlayer instance. Returns null on failure
     * after explicitly releasing the orphaned native handle.
     */
    private fun createPlayer(useFallback: Boolean): MediaPlayer? {
        val mp = MediaPlayer()
        try {
            val uri = if (useFallback) {
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            } else {
                WatchGuardPrefs(context).alarmToneUri?.let { Uri.parse(it) }
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            }
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.setDataSource(context, uri)
            mp.isLooping = true
            mp.setVolume(1.0f, 1.0f)
            mp.setOnErrorListener { _, what, extra ->
                Log.e(TAG, "MediaPlayer error: what=$what extra=$extra")
                // Don't post a recursive restart — health check will catch it on the
                // next 3s tick. Recursive restart was the source of MP-leak loops.
                true
            }
            mp.setOnCompletionListener {
                // isLooping=true means this should never fire normally; if it does,
                // health check restarts on the next tick.
                Log.w(TAG, "MediaPlayer completed unexpectedly")
            }
            mp.prepare()
            mp.start()
            return mp
        } catch (e: Exception) {
            Log.e(TAG, "createPlayer failed (fallback=$useFallback)", e)
            try { mp.release() } catch (_: Exception) {}
            return null
        }
    }

    private fun startStrobe() {
        try {
            val cameraManager = context.getSystemService(CameraManager::class.java)
            flashCameraId = cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            if (flashCameraId != null) {
                handler.post(strobeRunnable)
                Log.i(TAG, "Flashlight strobe started")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not start strobe", e)
        }
    }

    private fun stopStrobe() {
        handler.removeCallbacks(strobeRunnable)
        flashCameraId?.let { camId ->
            try {
                val cameraManager = context.getSystemService(CameraManager::class.java)
                cameraManager.setTorchMode(camId, false)
            } catch (_: Exception) {}
        }
        flashCameraId = null
        flashOn = false
    }

    private fun setMaxVolume() {
        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        audioManager.setStreamVolume(
            AudioManager.STREAM_ALARM,
            maxVolume,
            0 // No UI flag — don't show volume slider
        )
    }

    companion object {
        private const val TAG = "WatchGuard:Alarm"
        private const val HEALTH_CHECK_INTERVAL_MS = 3_000L
        private const val STROBE_INTERVAL_MS = 300L
        /** Minimum gap between focus-loss-triggered MediaPlayer restarts. */
        private const val FOCUS_RESTART_DEBOUNCE_MS = 2_000L
    }
}
