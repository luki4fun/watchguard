package me.watchguard.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import me.watchguard.app.ui.theme.WatchGuardTheme
import me.watchguard.app.ui.screens.WatchGuardApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            WatchGuardTheme {
                WatchGuardApp()
            }
        }
    }
}
