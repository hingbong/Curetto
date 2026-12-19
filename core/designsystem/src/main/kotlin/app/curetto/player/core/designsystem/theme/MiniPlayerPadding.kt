package app.curetto.player.core.designsystem.theme

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.dp

/**
 * Dynamic bottom content inset matching the currently visible MiniPlayer height.
 * Screens with scrollable content consume this instead of hardcoding a fixed dp clearance.
 */
val LocalMiniPlayerPadding = compositionLocalOf { 0.dp }
