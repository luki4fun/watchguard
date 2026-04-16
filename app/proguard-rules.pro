# Keep BLE GATT callback (called by framework via reflection)
-keep class me.watchguard.app.bluetooth.BluetoothTetherMonitor$gattCallback$* { *; }

# Keep Companion Device Service (bound by system)
-keep class me.watchguard.app.service.CompanionPresenceService { *; }

# Keep Device Admin receiver (bound by system via DevicePolicyManager)
-keep class me.watchguard.app.admin.WatchGuardAdmin { *; }

# Keep AlarmActivity (launched via full-screen intent)
-keep class me.watchguard.app.alarm.AlarmActivity { *; }

# Keep SIM change receiver (registered in manifest)
-keep class me.watchguard.app.receiver.SimChangeReceiver { *; }

# Keep Boot receiver (registered in manifest)
-keep class me.watchguard.app.receiver.BootReceiver { *; }

# Keep Watchdog receiver (triggered by AlarmManager)
-keep class me.watchguard.app.receiver.WatchdogReceiver { *; }

# Jakarta Mail / JavaMail — reflective class loading for providers, content handlers
-keep class com.sun.mail.** { *; }
-keep class javax.mail.** { *; }
-keep class javax.activation.** { *; }
-keep class com.sun.activation.** { *; }
-keep class myjava.awt.datatransfer.** { *; }
-dontwarn com.sun.mail.**
-dontwarn javax.mail.**
-dontwarn javax.activation.**
-dontwarn java.beans.**
-dontwarn myjava.awt.datatransfer.**
