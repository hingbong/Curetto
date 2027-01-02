package app.curetto.player.core.database.dao

import androidx.paging.PagingSource
import androidx.room3.ColumnTypeConverters
import androidx.room3.Dao
import androidx.room3.DaoReturnTypeConverters
import androidx.room3.Query
import androidx.room3.RawQuery
import androidx.room3.RoomRawQuery
import androidx.room3.Transaction
import androidx.room3.Upsert
import androidx.room3.paging.PagingSourceDaoReturnTypeConverter
import app.curetto.player.core.database.ParsedTrackSearchQuery
import app.curetto.player.core.database.StringListConverter
import app.curetto.player.core.database.bridgeSearchTracksQuery
import app.curetto.player.core.database.entity.TrackEntity
import app.curetto.player.core.database.model.TrackScanState
import app.curetto.player.core.database.model.TrackSummaryProjection
import app.curetto.player.core.database.pagingVisibleTracksQuery
import app.curetto.player.core.database.visibleSectionRowsQuery
import app.curetto.player.core.database.visibleTracksFilteredQuery
import kotlinx.coroutines.flow.Flow

/** Keeps each bulk `IN (:fileIds)` query or delete well inside SQLite's bound-variable limit. */
private const val ID_CHUNK_SIZE = 500

private const val TRACK_SUMMARY_COLUMNS =
    "fileId, trackFingerprint, semanticKey, contentUri, relativePath, fileName, " +
        "title, sortKey, artistSortKey, albumKey, albumName, albumArtists, artists, " +
        "genres, year, " +
        "trackNumber, discNumber, durationMs, format, sampleRate, bitRate, bitDepth, " +
        "hasArtwork, isHiRes, dateAddedMs, isExcluded, isForceIncluded"

private const val TRACK_BRIDGE_COLUMNS =
    "fileId, trackFingerprint, semanticKey, title, artists, albumName, sortKey, fileName, " +
        "artistSortKey, isExcluded"

private const val CANONICAL_SORT_COLUMNS =
    "titleSortCategory, titleOrderKey, titleSectionKey, " +
        "artistSortCategory, artistOrderKey, artistSectionKey"

private const val VISIBLE_TRACK_FILTER = "(isExcluded = 0 OR isForceIncluded = 1)"

private const val DEFAULT_TITLE_ORDER_BY =
    " ORDER BY titleSortCategory ASC, titleOrderKey ASC, fileId ASC"

/** Paged track row carrying the inline section header computed over the full sorted query. */
@ColumnTypeConverters(StringListConverter::class)
data class TrackPagedRow(
    val fileId: Long,
    val trackFingerprint: String,
    val semanticKey: String,
    val contentUri: String,
    val relativePath: String,
    val fileName: String,
    val title: String,
    val sortKey: String?,
    val artistSortKey: String?,
    val albumKey: String,
    val albumName: String,
    val albumArtists: List<String>,
    val artists: List<String>,
    val genres: List<String>,
    val year: Int?,
    val trackNumber: Int?,
    val discNumber: Int?,
    val durationMs: Long,
    val format: String,
    val sampleRate: Int,
    val bitRate: Int,
    val bitDepth: Int,
    val hasArtwork: Boolean,
    val isHiRes: Boolean,
    val dateAddedMs: Long,
    val isExcluded: Boolean,
    val isForceIncluded: Boolean,
    val sectionHeader: String?
)

/** Minimal row needed to derive 1:1 track indices and section starts. */
data class TrackSectionRow(
    val fileId: Long,
    val trackFingerprint: String,
    val titleSectionKey: String,
    val artistSectionKey: String
)

/** Only the genres column, so the genre list never loads a full track projection. */
@ColumnTypeConverters(StringListConverter::class)
data class TrackGenresRow(val genres: List<String>)

/** Minimal row needed by a scan to skip unchanged files without loading full entities. */
@ColumnTypeConverters(StringListConverter::class)
data class TrackScanRow(
    val fileId: Long,
    val trackFingerprint: String,
    val semanticKey: String,
    val relativePath: String,
    val fileName: String,
    val title: String,
    val sortKey: String?,
    val needsSortKey: Boolean,
    val artistSortKey: String?,
    val titleSortCategory: Int,
    val titleOrderKey: String,
    val titleSectionKey: String,
    val artistSortCategory: Int,
    val artistOrderKey: String,
    val artistSectionKey: String,
    val artists: List<String>,
    val durationMs: Long,
    val isExcluded: Boolean,
    val isForceIncluded: Boolean,
    val externalLrcUri: String?,
    val excludedByRuleId: Long?,
    val dateModifiedSec: Long,
    val sizeBytes: Long
)

