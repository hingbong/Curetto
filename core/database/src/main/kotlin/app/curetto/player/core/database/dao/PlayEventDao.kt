package app.curetto.player.core.database.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import app.curetto.player.core.database.entity.PlayEventEntity
import kotlinx.coroutines.flow.Flow

data class PlaySignalProjection(
    val trackFingerprint: String,
    val semanticKey: String,
    val startedAtMs: Long,
    val isValidPlay: Boolean,
    val isManualSelection: Boolean
)

@Dao
interface PlayEventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(event: PlayEventEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(events: List<PlayEventEntity>): List<Long>

    @Query("SELECT * FROM play_events ORDER BY startedAtMs ASC")
    fun observeAll(): Flow<List<PlayEventEntity>>

    @Query(
        "SELECT * FROM play_events WHERE startedAtMs >= :startMs AND startedAtMs < :endMs " +
            "ORDER BY startedAtMs ASC"
    )
    fun observeBetween(startMs: Long, endMs: Long): Flow<List<PlayEventEntity>>

    @Query("SELECT * FROM play_events ORDER BY startedAtMs ASC")
    suspend fun getAll(): List<PlayEventEntity>

    @Query("SELECT * FROM play_events WHERE eventUuid = :eventUuid LIMIT 1")
    suspend fun getByUuid(eventUuid: String): PlayEventEntity?

    @Query(
        "SELECT trackFingerprint, semanticKey, startedAtMs, isValidPlay, isManualSelection " +
            "FROM play_events"
    )
    suspend fun getSmartPickSignals(): List<PlaySignalProjection>
}
