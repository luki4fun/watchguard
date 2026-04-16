# WatchGuard

A serious anti-theft alarm for Android — **no Google Services, no cloud, no telemetry**. Your BLE wearable is the key; if it leaves your body, the phone screams, locks, photographs the thief, and emails you the evidence.

Built because the mainstream options all require trusting exactly the parties you don't want to trust: Google's Find My Device needs a Google account and ships telemetry, Apple's equivalent is closed-source security-through-obscurity, and every third-party "anti-theft" app funnels your location to someone else's server. WatchGuard does the job with the device's own hardware, standard AOSP Device Owner APIs, and an SMTP server you already own.

> **Status:** functional but rough. Tested on Pixel 9 / GrapheneOS. Requires Device Owner provisioning via ADB.

---

## What it does

When your paired wearable drops out of Bluetooth range (or your SIM is yanked, or too many wrong PINs are entered), after a configurable grace period:

1. **Locks the screen** with a random 6-digit PIN.
2. **Kiosks the device** via Lock Task Mode — blocks the power menu, status bar, navigation, recents, and volume keys.
3. **Screams** on the alarm stream at max volume, with a volume observer that re-raises anything a thief tries to mute. Audio focus loss triggers re-request. Playback health-checks every 5 s.
4. **Vibrates** continuously and **strobes the flashlight**.
5. **Photographs** whoever's holding the phone (front camera, Camera2, saved to app-private storage).
6. **Tracks GPS** for the duration of the alarm.
7. **Exfiltrates** photo + reason + OpenStreetMap location link to the owner via SMTP and/or SMS, with connectivity-aware retry so the mail still goes out when the network comes back.

Dismissal requires either the paired watch reconnecting over BLE, or the owner's Recovery PIN entered via a hidden long-press on the alarm screen. Force-reboot doesn't help — the alarm re-triggers on boot.

---

## Features

### Core
- **BLE tether monitoring** of multiple wearables and FMDN beacons (with custom EID derivation for rotating-MAC trackers).
- **Basic Observation mode** — SIM-removal and failed-password detection without needing any paired device.
- **Grace period** configurable per-install (default 30 s) so you can step out of range briefly.
- **Recovery PIN** (SHA-256 hashed) as the universal fallback dismissal.
- **Boot recovery** — alarm state is persisted, so battery pull or forced reboot doesn't stop the alarm.
- **Watchdog** — AlarmManager-based self-restart if the service is killed during an active alarm.

### Hardening (Device Owner only)
- **Restart Protection** — persistent `DISALLOW_SAFE_BOOT` + `DISALLOW_FACTORY_RESET`. One tap to enable, Recovery PIN to disable.
- **Advanced Hardening screen** — 21 opt-in `UserManager.DISALLOW_*` restrictions grouped by severity (Safe / Fragile / Dev-breaking). Safe preset, clear-all, and a red "nuke all" button with confirmation.
- **Factory-reset + safe-boot** also blocked during an active alarm regardless of the persistent toggle.

### Notifications (Google-free)
- **SMTP** — any STARTTLS / SSL server. Photo attached, OSM link in the body, retries with exponential backoff and `ConnectivityManager` callback until the alarm is dismissed. Bring your own mail server.
- **SMS** — text-only, multipart-aware, fires in parallel with email if both are configured.
- Both optional. Both credentials stored app-private; trust boundary is device unlock.

### Anti-tamper
- Power-menu blocked during alarm (Lock Task Mode, `LOCK_TASK_FEATURE_NONE`).
- Volume keys intercepted; volume observer re-raises.
- SIM polling (every 3 s) catches hot-swap attempts.
- Failed-password monitoring via `DeviceAdminReceiver` triggers alarm after 5 failures.
- `WatchdogReceiver` restarts the service from a dead state.

---

## Requirements

