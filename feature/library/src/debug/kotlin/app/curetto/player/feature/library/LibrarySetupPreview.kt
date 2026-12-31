package app.curetto.player.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.theme.CurettoTheme
import app.curetto.player.core.model.ScanProgress

@Composable
fun LibrarySetupPreview(
    hasFolders: Boolean = true,
    onOpenPlaylists: () -> Unit = {},
    onAppSettings: () -> Unit = {}
) {
    CurettoTheme {
        LibrarySetupCard(
            step = librarySetupStep(hasFolders, hasPermission = false, denied = true),
            scanProgress = ScanProgress(),
            settingsFailed = false,
            onGrant = {},
            onAppSettings = onAppSettings,
            onTriggerScan = {},
            onOpenSettings = {},
            onOpenPlaylists = onOpenPlaylists,
            bottomPadding = 16.dp
        )
    }
}
