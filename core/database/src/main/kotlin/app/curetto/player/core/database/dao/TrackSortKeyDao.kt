package app.curetto.player.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import app.curetto.player.core.database.entity.TrackSortKeyEntity

data class TrackSortKeySyncResult(val updatedCount: Int, val notFoundCount: Int)

@Dao
abstract class TrackSortKeyDao {
    @Query("SELECT * FROM track_sort_keys")
    abstract suspend fun getAll(): List<TrackSortKeyEntity>

    @Query("SELECT * FROM track_sort_keys WHERE trackFingerprint = :fingerprint LIMIT 1")
    abstract suspend fun findByFingerprint(fingerprint: String): TrackSortKeyEntity?

    @Query("SELECT * FROM track_sort_keys WHERE semanticKey = :semanticKey LIMIT 1")
    abstract suspend fun findBySemanticKey(semanticKey: String): TrackSortKeyEntity?

    @Upsert
    abstract suspend fun upsert(entity: TrackSortKeyEntity)

    @Upsert
    abstract suspend fun upsertAll(entities: List<TrackSortKeyEntity>)

    @Query("DELETE FROM track_sort_keys")
    abstract suspend fun deleteAll()

    @Query(
        "UPDATE tracks SET sortKey = :titleSortKey, " +
            "artistSortKey = COALESCE(:artistSortKey, artistSortKey), needsSortKey = 0 " +
            "WHERE trackFingerprint = :fingerprint"
    )
    abstract suspend fun applySortKeyByFingerprint(
        fingerprint: String,
        titleSortKey: String,
        artistSortKey: String?
    ): Int

    @Query(
        "UPDATE tracks SET sortKey = :titleSortKey, " +
            "artistSortKey = COALESCE(:artistSortKey, artistSortKey), needsSortKey = 0 " +
            "WHERE semanticKey = :semanticKey"
    )
    abstract suspend fun applySortKeyBySemanticKey(
        semanticKey: String,
        titleSortKey: String,
        artistSortKey: String?
    ): Int

    /**
     * Persists the sort keys and applies them to the current tracks in one transaction.
     * Rows are matched by fingerprint first and by semanticKey when the fingerprint misses.
     */
    @Transaction
    open suspend fun upsertAndSyncTracks(
        entries: List<TrackSortKeyEntity>
    ): TrackSortKeySyncResult {
        var updatedCount = 0
        var notFoundCount = 0
        val now = System.currentTimeMillis()
        for (entry in entries) {
            if (entry.trackFingerprint.isBlank()) {
                notFoundCount++
                continue
            }
            val titleKey = entry.titleSortKey?.trim()?.takeIf { it.isNotEmpty() }
            val artistKey = entry.artistSortKey?.trim()?.takeIf { it.isNotEmpty() }
            val semanticKey = entry.semanticKey.trim()
            val stored = entry.copy(
                semanticKey = semanticKey,
                titleSortKey = titleKey,
                artistSortKey = artistKey,
                updatedAtMs = if (entry.updatedAtMs > 0L) entry.updatedAtMs else now
            )
            upsert(stored)
            if (titleKey == null) {
                notFoundCount++
                continue
            }
            var affected = applySortKeyByFingerprint(
                fingerprint = stored.trackFingerprint,
                titleSortKey = titleKey,
                artistSortKey = artistKey
            )
            if (affected == 0 && semanticKey.isNotEmpty()) {
                affected = applySortKeyBySemanticKey(
                    semanticKey = semanticKey,
                    titleSortKey = titleKey,
                    artistSortKey = artistKey
                )
            }
            if (affected > 0) {
                updatedCount++
            } else {
                notFoundCount++
            }
        }
        return TrackSortKeySyncResult(updatedCount, notFoundCount)
    }
}
