package me.watchguard.app.prefs

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom

class WatchGuardPrefs(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("watchguard", Context.MODE_PRIVATE)

    init {
        // One-shot migration: previous versions stored a single device under
        // KEY_WATCH_MAC/KEY_WATCH_NAME. If those exist and the JSON list is empty,
        // promote them into the JSON list and drop the legacy keys atomically.
        val legacyMac = prefs.getString(KEY_WATCH_MAC, null)
        val jsonExists = !prefs.getString(KEY_PAIRED_DEVICES, null).isNullOrEmpty()
        if (legacyMac != null && !jsonExists) {
            val arr = JSONArray().put(JSONObject().apply {
                put("mac", legacyMac)
                put("name", prefs.getString(KEY_WATCH_NAME, null) ?: JSONObject.NULL)
                put("type", "wearable")
                put("eik", JSONObject.NULL)
                put("curve", JSONObject.NULL)
            })
            prefs.edit()
                .putString(KEY_PAIRED_DEVICES, arr.toString())
                .remove(KEY_WATCH_MAC)
                .remove(KEY_WATCH_NAME)
                .apply()
        } else if (legacyMac != null) {
            // JSON list already populated — just drop the orphaned legacy keys.
            prefs.edit().remove(KEY_WATCH_MAC).remove(KEY_WATCH_NAME).apply()
        }
    }

    var guardEnabled: Boolean
        get() = prefs.getBoolean(KEY_GUARD_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_GUARD_ENABLED, value).apply()

    var gracePeriodMs: Long
        get() = prefs.getLong(KEY_GRACE_PERIOD, DEFAULT_GRACE_PERIOD_MS)
        set(value) = prefs.edit().putLong(KEY_GRACE_PERIOD, value).apply()

    var alarmWasActive: Boolean
        get() = prefs.getBoolean(KEY_ALARM_WAS_ACTIVE, false)
        set(value) = prefs.edit().putBoolean(KEY_ALARM_WAS_ACTIVE, value).apply()

    var alarmToneUri: String?
        get() = prefs.getString(KEY_ALARM_TONE_URI, null)
        set(value) = prefs.edit().putString(KEY_ALARM_TONE_URI, value).apply()

    var basicObservationEnabled: Boolean
        get() = prefs.getBoolean(KEY_BASIC_OBSERVATION, false)
        set(value) = prefs.edit().putBoolean(KEY_BASIC_OBSERVATION, value).apply()

    var restartProtectionEnabled: Boolean
        get() = prefs.getBoolean(KEY_RESTART_PROTECTION, false)
        set(value) = prefs.edit().putBoolean(KEY_RESTART_PROTECTION, value).apply()

    // --- SMTP config ---
    var smtpEnabled: Boolean
        get() = prefs.getBoolean(KEY_SMTP_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_SMTP_ENABLED, value).apply()
    var smtpHost: String
        get() = prefs.getString(KEY_SMTP_HOST, "") ?: ""
        set(value) = prefs.edit().putString(KEY_SMTP_HOST, value).apply()
    var smtpPort: Int
        get() = prefs.getInt(KEY_SMTP_PORT, 587)
        set(value) = prefs.edit().putInt(KEY_SMTP_PORT, value).apply()
    /** "starttls" (default), "ssl", or "none". */
    var smtpSecurity: String
        get() = prefs.getString(KEY_SMTP_SECURITY, "starttls") ?: "starttls"
        set(value) = prefs.edit().putString(KEY_SMTP_SECURITY, value).apply()
    var smtpUsername: String
        get() = prefs.getString(KEY_SMTP_USERNAME, "") ?: ""
        set(value) = prefs.edit().putString(KEY_SMTP_USERNAME, value).apply()
    var smtpPassword: String
        get() = prefs.getString(KEY_SMTP_PASSWORD, "") ?: ""
        set(value) = prefs.edit().putString(KEY_SMTP_PASSWORD, value).apply()
    var smtpFrom: String
        get() = prefs.getString(KEY_SMTP_FROM, "") ?: ""
        set(value) = prefs.edit().putString(KEY_SMTP_FROM, value).apply()
    /** Comma-separated recipients. */
    var smtpTo: String
        get() = prefs.getString(KEY_SMTP_TO, "") ?: ""
        set(value) = prefs.edit().putString(KEY_SMTP_TO, value).apply()

    // --- SMS config ---
    var smsEnabled: Boolean
        get() = prefs.getBoolean(KEY_SMS_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_SMS_ENABLED, value).apply()
    /** Comma-separated phone numbers. */
    var smsRecipients: String
        get() = prefs.getString(KEY_SMS_RECIPIENTS, "") ?: ""
        set(value) = prefs.edit().putString(KEY_SMS_RECIPIENTS, value).apply()

    // --- DPM hardening flags (one bool per restriction key) ---
    fun hardeningPrefKey(restrictionKey: String): String = "hardening_$restrictionKey"
    fun getHardeningEnabled(restrictionKey: String): Boolean =
        prefs.getBoolean(hardeningPrefKey(restrictionKey), false)
    fun setHardeningEnabled(restrictionKey: String, enabled: Boolean) {
        prefs.edit().putBoolean(hardeningPrefKey(restrictionKey), enabled).apply()
    }
    fun observeHardeningEnabled(restrictionKey: String): Flow<Boolean> =
        observe(hardeningPrefKey(restrictionKey)) { getHardeningEnabled(restrictionKey) }

    /** True if any protection mode is active (basic observation or full guard). */
    val anyProtectionEnabled: Boolean
        get() = basicObservationEnabled || guardEnabled

    var failedPasswordAttempts: Int
        get() = prefs.getInt(KEY_FAILED_PASSWORD_ATTEMPTS, 0)
        set(value) = prefs.edit().putInt(KEY_FAILED_PASSWORD_ATTEMPTS, value).apply()

    var recoveryPinHash: String?
        get() = prefs.getString(KEY_RECOVERY_PIN_HASH, null)
        set(value) = prefs.edit().putString(KEY_RECOVERY_PIN_HASH, value).apply()

    val hasRecoveryPin: Boolean
        get() = recoveryPinHash != null

    val hasDevice: Boolean
        get() = pairedDevices.isNotEmpty()

    /** Display name for the primary (first) paired device, or null if none. */
    val primaryDeviceName: String?
        get() = pairedDevices.firstOrNull()?.let { it.name ?: it.mac }

    // --- Multiple device support ---

    enum class DeviceType { WEARABLE, BEACON }

    /**
     * @param eikHex 64-char hex of the 32-byte FMDN Ephemeral Identity Key. When set
     *   on a BEACON device, the monitor switches from MAC-filter mode to FMDN-EID
     *   mode (necessary for provisioned trackers since their MAC rotates).
     * @param curveName EC curve used for FMDN EID derivation. Defaults to secp256r1
     *   (BLE 5 trackers like UGREEN FineTrack G).
     */
    data class PairedDevice(
        val mac: String,
        val name: String?,
        val type: DeviceType = DeviceType.WEARABLE,
        val eikHex: String? = null,
        val curveName: String? = null,
    )

    /** Get all paired devices. */
    val pairedDevices: List<PairedDevice>
        get() {
            val devices = mutableListOf<PairedDevice>()
            val json = prefs.getString(KEY_PAIRED_DEVICES, null) ?: return devices
            try {
                val arr = JSONArray(json)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val type = if (obj.has("type")) {
                        runCatching { DeviceType.valueOf(obj.getString("type").uppercase()) }
                            .getOrDefault(DeviceType.WEARABLE)
                    } else {
                        DeviceType.WEARABLE
                    }
                    devices.add(PairedDevice(
                        mac = obj.getString("mac"),
                        name = if (obj.isNull("name")) null else obj.getString("name"),
                        type = type,
                        eikHex = if (obj.has("eik") && !obj.isNull("eik")) obj.getString("eik") else null,
                        curveName = if (obj.has("curve") && !obj.isNull("curve")) obj.getString("curve") else null,
                    ))
                }
            } catch (_: Exception) {}
            return devices
        }

    fun addPairedDevice(
        mac: String,
        name: String?,
        type: DeviceType = DeviceType.WEARABLE,
        eikHex: String? = null,
        curveName: String? = null,
    ) {
        val current = pairedDevices.toMutableList()
        if (current.none { it.mac == mac }) {
            current.add(PairedDevice(mac, name, type, eikHex, curveName))
        }
        savePairedDevices(current)
    }

    fun removePairedDevice(mac: String) {
        val current = pairedDevices.toMutableList()
        current.removeAll { it.mac == mac }
        savePairedDevices(current)
    }

    fun observePairedDevices(): Flow<List<PairedDevice>> = observe(KEY_PAIRED_DEVICES) { pairedDevices }

    private fun savePairedDevices(devices: List<PairedDevice>) {
        val arr = JSONArray()
        devices.forEach { device ->
            arr.put(JSONObject().apply {
                put("mac", device.mac)
                put("name", device.name ?: JSONObject.NULL)
                put("type", device.type.name.lowercase())
                put("eik", device.eikHex ?: JSONObject.NULL)
                put("curve", device.curveName ?: JSONObject.NULL)
            })
        }
        prefs.edit().putString(KEY_PAIRED_DEVICES, arr.toString()).apply()
    }

    /** Get or generate the password reset token (32 bytes, persisted as Base64). */
    fun getOrCreatePasswordToken(): ByteArray {
        val existing = prefs.getString(KEY_PASSWORD_TOKEN, null)
        if (existing != null) {
            return Base64.decode(existing, Base64.NO_WRAP)
        }
        val token = ByteArray(32).also { SecureRandom().nextBytes(it) }
        prefs.edit().putString(KEY_PASSWORD_TOKEN, Base64.encode(token, Base64.NO_WRAP).decodeToString()).apply()
        return token
    }

    /** Hash a PIN with SHA-256 for storage. */
    fun hashPin(pin: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(pin.toByteArray())
        return Base64.encodeToString(hash, Base64.NO_WRAP)
    }

    /** Set recovery PIN (stores hash only). */
    fun setRecoveryPin(pin: String) {
        recoveryPinHash = hashPin(pin)
    }

    /** Verify a PIN against the stored hash. */
    fun verifyRecoveryPin(pin: String): Boolean {
        val stored = recoveryPinHash ?: return false
        return hashPin(pin) == stored
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    /** Observe a specific preference key as a Flow. */
    fun <T> observe(key: String, getter: () -> T): Flow<T> = callbackFlow {
        // Emit current value
        trySend(getter())

        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changedKey ->
            if (changedKey == key) {
                trySend(getter())
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)

        awaitClose {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    fun observeGuardEnabled(): Flow<Boolean> = observe(KEY_GUARD_ENABLED) { guardEnabled }
    fun observeGracePeriod(): Flow<Long> = observe(KEY_GRACE_PERIOD) { gracePeriodMs }
    fun observeBasicObservation(): Flow<Boolean> = observe(KEY_BASIC_OBSERVATION) { basicObservationEnabled }
    fun observeRestartProtection(): Flow<Boolean> = observe(KEY_RESTART_PROTECTION) { restartProtectionEnabled }

    companion object {
        // Legacy single-device keys — kept const-only so the one-shot migration in init{}
        // can read and clear them. New code must use KEY_PAIRED_DEVICES (JSON list).
        private const val KEY_WATCH_MAC = "watch_mac_address"
        private const val KEY_WATCH_NAME = "watch_name"
        private const val KEY_GUARD_ENABLED = "guard_enabled"
        private const val KEY_GRACE_PERIOD = "grace_period_ms"
        private const val KEY_ALARM_WAS_ACTIVE = "alarm_was_active"
        private const val KEY_PASSWORD_TOKEN = "password_token"
        private const val KEY_RECOVERY_PIN_HASH = "recovery_pin_hash"
        private const val KEY_ALARM_TONE_URI = "alarm_tone_uri"
        private const val KEY_FAILED_PASSWORD_ATTEMPTS = "failed_password_attempts"
        private const val KEY_BASIC_OBSERVATION = "basic_observation_enabled"
        private const val KEY_RESTART_PROTECTION = "restart_protection_enabled"
        private const val KEY_SMTP_ENABLED = "smtp_enabled"
        private const val KEY_SMTP_HOST = "smtp_host"
        private const val KEY_SMTP_PORT = "smtp_port"
        private const val KEY_SMTP_SECURITY = "smtp_security"
        private const val KEY_SMTP_USERNAME = "smtp_username"
        private const val KEY_SMTP_PASSWORD = "smtp_password"
        private const val KEY_SMTP_FROM = "smtp_from"
        private const val KEY_SMTP_TO = "smtp_to"
        private const val KEY_SMS_ENABLED = "sms_enabled"
        private const val KEY_SMS_RECIPIENTS = "sms_recipients"
        private const val KEY_PAIRED_DEVICES = "paired_devices"
        const val DEFAULT_GRACE_PERIOD_MS = 30_000L
    }
}
