package app.curetto.player.core.database.entity

import androidx.room3.Entity
import androidx.room3.PrimaryKey

/**
 * Persistent AI/manual reading key for a track, keyed by the audio fingerprint so re-scanning
 * or re-tagging never loses the key. [semanticKey] is used only as a relink fallback when the
 * fingerprint is not found in the current library.
 */
@Entity(tableName = "track_sort_keys")
data class TrackSortKeyEntity(
    @PrimaryKey val trackFingerprint: String,
    val semanticKey: String,
    val titleSortKey: String?,
    val artistSortKey: String?,
    val updatedAtMs: Long
)
