package app.curetto.player.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import app.curetto.player.core.database.entity.TrackExternalLyricsEntity
import kotlinx.coroutines.flow.Flow

/** Keeps each bulk `IN (:fileIds)` delete well inside SQLite's bound-variable limit. */
private const val ID_CHUNK_SIZE = 500

@Dao
abstract class TrackExternalLyricsDao {
    @Query(
        "SELECT * FROM track_external_lyrics " +
            "ORDER BY fileId ASC, priority DESC, displayNameLower ASC"
    )
    abstract fun observeAll(): Flow<List<TrackExternalLyricsEntity>>

    @Query(
        "SELECT * FROM track_external_lyrics WHERE fileId = :fileId " +
            "ORDER BY priority DESC, displayNameLower ASC"
    )
    abstract fun observeByFileId(fileId: Long): Flow<List<TrackExternalLyricsEntity>>

    @Query(
        "SELECT * FROM track_external_lyrics " +
            "ORDER BY fileId ASC, priority DESC, displayNameLower ASC"
    )
    abstract suspend fun getAll(): List<TrackExternalLyricsEntity>

    @Query(
        "SELECT * FROM track_external_lyrics WHERE fileId = :fileId " +
            "ORDER BY priority DESC, displayNameLower ASC"
    )
    abstract suspend fun getByFileId(fileId: Long): List<TrackExternalLyricsEntity>

    @Upsert
    abstract suspend fun upsert(entity: TrackExternalLyricsEntity)

    @Upsert
    abstract suspend fun upsertAll(entities: List<TrackExternalLyricsEntity>)

    @Query("DELETE FROM track_external_lyrics WHERE fileId = :fileId")
    abstract suspend fun deleteByFileId(fileId: Long)

    @Query(
        "DELETE FROM track_external_lyrics " +
            "WHERE fileId = :fileId AND displayNameLower = :displayNameLower"
    )
    abstract suspend fun deleteByFileIdAndName(fileId: Long, displayNameLower: String)

    @Query("DELETE FROM track_external_lyrics WHERE fileId IN (:fileIds)")
    abstract suspend fun deleteByFileIdsChunk(fileIds: List<Long>)

    @Transaction
    open suspend fun deleteByFileIds(fileIds: List<Long>) {
        if (fileIds.isEmpty()) return
        for (chunk in fileIds.chunked(ID_CHUNK_SIZE)) {
            deleteByFileIdsChunk(chunk)
        }
    }

    @Query("DELETE FROM track_external_lyrics")
    abstract suspend fun deleteAll()

    @Transaction
    open suspend fun replaceForFileId(fileId: Long, entries: List<TrackExternalLyricsEntity>) {
        deleteByFileId(fileId)
        if (entries.isNotEmpty()) {
            upsertAll(entries)
        }
    }
}
