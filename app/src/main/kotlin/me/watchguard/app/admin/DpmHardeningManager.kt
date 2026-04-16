package me.watchguard.app.admin

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.UserManager
import android.util.Log
import me.watchguard.app.prefs.WatchGuardPrefs

/**
 * DPM user-restriction hardening. Each rule is independently persisted as a
 * pref and applied/cleared via [DevicePolicyManager.addUserRestriction] /
 * [DevicePolicyManager.clearUserRestriction]. Restrictions survive reboot in
 * the Device Owner policy DB — no boot re-apply required.
 *
 * NOTE: DISALLOW_SAFE_BOOT and DISALLOW_FACTORY_RESET are intentionally
 * excluded — those are owned by the Restart Protection toggle on Home.
 */
class DpmHardeningManager(private val context: Context) {

    private val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    private val adminComponent = ComponentName(context, WatchGuardAdmin::class.java)
    private val prefs = WatchGuardPrefs(context)

    enum class Severity { SAFE, FRAGILE, DEV_BREAKING }

    data class Rule(
        val key: String,
        val title: String,
        val description: String,
        val warning: String?,
        val severity: Severity,
        val inSafePreset: Boolean,
    )

    val isDeviceOwner: Boolean get() = dpm.isDeviceOwnerApp(context.packageName)

    fun isEnabled(rule: Rule): Boolean = prefs.getHardeningEnabled(rule.key)

    fun setEnabled(rule: Rule, enabled: Boolean) {
        prefs.setHardeningEnabled(rule.key, enabled)
        applyToDpm(rule.key, enabled)
    }

    private fun applyToDpm(restrictionKey: String, enabled: Boolean) {
        if (!isDeviceOwner) {
            Log.w(TAG, "Not device owner — pref saved but DPM not touched ($restrictionKey)")
            return
        }
        try {
            if (enabled) dpm.addUserRestriction(adminComponent, restrictionKey)
            else dpm.clearUserRestriction(adminComponent, restrictionKey)
            Log.i(TAG, "$restrictionKey -> $enabled")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to toggle $restrictionKey to $enabled", e)
        }
    }

    /** Apply the safe preset (enables SAFE rules only). */
    fun applySafePreset() {
        RULES.filter { it.inSafePreset }.forEach { setEnabled(it, true) }
    }

    /** Clear every managed rule. */
    fun clearAll() {
        RULES.forEach { setEnabled(it, false) }
    }

    /** Apply every rule, including dev-breaking ones. Callers must confirm. */
    fun nukeAll() {
        RULES.forEach { setEnabled(it, true) }
    }

