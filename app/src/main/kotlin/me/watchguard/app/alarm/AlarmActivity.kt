package me.watchguard.app.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.watchguard.app.prefs.WatchGuardPrefs
import me.watchguard.app.service.GuardService

class AlarmActivity : ComponentActivity() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var vibrator: Vibrator? = null

    private val dismissReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_DISMISS) {
                Log.i(TAG, "Received dismiss broadcast — exiting Lock Task Mode")
                exitAlarm()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Show over lock screen and keep screen on
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Enter Lock Task Mode (must be whitelisted by Device Owner)
        try {
            startLockTask()
            Log.i(TAG, "Entered Lock Task Mode")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to enter Lock Task Mode", e)
        }

        // Acquire wake lock
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WatchGuard::Alarm").apply {
            acquire()
        }

        // Start continuous vibration
        vibrator = getSystemService(Vibrator::class.java)
        vibrator?.vibrate(
            VibrationEffect.createWaveform(longArrayOf(0, 800, 400), 0)
        )

        // Register broadcast receiver for dismissal (only from GuardService)
        registerReceiver(dismissReceiver, IntentFilter(ACTION_DISMISS), RECEIVER_NOT_EXPORTED)

        val deviceName = intent.getStringExtra(EXTRA_DEVICE_NAME) ?: "Device"
        val prefs = WatchGuardPrefs(this)

        setContent {
            AlarmScreen(
                deviceName = deviceName,
                onRecoveryPinEntered = { pin ->
                    if (prefs.verifyRecoveryPin(pin)) {
                        Log.i(TAG, "Recovery PIN verified — dismissing alarm")
                        GuardService.dismissAlarmWithRecoveryPin(this@AlarmActivity)
                        exitAlarm()
                        true
                    } else {
                        false
                    }
                }
            )
        }
    }

    private fun exitAlarm() {
        try {
            stopLockTask()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to stop Lock Task Mode", e)
        }
        finish()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE -> true // swallow volume keys
            else -> super.onKeyDown(keyCode, event)
        }
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE -> true
            else -> super.onKeyUp(keyCode, event)
        }
    }

    @Deprecated("Block back navigation")
    override fun onBackPressed() {
        // Block — alarm cannot be dismissed via back button
    }

    override fun onDestroy() {
        super.onDestroy()
        vibrator?.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        try {
            unregisterReceiver(dismissReceiver)
        } catch (_: Exception) {}
    }

    companion object {
        private const val TAG = "WatchGuard:AlarmActivity"
        const val ACTION_DISMISS = "me.watchguard.ALARM_ACTIVITY_DISMISS"
        const val EXTRA_DEVICE_NAME = "device_name"
    }
}

@Composable
private fun AlarmScreen(
    deviceName: String,
    onRecoveryPinEntered: (String) -> Boolean,
) {
    var showPinEntry by remember { mutableStateOf(false) }
    var pinValue by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf(false) }

    val infiniteTransition = rememberInfiniteTransition(label = "alarm_pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.6f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(500),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFB71C1C))
            .pointerInput(Unit) {
                detectTapGestures(
                    onLongPress = {
                        showPinEntry = true
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(32.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = "Alarm",
                tint = Color.White,
                modifier = Modifier
                    .size(120.dp)
                    .alpha(pulseAlpha)
            )

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = "ALARM",
                fontSize = 48.sp,
                fontWeight = FontWeight.Black,
                color = Color.White,
                modifier = Modifier.alpha(pulseAlpha)
            )

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "$deviceName disconnected",
                fontSize = 20.sp,
                color = Color.White.copy(alpha = 0.9f),
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "This device is protected by WatchGuard",
                fontSize = 14.sp,
                color = Color.White.copy(alpha = 0.7f),
                textAlign = TextAlign.Center
            )

            // Hidden PIN entry — revealed by long press
            if (showPinEntry) {
                Spacer(modifier = Modifier.height(32.dp))

                OutlinedTextField(
                    value = pinValue,
                    onValueChange = {
                        pinValue = it
                        pinError = false
                    },
                    label = { Text("Recovery PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (!onRecoveryPinEntered(pinValue)) {
                                pinError = true
                                pinValue = ""
                            }
                        }
                    ),
                    isError = pinError,
                    supportingText = if (pinError) {
                        { Text("Wrong PIN", color = Color.Yellow) }
                    } else null,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = Color.White,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.5f),
                        focusedLabelColor = Color.White,
                        unfocusedLabelColor = Color.White.copy(alpha = 0.7f),
                        cursorColor = Color.White,
                    ),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(0.6f)
                )

                TextButton(
                    onClick = {
                        if (!onRecoveryPinEntered(pinValue)) {
                            pinError = true
                            pinValue = ""
                        }
                    }
                ) {
                    Text("Unlock", color = Color.White)
                }
            }
        }
    }
}
