package app.curetto.player.core.model

/**
 * Lightweight list projection of a track. Physical [fileId] values are device-local and
 * must never be used as permanent keys for statistics or playlists; use
 * [trackFingerprint] or [semanticKey] instead.
 */
data class TrackSummary(
    val fileId: Long,
    val trackFingerprint: String,
    val semanticKey: String,
    val contentUri: String,
    val relativePath: String,
    val fileName: String,
    val title: String,
    val sortKey: String?,
    val artistSortKey: String? = null,
    val albumKey: String,
    val albumName: String,
    val albumArtists: List<String>,
    val artists: List<String>,
    val genres: List<String>,
    val year: Int?,
    val trackNumber: Int?,
    val discNumber: Int?,
    val durationMs: Long,
    val format: String,
    val sampleRate: Int,
    val bitRate: Int,
    val bitDepth: Int,
    val hasArtwork: Boolean,
    val isHiRes: Boolean,
    val dateAddedMs: Long,
    val isExcluded: Boolean,
    val isForceIncluded: Boolean
)

/** One paged songs row carrying its optional inline section header (1:1 with Room paging rows). */
data class PagedTrackItem(val track: TrackSummary, val sectionHeader: String?)

data class TrackDetail(
    val summary: TrackSummary,
    val sizeBytes: Long,
    val embeddedLyrics: String?,
    val externalLrcUri: String?,
    val excludedByRuleId: Long?,
    val lyricsInfo: LyricsInfo = LyricsInfo()
)

/** Where the lyrics displayed for a track come from. */
enum class LyricsSource {
    EXTERNAL_LRC,
    EXTERNAL_TTML,
    EXTERNAL_TXT,
    EMBEDDED,
    NONE
}

/**
 * Effective lyrics source resolved with the same precedence used when loading lyrics.
 * [hasExternalLrc] reports whether an external lyrics file (`.lrc`, `.ttml` or `.txt`) is bound;
 * [hasEmbeddedLyrics] reports whether the embedded lyrics parse to at least one line.
 */
data class LyricsInfo(
    val source: LyricsSource = LyricsSource.NONE,
    val hasExternalLrc: Boolean = false,
    val hasEmbeddedLyrics: Boolean = false,
    val externalCount: Int = 0,
    val activeFileName: String? = null,
    val isManualSelection: Boolean = false,
    val isTimed: Boolean = false,
    val offsetMs: Long = 0L
)

data class AlbumSummary(
    val albumKey: String,
    val albumName: String,
    val displayArtist: String,
    val year: Int?,
    val trackCount: Int,
    val totalDurationMs: Long,
    val artworkUri: String?,
    val hasHiResTrack: Boolean
)

data class ArtistSummary(
    val name: String,
    val sortKey: String,
    val trackCount: Int,
    val albumCount: Int,
    val artworkUri: String?
)

data class FolderSummary(val relativePath: String, val folderName: String, val trackCount: Int)
