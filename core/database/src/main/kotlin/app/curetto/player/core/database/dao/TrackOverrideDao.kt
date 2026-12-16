package app.curetto.player.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import app.curetto.player.core.database.entity.TrackOverrideEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackOverrideDao {
    @Query("SELECT * FROM track_overrides")
    fun observeOverrides(): Flow<List<TrackOverrideEntity>>

    @Query("SELECT * FROM track_overrides")
    suspend fun getOverrides(): List<TrackOverrideEntity>

    @Query("SELECT * FROM track_overrides WHERE trackFingerprint = :fingerprint LIMIT 1")
    suspend fun getOverride(fingerprint: String): TrackOverrideEntity?

    @Upsert
    suspend fun upsert(override: TrackOverrideEntity)
}
