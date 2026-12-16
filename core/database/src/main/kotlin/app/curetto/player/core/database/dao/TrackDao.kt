package app.curetto.player.core.database.dao

import androidx.paging.PagingSource
import androidx.room3.Dao
import androidx.room3.DaoReturnTypeConverters
import androidx.room3.Query
import androidx.room3.Upsert
import androidx.room3.paging.PagingSourceDaoReturnTypeConverter
import app.curetto.player.core.database.entity.TrackEntity
import app.curetto.player.core.database.model.TrackScanState
import app.curetto.player.core.database.model.TrackSummaryProjection
import kotlinx.coroutines.flow.Flow

@Dao
@DaoReturnTypeConverters(PagingSourceDaoReturnTypeConverter::class)
interface TrackDao {
    @Query("SELECT * FROM tracks ORDER BY sortKey COLLATE NOCASE")
    suspend fun getAllEntities(): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE fileId = :fileId LIMIT 1")
    suspend fun getEntity(fileId: Long): TrackEntity?

    @Query("SELECT fileId, dateModifiedSec, sizeBytes FROM tracks")
    suspend fun getScanStates(): List<TrackScanState>

    @Query("SELECT * FROM tracks WHERE trackFingerprint = :fingerprint LIMIT 1")
    suspend fun findByFingerprint(fingerprint: String): TrackEntity?

    @Query("SELECT * FROM tracks WHERE semanticKey = :semanticKey")
    suspend fun findBySemanticKey(semanticKey: String): List<TrackEntity>

    @Query(
        "SELECT COUNT(*) FROM tracks " +
            "WHERE needsSortKey = 1 OR sortKey IS NULL OR sortKey = ''"
    )
    suspend fun countMissingSortKeys(): Int

    @Query(
        "SELECT COUNT(*) FROM tracks WHERE (isExcluded = 0 OR isForceIncluded = 1) " +
            "AND (needsSortKey = 1 OR sortKey IS NULL OR sortKey = '')"
    )
    suspend fun countMissingVisibleSortKeys(): Int

    @Query(
        "SELECT * FROM tracks " +
            "WHERE needsSortKey = 1 OR sortKey IS NULL OR sortKey = '' " +
            "ORDER BY title COLLATE NOCASE, fileId LIMIT :limit OFFSET :offset"
    )
    suspend fun getMissingSortKeyTracks(limit: Int, offset: Int): List<TrackEntity>

    @Query(
        "SELECT * FROM tracks WHERE (isExcluded = 0 OR isForceIncluded = 1) " +
            "AND (needsSortKey = 1 OR sortKey IS NULL OR sortKey = '') " +
            "ORDER BY title COLLATE NOCASE, fileId LIMIT :limit OFFSET :offset"
    )
    suspend fun getMissingVisibleSortKeyTracks(limit: Int, offset: Int): List<TrackEntity>

    @Query("SELECT COUNT(*) FROM tracks")
    suspend fun countAllTracks(): Int

    @Query(
        "SELECT * FROM tracks ORDER BY title COLLATE NOCASE, fileId LIMIT :limit OFFSET :offset"
    )
    suspend fun getAllTracksPaged(limit: Int, offset: Int): List<TrackEntity>

    @Query(
        "SELECT * FROM tracks WHERE (isExcluded = 0 OR isForceIncluded = 1) " +
            "AND (title COLLATE NOCASE LIKE '%' || :query || '%' ESCAPE '\\' " +
            "OR albumName COLLATE NOCASE LIKE '%' || :query || '%' ESCAPE '\\' " +
            "OR fileName COLLATE NOCASE LIKE '%' || :query || '%' ESCAPE '\\' " +
            "OR artists COLLATE NOCASE LIKE '%' || :query || '%' ESCAPE '\\') " +
            "ORDER BY title COLLATE NOCASE LIMIT :limit"
    )
    suspend fun searchTracks(query: String, limit: Int): List<TrackEntity>

    @Upsert
    suspend fun upsert(entity: TrackEntity)

    @Upsert
    suspend fun upsertAll(entities: List<TrackEntity>)

    @Query("DELETE FROM tracks WHERE fileId IN (:fileIds)")
    suspend fun deleteByIds(fileIds: List<Long>)

    @Query("DELETE FROM tracks")
    suspend fun deleteAll()

    @Query(
        "UPDATE tracks SET isExcluded = :isExcluded, excludedByRuleId = :ruleId " +
            "WHERE fileId = :fileId"
    )
    suspend fun updateExclusionState(fileId: Long, isExcluded: Boolean, ruleId: Long?)

