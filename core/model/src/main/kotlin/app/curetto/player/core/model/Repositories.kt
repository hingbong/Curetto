package app.curetto.player.core.model

import androidx.paging.PagingData
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** A genre name with the number of visible tracks carrying it. */
data class GenreSummary(val name: String, val trackCount: Int)

/** A visible track's identity and its LazyColumn item index, including section headers. */
data class TrackLocateResult(val fileId: Long, val itemIndex: Int)

interface LibraryRepository {
    fun observeVisibleTracks(query: String = ""): Flow<List<TrackSummary>>

    fun observeVisibleTrackCount(): Flow<Int>

    fun observePagedVisibleTracks(query: String = ""): Flow<PagingData<TrackSummary>>

    suspend fun getPlayableVisibleTracks(query: String = ""): List<TrackSummary>

    suspend fun locateVisibleTrack(
        fileId: Long,
        trackFingerprint: String,
        sortField: TrackSortField,
        query: String = ""
    ): TrackLocateResult?

    suspend fun getVisibleSectionStarts(query: String = ""): Map<String, Int>

    fun observeGenres(): Flow<List<GenreSummary>>

    fun observeVisibleTracksChanged(): Flow<Unit>

    fun observeAlbums(): Flow<List<AlbumSummary>>

    fun observeAlbumTracks(albumKey: String): Flow<List<TrackSummary>>

    fun observeArtists(): Flow<List<ArtistSummary>>

    fun observeAlbumArtists(): Flow<List<ArtistSummary>>

    fun observeArtistTracks(artistName: String): Flow<List<TrackSummary>>

    fun observeFolders(): Flow<List<FolderSummary>>

    fun observeFolderTracks(relativePath: String): Flow<List<TrackSummary>>

    fun observePlaylists(): Flow<List<PlaylistSummary>>

    fun observePlaylistEntries(playlistId: Long): Flow<List<PlaylistEntry>>

    suspend fun getTrackDetail(fileId: Long): TrackDetail?

    suspend fun getTrackLyrics(fileId: Long): List<LrcLine>

    suspend fun createPlaylist(name: String): Long

    suspend fun renamePlaylist(playlistId: Long, newName: String)

    suspend fun deletePlaylist(playlistId: Long)

    suspend fun addTracksToPlaylist(playlistId: Long, tracks: List<TrackSummary>)

    suspend fun removeTrackFromPlaylist(playlistId: Long, position: Int)

    suspend fun reorderPlaylist(playlistId: Long, fromPos: Int, toPos: Int)

    fun observeScanProgress(): Flow<ScanProgress>

    suspend fun triggerIncrementalScan(forceFull: Boolean = false)
}

interface FilterRepository {
    fun observeRules(): Flow<List<FilterRule>>

    fun observeExcludedTracks(): Flow<List<ExclusionAuditItem>>

    suspend fun upsertRule(rule: FilterRule)

    suspend fun toggleRule(ruleId: Long, enabled: Boolean)

    suspend fun deleteRule(ruleId: Long)

    suspend fun setForceIncluded(trackFingerprint: String, forceInclude: Boolean)
}

interface StatsRepository {
    fun observeRecapReport(period: StatsPeriod): Flow<RecapReport>

    suspend fun recordPlayEvent(event: PlayEventRecord)
}

interface BackupRepository {
    suspend fun exportBackupToUri(outputUriString: String): Result<Unit>

    suspend fun importBackupFromUri(inputUriString: String): Result<ImportResult>
}

interface PreferencesRepository {
    fun observePreferences(): Flow<UserPreferences>

    suspend fun setWhitelistPaths(paths: List<String>)

    suspend fun setAudioOffloading(enabled: Boolean)

    suspend fun setArtworkColorMode(mode: ArtworkColorMode)

    suspend fun setGridDensity(density: GridDensity)

    suspend fun setPinyinFallbackForHan(enabled: Boolean)

    suspend fun setTrackSort(field: TrackSortField, direction: SortDirection)

    suspend fun setAlbumSort(field: AlbumSortField, direction: SortDirection)

    suspend fun setArtistSort(field: ArtistSortField, direction: SortDirection)

    suspend fun setPlaylistSort(field: PlaylistSortField, direction: SortDirection)
}

interface PlayerGateway {
    val playbackState: StateFlow<PlaybackState>

    suspend fun playTracks(
        tracks: List<TrackSummary>,
        startIndex: Int = 0,
        isManualSelection: Boolean = true,
        orderMode: PlayOrderMode? = null
    )

    suspend fun playRandom(tracks: List<TrackSummary>, smartPick: Boolean = false)

    suspend fun togglePlayPause()

    suspend fun seekTo(positionMs: Long)

    suspend fun skipNext()

    suspend fun skipPrevious()

    suspend fun skipToQueueIndex(index: Int)

    suspend fun setShuffle(enabled: Boolean)

    suspend fun setPlayOrderMode(mode: PlayOrderMode)

    suspend fun cyclePlayOrderMode()

    suspend fun cycleRepeatMode()

    suspend fun enqueueNext(track: TrackSummary)

    suspend fun removeFromQueue(index: Int)

    suspend fun setSleepTimerMinutes(minutes: Int)

    suspend fun setSleepAfterCurrentTrack()

    suspend fun cancelSleepTimer()
}

/**
 * Section label rule shared by the songs list, its fast index and the paged separator stream.
 *
 * This is the grouping rule shared with the repository SQL order: [sortKey] and [artistSortKey]
 * must be the stored database keys, never a dynamic pinyin fallback key. For TITLE a missing
 * stored key falls into the unresolved-kanji section (which SQL orders last); for ARTIST a
 * missing artistSortKey falls back to the first artist's local sort key, matching the SQL
 * first-artist extraction.
 */
fun songsSectionKeyFor(
    sortField: TrackSortField,
    sortKey: String?,
    artistSortKey: String?,
    artists: List<String>,
    albumName: String,
    albumFallback: String = ""
): String = when (sortField) {
    TrackSortField.TITLE -> JapaneseSortText.sectionKey(sortKey)
    TrackSortField.ARTIST -> JapaneseSortText.sectionKey(
        artistSortKey?.takeIf { it.isNotBlank() }
            ?: JapaneseSortText.localSortKey(artists.firstOrNull().orEmpty())
    )
    TrackSortField.ALBUM -> albumName.ifBlank { albumFallback }
    TrackSortField.DATE_ADDED, TrackSortField.DURATION -> albumFallback
}
