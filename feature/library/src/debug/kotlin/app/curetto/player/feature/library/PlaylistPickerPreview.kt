package app.curetto.player.feature.library

import androidx.compose.runtime.Composable
import app.curetto.player.core.designsystem.theme.CurettoTheme
import app.curetto.player.core.model.PlaylistSummary
import app.curetto.player.feature.library.components.AddToPlaylistDialog

@Composable
fun PlaylistPickerPreview(onSelect: (Long) -> Unit = {}) {
    val playlists = List(100) { index ->
        val name = if (index == 99) "ソラ" else "Mix $index"
        PlaylistSummary(index.toLong(), index.toString(), name, index, null, 0L)
    }
    CurettoTheme {
        AddToPlaylistDialog(
            playlists = playlists,
            onDismiss = {},
            onSelectPlaylist = onSelect,
            onCreatePlaylist = {}
        )
    }
}
