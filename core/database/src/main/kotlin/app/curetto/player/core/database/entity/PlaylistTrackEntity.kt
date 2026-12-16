package app.curetto.player.core.database.entity

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index

@Entity(
    tableName = "playlist_tracks",
    primaryKeys = ["playlistId", "position"],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["playlistId", "position"])]
)
data class PlaylistTrackEntity(
    val playlistId: Long,
    val position: Int,
    val trackFingerprint: String,
    val semanticKey: String,
    val titleSnapshot: String,
    val artistSnapshot: String
)
