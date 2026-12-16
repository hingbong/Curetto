package app.curetto.player.core.database.model

import androidx.room3.ColumnTypeConverters
import app.curetto.player.core.database.StringListConverter

/** Lightweight row used by list queries; never selects embeddedLyrics or other long text. */
@ColumnTypeConverters(StringListConverter::class)
data class TrackSummaryProjection(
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

data class TrackScanState(val fileId: Long, val dateModifiedSec: Long, val sizeBytes: Long)
