package app.curetto.player.core.database.entity

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

@Entity(
    tableName = "track_lyrics_preferences",
    indices = [Index("semanticKey")]
)
data class TrackLyricsPreferenceEntity(
    @PrimaryKey val trackFingerprint: String,
    val semanticKey: String,
    val selectionMode: String,
    val selectedFileName: String?,
    val offsetMs: Long,
    val updatedAtMs: Long
)