/** Minimal row needed to re-apply filter rules without loading full entities. */
@ColumnTypeConverters(StringListConverter::class)
data class TrackFilterRow(
    val fileId: Long,
    val trackFingerprint: String,
    val title: String,
    val fileName: String,
    val relativePath: String,
    val artists: List<String>,
    val durationMs: Long,
    val isExcluded: Boolean,
    val excludedByRuleId: Long?,
    val isForceIncluded: Boolean
)

/** Minimal row served over the sort-key bridge IPC surface; never selects embeddedLyrics. */
@ColumnTypeConverters(StringListConverter::class)
data class TrackSortKeyBridgeRow(
    val fileId: Long,
    val trackFingerprint: String,
    val semanticKey: String,
    val title: String,
    val artists: List<String>,
    val albumName: String,
    val sortKey: String?,
    val fileName: String,
    val artistSortKey: String?,
    val isExcluded: Boolean
)

/** Minimal row for library storage, format, and quality statistics. */
data class TrackStorageRow(
    val format: String,
    val sampleRate: Int,
    val bitRate: Int,
    val bitDepth: Int,
    val isHiRes: Boolean,
    val sizeBytes: Long,
    val durationMs: Long,
    val isExcluded: Boolean,
    val isForceIncluded: Boolean
)

/** Minimal columns needed to resolve lyrics reactively for the active track. */
data class TrackLyricsSourceRow(
    val fileId: Long,
    val trackFingerprint: String,
    val semanticKey: String,
    val format: String,
    val externalLrcUri: String?,
    val embeddedLyrics: String?,
    val hasEmbeddedLyrics: Boolean,
    val embeddedLyricsTimed: Boolean
)

/** Visible track projection with embedded-lyrics flags; never selects embeddedLyrics text. */
@ColumnTypeConverters(StringListConverter::class)
data class TrackLyricsOverviewRow(
    val fileId: Long,
    val trackFingerprint: String,
    val semanticKey: String,
    val contentUri: String,
    val relativePath: String,
    val fileName: String,
    val title: String,
    val sortKey: String?,
    val artistSortKey: String?,
    val albumKey: String,
    val albumName: String,
    val albumArtists: List<String>,
    val artists: List<String>,
    val genres: List<String>,
    val year: Int?,
    val trackNumber: Int?,
    val discNumber: Int?,
    val durationMs: Long,
    val format: String,
    val sampleRate: Int,
    val bitRate: Int,
    val bitDepth: Int,
    val hasArtwork: Boolean,
    val isHiRes: Boolean,
    val dateAddedMs: Long,
    val isExcluded: Boolean,
    val isForceIncluded: Boolean,
    val hasEmbeddedLyrics: Boolean,
    val embeddedLyricsTimed: Boolean
)

@Dao
@DaoReturnTypeConverters(PagingSourceDaoReturnTypeConverter::class)
interface TrackDao {
    @Query("SELECT * FROM tracks" + DEFAULT_TITLE_ORDER_BY)
    suspend fun getAllEntities(): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE fileId = :fileId LIMIT 1")
    suspend fun getEntity(fileId: Long): TrackEntity?

    @Query(
        "SELECT fileId, trackFingerprint, semanticKey, format, externalLrcUri, " +
            "embeddedLyrics, hasEmbeddedLyrics, embeddedLyricsTimed " +
            "FROM tracks WHERE fileId = :fileId LIMIT 1"
    )
    fun observeLyricsSource(fileId: Long): Flow<TrackLyricsSourceRow?>

    @Query(
        "SELECT " + TRACK_SUMMARY_COLUMNS + ", hasEmbeddedLyrics, embeddedLyricsTimed " +
            "FROM tracks WHERE " + VISIBLE_TRACK_FILTER + DEFAULT_TITLE_ORDER_BY
    )
    fun observeLyricsOverviewRows(): Flow<List<TrackLyricsOverviewRow>>

    @Query("SELECT fileId, dateModifiedSec, sizeBytes FROM tracks")
    suspend fun getScanStates(): List<TrackScanState>

