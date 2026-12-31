package app.curetto.player.feature.player

import androidx.compose.runtime.Composable
import app.curetto.player.core.designsystem.theme.CurettoTheme
import app.curetto.player.core.model.PlayOrderMode
import app.curetto.player.core.model.TrackSummary

@Composable
fun QueuePreview(queueSize: Int = 60, currentIndex: Int = 42, onClear: () -> Unit = {}) {
    val song = TrackSummary(
        fileId = 1L,
        trackFingerprint = "",
        semanticKey = "",
        contentUri = "",
        relativePath = "",
        fileName = "",
        title = "夜の散歩",
        sortKey = null,
        albumKey = "",
        albumName = "",
        albumArtists = emptyList(),
        artists = listOf("ミドリ"),
        genres = emptyList(),
        year = null,
        trackNumber = null,
        discNumber = null,
        durationMs = 208_000L,
        format = "FLAC",
        sampleRate = 44_100,
        bitRate = 0,
        bitDepth = 16,
        hasArtwork = false,
        isHiRes = false,
        dateAddedMs = 0L,
        isExcluded = false,
        isForceIncluded = false
    )
    CurettoTheme(darkTheme = true) {
        QueueBottomSheet(
            queue = List(queueSize) { song },
            queueEntryIds = (1L..queueSize.toLong()).toList(),
            currentIndex = currentIndex,
            playOrderMode = PlayOrderMode.SHUFFLE,
            onDismiss = {},
            onSelect = { _, _, _ -> },
            onRemove = { _, _, _ -> },
            onCyclePlayOrderMode = {},
            onClear = onClear
        )
    }
}
