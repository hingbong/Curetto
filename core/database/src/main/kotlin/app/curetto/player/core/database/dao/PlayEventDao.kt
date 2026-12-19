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
    val isManualSelection: Boolean,
    val endReason: String
)

data class PlayEventStatsProjection(
    val trackFingerprint: String,
    val semanticKey: String,
    val titleSnapshot: String,
    val albumKeySnapshot: String,
    val albumNameSnapshot: String,
    val artistsSnapshotJson: String,
    val startedAtMs: Long,
    val hourOfDay: Int,
    val listenedMs: Long,
    val isHiRes: Boolean
)

@Dao
interface PlayEventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(event: PlayEventEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(events: List<PlayEventEntity>): List<Long>

    @Query("SELECT * FROM play_events ORDER BY startedAtMs ASC")
    fun observeAll(): Flow<List<PlayEventEntity>>

    @Query("SELECT * FROM play_events WHERE isValidPlay = 1 ORDER BY startedAtMs ASC")
    fun observeAllValid(): Flow<List<PlayEventEntity>>

    @Query(
        "SELECT * FROM play_events WHERE startedAtMs >= :startMs AND startedAtMs < :endMs " +
            "ORDER BY startedAtMs ASC"
    )
    fun observeBetween(startMs: Long, endMs: Long): Flow<List<PlayEventEntity>>

    @Query(
        "SELECT * FROM play_events WHERE isValidPlay = 1 AND startedAtMs >= :startMs " +
            "ORDER BY startedAtMs ASC"
    )
    fun observeValidFrom(startMs: Long): Flow<List<PlayEventEntity>>

    @Query(
        "SELECT * FROM play_events WHERE isValidPlay = 1 AND startedAtMs >= :startMs " +
            "AND startedAtMs < :endMs ORDER BY startedAtMs ASC"
    )
    fun observeValidBetween(startMs: Long, endMs: Long): Flow<List<PlayEventEntity>>

    @Query(
        "SELECT trackFingerprint, semanticKey, titleSnapshot, albumKeySnapshot, " +
            "albumNameSnapshot, artistsSnapshotJson, startedAtMs, hourOfDay, listenedMs, isHiRes " +
            "FROM play_events WHERE isValidPlay = 1 ORDER BY startedAtMs ASC"
    )
    fun observeAllValidStats(): Flow<List<PlayEventStatsProjection>>

    @Query(
        "SELECT trackFingerprint, semanticKey, titleSnapshot, albumKeySnapshot, " +
            "albumNameSnapshot, artistsSnapshotJson, startedAtMs, hourOfDay, listenedMs, isHiRes " +
            "FROM play_events WHERE isValidPlay = 1 AND startedAtMs >= :startMs " +
            "ORDER BY startedAtMs ASC"
    )
    fun observeValidStatsFrom(startMs: Long): Flow<List<PlayEventStatsProjection>>

    @Query(
        "SELECT trackFingerprint, semanticKey, titleSnapshot, albumKeySnapshot, " +
            "albumNameSnapshot, artistsSnapshotJson, startedAtMs, hourOfDay, listenedMs, isHiRes " +
            "FROM play_events WHERE isValidPlay = 1 AND startedAtMs >= :startMs " +
            "AND startedAtMs < :endMs ORDER BY startedAtMs ASC"
    )
    fun observeValidStatsBetween(startMs: Long, endMs: Long): Flow<List<PlayEventStatsProjection>>

    @Query(
        "SELECT trackFingerprint, semanticKey, titleSnapshot, albumKeySnapshot, " +
            "albumNameSnapshot, artistsSnapshotJson, startedAtMs, hourOfDay, listenedMs, isHiRes " +
            "FROM play_events WHERE isValidPlay = 1 AND startedAtMs >= :startMs " +
            "AND startedAtMs < :endMs ORDER BY startedAtMs ASC"
    )
    suspend fun getValidStatsBetween(startMs: Long, endMs: Long): List<PlayEventStatsProjection>

    @Query("SELECT * FROM play_events ORDER BY startedAtMs ASC")
    suspend fun getAll(): List<PlayEventEntity>

    @Query("SELECT * FROM play_events WHERE id > :afterId ORDER BY id ASC LIMIT :limit")
    suspend fun getAfterId(afterId: Long, limit: Int): List<PlayEventEntity>

    @Query("SELECT * FROM play_events WHERE eventUuid = :eventUuid LIMIT 1")
    suspend fun getByUuid(eventUuid: String): PlayEventEntity?

    @Query(
        "SELECT trackFingerprint, semanticKey, startedAtMs, isValidPlay, isManualSelection, " +
            "endReason " +
            "FROM play_events"
    )
    suspend fun getSmartPickSignals(): List<PlaySignalProjection>

    @Query(
        "DELETE FROM play_events WHERE isValidPlay = 0 AND isManualSelection = 0 " +
            "AND startedAtMs < :cutoffMs"
    )
    suspend fun pruneExpiredTransientEvents(cutoffMs: Long): Int
}
