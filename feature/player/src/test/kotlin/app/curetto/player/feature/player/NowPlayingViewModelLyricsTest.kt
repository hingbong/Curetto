package app.curetto.player.feature.player

import androidx.paging.PagingData
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.model.AlbumSortField
import app.curetto.player.core.model.AlbumSummary
import app.curetto.player.core.model.AppThemeMode
import app.curetto.player.core.model.ArtistSortField
import app.curetto.player.core.model.ArtistSummary
import app.curetto.player.core.model.ArtworkColorMode
import app.curetto.player.core.model.AudioOutputInfo
import app.curetto.player.core.model.FolderSummary
import app.curetto.player.core.model.GenreSummary
import app.curetto.player.core.model.GridDensity
import app.curetto.player.core.model.ImportedLyricsPreview
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.LyricsDeleteResult
import app.curetto.player.core.model.LyricsDirectoryWriteAccess
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.LyricsInfo
import app.curetto.player.core.model.LyricsRepository
import app.curetto.player.core.model.LyricsSaveResult
import app.curetto.player.core.model.LyricsSelectionMode
import app.curetto.player.core.model.LyricsSource
import app.curetto.player.core.model.LyricsTrackOverview
import app.curetto.player.core.model.PagedTrackItem
import app.curetto.player.core.model.PlayOrderMode
import app.curetto.player.core.model.PlaybackState
import app.curetto.player.core.model.PlayerGateway
import app.curetto.player.core.model.PlaylistEntry
import app.curetto.player.core.model.PlaylistSortField
import app.curetto.player.core.model.PlaylistSummary
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.SafTreeUriStore
import app.curetto.player.core.model.ScanProgress
import app.curetto.player.core.model.SortDirection
import app.curetto.player.core.model.TrackDetail
import app.curetto.player.core.model.TrackLocateResult
import app.curetto.player.core.model.TrackLyricsDetail
import app.curetto.player.core.model.TrackLyricsPreference
import app.curetto.player.core.model.TrackSortField
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.core.model.UserPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NowPlayingViewModelLyricsTest {
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun trackDetailStaysClosedAfterSwitchingTrackAndMutatingPreviousTrackLyrics() =
        runTest(testDispatcher) {
            val trackA = testTrack(fileId = 1L, fileName = "trackA.flac")
            val trackB = testTrack(fileId = 2L, fileName = "trackB.flac")
            val playerGateway = FakePlayerGateway(PlaybackState(currentTrack = trackA))
            val libraryRepo = FakeLibraryRepository(mapOf(1L to trackA, 2L to trackB))
            val lyricsRepo = FakeLyricsRepository(mapOf(1L to trackA, 2L to trackB))
            val viewModel = createViewModel(
                playerGateway = playerGateway,
                libraryRepository = libraryRepo,
                lyricsRepository = lyricsRepo
            )
            val trackDetailJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.trackDetail.collect {}
            }
            val lyricsDetailJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.lyricsDetail.collect {}
            }

            viewModel.openTrackDetail()
            advanceUntilIdle()
            assertEquals(1L, viewModel.trackDetail.value?.summary?.fileId)

            viewModel.openLyricsManager()
            advanceUntilIdle()
            assertEquals(1L, viewModel.lyricsDetail.value?.track?.fileId)

            libraryRepo.requestedDetailFileIds.clear()
            playerGateway.mutablePlaybackState.value = PlaybackState(currentTrack = trackB)
            advanceUntilIdle()
            assertNull(viewModel.trackDetail.value)

            viewModel.selectLyricsMode(LyricsSelectionMode.EMBEDDED, null)
            viewModel.adjustLyricsOffset(250L)
            viewModel.submitSaveExternalLyrics(
                audioFileName = trackA.fileName,
                content = "[00:01.00]hello",
                format = LyricsFileFormat.LRC,
                overwrite = true
            )
            advanceUntilIdle()

            assertEquals(listOf(1L to LyricsSelectionMode.EMBEDDED), lyricsRepo.selectionCalls)
            assertEquals(listOf(1L to 250L), lyricsRepo.adjustedDeltas)
            assertEquals(listOf(1L), lyricsRepo.savedFileIds)
            assertNull(viewModel.trackDetail.value)
            assertTrue(libraryRepo.requestedDetailFileIds.isEmpty())

            playerGateway.mutablePlaybackState.value = PlaybackState(currentTrack = trackA)
            advanceUntilIdle()
            assertNull(viewModel.trackDetail.value)

            trackDetailJob.cancel()
            lyricsDetailJob.cancel()
        }

    @Test
    fun onSafDirectoryGrantedDoesNotReleaseUriWhenInitialReadFails() = runTest(testDispatcher) {
        val store = FakeSafTreeUriStore(
            initialUris = mutableMapOf("Music/sync/" to "content://tree/existing"),
            getError = RuntimeException("read failed"),
            putError = RuntimeException("put failed")
        )
        val viewModel = createViewModel(safTreeUriStore = store)
        val released = mutableListOf<String>()

        viewModel.onSafDirectoryGranted(
            relativePath = "Music/sync/",
            treeUri = "content://tree/existing",
            writeGranted = true,
            onReleaseUris = { released.addAll(it) }
        )
        advanceUntilIdle()

        assertTrue(released.isEmpty())
    }

    @Test
    fun onSafDirectoryGrantedReleasesUnreferencedUriWhenInitialReadSucceedsAndPutFails() =
        runTest(testDispatcher) {
            val store = FakeSafTreeUriStore(
                initialUris = mutableMapOf("Music/other/" to "content://tree/other"),
                putError = RuntimeException("put failed")
            )
            val viewModel = createViewModel(safTreeUriStore = store)
            val released = mutableListOf<String>()

            viewModel.onSafDirectoryGranted(
                relativePath = "Music/sync/",
                treeUri = "content://tree/new",
                writeGranted = true,
                onReleaseUris = { released.addAll(it) }
            )
            advanceUntilIdle()

            assertEquals(listOf("content://tree/new"), released)
        }

    @Test
    fun lyricsDetailRecoversFromErrorAndReopeningSameTrackResubscribes() = runTest(testDispatcher) {
        val trackA = testTrack(fileId = 1L, fileName = "trackA.flac")
        val playerGateway = FakePlayerGateway(PlaybackState(currentTrack = trackA))
        val lyricsRepo = FakeLyricsRepository(mapOf(1L to trackA)).apply {
            failNextDetailObserve = true
        }
        val viewModel = createViewModel(
            playerGateway = playerGateway,
            lyricsRepository = lyricsRepo
        )
        val messages = mutableListOf<UiText>()
        val detailJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.lyricsDetail.collect {}
        }
        val messageJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.lyricsStatusMessage.collect { messages.add(it) }
        }

        viewModel.openLyricsManager()
        advanceUntilIdle()

        assertNull(viewModel.lyricsDetail.value)
        assertEquals(
            listOf(UiText.StringResource(DesignR.string.lyrics_manager_load_failed)),
            messages
        )

        viewModel.openLyricsManager()
        advanceUntilIdle()

        assertEquals(1L, viewModel.lyricsDetail.value?.track?.fileId)
        assertEquals(2, lyricsRepo.detailObserveCount)

        detailJob.cancel()
        messageJob.cancel()
    }

    @Test
    fun onSafDirectoryGrantedAcceptsWhitelistedSubdirectoryAndRejectsOutsideWhitelist() =
        runTest(testDispatcher) {
            val store = FakeSafTreeUriStore()
            val prefs = FakePreferencesRepository(
                UserPreferences(whitelistPaths = listOf("Music/sync/"))
            )
            val viewModel = createViewModel(
                safTreeUriStore = store,
                preferencesRepository = prefs
            )
            val released = mutableListOf<String>()
            val messages = mutableListOf<UiText>()
            val messageJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.lyricsStatusMessage.collect { messages.add(it) }
            }

            viewModel.onSafDirectoryGranted(
                relativePath = "Music/sync/Albums/",
                treeUri = "content://tree/sub",
                writeGranted = true,
                onReleaseUris = { released.addAll(it) }
            )
            advanceUntilIdle()

            assertEquals(
                mapOf("Music/sync/Albums/" to "content://tree/sub"),
                store.getSafTreeUris()
            )
            assertTrue(released.isEmpty())

            viewModel.onSafDirectoryGranted(
                relativePath = "Music/outside/",
                treeUri = "content://tree/outside",
                writeGranted = true,
                onReleaseUris = { released.addAll(it) }
            )
            advanceUntilIdle()

            assertEquals(
                mapOf("Music/sync/Albums/" to "content://tree/sub"),
                store.getSafTreeUris()
            )
            assertEquals(listOf("content://tree/outside"), released)
            assertEquals(
                listOf(
                    UiText.StringResource(
                        DesignR.string.lyrics_saf_write_granted,
                        "Music/sync/Albums/"
                    ),
                    UiText.StringResource(DesignR.string.lyrics_saf_outside_whitelist)
                ),
                messages
            )
            messageJob.cancel()
        }

    private fun createViewModel(
        playerGateway: PlayerGateway = FakePlayerGateway(),
        libraryRepository: LibraryRepository = FakeLibraryRepository(),
        lyricsRepository: LyricsRepository = FakeLyricsRepository(),
        safTreeUriStore: SafTreeUriStore = FakeSafTreeUriStore(),
        preferencesRepository: PreferencesRepository = FakePreferencesRepository()
    ): NowPlayingViewModel = NowPlayingViewModel(
        playerGateway = playerGateway,
        libraryRepository = libraryRepository,
        lyricsRepository = lyricsRepository,
        safTreeUriStore = safTreeUriStore,
        preferencesRepository = preferencesRepository
    )

    private fun testTrack(fileId: Long, fileName: String): TrackSummary = TrackSummary(
        fileId = fileId,
        trackFingerprint = "fp-$fileId",
        semanticKey = "sem-$fileId",
        contentUri = "content://media/audio/$fileId",
        relativePath = "Music/sync/",
        fileName = fileName,
        title = "Track $fileId",
        sortKey = "track $fileId",
        artistSortKey = "artist",
        albumKey = "album",
        albumName = "Album",
        albumArtists = listOf("Artist"),
        artists = listOf("Artist"),
        genres = listOf("Pop"),
        year = 2025,
        trackNumber = fileId.toInt(),
        discNumber = 1,
        durationMs = 180_000L,
        format = "flac",
        sampleRate = 48_000,
        bitRate = 1_411_000,
        bitDepth = 24,
        hasArtwork = false,
        isHiRes = true,
        dateAddedMs = 1L,
        isExcluded = false,
        isForceIncluded = false
    )

    private class FakePlayerGateway(initialState: PlaybackState = PlaybackState()) :
        PlayerGateway {
        val mutablePlaybackState = MutableStateFlow(initialState)
        private val mutableAudioOutput = MutableStateFlow<AudioOutputInfo?>(null)

        override val playbackState: StateFlow<PlaybackState> = mutablePlaybackState.asStateFlow()

        override val audioOutput: StateFlow<AudioOutputInfo?> = mutableAudioOutput.asStateFlow()

        override suspend fun playTracks(
            tracks: List<TrackSummary>,
            startIndex: Int,
            isManualSelection: Boolean,
            orderMode: PlayOrderMode?
        ) = Unit

        override suspend fun playRandom(tracks: List<TrackSummary>, smartPick: Boolean) = Unit

        override suspend fun togglePlayPause() = Unit

        override suspend fun seekTo(positionMs: Long) = Unit

        override suspend fun skipNext() = Unit

        override suspend fun skipPrevious() = Unit

        override suspend fun skipToQueueIndex(
            index: Int,
            expectedFileId: Long?,
            expectedEntryId: Long?
        ) = Unit

        override suspend fun setShuffle(enabled: Boolean) = Unit

        override suspend fun setPlayOrderMode(mode: PlayOrderMode) = Unit

        override suspend fun cyclePlayOrderMode() = Unit

        override suspend fun cycleRepeatMode() = Unit

        override suspend fun enqueueNext(track: TrackSummary) = Unit

        override suspend fun removeFromQueue(
            index: Int,
            expectedFileId: Long?,
            expectedEntryId: Long?
        ) = Unit

        override suspend fun clearQueue() = Unit

        override suspend fun setSleepTimerMinutes(minutes: Int) = Unit

        override suspend fun setSleepAfterCurrentTrack() = Unit

        override suspend fun cancelSleepTimer() = Unit
    }

    private class FakeLibraryRepository(private val tracks: Map<Long, TrackSummary> = emptyMap()) :
        LibraryRepository {
        val requestedDetailFileIds = mutableListOf<Long>()

        override fun observeVisibleTrackCount(): Flow<Int> = flowOf(tracks.size)

        override fun observePagedVisibleTracks(query: String): Flow<PagingData<PagedTrackItem>> =
            emptyFlow()

        override suspend fun getPlayableVisibleTracks(query: String): List<TrackSummary> =
            tracks.values.toList()

        override suspend fun locateVisibleTrack(
            fileId: Long,
            trackFingerprint: String,
            query: String
        ): TrackLocateResult? = null

        override suspend fun getVisibleSectionStarts(query: String): Map<String, Int> = emptyMap()

        override fun observeGenres(): Flow<List<GenreSummary>> = flowOf(emptyList())

        override fun observeVisibleTracksChanged(): Flow<Unit> = emptyFlow()

        override fun observeAlbums(): Flow<List<AlbumSummary>> = flowOf(emptyList())

        override fun observeAlbumTracks(albumKey: String): Flow<List<TrackSummary>> =
            flowOf(emptyList())

        override fun observeArtists(): Flow<List<ArtistSummary>> = flowOf(emptyList())

        override fun observeAlbumArtists(): Flow<List<ArtistSummary>> = flowOf(emptyList())

        override fun observeArtistTracks(artistName: String): Flow<List<TrackSummary>> =
            flowOf(emptyList())

        override fun observeArtistDetailTracks(
            artistName: String,
            albumArtistOnly: Boolean
        ): Flow<List<TrackSummary>> = flowOf(emptyList())

        override suspend fun getGenreTracks(genreName: String): List<TrackSummary> = emptyList()

        override fun observeFolders(): Flow<List<FolderSummary>> = flowOf(emptyList())

        override fun observeFolderTracks(relativePath: String): Flow<List<TrackSummary>> =
            flowOf(emptyList())

        override fun observePlaylists(): Flow<List<PlaylistSummary>> = flowOf(emptyList())

        override fun observePlaylistEntries(playlistId: Long): Flow<List<PlaylistEntry>> =
            flowOf(emptyList())

        override suspend fun getTrackDetail(fileId: Long): TrackDetail? {
            requestedDetailFileIds.add(fileId)
            val track = tracks[fileId] ?: return null
            return TrackDetail(
                summary = track,
                sizeBytes = 1_024L,
                embeddedLyrics = null,
                externalLrcUri = null,
                excludedByRuleId = null
            )
        }

        override fun observeTrackLyrics(fileId: Long): Flow<List<LrcLine>> = flowOf(emptyList())

        override suspend fun createPlaylist(name: String): Long = 0L

        override suspend fun renamePlaylist(playlistId: Long, newName: String) = Unit

        override suspend fun deletePlaylist(playlistId: Long) = Unit

        override suspend fun addTracksToPlaylist(playlistId: Long, tracks: List<TrackSummary>) =
            Unit

        override suspend fun removeTrackFromPlaylist(
            playlistId: Long,
            position: Int,
            expectedEntries: List<PlaylistEntry>
        ) = Unit

        override suspend fun reorderPlaylist(
            playlistId: Long,
            fromPos: Int,
            toPos: Int,
            expectedEntries: List<PlaylistEntry>
        ) = Unit

        override fun observeScanProgress(): Flow<ScanProgress> = emptyFlow()

        override suspend fun triggerIncrementalScan(forceFull: Boolean) = Unit

        override suspend fun clearTracksForEmptyWhitelist(): Boolean = false
    }

    private class FakeLyricsRepository(tracks: Map<Long, TrackSummary> = emptyMap()) :
        LyricsRepository {
        private val details = MutableStateFlow(
            tracks.mapValues { (fileId, track) ->
                TrackLyricsDetail(
                    track = track,
                    activeInfo = LyricsInfo(source = LyricsSource.EXTERNAL_LRC, isTimed = true),
                    preference = TrackLyricsPreference(trackFingerprint = "fp-$fileId"),
                    externalFiles = emptyList(),
                    embedded = null,
                    writeAccess = LyricsDirectoryWriteAccess.WRITABLE,
                    matchingWhitelistPath = "Music/sync/"
                )
            }
        )

        val selectionCalls = mutableListOf<Pair<Long, LyricsSelectionMode>>()
        val adjustedDeltas = mutableListOf<Pair<Long, Long>>()
        val savedFileIds = mutableListOf<Long>()
        var failNextDetailObserve = false
        var detailObserveCount = 0

        override fun observeLibraryLyricsOverview(): Flow<List<LyricsTrackOverview>> =
            flowOf(emptyList())

        override fun observeTrackLyricsDetail(fileId: Long): Flow<TrackLyricsDetail?> {
            detailObserveCount++
            if (failNextDetailObserve) {
                failNextDetailObserve = false
                return flow { throw RuntimeException("load boom") }
            }
            return details.map { it[fileId] }
        }

        override suspend fun readExternalLyricsText(uri: String): Result<String> =
            Result.success("")

        override suspend fun inspectExternalLyricsFile(uri: String): Result<ImportedLyricsPreview> =
            Result.failure(UnsupportedOperationException("Not used"))

        override suspend fun setTrackLyricsSelection(
            fileId: Long,
            mode: LyricsSelectionMode,
            selectedFileName: String?
        ) {
            selectionCalls.add(fileId to mode)
            val current = details.value[fileId] ?: return
            val updatedSource = when (mode) {
                LyricsSelectionMode.EMBEDDED -> LyricsSource.EMBEDDED
                LyricsSelectionMode.NONE -> LyricsSource.NONE
                LyricsSelectionMode.AUTO, LyricsSelectionMode.EXTERNAL_FILE ->
                    LyricsSource.EXTERNAL_LRC
            }
            val updated = current.copy(
                activeInfo = current.activeInfo.copy(source = updatedSource),
                preference = current.preference.copy(
                    selectionMode = mode,
                    selectedFileName = selectedFileName
                )
            )
            details.value = details.value + (fileId to updated)
        }

        override suspend fun setTrackLyricsOffset(fileId: Long, offsetMs: Long) {
            val current = details.value[fileId] ?: return
            val updated = current.copy(
                activeInfo = current.activeInfo.copy(offsetMs = offsetMs),
                preference = current.preference.copy(offsetMs = offsetMs)
            )
            details.value = details.value + (fileId to updated)
        }

        override suspend fun adjustTrackLyricsOffset(fileId: Long, deltaMs: Long): Long {
            adjustedDeltas.add(fileId to deltaMs)
            val current = details.value[fileId] ?: return deltaMs
            val next = current.preference.offsetMs + deltaMs
            setTrackLyricsOffset(fileId, next)
            return next
        }

        override suspend fun saveExternalLyrics(
            fileId: Long,
            content: String,
            format: LyricsFileFormat,
            overwrite: Boolean,
            selectAfterSave: Boolean
        ): LyricsSaveResult {
            savedFileIds.add(fileId)
            val current = details.value[fileId]
            if (current != null) {
                val fileName = "track$fileId.${format.extension}"
                val updated = current.copy(
                    activeInfo = current.activeInfo.copy(
                        hasExternalLrc = true,
                        activeFileName = fileName
                    )
                )
                details.value = details.value + (fileId to updated)
                return LyricsSaveResult.Saved(fileName, "content://lyrics/$fileName")
            }
            return LyricsSaveResult.Error("Track missing")
        }

        override suspend fun deleteExternalLyrics(
            fileId: Long,
            displayName: String
        ): LyricsDeleteResult = LyricsDeleteResult.Deleted

        override suspend fun writeOffsetToExternalLrc(
            fileId: Long,
            displayName: String,
            offsetMs: Long
        ): LyricsSaveResult = LyricsSaveResult.Saved(displayName, "content://lyrics/$displayName")

        override suspend fun exportLyricsToUri(outputUri: String, content: String): Result<Unit> =
            Result.success(Unit)

        override suspend fun getDirectoryWriteAccess(
            relativePath: String
        ): LyricsDirectoryWriteAccess = LyricsDirectoryWriteAccess.WRITABLE

        override suspend fun getWhitelistWriteAccessMap(
            whitelistPaths: List<String>
        ): Map<String, LyricsDirectoryWriteAccess> = emptyMap()

        override fun notifySafPermissionsChanged() = Unit
    }

    private class FakeSafTreeUriStore(
        initialUris: MutableMap<String, String> = mutableMapOf(),
        private val getError: Throwable? = null,
        private val putError: Throwable? = null
    ) : SafTreeUriStore {
        private val uris = initialUris

        override suspend fun getSafTreeUris(): Map<String, String> {
            getError?.let { throw it }
            return uris.toMap()
        }

        override suspend fun putSafTreeUri(whitelistPath: String, treeUri: String) {
            putError?.let { throw it }
            uris[whitelistPath] = treeUri
        }

        override suspend fun removeSafTreeUri(whitelistPath: String) {
            uris.remove(whitelistPath)
        }

        override suspend fun pruneSafTreeUris(allowedPaths: Set<String>) {
            uris.keys.retainAll(allowedPaths)
        }
    }

    private class FakePreferencesRepository(initial: UserPreferences = UserPreferences()) :
        PreferencesRepository {
        private val preferences = MutableStateFlow(initial)

        override fun observePreferences(): Flow<UserPreferences> = preferences.asStateFlow()

        override fun observePreferencesRepaired(): Flow<Boolean> = flowOf(false)

        override suspend fun readPreferences(): UserPreferences = preferences.value

        override suspend fun updateWhitelistPaths(
            forcePersist: Boolean,
            transform: (List<String>) -> List<String>
        ): List<String> = transform(preferences.value.whitelistPaths)

        override suspend fun restoreWhitelistPaths(
            paths: List<String>,
            repairedFromCorruption: Boolean
        ): List<String> = paths

        override suspend fun applyImportedPreferences(preferences: UserPreferences): Boolean = true

        override suspend fun setWhitelistPaths(paths: List<String>) = Unit

        override suspend fun setAudioOffloading(enabled: Boolean) = Unit

        override suspend fun setArtworkColorMode(mode: ArtworkColorMode) = Unit

        override suspend fun setThemeMode(mode: AppThemeMode) = Unit

        override suspend fun setGridDensity(density: GridDensity) = Unit

        override suspend fun setTrackSort(field: TrackSortField, direction: SortDirection) = Unit

        override suspend fun setAlbumSort(field: AlbumSortField, direction: SortDirection) = Unit

        override suspend fun setArtistSort(field: ArtistSortField, direction: SortDirection) = Unit

        override suspend fun setPlaylistSort(field: PlaylistSortField, direction: SortDirection) =
            Unit
    }
}