    @Query(
        "UPDATE tracks SET isForceIncluded = :forceIncluded " +
            "WHERE trackFingerprint = :fingerprint"
    )
    suspend fun setForceIncludedByFingerprint(fingerprint: String, forceIncluded: Boolean)

    @Query("UPDATE tracks SET externalLrcUri = :uri WHERE fileId = :fileId")
    suspend fun setExternalLrcUri(fileId: Long, uri: String?)

    @Query(
        "SELECT fileId, trackFingerprint, semanticKey, contentUri, relativePath, fileName, " +
            "title, sortKey, artistSortKey, albumKey, albumName, albumArtists, artists, " +
            "genres, year, " +
            "trackNumber, discNumber, durationMs, format, sampleRate, bitRate, bitDepth, " +
            "hasArtwork, isHiRes, dateAddedMs, isExcluded, isForceIncluded " +
            "FROM tracks WHERE (isExcluded = 0 OR isForceIncluded = 1) " +
            "AND (:query = '' OR title LIKE '%' || :query || '%' COLLATE NOCASE " +
            "OR albumName LIKE '%' || :query || '%' COLLATE NOCASE " +
            "OR fileName LIKE '%' || :query || '%' COLLATE NOCASE) " +
            "ORDER BY sortKey COLLATE NOCASE"
    )
    fun observeVisibleTracks(query: String): Flow<List<TrackSummaryProjection>>

    @Query(
        "SELECT fileId, trackFingerprint, semanticKey, contentUri, relativePath, fileName, " +
            "title, sortKey, artistSortKey, albumKey, albumName, albumArtists, artists, " +
            "genres, year, " +
            "trackNumber, discNumber, durationMs, format, sampleRate, bitRate, bitDepth, " +
            "hasArtwork, isHiRes, dateAddedMs, isExcluded, isForceIncluded " +
            "FROM tracks WHERE (isExcluded = 0 OR isForceIncluded = 1) " +
            "ORDER BY sortKey COLLATE NOCASE"
    )
    fun observeVisibleTrackProjections(): Flow<List<TrackSummaryProjection>>

    @Query(
        "SELECT fileId, trackFingerprint, semanticKey, contentUri, relativePath, fileName, " +
            "title, sortKey, artistSortKey, albumKey, albumName, albumArtists, artists, " +
            "genres, year, " +
            "trackNumber, discNumber, durationMs, format, sampleRate, bitRate, bitDepth, " +
            "hasArtwork, isHiRes, dateAddedMs, isExcluded, isForceIncluded " +
            "FROM tracks ORDER BY sortKey COLLATE NOCASE"
    )
    fun observeAllTrackProjections(): Flow<List<TrackSummaryProjection>>

    @Query(
        "SELECT fileId, trackFingerprint, semanticKey, contentUri, relativePath, fileName, " +
            "title, sortKey, artistSortKey, albumKey, albumName, albumArtists, artists, " +
            "genres, year, " +
            "trackNumber, discNumber, durationMs, format, sampleRate, bitRate, bitDepth, " +
            "hasArtwork, isHiRes, dateAddedMs, isExcluded, isForceIncluded " +
            "FROM tracks WHERE (isExcluded = 0 OR isForceIncluded = 1) " +
            "ORDER BY sortKey COLLATE NOCASE"
    )
    suspend fun getVisibleTracks(): List<TrackSummaryProjection>

    @Query(
        "SELECT fileId, trackFingerprint, semanticKey, contentUri, relativePath, fileName, " +
            "title, sortKey, artistSortKey, albumKey, albumName, albumArtists, artists, " +
            "genres, year, " +
            "trackNumber, discNumber, durationMs, format, sampleRate, bitRate, bitDepth, " +
            "hasArtwork, isHiRes, dateAddedMs, isExcluded, isForceIncluded " +
            "FROM tracks WHERE (isExcluded = 0 OR isForceIncluded = 1) " +
            "ORDER BY sortKey COLLATE NOCASE"
    )
    fun pagingVisibleTracks(): PagingSource<Int, TrackSummaryProjection>

    @Query(
        "SELECT fileId, trackFingerprint, semanticKey, contentUri, relativePath, fileName, " +
            "title, sortKey, artistSortKey, albumKey, albumName, albumArtists, artists, " +
            "genres, year, " +
            "trackNumber, discNumber, durationMs, format, sampleRate, bitRate, bitDepth, " +
            "hasArtwork, isHiRes, dateAddedMs, isExcluded, isForceIncluded " +
            "FROM tracks ORDER BY sortKey COLLATE NOCASE"
    )
    suspend fun getAllTrackProjections(): List<TrackSummaryProjection>
}
