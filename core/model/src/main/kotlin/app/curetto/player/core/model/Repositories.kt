package app.curetto.player.core.model

import androidx.paging.PagingData
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** A genre name with the number of visible tracks carrying it. */
data class GenreSummary(val name: String, val trackCount: Int)

/** A visible track's identity and its 0-based 1:1 row index in the paged songs query. */
data class TrackLocateResult(val fileId: Long, val itemIndex: Int)

interface LibraryRepository {
    fun observeVisibleTrackCount(): Flow<Int>

    fun observePagedVisibleTracks(query: String = ""): Flow<PagingData<PagedTrackItem>>

    suspend fun getPlayableVisibleTracks(query: String = ""): List<TrackSummary>

    suspend fun locateVisibleTrack(
        fileId: Long,
        trackFingerprint: String,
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

    fun observeArtistDetailTracks(
        artistName: String,
        albumArtistOnly: Boolean = false
    ): Flow<List<TrackSummary>>

    suspend fun getGenreTracks(genreName: String): List<TrackSummary>

    fun observeFolders(): Flow<List<FolderSummary>>

    fun observeFolderTracks(relativePath: String): Flow<List<TrackSummary>>

    fun observePlaylists(): Flow<List<PlaylistSummary>>

    fun observePlaylistEntries(playlistId: Long): Flow<List<PlaylistEntry>>

    suspend fun getTrackDetail(fileId: Long): TrackDetail?

    fun observeTrackLyrics(fileId: Long): Flow<List<LrcLine>>

    suspend fun createPlaylist(name: String): Long

    suspend fun renamePlaylist(playlistId: Long, newName: String)

    suspend fun deletePlaylist(playlistId: Long)

    suspend fun addTracksToPlaylist(playlistId: Long, tracks: List<TrackSummary>)

    suspend fun removeTrackFromPlaylist(
        playlistId: Long,
        position: Int,
        expectedEntries: List<PlaylistEntry>
    )

    suspend fun reorderPlaylist(
        playlistId: Long,
        fromPos: Int,
        toPos: Int,
        expectedEntries: List<PlaylistEntry>
    )

    fun observeScanProgress(): Flow<ScanProgress>

    suspend fun triggerIncrementalScan(forceFull: Boolean = false)

    suspend fun clearTracksForEmptyWhitelist(): Boolean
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

    fun observeLibraryStorageReport(): Flow<LibraryStorageReport>

    suspend fun recordPlayEvent(event: PlayEventRecord)
}

interface BackupRepository {
    suspend fun exportBackupToUri(outputUriString: String): Result<Unit>

    suspend fun importBackupFromUri(inputUriString: String): Result<ImportResult>
}

interface LyricsRepository {
    fun observeLibraryLyricsOverview(): Flow<List<LyricsTrackOverview>>

    fun observeTrackLyricsDetail(fileId: Long): Flow<TrackLyricsDetail?>

    suspend fun readExternalLyricsText(uri: String): Result<String>

    suspend fun inspectExternalLyricsFile(uri: String): Result<ImportedLyricsPreview>

    suspend fun inspectRawLyricsText(
        rawText: String,
        originalFileName: String = ""
    ): ImportedLyricsPreview

    suspend fun setTrackLyricsSelection(
        fileId: Long,
        mode: LyricsSelectionMode,
        selectedFileName: String? = null
    )

    suspend fun setTrackLyricsOffset(fileId: Long, offsetMs: Long)

    suspend fun saveExternalLyrics(
        fileId: Long,
        content: String,
        format: LyricsFileFormat,
        overwrite: Boolean = false,
        selectAfterSave: Boolean = true
    ): LyricsSaveResult

    suspend fun deleteExternalLyrics(fileId: Long, displayName: String): LyricsDeleteResult

    suspend fun writeOffsetToExternalLrc(
        fileId: Long,
        displayName: String,
        offsetMs: Long
    ): LyricsSaveResult

    suspend fun exportLyricsToUri(outputUri: String, content: String): Result<Unit>

    suspend fun getDirectoryWriteAccess(relativePath: String): LyricsDirectoryWriteAccess

