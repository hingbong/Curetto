package app.curetto.player.core.database.dao

import androidx.paging.PagingSource
import androidx.room3.ColumnTypeConverters
import androidx.room3.Dao
import androidx.room3.DaoReturnTypeConverters
import androidx.room3.Query
import androidx.room3.Upsert
import androidx.room3.paging.PagingSourceDaoReturnTypeConverter
import app.curetto.player.core.database.StringListConverter
import app.curetto.player.core.database.entity.TrackEntity
import app.curetto.player.core.database.model.TrackScanState
import app.curetto.player.core.database.model.TrackSummaryProjection
import kotlinx.coroutines.flow.Flow

private const val TRACK_SUMMARY_COLUMNS =
    "fileId, trackFingerprint, semanticKey, contentUri, relativePath, fileName, " +
        "title, sortKey, artistSortKey, albumKey, albumName, albumArtists, artists, " +
        "genres, year, " +
        "trackNumber, discNumber, durationMs, format, sampleRate, bitRate, bitDepth, " +
        "hasArtwork, isHiRes, dateAddedMs, isExcluded, isForceIncluded"

private const val VISIBLE_TRACK_FILTER = "(isExcluded = 0 OR isForceIncluded = 1)"

private const val TRACK_SEARCH_FILTER =
    "(:escapedQuery = '' " +
        "OR title COLLATE NOCASE LIKE '%' || :escapedQuery || '%' ESCAPE '\\' " +
        "OR albumName COLLATE NOCASE LIKE '%' || :escapedQuery || '%' ESCAPE '\\' " +
        "OR fileName COLLATE NOCASE LIKE '%' || :escapedQuery || '%' ESCAPE '\\' " +
        "OR artists COLLATE NOCASE LIKE '%' || :escapedQuery || '%' ESCAPE '\\' " +
        "OR albumArtists COLLATE NOCASE LIKE '%' || :escapedQuery || '%' ESCAPE '\\')"

/**
 * Extracts the first artist from the JSON array stored in [TrackEntity.artists] using string
 * functions only, so it works on the platform SQLite without the JSON1 extension.
 */
private const val ARTISTS_JSON_BODY = "substr(artists, 2, length(artists) - 2)"

private const val FIRST_ARTIST_JSON_VALUE =
    "CASE " +
        "WHEN instr(" + ARTISTS_JSON_BODY + ", '\",\"') > 0 THEN " +
        "substr(" + ARTISTS_JSON_BODY + ", 2, " +
        "instr(" + ARTISTS_JSON_BODY + ", '\",\"') - 2) " +
        "ELSE substr(" + ARTISTS_JSON_BODY + ", 2, length(" + ARTISTS_JSON_BODY + ") - 2) " +
        "END"

/**
 * First artist text for sorting. A missing/empty/`[]` array becomes `''`, a non-array value is
 * kept as-is, and JSON `\"` / `\\` escapes are folded back to their literal characters.
 */
private const val FIRST_ARTIST_SQL =
    "CASE " +
        "WHEN artists IS NULL OR artists = '' THEN '' " +
        "WHEN substr(artists, 1, 1) <> '[' THEN artists " +
        "WHEN length(artists) < 4 OR substr(artists, 2, 1) <> '\"' THEN '' " +
        "ELSE COALESCE(NULLIF(" +
        "replace(replace(" + FIRST_ARTIST_JSON_VALUE + ", '\\\"', '\"'), '\\\\', '\\'), ''), '') " +
        "END"

private const val TRACK_ARTIST_SORT_EXPR =
    "COALESCE(NULLIF(artistSortKey, ''), " + FIRST_ARTIST_SQL + ", '')"

/**
 * A single ORDER BY covers all five sort fields and both directions so the paged list, its
 * playback queue and the locate query can never disagree about ordering.
 */
