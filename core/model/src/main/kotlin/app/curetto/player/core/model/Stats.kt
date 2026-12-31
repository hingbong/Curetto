package app.curetto.player.core.model

import java.time.ZoneId

/**
 * Artist name reported when a play event carries no usable artist credit. It is part of the
 * statistics contract rather than of the aggregation implementation, because presentation layers
 * map it to a localized label.
 */
const val UNKNOWN_ARTIST: String = "Unknown Artist"

enum class PlayEndReason {
    UNKNOWN,
    COMPLETED,
    SKIPPED,
    REPLACED,
    STOPPED
}

data class PlayEventRecord(
    val eventUuid: String,
    val trackFingerprint: String,
    val semanticKey: String,
    val titleSnapshot: String,
    val albumKeySnapshot: String,
    val albumNameSnapshot: String,
    val artistsSnapshot: List<String>,
    val startedAtMs: Long,
    val hourOfDay: Int,
    val listenedMs: Long,
    val trackDurationMs: Long,
    val isValidPlay: Boolean,
    val isHiRes: Boolean,
    val isManualSelection: Boolean = false,
    val endReason: PlayEndReason = PlayEndReason.UNKNOWN
)

sealed interface StatsPeriod {
    data object Last7Days : StatsPeriod

    data object ThisMonth : StatsPeriod

    data object ThisYear : StatsPeriod

    data object AllTime : StatsPeriod

    data class Custom(val startMs: Long, val endMs: Long, val selectionZone: ZoneId? = null) :
        StatsPeriod
}

data class RankedTrackStat(
    val trackFingerprint: String,
    val semanticKey: String,
    val title: String,
    val artistDisplay: String,
    val albumName: String,
    val validPlayCount: Int,
    val totalListenedMs: Long,
    val resolvedTrack: TrackSummary?
)

data class RankedArtistStat(
    val artistName: String,
    val validPlayCount: Int,
    val totalListenedMs: Long,
    val artworkUri: String?
)

data class RankedAlbumStat(
    val albumKey: String,
    val albumName: String,
    val artistDisplay: String,
    val distinctTracksPlayed: Int,
    val validPlayCount: Int,
    val totalListenedMs: Long,
    val artworkUri: String?
)

data class RecapReport(
    val period: StatsPeriod,
    val generatedAtMs: Long,
    val totalListenedMs: Long,
    val totalValidPlays: Int,
    val distinctTracksPlayed: Int,
    val hiResPlayRatio: Float,
    val peakHourRangeLabel: String,
    val topTracks: List<RankedTrackStat>,
    val topArtists: List<RankedArtistStat>,
    val topAlbums: List<RankedAlbumStat>
)

enum class AudioQualityTier {
    HI_RES,
    LOSSLESS,
    HIGH_QUALITY,
    STANDARD,
    UNKNOWN
}

data class FormatStatBucket(
    val format: String,
    val trackCount: Int,
    val totalSizeBytes: Long,
    val countShare: Float,
    val sizeShare: Float
)

data class QualityStatBucket(
    val tier: AudioQualityTier,
    val trackCount: Int,
    val totalSizeBytes: Long,
    val countShare: Float,
    val sizeShare: Float
)

data class LibraryStorageReport(
    val totalTrackCount: Int,
    val excludedTrackCount: Int,
    val totalSizeBytes: Long,
    val totalDurationMs: Long,
    val formatBuckets: List<FormatStatBucket>,
    val qualityBuckets: List<QualityStatBucket>
)
