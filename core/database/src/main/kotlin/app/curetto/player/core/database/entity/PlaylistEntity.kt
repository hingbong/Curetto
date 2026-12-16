package app.curetto.player.core.database.entity

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

@Entity(
    tableName = "playlists",
    indices = [Index(value = ["playlistUuid"], unique = true)]
)
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistUuid: String,
    val name: String,
    val updatedAtMs: Long
)