private const val TRACK_SORT_ORDER_BY =
    " ORDER BY " +
        "CASE WHEN :sortField = 'TITLE' THEN " +
        "CASE WHEN sortKey IS NULL OR sortKey = '' THEN 1 ELSE 0 END " +
        "WHEN :sortField = 'ARTIST' THEN " +
        "CASE WHEN artistSortKey IS NULL OR artistSortKey = '' THEN 1 ELSE 0 END " +
        "ELSE 0 END ASC, " +
        "CASE WHEN :sortField = 'TITLE' AND :ascending = 1 " +
        "THEN COALESCE(NULLIF(sortKey, ''), title) END COLLATE NOCASE ASC, " +
        "CASE WHEN :sortField = 'TITLE' AND :ascending = 0 " +
        "THEN COALESCE(NULLIF(sortKey, ''), title) END COLLATE NOCASE DESC, " +
        "CASE WHEN :sortField = 'ARTIST' AND :ascending = 1 " +
        "THEN " + TRACK_ARTIST_SORT_EXPR + " END COLLATE NOCASE ASC, " +
        "CASE WHEN :sortField = 'ARTIST' AND :ascending = 0 " +
        "THEN " + TRACK_ARTIST_SORT_EXPR + " END COLLATE NOCASE DESC, " +
        "CASE WHEN :sortField = 'ALBUM' AND :ascending = 1 " +
        "THEN albumName END COLLATE NOCASE ASC, " +
        "CASE WHEN :sortField = 'ALBUM' AND :ascending = 0 " +
        "THEN albumName END COLLATE NOCASE DESC, " +
        "CASE WHEN :sortField = 'DATE_ADDED' AND :ascending = 1 THEN dateAddedMs END ASC, " +
        "CASE WHEN :sortField = 'DATE_ADDED' AND :ascending = 0 THEN dateAddedMs END DESC, " +
        "CASE WHEN :sortField = 'DURATION' AND :ascending = 1 THEN durationMs END ASC, " +
        "CASE WHEN :sortField = 'DURATION' AND :ascending = 0 THEN durationMs END DESC, " +
        "CASE WHEN :sortField = 'ARTIST' THEN albumName END COLLATE NOCASE ASC, " +
        "CASE WHEN :sortField = 'ARTIST' OR :sortField = 'ALBUM' " +
        "THEN COALESCE(discNumber, 2147483647) END ASC, " +
        "CASE WHEN :sortField = 'ARTIST' OR :sortField = 'ALBUM' " +
        "THEN COALESCE(trackNumber, 2147483647) END ASC, " +
        "COALESCE(NULLIF(sortKey, ''), title) COLLATE NOCASE ASC, " +
        "fileId ASC"

/** Minimal row needed to derive songs section boundaries without loading full summaries. */
@ColumnTypeConverters(StringListConverter::class)
data class TrackSectionRow(
    val fileId: Long,
    val trackFingerprint: String,
    val title: String,
    val sortKey: String?,
    val artistSortKey: String?,
    val albumName: String,
    val artists: List<String>
)

/** Only the genres column, so the genre list never loads a full track projection. */
@ColumnTypeConverters(StringListConverter::class)
data class TrackGenresRow(val genres: List<String>)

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
        "SELECT " + TRACK_SUMMARY_COLUMNS + " FROM tracks WHERE " + VISIBLE_TRACK_FILTER +
            " AND " + TRACK_SEARCH_FILTER + TRACK_SORT_ORDER_BY
    )
    fun pagingVisibleTracks(
        escapedQuery: String,
        sortField: String,
        ascending: Int
    ): PagingSource<Int, TrackSummaryProjection>

    @Query(
        "SELECT " + TRACK_SUMMARY_COLUMNS + " FROM tracks WHERE " + VISIBLE_TRACK_FILTER +
            " AND " + TRACK_SEARCH_FILTER + TRACK_SORT_ORDER_BY
    )
    suspend fun getVisibleTracksFiltered(
        escapedQuery: String,
        sortField: String,
        ascending: Int
    ): List<TrackSummaryProjection>

    @Query(
        "SELECT fileId FROM tracks WHERE " + VISIBLE_TRACK_FILTER +
            " AND " + TRACK_SEARCH_FILTER + TRACK_SORT_ORDER_BY
    )
    suspend fun getVisibleTrackIdsFiltered(
        escapedQuery: String,
        sortField: String,
        ascending: Int
    ): List<Long>

    @Query(
        "SELECT fileId, trackFingerprint, title, sortKey, artistSortKey, albumName, artists " +
            "FROM tracks WHERE " + VISIBLE_TRACK_FILTER +
            " AND " + TRACK_SEARCH_FILTER + TRACK_SORT_ORDER_BY
    )
    suspend fun getVisibleSectionRows(
        escapedQuery: String,
        sortField: String,
        ascending: Int
    ): List<TrackSectionRow>

    @Query(
        "SELECT COUNT(*) FROM tracks WHERE " + VISIBLE_TRACK_FILTER
    )
    fun observeVisibleTrackCount(): Flow<Int>

    @Query(
        "SELECT genres FROM tracks WHERE " + VISIBLE_TRACK_FILTER
    )
    fun observeVisibleGenres(): Flow<List<TrackGenresRow>>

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