    @Query(
        "SELECT fileId, trackFingerprint, semanticKey, relativePath, fileName, title, " +
            "sortKey, needsSortKey, artistSortKey, " + CANONICAL_SORT_COLUMNS + ", " +
            "artists, durationMs, isExcluded, isForceIncluded, externalLrcUri, " +
            "excludedByRuleId, dateModifiedSec, sizeBytes FROM tracks"
    )
    suspend fun getScanRows(): List<TrackScanRow>

    @Query(
        "SELECT fileId, trackFingerprint, title, fileName, relativePath, artists, " +
            "durationMs, isExcluded, excludedByRuleId, isForceIncluded FROM tracks"
    )
    suspend fun getFilterRows(): List<TrackFilterRow>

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
        "SELECT COUNT(*) FROM tracks WHERE " + VISIBLE_TRACK_FILTER +
            " AND (needsSortKey = 1 OR sortKey IS NULL OR sortKey = '')"
    )
    suspend fun countMissingVisibleSortKeys(): Int

    @Query(
        "SELECT " + TRACK_BRIDGE_COLUMNS + " FROM tracks " +
            "WHERE needsSortKey = 1 OR sortKey IS NULL OR sortKey = '' " +
            "ORDER BY title COLLATE NOCASE, fileId LIMIT :limit OFFSET :offset"
    )
    suspend fun getMissingSortKeyTracks(limit: Int, offset: Int): List<TrackSortKeyBridgeRow>

    @Query(
        "SELECT " + TRACK_BRIDGE_COLUMNS + " FROM tracks WHERE " + VISIBLE_TRACK_FILTER +
            " AND (needsSortKey = 1 OR sortKey IS NULL OR sortKey = '') " +
            "ORDER BY title COLLATE NOCASE, fileId LIMIT :limit OFFSET :offset"
    )
    suspend fun getMissingVisibleSortKeyTracks(limit: Int, offset: Int): List<TrackSortKeyBridgeRow>

    @Query("SELECT COUNT(*) FROM tracks")
    suspend fun countAllTracks(): Int

    @Query(
        "SELECT " + TRACK_BRIDGE_COLUMNS + " FROM tracks " +
            "ORDER BY title COLLATE NOCASE, fileId LIMIT :limit OFFSET :offset"
    )
    suspend fun getAllTracksPaged(limit: Int, offset: Int): List<TrackSortKeyBridgeRow>

    @Query("SELECT COUNT(*) FROM tracks WHERE " + VISIBLE_TRACK_FILTER)
    suspend fun countVisibleTracks(): Int

    @Query(
        "SELECT " + TRACK_BRIDGE_COLUMNS + " FROM tracks WHERE " + VISIBLE_TRACK_FILTER +
            " ORDER BY title COLLATE NOCASE, fileId LIMIT :limit OFFSET :offset"
    )
    suspend fun getVisibleTracksPaged(limit: Int, offset: Int): List<TrackSortKeyBridgeRow>

    @Query(
        "SELECT " + TRACK_BRIDGE_COLUMNS + " FROM tracks " +
            "WHERE (needsSortKey = 1 OR sortKey IS NULL OR sortKey = '') " +
            "AND (title COLLATE NOCASE > :afterTitle " +
            "OR (title COLLATE NOCASE = :afterTitle AND fileId > :afterFileId)) " +
            "ORDER BY title COLLATE NOCASE, fileId LIMIT :limit"
    )
    suspend fun getMissingSortKeyTracksAfter(
        afterTitle: String,
        afterFileId: Long,
        limit: Int
    ): List<TrackSortKeyBridgeRow>

    @Query(
        "SELECT " + TRACK_BRIDGE_COLUMNS + " FROM tracks WHERE " + VISIBLE_TRACK_FILTER +
            " AND (needsSortKey = 1 OR sortKey IS NULL OR sortKey = '') " +
            "AND (title COLLATE NOCASE > :afterTitle " +
            "OR (title COLLATE NOCASE = :afterTitle AND fileId > :afterFileId)) " +
            "ORDER BY title COLLATE NOCASE, fileId LIMIT :limit"
    )
    suspend fun getMissingVisibleSortKeyTracksAfter(
        afterTitle: String,
        afterFileId: Long,
        limit: Int
    ): List<TrackSortKeyBridgeRow>

    @Query(
        "SELECT " + TRACK_BRIDGE_COLUMNS + " FROM tracks " +
            "WHERE (title COLLATE NOCASE > :afterTitle " +
            "OR (title COLLATE NOCASE = :afterTitle AND fileId > :afterFileId)) " +
            "ORDER BY title COLLATE NOCASE, fileId LIMIT :limit"
    )
    suspend fun getAllTracksAfter(
        afterTitle: String,
        afterFileId: Long,
        limit: Int
    ): List<TrackSortKeyBridgeRow>

    @Query(
        "SELECT " + TRACK_BRIDGE_COLUMNS + " FROM tracks WHERE " + VISIBLE_TRACK_FILTER +
            " AND (title COLLATE NOCASE > :afterTitle " +
            "OR (title COLLATE NOCASE = :afterTitle AND fileId > :afterFileId)) " +
            "ORDER BY title COLLATE NOCASE, fileId LIMIT :limit"
    )
    suspend fun getVisibleTracksAfter(
        afterTitle: String,
        afterFileId: Long,
        limit: Int
    ): List<TrackSortKeyBridgeRow>

    @RawQuery
    suspend fun searchTracksRaw(query: RoomRawQuery): List<TrackSortKeyBridgeRow>

    suspend fun searchTracks(
        query: ParsedTrackSearchQuery,
        includeExcluded: Boolean,
        limit: Int
    ): List<TrackSortKeyBridgeRow> =
        searchTracksRaw(bridgeSearchTracksQuery(query, includeExcluded, limit))

    @Upsert
    suspend fun upsert(entity: TrackEntity)

    @Upsert
    suspend fun upsertAll(entities: List<TrackEntity>)

    /**
     * Deletes the given tracks in chunks inside one transaction so large lists never overflow
     * SQLite's bound-variable limit.
     */
    @Transaction
    suspend fun deleteByIds(fileIds: List<Long>) {
        if (fileIds.isEmpty()) return
        for (chunk in fileIds.chunked(ID_CHUNK_SIZE)) {
            deleteByIdsChunk(chunk)
        }
    }

    @Query("DELETE FROM tracks WHERE fileId IN (:fileIds)")
    suspend fun deleteByIdsChunk(fileIds: List<Long>)

    @Query("DELETE FROM tracks")
    suspend fun deleteAll(): Int

    @Query(
        "UPDATE tracks SET isExcluded = :isExcluded, excludedByRuleId = :ruleId " +
            "WHERE fileId = :fileId"
    )
    suspend fun updateExclusionState(fileId: Long, isExcluded: Boolean, ruleId: Long?)

    @Query(
        "UPDATE tracks SET isExcluded = :isExcluded, excludedByRuleId = :ruleId, " +
            "isForceIncluded = :isForceIncluded WHERE fileId = :fileId"
    )
    suspend fun updateFilterState(
        fileId: Long,
        isExcluded: Boolean,
        ruleId: Long?,
        isForceIncluded: Boolean
    )

    @Query(
        "UPDATE tracks SET externalLrcUri = :externalLrcUri, sortKey = :sortKey, " +
            "artistSortKey = :artistSortKey, needsSortKey = :needsSortKey, " +
            "titleSortCategory = :titleSortCategory, titleOrderKey = :titleOrderKey, " +
            "titleSectionKey = :titleSectionKey, artistSortCategory = :artistSortCategory, " +
            "artistOrderKey = :artistOrderKey, artistSectionKey = :artistSectionKey, " +
            "isExcluded = :isExcluded, excludedByRuleId = :excludedByRuleId, " +
            "isForceIncluded = :isForceIncluded WHERE fileId = :fileId"
    )
    suspend fun updateUnchangedTrackState(
        fileId: Long,
        externalLrcUri: String?,
        sortKey: String?,
        artistSortKey: String?,
        needsSortKey: Boolean,
        titleSortCategory: Int,
        titleOrderKey: String,
        titleSectionKey: String,
        artistSortCategory: Int,
        artistOrderKey: String,
        artistSectionKey: String,
        isExcluded: Boolean,
        excludedByRuleId: Long?,
        isForceIncluded: Boolean
    )

    @Query(
        "UPDATE tracks SET isForceIncluded = :forceIncluded " +
            "WHERE trackFingerprint = :fingerprint"
    )
    suspend fun setForceIncludedByFingerprint(fingerprint: String, forceIncluded: Boolean)

    @Query("UPDATE tracks SET externalLrcUri = :uri WHERE fileId = :fileId")
    suspend fun setExternalLrcUri(fileId: Long, uri: String?)

    @Query(
        "SELECT " + TRACK_SUMMARY_COLUMNS + " FROM tracks WHERE " + VISIBLE_TRACK_FILTER +
            DEFAULT_TITLE_ORDER_BY
    )
    fun observeVisibleTrackProjections(): Flow<List<TrackSummaryProjection>>

    @Query("SELECT " + TRACK_SUMMARY_COLUMNS + " FROM tracks" + DEFAULT_TITLE_ORDER_BY)
    fun observeAllTrackProjections(): Flow<List<TrackSummaryProjection>>

    @Query(
        "SELECT " + TRACK_SUMMARY_COLUMNS + " FROM tracks " +
            "WHERE isExcluded = 1 AND isForceIncluded = 0" + DEFAULT_TITLE_ORDER_BY
    )
    fun observeExcludedTrackProjections(): Flow<List<TrackSummaryProjection>>

    @Query(
        "SELECT " + TRACK_SUMMARY_COLUMNS + " FROM tracks WHERE " + VISIBLE_TRACK_FILTER +
            DEFAULT_TITLE_ORDER_BY
    )
    suspend fun getVisibleTracks(): List<TrackSummaryProjection>

    /** Loads visible projections for [fileIds] in chunks to respect SQLite variable limits. */
    @Transaction
    suspend fun getVisibleTrackProjectionsByIds(fileIds: List<Long>): List<TrackSummaryProjection> {
        if (fileIds.isEmpty()) return emptyList()
        val distinctIds = fileIds.distinct()
        val result = ArrayList<TrackSummaryProjection>(distinctIds.size)
        for (chunk in distinctIds.chunked(ID_CHUNK_SIZE)) {
            result.addAll(getVisibleTrackProjectionsByIdsChunk(chunk))
        }
        return result
    }

    @Query(
        "SELECT " + TRACK_SUMMARY_COLUMNS + " FROM tracks WHERE " + VISIBLE_TRACK_FILTER +
            " AND fileId IN (:fileIds)"
    )
    suspend fun getVisibleTrackProjectionsByIdsChunk(
        fileIds: List<Long>
    ): List<TrackSummaryProjection>

    @RawQuery(observedEntities = [TrackEntity::class])
    fun pagingVisibleTracksRaw(query: RoomRawQuery): PagingSource<Int, TrackPagedRow>

    fun pagingVisibleTracks(
        query: ParsedTrackSearchQuery,
        sortField: String,
        ascending: Boolean
    ): PagingSource<Int, TrackPagedRow> =
        pagingVisibleTracksRaw(pagingVisibleTracksQuery(query, sortField, ascending))

    @RawQuery
    suspend fun getVisibleTracksFilteredRaw(query: RoomRawQuery): List<TrackSummaryProjection>

    suspend fun getVisibleTracksFiltered(
        query: ParsedTrackSearchQuery,
        sortField: String,
        ascending: Boolean
    ): List<TrackSummaryProjection> =
        getVisibleTracksFilteredRaw(visibleTracksFilteredQuery(query, sortField, ascending))

    @RawQuery
    suspend fun getVisibleSectionRowsRaw(query: RoomRawQuery): List<TrackSectionRow>

    suspend fun getVisibleSectionRows(
        query: ParsedTrackSearchQuery,
        sortField: String,
        ascending: Boolean
    ): List<TrackSectionRow> =
        getVisibleSectionRowsRaw(visibleSectionRowsQuery(query, sortField, ascending))

    @Query("SELECT COUNT(*) FROM tracks WHERE " + VISIBLE_TRACK_FILTER)
    fun observeVisibleTrackCount(): Flow<Int>

    @Query("SELECT genres FROM tracks WHERE " + VISIBLE_TRACK_FILTER)
    fun observeVisibleGenres(): Flow<List<TrackGenresRow>>

    @Query(
        "SELECT format, sampleRate, bitRate, bitDepth, isHiRes, sizeBytes, durationMs, " +
            "isExcluded, isForceIncluded FROM tracks"
    )
    fun observeStorageRows(): Flow<List<TrackStorageRow>>

    @Query("SELECT " + TRACK_SUMMARY_COLUMNS + " FROM tracks" + DEFAULT_TITLE_ORDER_BY)
    suspend fun getAllTrackProjections(): List<TrackSummaryProjection>
}
