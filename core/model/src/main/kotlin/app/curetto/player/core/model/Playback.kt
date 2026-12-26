package app.curetto.player.core.model

data class LrcLine(
    val startTimeMs: Long,
    val primaryText: String,
    val secondaryText: String? = null,
    val transliterationText: String? = null,
    val endTimeMs: Long? = null
)

enum class RepeatMode {
    OFF,
    ALL,
    ONE
}

enum class PlayOrderMode {
    SEQUENTIAL,
    SHUFFLE,
    SMART_PICK
}

enum class GridDensity {
    COMPACT,
    STANDARD,
    RELAXED
}

enum class ArtworkColorMode {
    VIBRANT_FIRST,
    SYSTEM_DYNAMIC
}

data class UserPreferences(
    val whitelistPaths: List<String> = listOf("Music/sync/"),
    val audioOffloading: Boolean = true,
    val artworkColorMode: ArtworkColorMode = ArtworkColorMode.VIBRANT_FIRST,
    val gridDensity: GridDensity = GridDensity.STANDARD,
    val pinyinFallbackForHan: Boolean = false,
    val trackSortField: TrackSortField = TrackSortField.TITLE,
    val trackSortDirection: SortDirection = SortDirection.ASCENDING,
    val albumSortField: AlbumSortField = AlbumSortField.TITLE,
    val albumSortDirection: SortDirection = SortDirection.ASCENDING,
    val artistSortField: ArtistSortField = ArtistSortField.NAME,
    val artistSortDirection: SortDirection = SortDirection.ASCENDING,
    val playlistSortField: PlaylistSortField = PlaylistSortField.NAME,
    val playlistSortDirection: SortDirection = SortDirection.ASCENDING
)

data class SleepTimerState(
    val isActive: Boolean = false,
    val remainingMs: Long = 0L,
    val stopAfterCurrentTrack: Boolean = false
)

data class PlaybackState(
    val currentTrack: TrackSummary? = null,
    val queue: List<TrackSummary> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val playOrderMode: PlayOrderMode = PlayOrderMode.SEQUENTIAL,
    val shuffleEnabled: Boolean = playOrderMode != PlayOrderMode.SEQUENTIAL,
    val sleepTimer: SleepTimerState = SleepTimerState()
)
