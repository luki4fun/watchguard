package me.watchguard.app.ui.screens

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import me.watchguard.app.prefs.WatchGuardPrefs
import me.watchguard.app.prefs.WatchGuardPrefs.DeviceType
import me.watchguard.app.service.GuardService
import me.watchguard.app.service.GuardState

@Composable
fun WatchGuardApp() {
    val context = LocalContext.current
    val navController = rememberNavController()
    val prefs = remember { WatchGuardPrefs(context) }

    // Service binding for real-time state
    var guardState by remember { mutableStateOf<GuardState>(GuardState.Idle) }
    var boundService by remember { mutableStateOf<GuardService?>(null) }

    val connection = remember {
        object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                val service = (binder as? GuardService.GuardBinder)?.service
                boundService = service
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                boundService = null
            }
        }
    }

    // Bind to service if running
    DisposableEffect(Unit) {
        val intent = Intent(context, GuardService::class.java)
        context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        onDispose {
            try {
                context.unbindService(connection)
            } catch (_: IllegalArgumentException) {
                // Not bound
            }
        }
    }

    // Collect state from bound service. Keyed on `boundService` so the producer
    // re-subscribes once the binder arrives (instead of being stuck on a dead
    // fallback flow created at first composition).
    val serviceState by produceState<GuardState>(GuardState.Idle, boundService) {
        val svc = boundService
        if (svc != null) {
            svc.state.collect { value = it }
        } else {
            value = GuardState.Idle
        }
    }
    guardState = serviceState

    // Permission request
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* Permissions granted or denied — UI reacts via state */ }

    LaunchedEffect(Unit) {
        permissionLauncher.launch(
            arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.POST_NOTIFICATIONS,
                Manifest.permission.CAMERA,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.READ_PHONE_STATE,
            )
        )
    }

    NavHost(navController = navController, startDestination = "home") {
        composable("home") {
            HomeScreen(
                guardState = guardState,
                onNavigateToScanner = { navController.navigate("scanner") },
                onNavigateToImportBeacon = { navController.navigate("import_beacon") },
                onNavigateToCaptures = { navController.navigate("captures") },
                onNavigateToSettings = { navController.navigate("settings") },
            )
        }
        composable("scanner") {
            ScannerScreen(
                onDeviceSelected = { mac, name, type ->
                    prefs.addPairedDevice(mac, name, type)
                    navController.popBackStack()
                },
                onBack = { navController.popBackStack() },
            )
        }
        composable("import_beacon") {
            BeaconImportScreen(
                onSave = { mac, name, eikHex, curveName ->
                    prefs.addPairedDevice(
                        mac = mac,
                        name = name,
                        type = DeviceType.BEACON,
                        eikHex = eikHex,
                        curveName = curveName,
                    )
                    navController.popBackStack()
                },
                onBack = { navController.popBackStack() },
            )
        }
        composable("captures") {
            CapturesScreen(onBack = { navController.popBackStack() })
        }
        composable("settings") {
            SettingsScreen(
                guardState = guardState,
                onBack = { navController.popBackStack() },
                onNavigateToNotifications = { navController.navigate("notifications") },
                onNavigateToHardening = { navController.navigate("hardening") },
            )
        }
        composable("notifications") {
            NotificationSettingsScreen(onBack = { navController.popBackStack() })
        }
        composable("hardening") {
            HardeningScreen(onBack = { navController.popBackStack() })
        }
    }
}
