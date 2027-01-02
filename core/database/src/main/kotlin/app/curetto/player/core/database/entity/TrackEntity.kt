package app.curetto.player.core.database.entity

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

@Entity(
    tableName = "tracks",
    indices = [
        Index("trackFingerprint"),
        Index("semanticKey"),
        Index("albumKey"),
        Index(value = ["isExcluded", "isForceIncluded"]),
        Index("needsSortKey")
    ]
)
data class TrackEntity(
    @PrimaryKey val fileId: Long,
    val trackFingerprint: String,
    val semanticKey: String,
    val contentUri: String,
    val relativePath: String,
    val fileName: String,
    val title: String,
    val sortKey: String?,
    val needsSortKey: Boolean,
    val artistSortKey: String?,
    val titleSortCategory: Int,
    val titleOrderKey: String,
    val titleSectionKey: String,
    val artistSortCategory: Int,
    val artistOrderKey: String,
    val artistSectionKey: String,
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
    val isForceIncluded: Boolean,
    val embeddedLyrics: String?,
    val externalLrcUri: String?,
    val excludedByRuleId: Long?,
    val dateModifiedSec: Long,
    val sizeBytes: Long,
    val hasEmbeddedLyrics: Boolean = false,
    val embeddedLyricsTimed: Boolean = false
)
