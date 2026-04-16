package me.watchguard.app.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import me.watchguard.app.MainActivity
import me.watchguard.app.WatchGuardApplication
import me.watchguard.app.admin.DeviceOwnerManager
import me.watchguard.app.alarm.AlarmActivity
import me.watchguard.app.alarm.EmergencyAlarmHandler
import me.watchguard.app.alarm.ThiefCameraCapture
import me.watchguard.app.bluetooth.BeaconPresenceMonitor
import me.watchguard.app.bluetooth.BluetoothTetherMonitor
import me.watchguard.app.bluetooth.FmdnEid
import me.watchguard.app.bluetooth.PresenceListener
import me.watchguard.app.bluetooth.PresenceMonitor
import me.watchguard.app.notify.AlarmNotifier
import me.watchguard.app.prefs.WatchGuardPrefs
import me.watchguard.app.receiver.WatchdogReceiver
import java.security.SecureRandom

/**
 * Foreground service that monitors BLE connection and triggers alarm on disconnect.
 *
 * When alarm triggers:
 * 1. Sets a random device PIN via Device Owner APIs
 * 2. Launches AlarmActivity in Lock Task Mode (blocks shutdown, navigation)
 * 3. Persists alarm state for boot recovery
 *
 * Alarm can only be dismissed by: watch reconnection or recovery PIN.
 */
class GuardService : Service() {

    private val tetherMonitors = mutableMapOf<String, PresenceMonitor>()
    private val connectedDevices = mutableSetOf<String>()
    private var alarmHandler: EmergencyAlarmHandler? = null
    private var cameraCapture: ThiefCameraCapture? = null
    private var locationTracker: AlarmLocationTracker? = null
    private var simMonitorHandler: Handler? = null
    private var lastSimState: Int = TelephonyManager.SIM_STATE_UNKNOWN
    private lateinit var prefs: WatchGuardPrefs
    private lateinit var deviceOwnerManager: DeviceOwnerManager
    private lateinit var alarmNotifier: AlarmNotifier
    private var pendingAlarmReason: String = "watch disconnected"

    private val _state = MutableStateFlow<GuardState>(GuardState.Idle)
    val state: StateFlow<GuardState> = _state.asStateFlow()

    inner class GuardBinder : Binder() {
        val service: GuardService get() = this@GuardService
    }

