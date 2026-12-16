package app.curetto.player.core.database.entity

import androidx.room3.Entity
import androidx.room3.PrimaryKey

@Entity(tableName = "track_overrides")
data class TrackOverrideEntity(
    @PrimaryKey val trackFingerprint: String,
    val isForceIncluded: Boolean
)
