package app.curetto.player.core.designsystem.component

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.curetto.player.core.designsystem.theme.LocalMiniPlayerPadding

/**
 * SnackbarHost that lifts itself above the floating MiniPlayer when one is visible.
 * Uses [LocalMiniPlayerPadding] so screens with no active track keep the default position.
 */
@Composable
fun CurettoSnackbarHost(hostState: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(
        hostState = hostState,
        modifier = modifier.padding(bottom = LocalMiniPlayerPadding.current)
    )
}
