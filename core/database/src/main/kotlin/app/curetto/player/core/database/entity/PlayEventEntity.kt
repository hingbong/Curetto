package app.curetto.player.core.database.entity

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

@Entity(
    tableName = "play_events",
    indices = [
        Index(value = ["eventUuid"], unique = true),
        Index("trackFingerprint"),
        Index("startedAtMs"),
        Index(value = ["isValidPlay", "startedAtMs"])
    ]
)
data class PlayEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val eventUuid: String,
    val trackFingerprint: String,
    val semanticKey: String,
    val titleSnapshot: String,
    val albumKeySnapshot: String,
    val albumNameSnapshot: String,
    val artistsSnapshotJson: String,
    val startedAtMs: Long,
    val hourOfDay: Int,
    val listenedMs: Long,
    val trackDurationMs: Long,
    val isValidPlay: Boolean,
    val isHiRes: Boolean,
    val isManualSelection: Boolean = false,
    val endReason: String = "UNKNOWN"
)
