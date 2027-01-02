package app.curetto.player.core.database.entity

import androidx.room3.Entity
import androidx.room3.Index

@Entity(
    tableName = "track_external_lyrics",
    primaryKeys = ["fileId", "displayNameLower"],
    indices = [Index("fileId")]
)
data class TrackExternalLyricsEntity(
    val fileId: Long,
    val displayNameLower: String,
    val displayName: String,
    val uri: String,
    val format: String,
    val isTimed: Boolean,
    val sizeBytes: Long,
    val dateModifiedSec: Long,
    val priority: Int
)