    companion object {
        private const val TAG = "WatchGuard:Hardening"

        val RULES: List<Rule> = listOf(
            // --- SAFE (in default preset, no dev impact) ---
            Rule(
                key = UserManager.DISALLOW_AIRPLANE_MODE,
                title = "Block airplane mode",
                description = "Thief can't kill all radios in one tap.",
                warning = null,
                severity = Severity.SAFE,
                inSafePreset = true,
            ),
            Rule(
                key = UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS,
                title = "Block mobile network config",
                description = "Locks APN / data toggle / carrier settings.",
                warning = null,
                severity = Severity.SAFE,
                inSafePreset = true,
            ),
            Rule(
                key = UserManager.DISALLOW_DATA_ROAMING,
                title = "Block data roaming toggle",
                description = "Roaming state frozen at current value.",
                warning = null,
                severity = Severity.SAFE,
                inSafePreset = true,
            ),
            Rule(
                key = UserManager.DISALLOW_CONFIG_TETHERING,
                title = "Block tethering config",
                description = "No hotspot reconfiguration.",
                warning = null,
                severity = Severity.SAFE,
                inSafePreset = true,
            ),
            Rule(
                key = UserManager.DISALLOW_ADD_USER,
                title = "Block adding users",
                description = "No secondary / guest accounts.",
                warning = null,
                severity = Severity.SAFE,
                inSafePreset = true,
            ),
            Rule(
                key = UserManager.DISALLOW_REMOVE_USER,
                title = "Block removing users",
                description = "Existing users can't be deleted.",
                warning = null,
                severity = Severity.SAFE,
                inSafePreset = true,
            ),
            Rule(
                key = UserManager.DISALLOW_MODIFY_ACCOUNTS,
                title = "Block account changes",
                description = "Adding/removing Google/IMAP/etc accounts disabled.",
                warning = null,
                severity = Severity.SAFE,
                inSafePreset = true,
            ),
            Rule(
                key = UserManager.DISALLOW_OUTGOING_BEAM,
                title = "Block NFC Beam",
                description = "No outbound NFC file push.",
                warning = null,
                severity = Severity.SAFE,
                inSafePreset = true,
            ),
            Rule(
                key = UserManager.DISALLOW_CONFIG_DATE_TIME,
                title = "Lock date & time",
                description = "Clock and timezone frozen.",
                warning = null,
                severity = Severity.SAFE,
                inSafePreset = true,
            ),
            Rule(
                key = UserManager.DISALLOW_MOUNT_PHYSICAL_MEDIA,
                title = "Block USB / SD mount",
                description = "External storage / USB-OTG drives won't mount.",
                warning = null,
                severity = Severity.SAFE,
                inSafePreset = true,
            ),

            // --- FRAGILE (opt-in only, may affect owner usage) ---
            Rule(
                key = UserManager.DISALLOW_CONFIG_WIFI,
                title = "Block Wi-Fi config",
                description = "Can't add/switch Wi-Fi networks.",
                warning = "You won't be able to change Wi-Fi either.",
                severity = Severity.FRAGILE,
                inSafePreset = false,
            ),
            Rule(
                key = UserManager.DISALLOW_CONFIG_BLUETOOTH,
                title = "Block Bluetooth config",
                description = "No pairing/unpairing of BT devices.",
                warning = "May interfere with pairing new watches.",
                severity = Severity.FRAGILE,
                inSafePreset = false,
            ),
            Rule(
                key = UserManager.DISALLOW_BLUETOOTH,
                title = "Disable Bluetooth entirely",
                description = "Turns BT off and blocks re-enabling.",
                warning = "Breaks Bluetooth Guard — do not combine.",
                severity = Severity.FRAGILE,
                inSafePreset = false,
            ),
            Rule(
                key = UserManager.DISALLOW_CONFIG_LOCATION,
                title = "Block location config",
                description = "Location services toggle frozen.",
                warning = "Can break GPS capture if location is off.",
                severity = Severity.FRAGILE,
                inSafePreset = false,
            ),
            Rule(
                key = UserManager.DISALLOW_CONFIG_VPN,
                title = "Block VPN config",
                description = "Can't add/modify VPN profiles.",
                warning = "Blocks your own VPN changes too.",
                severity = Severity.FRAGILE,
                inSafePreset = false,
            ),

            // --- DEV-BREAKING (big red warning, excluded from safe preset) ---
            Rule(
                key = UserManager.DISALLOW_DEBUGGING_FEATURES,
                title = "Block ADB & dev options",
                description = "Disables USB debugging and developer options.",
                warning = "BREAKS ADB. Do not enable on your dev device.",
                severity = Severity.DEV_BREAKING,
                inSafePreset = false,
            ),
            Rule(
                key = UserManager.DISALLOW_USB_FILE_TRANSFER,
                title = "Block USB file transfer",
                description = "USB stays at charging-only mode.",
                warning = "Can't pull files off via USB.",
                severity = Severity.DEV_BREAKING,
                inSafePreset = false,
            ),
            Rule(
                key = UserManager.DISALLOW_INSTALL_APPS,
                title = "Block installing apps",
                description = "No new apps from any source.",
                warning = "Blocks Play Store / F-Droid / sideload all at once.",
                severity = Severity.DEV_BREAKING,
                inSafePreset = false,
            ),
            Rule(
                key = UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
                title = "Block unknown-source installs",
                description = "Sideloading APKs disabled.",
                warning = "You won't be able to install WatchGuard updates manually.",
                severity = Severity.DEV_BREAKING,
                inSafePreset = false,
            ),
            Rule(
                key = UserManager.DISALLOW_APPS_CONTROL,
                title = "Block force-stop / clear data",
                description = "Apps can't be force-stopped or have data cleared.",
                warning = "Prevents force-stop on WatchGuard itself too — but blocks your own debugging.",
                severity = Severity.DEV_BREAKING,
                inSafePreset = false,
            ),
            Rule(
                key = UserManager.DISALLOW_UNINSTALL_APPS,
                title = "Block uninstalling apps",
                description = "No app uninstalls via settings.",
                warning = "You'll have to disable this to uninstall anything.",
                severity = Severity.DEV_BREAKING,
                inSafePreset = false,
            ),
        )
    }
}
