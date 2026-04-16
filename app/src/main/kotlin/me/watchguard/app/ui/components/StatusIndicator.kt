package me.watchguard.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import me.watchguard.app.service.GuardState
import me.watchguard.app.ui.theme.StatusGreen
import me.watchguard.app.ui.theme.StatusBlue
import me.watchguard.app.ui.theme.StatusGrey
import me.watchguard.app.ui.theme.StatusRed
import me.watchguard.app.ui.theme.StatusYellow

@Composable
fun StatusIndicator(
    state: GuardState,
    modifier: Modifier = Modifier,
) {
    val color by animateColorAsState(
        targetValue = when (state) {
            is GuardState.Connected -> StatusGreen
            is GuardState.Observing -> StatusBlue
            is GuardState.GracePeriod -> StatusYellow
            is GuardState.AlarmActive -> StatusRed
            is GuardState.Disconnected -> StatusRed
            is GuardState.Connecting -> StatusYellow
            is GuardState.Idle -> StatusGrey
        },
        label = "statusColor"
    )

    val isPulsing = state is GuardState.AlarmActive || state is GuardState.GracePeriod
    val transition = rememberInfiniteTransition(label = "pulse")
    val pulseAlpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = if (isPulsing) 0.3f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(600),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulseAlpha"
    )

    val statusText = when (state) {
        is GuardState.Idle -> "Guard Off"
        is GuardState.Observing -> "Observing"
        is GuardState.Connecting -> "Connecting..."
        is GuardState.Connected -> "Connected"
        is GuardState.Disconnected -> "Disconnected"
        is GuardState.GracePeriod -> {
            val secs = (state.remainingMs / 1000).coerceAtLeast(0)
            "Alarm in ${secs}s"
        }
        is GuardState.AlarmActive -> "ALARM ACTIVE"
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(80.dp)
                .alpha(if (isPulsing) pulseAlpha else 1f)
                .background(color, CircleShape)
        )
        Text(
            text = statusText,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
}