    suspend fun getWhitelistWriteAccessMap(
        whitelistPaths: List<String>
    ): Map<String, LyricsDirectoryWriteAccess>

    fun notifySafPermissionsChanged()
}

interface PreferencesRepository {
    fun observePreferences(): Flow<UserPreferences>

    /** Observes whether the preferences file currently carries the corruption-repair marker. */
    fun observePreferencesRepaired(): Flow<Boolean>

    /**
     * Reads preferences directly from storage without swallowing transient I/O errors into default
     * values, so callers such as scans and backup exports fail closed.
     */
    suspend fun readPreferences(): UserPreferences

    /**
     * Atomically reads, transforms, normalizes, and persists the scan whitelist in a single edit.
     * Returns the resulting whitelist paths.
     */
    suspend fun updateWhitelistPaths(
        forcePersist: Boolean = false,
        transform: (List<String>) -> List<String>
    ): List<String>

    suspend fun restoreWhitelistPaths(
        paths: List<String>,
        repairedFromCorruption: Boolean
    ): List<String>

    /**
     * Applies every preference key in a single edit so a restore cannot leave the file half
     * written. Returns false when the incoming whitelist holds no usable entry and the stored
     * whitelist was therefore kept.
     */
    suspend fun applyImportedPreferences(preferences: UserPreferences): Boolean

    suspend fun setWhitelistPaths(paths: List<String>)

    suspend fun setAudioOffloading(enabled: Boolean)

    suspend fun setArtworkColorMode(mode: ArtworkColorMode)

    suspend fun setThemeMode(mode: AppThemeMode)

    suspend fun setGridDensity(density: GridDensity)

    suspend fun setTrackSort(field: TrackSortField, direction: SortDirection)

    suspend fun setAlbumSort(field: AlbumSortField, direction: SortDirection)

    suspend fun setArtistSort(field: ArtistSortField, direction: SortDirection)

    suspend fun setPlaylistSort(field: PlaylistSortField, direction: SortDirection)
}

interface PlayerGateway {
    val playbackState: StateFlow<PlaybackState>

    val audioOutput: StateFlow<AudioOutputInfo?>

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

    suspend fun skipToQueueIndex(
        index: Int,
        expectedFileId: Long? = null,
        expectedEntryId: Long? = null
    )

    suspend fun setShuffle(enabled: Boolean)

    suspend fun setPlayOrderMode(mode: PlayOrderMode)

    suspend fun cyclePlayOrderMode()

    suspend fun cycleRepeatMode()

    suspend fun enqueueNext(track: TrackSummary)

    suspend fun removeFromQueue(
        index: Int,
        expectedFileId: Long? = null,
        expectedEntryId: Long? = null
    )

    suspend fun clearQueue()

    suspend fun setSleepTimerMinutes(minutes: Int)

    suspend fun setSleepAfterCurrentTrack()

    suspend fun cancelSleepTimer()
}

/**
 * Section label rule shared by the songs list, its fast index and the canonical SQL sort columns.
 *
 * [sortKey] and [artistSortKey] must be the stored database keys. Delegates to
 * [JapaneseSortText.canonicalTitleSortKey] and [JapaneseSortText.canonicalArtistSortKey] so
 * Kotlin and SQLite share one source of truth.
 */
fun songsSectionKeyFor(
    sortField: TrackSortField,
    sortKey: String?,
    artistSortKey: String?,
    artists: List<String>,
    albumName: String,
    albumFallback: String = ""
): String = when (sortField) {
    TrackSortField.TITLE -> JapaneseSortText.canonicalTitleSortKey(
        sortKey = sortKey,
        title = ""
    ).sectionKey
    TrackSortField.ARTIST -> JapaneseSortText.canonicalArtistSortKey(
        artistSortKey = artistSortKey,
        firstArtist = artists.firstOrNull()
    ).sectionKey
    TrackSortField.ALBUM -> albumName.trim().ifBlank { albumFallback }
    TrackSortField.DATE_ADDED, TrackSortField.DURATION -> albumFallback
}
