package app.curetto.player.feature.player

import androidx.compose.runtime.Composable
import app.curetto.player.core.designsystem.theme.CurettoTheme
import app.curetto.player.core.model.SleepTimerState

@Composable
fun SleepTimerPreview(onSetMinutes: (Int) -> Unit = {}) {
    CurettoTheme {
        SleepTimerDialog(
            sleepTimer = SleepTimerState(isActive = true, remainingMs = 90_000L),
            onDismiss = {},
            onSetMinutes = onSetMinutes,
            onStopAfterCurrentTrack = {},
            onCancel = {}
        )
    }
}