- Android **13+ (SDK 33+)**, targetSdk 35.
- A BLE wearable or FMDN beacon (trackers like UGREEN FineTrack G work).
- **Device Owner** provisioning — the app must be set as Device Owner via ADB before first launch.
- ADB + a computer for initial provisioning.
- USB debugging enabled on the phone (you'll disable it again once setup is done).

Stock Android, GrapheneOS, LineageOS — all work. (GrapheneOS disables escrow tokens, so random-PIN-locking falls back to a plain `lockNow()`; everything else is identical.)

---

## Install & provisioning

### 1. Build and install the debug APK

```bash
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

### 2. Provision as Device Owner

**Do this before opening the app for the first time.** Device Owner is required for Lock Task Mode, setting a random PIN on alarm, clearing the PIN on dismissal, and the hardening restrictions.

Android refuses to set a Device Owner if any accounts are present. If you have Google or other accounts on the device:

1. Go to **Settings > Accounts**
2. Remove **all** accounts temporarily.
3. Run:

   ```bash
   adb shell dpm set-device-owner me.watchguard.app/.admin.WatchGuardAdmin
   ```

4. Re-add your accounts afterward — they work fine alongside Device Owner.

Verify:

```bash
adb shell dumpsys device_policy | grep "Device Owner"
```

You should see `me.watchguard.app` listed.

---

## Configure the app

Open WatchGuard and work through the home + settings screens.

### Recovery PIN
Set a recovery PIN first — it's the fallback dismissal if your watch battery dies and the universal key that gates every PIN-protected action in the app. Keep it secret.

### Pair a watch (Bluetooth Guard)
Tap the device card on Home to scan for BLE devices and select your wearable. Multiple devices can be paired; the alarm fires only when **all** of them are out of range past the grace period.

### Grace period
`Settings > Grace period` (default 30 s). How long after the last device disconnects before the alarm triggers.

### Enable protection
Home has two independent toggles:
- **Basic Observation** — SIM-removal + failed-password monitoring. No BLE devices needed.
- **Bluetooth Guard** — full tether monitoring. Requires at least one paired device.

Either one requires a recovery PIN. Stopping Bluetooth Guard while Basic Observation is on falls back to observation rather than stopping entirely.

### Restart Protection (optional)
Toggle on Home. Persistently blocks safe boot and factory reset (`DISALLOW_SAFE_BOOT` + `DISALLOW_FACTORY_RESET`). Enabling is one tap; disabling requires the Recovery PIN. Survives reboot.

Note: Android has no public API to block the normal power-menu restart outside an active alarm — only safe boot and factory reset are covered persistently. During an alarm, the entire power menu is blocked via Lock Task Mode.

### Alarm Notifications — SMTP + SMS (optional)

`Settings > Alarm Notifications` (PIN-gated). Configure either or both — if both are configured, both fire on every alarm.

**SMTP (email with photo + location link).** Any standard STARTTLS or SSL SMTP server works. Fields: host, port, security (`starttls` / `ssl` / `none`), username, password, from, to (comma-separated). Use **Send test email** to verify. Credentials are stored in app-private storage; the trust boundary is device unlock — anyone who unlocks the phone can read them.

**SMS (text-only).** Enter recipient numbers (comma-separated, international format like `+49...`). Android prompts for the `SEND_SMS` runtime permission the first time. Use **Send test SMS** to verify. SMS messages are text-only (reason + OpenStreetMap link); photo attachments go only via SMTP.

### Advanced Hardening (optional)

`Settings > Advanced Hardening` (PIN-gated). Enables Device Owner `UserManager.DISALLOW_*` user restrictions grouped by severity:

- **Safe** — anti-theft restrictions with no development impact (airplane mode, mobile network config, data roaming, tethering config, add/remove users, modify accounts, NFC Beam, date/time, USB/SD mount). Recommended.
- **Fragile** — may affect owner usage (Wi-Fi config, Bluetooth config/toggle, location config, VPN config). Read the warning on each.
- **Dev-breaking** — includes ADB/USB-debugging, USB file transfer, app install/uninstall, force-stop. **Do not enable on your own development device.**

Buttons: **Safe preset** enables all Safe rules in one tap; **Clear all** disables every managed rule; **Nuke all (dangerous)** enables every rule including dev-breaking ones (confirmation required).

Restrictions persist across reboot. Safe boot and factory reset are intentionally absent from this screen — they're owned by the Restart Protection toggle on Home.

### Disable USB debugging

Once everything is set up, turn USB debugging off in Developer Options. If it's left on, a thief with a computer could use ADB to bypass the protection.

(If you plan to keep developing against this device, leave it enabled and do **not** turn on `DISALLOW_DEBUGGING_FEATURES` in Advanced Hardening.)

---

## How it works at runtime

When the alarm triggers (watch disconnects + grace expires, SIM removed, or 5 failed password attempts):

1. A random 6-digit PIN is set on the device lock screen.
2. `AlarmActivity` takes over in Lock Task Mode — power-menu long-press, status bar, nav buttons, and volume keys are all neutralized.
3. Audio plays at max on `STREAM_ALARM` with a volume observer that re-raises anything a thief lowers. Audio focus loss triggers re-request. Playback health-check every 5 s.
4. Continuous vibration + flashlight strobe.
5. Front-camera photo via Camera2, saved to app-private storage.
6. GPS + network provider tracking for the alarm's duration.
7. If configured, SMTP (photo + OSM link + reason) and/or SMS (text-only with the same link) fire to the configured recipients. Email retries with exponential backoff + `ConnectivityManager`-driven wake-up until the alarm is dismissed.

The alarm can only be dismissed two ways:

- **Watch reconnection** — any paired device comes back in BLE range.
- **Recovery PIN** — long-press on the alarm screen to reveal PIN entry.

If the device is force-restarted (battery pull, 10-second power hold), the alarm re-triggers automatically on boot. `GuardService.stopGuard()` is blocked while the alarm is active.

---

## Architecture

Single-module Kotlin + Jetpack Compose, `minSdk 33`, `targetSdk 35`, Java 17. Namespace `me.watchguard.app`.

### State-driven foreground service

`GuardService` is the core — a foreground service managing a `GuardState` sealed class (`Idle`, `Observing`, `Connecting`, `Connected`, `Disconnected`, `GracePeriod`, `AlarmActive`) exposed via `StateFlow`. The UI binds to the service and renders reactively.

Two protection modes run independently:

- **Basic Observation** (`Observing`) — lightweight; SIM polling + failed-password monitoring only. No Bluetooth devices required.
- **Bluetooth Guard** (`Connecting` / `Connected` / `Disconnected`) — full BLE monitoring on top of basic observation. Requires paired devices.

Stopping Bluetooth Guard while Basic Observation is on falls back to `Observing` instead of stopping the service. `WatchGuardPrefs.anyProtectionEnabled` is `true` if either mode is active.

### Component tree

```
GuardService
├── SIM polling                 (TelephonyManager, 3 s interval)
├── BluetoothTetherMonitor      (GATT + grace period per device)
├── BeaconPresenceMonitor       (passive scan, FMDN EID)
├── EmergencyAlarmHandler       (STREAM_ALARM, vibration, torch, volume enforcement)
├── DeviceOwnerManager          (Lock Task, random PIN, restart protection)
├── DpmHardeningManager         (opt-in DPM user restrictions)
├── ThiefCameraCapture          (front camera via Camera2)
├── AlarmLocationTracker        (GPS + network provider)
└── AlarmNotifier               (SMTP + SMS fan-out with retry)
```

### Anti-tamper layers

- **SIM polling** — `TelephonyManager.getSimState()` every 3 s while any protection mode is active. Triggers alarm on `SIM_STATE_ABSENT` transition. The manifest-declared `SimChangeReceiver` is a fallback only — the `SIM_CARD_STATE_CHANGED` broadcast requires `READ_PRIVILEGED_PHONE_STATE` (system apps only), so the in-service poller is primary.
- **WatchdogReceiver** — AlarmManager-based watchdog (every 15 s) restarts `GuardService` if killed during an active alarm. Routes to `startObservation()` or `startGuard()` depending on available devices. Self-cancels on dismissal.
- **BootReceiver** — re-triggers alarm on boot if `alarmWasActive` was persisted; also restarts basic observation if `basicObservationEnabled`.
- **WatchGuardAdmin** (`DeviceAdminReceiver`) — monitors failed password attempts, triggers alarm after 5 failures if `anyProtectionEnabled`.
- **EmergencyAlarmHandler** — volume observer resets volume to max if lowered; audio focus listener re-requests on loss; 5-second health check restarts playback.
- **Restart Protection** (`DeviceOwnerManager.setRestartProtection` + `restartProtectionEnabled` pref) — persistent `DISALLOW_SAFE_BOOT` + `DISALLOW_FACTORY_RESET`. Alarm-scope `setFactoryResetProtection(false)` is suppressed when this flag is on so alarm end doesn't drop persistent restrictions.
- **DPM Hardening** (`DpmHardeningManager`) — 21 opt-in restrictions grouped `SAFE` / `FRAGILE` / `DEV_BREAKING`. Safe-boot + factory-reset keys are intentionally excluded (owned by Restart Protection). Restrictions persist across reboot without re-apply.
- **AlarmNotifier** (`notify/`) — on `activateAntiTheft`, fires SMTP (photo attachment + OSM link) and/or SMS (text-only) to configured recipients. Email retries with exponential backoff + `ConnectivityManager` callback until dismissed. SMS uses the platform queue. Reason strings propagate via `EXTRA_ALARM_REASON` (`SIM card removed`, `repeated failed password attempts`, `external trigger`, `watch disconnected`).

### CompanionDeviceManager integration

`CompanionPresenceService` receives system `onDeviceAppeared` / `onDeviceDisappeared` callbacks and forwards them to `GuardService` via intent actions. `CompanionManager` handles the CDM association flow.

### UI

Compose + Material3. Routes defined in `WatchGuardApp.kt`:

- `HomeScreen` — status indicator, Basic Observation toggle, Restart Protection toggle (PIN-gated disable), Bluetooth Guard toggle, paired devices, captures nav.
- `SettingsScreen` — recovery PIN, alarm tone, grace period, test alarm, entries for `NotificationSettingsScreen` and `HardeningScreen`.
- `NotificationSettingsScreen` — PIN-gated. SMTP card (host/port/security/user/pass/from/to + test-send) and SMS card (recipients + test-send + auto-request `SEND_SMS` permission).
- `HardeningScreen` — PIN-gated. Grouped DPM rule toggles with severity-colored warnings + safe-preset / clear-all / nuke-all buttons.
- `ScannerScreen`, `BeaconImportScreen`, `CapturesScreen` — pairing and capture review.

Service binding happens in the `WatchGuardApp` composable. Reusable `RecoveryPinPromptDialog` (verify-only; distinct from the setup-flow dialog in `SettingsScreen`) lives in `ui/components/`.

### Persistence

`WatchGuardPrefs` wraps `SharedPreferences` with Flow-based observation. Multiple paired devices are stored as a JSON array (with a legacy single-device migration). Recovery PIN is stored as a SHA-256 hash. A 32-byte password-reset escrow token is generated once and persisted as Base64. Key flags:

- `guardEnabled` — Bluetooth Guard on/off.
- `basicObservationEnabled` — SIM / password monitoring on/off.
- `restartProtectionEnabled` — persistent safe-boot + factory-reset block.
- `alarmWasActive` — boot-recovery marker.
- `anyProtectionEnabled` — convenience: `guardEnabled || basicObservationEnabled`.

Additional pref groups:

- **SMTP**: `smtpEnabled`, `smtpHost`, `smtpPort`, `smtpSecurity`, `smtpUsername`, `smtpPassword`, `smtpFrom`, `smtpTo`. Plaintext in app-private prefs — trust boundary is device unlock.
- **SMS**: `smsEnabled`, `smsRecipients`.
- **DPM hardening**: one bool per rule, keyed `hardening_<UserManager.DISALLOW_*>` via `getHardeningEnabled` / `setHardeningEnabled`. Rule catalog lives in `DpmHardeningManager.RULES`.

### GrapheneOS compatibility

GrapheneOS disables escrow tokens. The app handles this gracefully — Lock Task Mode still works but PIN lock falls back to `lockNow()` without setting a random PIN. DPM user restrictions (Restart Protection + DPM Hardening) are standard AOSP APIs and work unchanged on GrapheneOS.

### ProGuard

Release builds use ProGuard. Rules in `app/proguard-rules.pro` preserve classes accessed via framework reflection or system binding: GATT callbacks, `CompanionPresenceService`, `WatchGuardAdmin`, `AlarmActivity`, all broadcast receivers. Jakarta Mail (`javax.mail.*`, `javax.activation.*`, `com.sun.mail.*`, `com.sun.activation.*`, `myjava.awt.datatransfer.*`) is kept wholesale because its provider / content-handler loading uses reflection on the classpath. **Any new receiver, system-bound service, or class referenced via reflection must be added to the ProGuard rules.**

### Notable dependencies

- `com.sun.mail:android-mail:1.6.7` + `com.sun.mail:android-activation:1.6.7` — Jakarta Mail Android port for SMTP (uses the `javax.mail` namespace, not `jakarta.mail`). Requires `packaging.resources.excludes` for duplicate META-INF/NOTICE files (configured in `app/build.gradle.kts`).
- `org.jetbrains.kotlinx:kotlinx-coroutines-android` — async send + `ConnectivityManager`-driven retry in `AlarmNotifier`.
- `org.bouncycastle:bcprov-jdk18on` — FMDN EID EC point math.

---

## Honest limits

- **Power button long-press cannot be blocked outside Lock Task Mode.** Device Owner has no public API for it. During an alarm you're fine; persistently, only safe boot and factory reset are blockable.
- **Hardware force-off (10-second power hold) is never blockable.** Nothing on stock Android can stop that. Boot recovery re-triggers the alarm.
- **Credentials stored app-private plaintext.** Android file-based encryption protects data at rest; once the device is unlocked, anyone with unlock access can read SMTP credentials.
- **SMS and SIM-removal alarm conflict** — if the thief pulls the SIM, outbound SMS from that SIM is dead. SMTP still works over Wi-Fi / another carrier.
- **Not a replacement for full-disk encryption, a strong lockscreen PIN, and a sensible lock timeout.** This is the last line of defense when all of those still get bypassed.

---

## Threat model

Designed for **opportunistic physical theft** — snatcher, pickpocket, lost-and-found abuse. Good against someone who walks away with your phone and expects to either unlock it or wipe it for resale.

**Not designed for:**
- Nation-state adversaries with JTAG, chip-off, or custom firmware tools.
- Supply-chain attacks on the APK itself — build it from source.
- Adversaries who have your Recovery PIN.

---

## Troubleshooting

**"Not allowed to set device owner" error.** Remove all accounts from the device (Settings > Accounts). On GrapheneOS, ensure no other profiles exist. The device must not already have a Device Owner.

**Alarm doesn't trigger Lock Task Mode.** Verify Device Owner is set: `adb shell dumpsys device_policy | grep "Device Owner"`. Check the app shows "Anti-Theft Protection: Active" on Home.

**Password token not active.** Unlock the device once after first launch — the password reset token needs the user to authenticate at least once after it's set.

**SMTP test email fails.** Verify host / port / security match your provider (common combos: `starttls` on 587, `ssl` on 465). If the server uses an app-password or token instead of your account password, paste that. Check network connectivity. The alarm flow retries automatically on failure; only the Test button surfaces the error synchronously.

**SMTP test fails with `EPERM (Operation not permitted)` in logcat (`java.net.SocketException`).** You're on GrapheneOS — the per-app **Network** permission is revoked by default for new installs. Open `Settings > Apps > WatchGuard > Permissions` and grant **Network**. Retry the test email.

**SMS test says "No recipients or permission".** Grant `SEND_SMS` when prompted, or enable it manually under system app permissions. Recipient list must be comma-separated international-format numbers. Device must have a SIM card with SMS capability (alarm-on-SIM-removal is mutually exclusive with sending SMS from that same SIM — if the SIM gets pulled, only SMTP remains).

**I enabled a dev-breaking hardening toggle and now ADB is gone.** Enter your Recovery PIN in `Settings > Advanced Hardening`, toggle the specific restriction off, or hit **Clear all**. If you can no longer launch the app, factory reset is the last resort (and is itself blocked if Restart Protection is on — disable that first).

---

## Removing Device Owner

To uninstall the app or drop Device Owner privileges:

```bash
adb shell dpm remove-active-admin me.watchguard.app/.admin.WatchGuardAdmin
```

Or factory reset.

---

## Release builds

- JDK 17 (ships with Android Studio, or install separately)
- Android SDK with build-tools and platform 35
- `keytool` (included with JDK)
- `apksigner` (included with Android SDK build-tools)

## 1. Generate a Signing Keystore

Create a directory for the keystore and generate it:

```bash
mkdir -p keystore

keytool -genkeypair \
  -alias watchguard \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000 \
  -storetype JKS \
  -keystore keystore/watchguard-release.jks
```

You'll be prompted for:
- **Keystore password** — choose a strong password, store it securely
- **Key password** — can be the same as keystore password
- **Name, organization, etc.** — fill in or leave blank for personal use

**Keep this keystore file safe and backed up.** If you lose it, you cannot update your app on the Play Store. The keystore is gitignored and will not be committed.

## 2. Configure Signing

Copy the example properties file and fill in your values:

```bash
cp keystore.properties.example keystore.properties
```

Edit `keystore.properties`:

```properties
storeFile=keystore/watchguard-release.jks
storePassword=your_keystore_password
keyAlias=watchguard
keyPassword=your_key_password
```

The path in `storeFile` is relative to the `app/` directory. If your keystore is at the project root under `keystore/`, use `../keystore/watchguard-release.jks`, or use an absolute path.

> **Note:** `keystore.properties` is gitignored — your passwords will not be committed.

## 3. Build a Signed Release APK

Using the build script:

```bash
./build.sh release
```

Or directly with Gradle:

```bash
./gradlew assembleRelease
```

Output: `app/build/outputs/apk/release/app-release.apk`

## 4. Verify the Signature

```bash
# Using apksigner (in Android SDK build-tools)
apksigner verify --verbose app/build/outputs/apk/release/app-release.apk

# Or using jarsigner
jarsigner -verify -verbose -certs app/build/outputs/apk/release/app-release.apk
```

## 5. Install Locally

```bash
adb install app/build/outputs/apk/release/app-release.apk
```

Or use the build script shortcut:

```bash
./build.sh release --install
```

---

## Contributing

Issues and PRs welcome.

Build: `./gradlew assembleDebug`. Lint: `./gradlew lint`. Tests: `./gradlew test` / `./gradlew connectedAndroidTest`.

**Any new receiver, system-bound service, or class referenced via reflection must be added to the ProGuard rules** (see the Architecture > ProGuard section above).

---

## License

Not yet specified. Add one before publishing.