    private val binder = GuardBinder()

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        prefs = WatchGuardPrefs(this)
        deviceOwnerManager = (application as WatchGuardApplication).deviceOwnerManager
        alarmNotifier = AlarmNotifier(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_GUARD -> startGuard()
            ACTION_STOP_GUARD -> stopGuard()
            ACTION_START_OBSERVATION -> startObservation()
            ACTION_STOP_OBSERVATION -> stopObservation()
            ACTION_RECOVERY_DISMISS -> dismissAlarmInternal()
            ACTION_DEVICE_LOST -> onDeviceLost()
            ACTION_DEVICE_FOUND -> onDeviceFound()
            ACTION_TRIGGER_ALARM -> triggerAlarmExternal(intent)
            ACTION_REPOST_ALARM_NOTIFICATION -> {
                if (_state.value is GuardState.AlarmActive) {
                    Log.w(TAG, "Alarm notification swiped — re-posting")
                    showAlarmNotification()
                }
            }
        }
        return START_STICKY
    }

    /**
     * External tamper signal (e.g. SIM removal). Re-arm guard if the service was killed
     * since last start, then ring the alarm immediately.
     *
     * Caller (SimChangeReceiver) uses Context.startForegroundService(), so the
     * 5-second rule applies: this entry point MUST call startForeground before it
     * can return without crashing the process. We promote with the alarm-time
     * type bitmask up front because we're about to ring the alarm and touch
     * camera/location.
     */
    private fun triggerAlarmExternal(intent: Intent?) {
        Log.w(TAG, "External alarm trigger received")
        // Satisfy the 5-second rule unconditionally — even if startGuard()/
        // startObservation() runs and re-promotes, calling startForeground twice is safe.
        startForegroundWithTypes(GuardState.AlarmActive, FGS_TYPES_ALARM)
        if (alarmHandler == null) {
            if (prefs.pairedDevices.isNotEmpty()) {
                startGuard()
            } else {
                startObservation()
            }
        }
        pendingAlarmReason = intent?.getStringExtra(EXTRA_ALARM_REASON) ?: "external trigger"
        alarmHandler?.startAlarm()
    }

    private fun startGuard() {
        // CRITICAL: call startForeground BEFORE any return path. Callers use
        // Context.startForegroundService() and the system enforces a 5-second
        // rule — if startForeground() isn't called within 5s the process gets
        // ANR-killed with "startForegroundService() did not then call
        // Service.startForeground()". The previous early-return on empty
        // devices violated this rule.
        startForegroundWithTypes(GuardState.Connecting, FGS_TYPES_BASE)

        val devices = prefs.pairedDevices
        if (devices.isEmpty()) {
            Log.w(TAG, "No watch configured — cannot start guard")
            if (prefs.basicObservationEnabled) {
                // Fall back to observation mode instead of killing the service
                startObservation()
            } else {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return
        }

        _state.value = GuardState.Connecting

        alarmHandler = EmergencyAlarmHandler(this) { active ->
            if (active) {
                _state.value = GuardState.AlarmActive
                prefs.alarmWasActive = true
                // Promote FGS types BEFORE touching camera/GPS — required on API 34+,
                // otherwise the system throws SecurityException on openCamera() /
                // requestLocationUpdates() / setTorchMode() from a service whose
                // declared type doesn't include camera/location.
                startForegroundWithTypes(GuardState.AlarmActive, FGS_TYPES_ALARM)
                activateAntiTheft()
                updateNotification()
                showAlarmNotification()
            } else {
                _state.value = GuardState.Disconnected
                prefs.alarmWasActive = false
                deactivateAntiTheft()
                // Drop camera/location types now that we no longer need them.
                startForegroundWithTypes(GuardState.Disconnected, FGS_TYPES_BASE)
                updateNotification()
                dismissAlarmNotification()
            }
        }

        // If alarm was active before a forced reboot, re-trigger immediately
        if (prefs.alarmWasActive) {
            Log.w(TAG, "Alarm was active before reboot — re-triggering immediately")
            alarmHandler?.startAlarm()
        }

        // Start a presence monitor for each paired device. Wearables use GATT-based
        // BluetoothTetherMonitor; beacons (non-connectable trackers like UGREEN
        // FineTrack G) use passive-scan BeaconPresenceMonitor.
        for (device in devices) {
            val listener = object : PresenceListener {
                override fun onConnectionStateChanged(connected: Boolean) {
                    synchronized(connectedDevices) {
                        if (connected) {
                            connectedDevices.add(device.mac)
                        } else {
                            connectedDevices.remove(device.mac)
                        }
                        val anyConnected = connectedDevices.isNotEmpty()
                        _state.value = if (anyConnected) GuardState.Connected else GuardState.Disconnected
                    }
                    updateNotification()
                }

                override fun onGracePeriodTick(remainingMs: Long) {
                    // Only show grace period if no device is connected.
                    // Synchronized to match the writer in onConnectionStateChanged.
                    val empty = synchronized(connectedDevices) { connectedDevices.isEmpty() }
                    if (empty) {
                        _state.value = GuardState.GracePeriod(remainingMs)
                        updateNotification()
                    }
                }

                override fun onGracePeriodExpired() {
                    // Alarm handler callback handles the state change
                }

                override fun onAlarmDismissed() {
                    _state.value = GuardState.Disconnected
                    updateNotification()
                }
            }

            val monitor: PresenceMonitor = when (device.type) {
                WatchGuardPrefs.DeviceType.WEARABLE -> BluetoothTetherMonitor(
                    context = this,
                    alarmHandler = alarmHandler!!,
                    gracePeriodMs = prefs.gracePeriodMs,
                    listener = listener,
                )
                WatchGuardPrefs.DeviceType.BEACON -> {
                    val eikBytes = device.eikHex?.let {
                        runCatching { FmdnEid.parseEikHex(it) }
                            .onFailure { e -> Log.e(TAG, "Invalid EIK for ${device.mac}", e) }
                            .getOrNull()
                    }
                    BeaconPresenceMonitor(
                        context = this,
                        alarmHandler = alarmHandler!!,
                        gracePeriodMs = prefs.gracePeriodMs,
                        listener = listener,
                        eik = eikBytes,
                        curveName = device.curveName ?: FmdnEid.CURVE_SECP256R1,
                    )
                }
            }
            monitor.start(device.mac)
            tetherMonitors[device.mac] = monitor
            Log.i(TAG, "Guard started for ${device.name ?: device.mac} (${device.type})")
        }

        registerSimMonitor()
        prefs.guardEnabled = true
        Log.i(TAG, "Guard started for ${devices.size} device(s)")
    }

    /**
     * Starts basic observation mode — SIM removal and failed password monitoring
     * without any Bluetooth device connections. Runs as a lightweight foreground
     * service so receivers can trigger alarms.
     */
    private fun startObservation() {
        startForegroundWithTypes(GuardState.Observing, FGS_TYPES_BASE)

        _state.value = GuardState.Observing

        if (alarmHandler == null) {
            alarmHandler = EmergencyAlarmHandler(this) { active ->
                if (active) {
                    _state.value = GuardState.AlarmActive
                    prefs.alarmWasActive = true
                    startForegroundWithTypes(GuardState.AlarmActive, FGS_TYPES_ALARM)
                    activateAntiTheft()
                    updateNotification()
                    showAlarmNotification()
                } else {
                    prefs.alarmWasActive = false
                    deactivateAntiTheft()
                    if (prefs.basicObservationEnabled) {
                        _state.value = GuardState.Observing
                        startForegroundWithTypes(GuardState.Observing, FGS_TYPES_BASE)
                    } else {
                        _state.value = GuardState.Idle
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                    updateNotification()
                    dismissAlarmNotification()
                }
            }
        }

        // If alarm was active before a forced reboot, re-trigger immediately
        if (prefs.alarmWasActive) {
            Log.w(TAG, "Alarm was active before reboot — re-triggering immediately")
            alarmHandler?.startAlarm()
        }

        registerSimMonitor()
        prefs.basicObservationEnabled = true
        Log.i(TAG, "Basic observation started")
    }

    private fun stopObservation() {
        if (_state.value is GuardState.AlarmActive) {
            Log.w(TAG, "Cannot stop observation while alarm is active")
            return
        }
        prefs.basicObservationEnabled = false
        if (prefs.guardEnabled) {
            // Full guard still running — just update notification
            updateNotification()
            Log.i(TAG, "Basic observation stopped (guard still active)")
            return
        }
        unregisterSimMonitor()
        alarmHandler?.stopAlarm()
        alarmHandler = null
        _state.value = GuardState.Idle
        dismissAlarmNotification()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        Log.i(TAG, "Basic observation stopped")
    }

    private val simCheckRunnable = object : Runnable {
        override fun run() {
            val tm = getSystemService(TelephonyManager::class.java)
            val currentState = tm.simState
            if (currentState == TelephonyManager.SIM_STATE_ABSENT
                && lastSimState != TelephonyManager.SIM_STATE_ABSENT) {
                Log.w(TAG, "SIM card removed — possible tampering")
                if (!prefs.alarmWasActive) {
                    Log.w(TAG, "Triggering alarm due to SIM removal")
                    pendingAlarmReason = "SIM card removed"
                    alarmHandler?.startAlarm()
                }
            }
            lastSimState = currentState
            simMonitorHandler?.postDelayed(this, SIM_CHECK_INTERVAL_MS)
        }
    }

    /**
     * Polls TelephonyManager.getSimCardState() to detect SIM removal while the
     * service is alive. The manifest-declared broadcast for SIM_CARD_STATE_CHANGED
     * requires READ_PRIVILEGED_PHONE_STATE (system apps only), and the
     * TelephonyCallback.SimCardStateListener is @SystemApi. Polling is the only
     * reliable approach for non-system apps. No permission required.
     */
    private fun registerSimMonitor() {
        if (simMonitorHandler != null) return
        val tm = getSystemService(TelephonyManager::class.java)
        lastSimState = tm.simState
        simMonitorHandler = Handler(Looper.getMainLooper())
        simMonitorHandler?.postDelayed(simCheckRunnable, SIM_CHECK_INTERVAL_MS)
        Log.i(TAG, "SIM monitoring started (polling every ${SIM_CHECK_INTERVAL_MS}ms)")
    }

    private fun unregisterSimMonitor() {
        simMonitorHandler?.removeCallbacks(simCheckRunnable)
        simMonitorHandler = null
        Log.i(TAG, "SIM monitoring stopped")
    }

    private fun activateAntiTheft() {
        // Block factory reset
        deviceOwnerManager.setFactoryResetProtection(true)

        // Set random device PIN
        if (deviceOwnerManager.isDeviceOwner) {
            val token = prefs.getOrCreatePasswordToken()
            val pin = generateRandomPin()
            deviceOwnerManager.lockWithPin(pin, token)
            Log.i(TAG, "Device locked with random PIN")
        }

        // Capture thief photo and start location tracking BEFORE notifier so the
        // photo file appears and getLastKnownLocation is warm by the time
        // AlarmNotifier polls.
        cameraCapture = ThiefCameraCapture(this).also { it.capture() }
        locationTracker = AlarmLocationTracker(this).also { it.start() }

        // Fire owner notifications (SMTP + SMS) asynchronously.
        alarmNotifier.onAlarmTriggered(
            reason = pendingAlarmReason,
            deviceName = prefs.primaryDeviceName,
        )

        // Launch full-screen alarm activity in Lock Task Mode
        launchAlarmActivity()

        // Start watchdog to restart service if killed
        WatchdogReceiver.scheduleNext(this)
    }

    private fun deactivateAntiTheft() {
        // Stop any pending owner notifications.
        alarmNotifier.cancel()
        pendingAlarmReason = "watch disconnected"

        // Unblock factory reset — but only if persistent restart protection isn't holding it.
        if (!prefs.restartProtectionEnabled) {
            deviceOwnerManager.setFactoryResetProtection(false)
        }

        // Stop camera and location tracking
        cameraCapture?.stop()
        cameraCapture = null
        locationTracker?.stop()
        locationTracker = null

        // Clear device PIN
        if (deviceOwnerManager.isDeviceOwner) {
            val token = prefs.getOrCreatePasswordToken()
            deviceOwnerManager.clearPin(token)
            Log.i(TAG, "Device PIN cleared")
        }

        // Cancel watchdog
        WatchdogReceiver.cancel(this)

        // Dismiss alarm activity
        sendBroadcast(Intent(AlarmActivity.ACTION_DISMISS).apply {
            setPackage(packageName)
        })
    }

    private fun launchAlarmActivity() {
        val intent = Intent(this, AlarmActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(AlarmActivity.EXTRA_DEVICE_NAME, prefs.primaryDeviceName ?: "Device")
        }
        startActivity(intent)
    }

    private fun generateRandomPin(): String {
        val random = SecureRandom()
        return String.format("%06d", random.nextInt(1_000_000))
    }

    private fun stopGuard() {
        // Don't allow stopping guard while alarm is active
        if (_state.value is GuardState.AlarmActive) {
            Log.w(TAG, "Cannot stop guard while alarm is active")
            return
        }
        tetherMonitors.values.forEach { it.stop() }
        tetherMonitors.clear()
        connectedDevices.clear()
        prefs.guardEnabled = false
        // Authoritative user-stop: wipe the boot-recovery flag too. Otherwise a
        // stale `alarmWasActive=true` from an earlier botched dismiss would cause
        // onDestroy() below to schedule a watchdog, which would restart the
        // service and re-fire the alarm via the boot-recovery branch in
        // startGuard(). User pressed Stop — there is no alarm anymore.
        prefs.alarmWasActive = false
        WatchdogReceiver.cancel(this)
        dismissAlarmNotification()

        if (prefs.basicObservationEnabled) {
            // Basic observation still active — keep service alive
            _state.value = GuardState.Observing
            startForegroundWithTypes(GuardState.Observing, FGS_TYPES_BASE)
            Log.i(TAG, "Guard stopped — falling back to basic observation")
        } else {
            unregisterSimMonitor()
            alarmHandler?.stopAlarm()
            alarmHandler = null
            _state.value = GuardState.Idle
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            Log.i(TAG, "Guard stopped")
        }
    }

    /**
     * Recovery PIN dismissal. CRITICAL: clear all alarm state directly here, do
     * NOT rely on the callback chain (`stopAlarm` → `onAlarmStateChanged` →
     * `deactivateAntiTheft`). If the service process was restarted between the
     * alarm trigger and the PIN entry (Doze kill, task swipe, OOM), `alarmHandler`
     * is null in this new instance. The callback never fires, `alarmWasActive`
     * stays true, and the next `startGuard()` re-triggers the alarm via the
     * boot-recovery branch — surprise alarm. Worse, the watchdog AlarmManager
     * entry from the previous instance keeps firing every 15s.
     *
     * Idempotent: if `alarmHandler` is non-null and active, the callback will
     * also run `deactivateAntiTheft()`. Calling it twice is safe.
     */
    private fun dismissAlarmInternal() {
        Log.i(TAG, "Recovery PIN dismissal — clearing all alarm state")

        // Clear the persisted "alarm was active" flag FIRST so any concurrent
        // watchdog tick sees a clean state and self-stops.
        prefs.alarmWasActive = false

        // If we have a live alarm handler, stop its audio/strobe/wake lock.
        // The callback chain will also run deactivateAntiTheft() — that's fine,
        // deactivateAntiTheft is idempotent.
        alarmHandler?.stopAlarm()

        // Run the cleanup directly too, in case alarmHandler was null
        // (process restart scenario) and the callback never fired.
        deactivateAntiTheft()
        WatchdogReceiver.cancel(this)
        dismissAlarmNotification()

        if (prefs.basicObservationEnabled) {
            // Keep service alive for continued observation
            _state.value = GuardState.Observing
            startForegroundWithTypes(GuardState.Observing, FGS_TYPES_BASE)
            Log.i(TAG, "Alarm dismissed via recovery PIN — returning to observation")
        } else {
            _state.value = GuardState.Idle
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            Log.i(TAG, "Alarm dismissed via recovery PIN")
        }
    }

    private fun onDeviceLost() {
        // CDM reported device out of range — tether monitor handles grace period
        Log.i(TAG, "CDM: device disappeared")
    }

    private fun onDeviceFound() {
        // CDM reported device back in range
        Log.i(TAG, "CDM: device appeared")
        alarmHandler?.stopAlarm()
    }

    // --- Notifications ---

    private fun buildNotification(guardState: GuardState? = null): Notification {
        val currentState = guardState ?: _state.value
        val deviceCount = prefs.pairedDevices.size
        val watchName = if (deviceCount > 1) "$deviceCount devices" else (prefs.primaryDeviceName ?: "Device")

        val text = when (currentState) {
            is GuardState.Idle -> "Guard inactive"
            is GuardState.Observing -> "Observing — SIM & password monitoring"
            is GuardState.Connecting -> "Connecting to $watchName..."
            is GuardState.Connected -> "Guarding $watchName — Connected"
            is GuardState.Disconnected -> "Guarding $watchName — Disconnected"
            is GuardState.GracePeriod -> {
                val secs = (currentState.remainingMs / 1000).coerceAtLeast(0)
                "Watch lost! Alarm in ${secs}s..."
            }
            is GuardState.AlarmActive -> "ALARM — $watchName disconnected!"
        }

        val icon = when (currentState) {
            is GuardState.Connected -> android.R.drawable.ic_lock_lock
            is GuardState.Observing -> android.R.drawable.ic_lock_idle_lock
            is GuardState.AlarmActive -> android.R.drawable.ic_dialog_alert
            else -> android.R.drawable.ic_lock_idle_lock
        }

        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, WatchGuardApplication.CHANNEL_SERVICE)
            .setContentTitle("WatchGuard")
            .setContentText(text)
            .setSmallIcon(icon)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentIntent)

        // Only show Stop action when alarm is NOT active
        if (currentState !is GuardState.AlarmActive) {
            val isObserving = currentState is GuardState.Observing
            val stopAction = if (isObserving) ACTION_STOP_OBSERVATION else ACTION_STOP_GUARD
            val stopLabel = if (isObserving) "Stop Observation" else "Stop Guard"
            val stopIntent = PendingIntent.getService(
                this, 1,
                Intent(this, GuardService::class.java).apply { action = stopAction },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                stopLabel,
                stopIntent
            )
        }

        return builder.build()
    }

    private fun updateNotification() {
        val manager = getSystemService(android.app.NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    /**
     * Promote/refresh the foreground service with an explicit type bitmask.
     * On API 34+ the type passed here must include any of `camera`/`location` that
     * subsequent code will exercise — the manifest only declares the *allowed* set.
     */
    private fun startForegroundWithTypes(state: GuardState, types: Int) {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(state),
            types,
        )
    }

    private fun showAlarmNotification() {
        // Full-screen intent to launch alarm activity
        val fullScreenIntent = PendingIntent.getActivity(
            this, 3,
            Intent(this, AlarmActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(AlarmActivity.EXTRA_DEVICE_NAME, prefs.primaryDeviceName ?: "Device")
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Re-post notification if user manages to swipe it away
        val repostIntent = PendingIntent.getService(
            this, 4,
            Intent(this, GuardService::class.java).apply {
                action = ACTION_REPOST_ALARM_NOTIFICATION
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, WatchGuardApplication.CHANNEL_ALARM)
            .setContentTitle("Watch Disconnected!")
            .setContentText("${prefs.primaryDeviceName ?: "Device"} is out of range — device locked")
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true)
            .setFullScreenIntent(fullScreenIntent, true)
            .setSilent(true) // Audio handled by EmergencyAlarmHandler, not notification
            .setDeleteIntent(repostIntent) // Re-post if user swipes it away
            .build()

        val manager = getSystemService(android.app.NotificationManager::class.java)
        manager.notify(ALARM_NOTIFICATION_ID, notification)
    }

    private fun dismissAlarmNotification() {
        val manager = getSystemService(android.app.NotificationManager::class.java)
        manager.cancel(ALARM_NOTIFICATION_ID)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (prefs.alarmWasActive) {
            Log.w(TAG, "Task removed while alarm active — scheduling restart")
            WatchdogReceiver.scheduleNext(this, delayMs = 1000)
        }
    }

    override fun onDestroy() {
        if (prefs.alarmWasActive) {
            Log.w(TAG, "Service destroyed while alarm active — scheduling restart")
            WatchdogReceiver.scheduleNext(this, delayMs = 1000)
        }
        super.onDestroy()
        unregisterSimMonitor()
        tetherMonitors.values.forEach { it.stop() }
        tetherMonitors.clear()
        alarmHandler?.stopAlarm()
    }

    companion object {
        private const val TAG = "WatchGuard:Service"
        private const val SIM_CHECK_INTERVAL_MS = 3_000L
        const val NOTIFICATION_ID = 1
        const val ALARM_NOTIFICATION_ID = 2
        const val ACTION_START_GUARD = "me.watchguard.START_GUARD"
        const val ACTION_STOP_GUARD = "me.watchguard.STOP_GUARD"
        const val ACTION_START_OBSERVATION = "me.watchguard.START_OBSERVATION"
        const val ACTION_STOP_OBSERVATION = "me.watchguard.STOP_OBSERVATION"
        const val ACTION_DEVICE_LOST = "me.watchguard.DEVICE_LOST"
        const val ACTION_DEVICE_FOUND = "me.watchguard.DEVICE_FOUND"
        const val ACTION_TRIGGER_ALARM = "me.watchguard.TRIGGER_ALARM"
        const val EXTRA_ALARM_REASON = "me.watchguard.extra.ALARM_REASON"
        private const val ACTION_RECOVERY_DISMISS = "me.watchguard.RECOVERY_DISMISS"
        private const val ACTION_REPOST_ALARM_NOTIFICATION = "me.watchguard.REPOST_ALARM_NOTIFICATION"

        /** FGS type bitmask for normal monitoring (no camera/location). */
        private val FGS_TYPES_BASE: Int =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            else 0

        /** FGS type bitmask while alarm active — required to use camera + GPS. */
        private val FGS_TYPES_ALARM: Int =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            else 0

        fun startGuard(context: Context) {
            val intent = Intent(context, GuardService::class.java).apply {
                action = ACTION_START_GUARD
            }
            context.startForegroundService(intent)
        }

        fun stopGuard(context: Context) {
            val intent = Intent(context, GuardService::class.java).apply {
                action = ACTION_STOP_GUARD
            }
            context.startService(intent)
        }

        /** Called only from AlarmActivity after recovery PIN verification. */
        fun dismissAlarmWithRecoveryPin(context: Context) {
            val intent = Intent(context, GuardService::class.java).apply {
                action = ACTION_RECOVERY_DISMISS
            }
            context.startService(intent)
        }

        fun startObservation(context: Context) {
            val intent = Intent(context, GuardService::class.java).apply {
                action = ACTION_START_OBSERVATION
            }
            context.startForegroundService(intent)
        }

        fun stopObservation(context: Context) {
            val intent = Intent(context, GuardService::class.java).apply {
                action = ACTION_STOP_OBSERVATION
            }
            context.startService(intent)
        }
    }
}

sealed class GuardState {
    data object Idle : GuardState()
    data object Observing : GuardState()
    data object Connecting : GuardState()
    data object Connected : GuardState()
    data object Disconnected : GuardState()
    data class GracePeriod(val remainingMs: Long) : GuardState()
    data object AlarmActive : GuardState()
}
