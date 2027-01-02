package app.curetto.player.feature.settings

import androidx.paging.PagingData
import app.curetto.addon.api.AddonActionResponse
import app.curetto.addon.api.AddonStatus
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.model.AddonGateway
import app.curetto.player.core.model.AddonStartFailureReason
import app.curetto.player.core.model.AddonStartResult
import app.curetto.player.core.model.AlbumSortField
import app.curetto.player.core.model.AlbumSummary
import app.curetto.player.core.model.AppBuildInfo
import app.curetto.player.core.model.AppThemeMode
import app.curetto.player.core.model.ArtistSortField
import app.curetto.player.core.model.ArtistSummary
import app.curetto.player.core.model.ArtworkColorMode
import app.curetto.player.core.model.BackupRepository
import app.curetto.player.core.model.ExclusionAuditItem
import app.curetto.player.core.model.FilterRepository
import app.curetto.player.core.model.FilterRule
import app.curetto.player.core.model.FolderSummary
import app.curetto.player.core.model.GenreSummary
import app.curetto.player.core.model.GridDensity
import app.curetto.player.core.model.ImportResult
import app.curetto.player.core.model.ImportedLyricsPreview
import app.curetto.player.core.model.InstalledAddon
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.LyricsDeleteResult
import app.curetto.player.core.model.LyricsDirectoryWriteAccess
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.LyricsRepository
import app.curetto.player.core.model.LyricsSaveResult
import app.curetto.player.core.model.LyricsSelectionMode
import app.curetto.player.core.model.LyricsTrackOverview
import app.curetto.player.core.model.PagedTrackItem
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
import kotlinx.coroutines.flow.flowOf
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
class SettingsViewModelWhitelistGrantTest {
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
    fun grantUpdatesSafStoreWithoutMutatingWhitelistOrTriggeringScan() = runTest(testDispatcher) {
        val prefs = FakePreferencesRepository(
            UserPreferences(whitelistPaths = listOf("Music/sync/", "Music/extra/"))
        )
        val store = FakeSafTreeUriStore(
            mutableMapOf("Music/sync/" to "content://tree/old-sync")
        )
        val libraryRepo = FakeLibraryRepository()
        val lyricsRepo = FakeLyricsRepository(
            writeAccessMap = mapOf(
                "Music/sync/" to LyricsDirectoryWriteAccess.WRITABLE,
                "Music/extra/" to LyricsDirectoryWriteAccess.WRITABLE
            )
        )
        val viewModel = createViewModel(
            preferencesRepository = prefs,
            safTreeUriStore = store,
            libraryRepository = libraryRepo,
            lyricsRepository = lyricsRepo
        )
        val statusMessages = mutableListOf<UiText>()
        val statusJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.statusMessage.collect { statusMessages.add(it) }
        }

        viewModel.grantWhitelistDirectoryWriteAccess(
            targetPath = "Music/sync/",
            treeUri = "content://tree/new-sync",
            writeGranted = true
        )
        advanceUntilIdle()

        assertEquals(
            mapOf("Music/sync/" to "content://tree/new-sync"),
            store.getSafTreeUris()
        )
        assertEquals(0, prefs.updateWhitelistPathsCalls)
        assertEquals(0, libraryRepo.scanCalls)
        assertEquals(1, lyricsRepo.safChangedCalls)
        assertEquals(
            listOf(UiText.StringResource(R.string.lyrics_management_write_access_granted)),
            statusMessages
        )
        assertNull(viewModel.errorMessage.value)
        statusJob.cancel()
    }

    @Test
    fun grantReleasesReplacedUnreferencedOldUri() = runTest(testDispatcher) {
        val prefs = FakePreferencesRepository(
            UserPreferences(whitelistPaths = listOf("Music/a/", "Music/b/", "Music/c/"))
        )
        val store = FakeSafTreeUriStore(
            mutableMapOf(
                "Music/a/" to "content://tree/old-unique",
                "Music/b/" to "content://tree/shared",
                "Music/c/" to "content://tree/shared"
            )
        )
        val viewModel = createViewModel(
            preferencesRepository = prefs,
            safTreeUriStore = store
        )
        val releasedBatches = mutableListOf<List<String>>()

        viewModel.grantWhitelistDirectoryWriteAccess(
            targetPath = "Music/a/",
            treeUri = "content://tree/new-a",
            writeGranted = true,
            onReleaseUris = { uris -> releasedBatches += uris }
        )
        advanceUntilIdle()

        assertEquals(listOf(listOf("content://tree/old-unique")), releasedBatches)

        viewModel.grantWhitelistDirectoryWriteAccess(
            targetPath = "Music/b/",
            treeUri = "content://tree/new-b",
            writeGranted = false,
            onReleaseUris = { uris -> releasedBatches += uris }
        )
        advanceUntilIdle()

        assertEquals(listOf(listOf("content://tree/old-unique")), releasedBatches)
    }

    @Test
    fun grantRejectsTargetPathOutsideWhitelistAndReleasesNewUri() = runTest(testDispatcher) {
        val prefs = FakePreferencesRepository(
            UserPreferences(whitelistPaths = listOf("Music/sync/"))
        )
        val store = FakeSafTreeUriStore(
            mutableMapOf("Music/sync/" to "content://tree/existing")
        )
        val libraryRepo = FakeLibraryRepository()
        val lyricsRepo = FakeLyricsRepository()
        val viewModel = createViewModel(
            preferencesRepository = prefs,
            safTreeUriStore = store,
            libraryRepository = libraryRepo,
            lyricsRepository = lyricsRepo
        )
        val releasedBatches = mutableListOf<List<String>>()

        viewModel.grantWhitelistDirectoryWriteAccess(
            targetPath = "Music/outside/",
            treeUri = "content://tree/outside",
            writeGranted = true,
            onReleaseUris = { uris -> releasedBatches += uris }
        )
        advanceUntilIdle()

        assertEquals(
            mapOf("Music/sync/" to "content://tree/existing"),
            store.getSafTreeUris()
        )
        assertEquals(listOf(listOf("content://tree/outside")), releasedBatches)
        assertEquals(0, prefs.updateWhitelistPathsCalls)
        assertEquals(0, libraryRepo.scanCalls)
        assertEquals(0, lyricsRepo.safChangedCalls)
        assertEquals(
            UiText.StringResource(R.string.whitelist_grant_folder_mismatch, "Music/outside/"),
            viewModel.errorMessage.value
        )
        assertTrue(viewModel.whitelistWriteAccess.value.isEmpty())
    }

    private fun createViewModel(
        preferencesRepository: PreferencesRepository = FakePreferencesRepository(),
        safTreeUriStore: SafTreeUriStore = FakeSafTreeUriStore(),
        filterRepository: FilterRepository = FakeFilterRepository(),
        backupRepository: BackupRepository = FakeBackupRepository(),
        libraryRepository: LibraryRepository = FakeLibraryRepository(),
        lyricsRepository: LyricsRepository = FakeLyricsRepository(),
        addonGateway: AddonGateway = FakeAddonGateway()
    ): SettingsViewModel = SettingsViewModel(
        preferencesRepository = preferencesRepository,
        safTreeUriStore = safTreeUriStore,
        filterRepository = filterRepository,
        backupRepository = backupRepository,
        libraryRepository = libraryRepository,
        lyricsRepository = lyricsRepository,
        addonGateway = addonGateway,
        buildInfo = AppBuildInfo()
    )

    private class FakePreferencesRepository(initial: UserPreferences = UserPreferences()) :
        PreferencesRepository {
        private val state = MutableStateFlow(initial)
        var updateWhitelistPathsCalls = 0

        override fun observePreferences(): Flow<UserPreferences> = state.asStateFlow()

        override fun observePreferencesRepaired(): Flow<Boolean> = flowOf(false)

        override suspend fun readPreferences(): UserPreferences = state.value

        override suspend fun updateWhitelistPaths(
            forcePersist: Boolean,
            transform: (List<String>) -> List<String>
        ): List<String> {
            updateWhitelistPathsCalls++
            val updated = transform(state.value.whitelistPaths)
            state.value = state.value.copy(whitelistPaths = updated)
            return updated
        }

        override suspend fun restoreWhitelistPaths(
            paths: List<String>,
            repairedFromCorruption: Boolean
        ): List<String> {
            state.value = state.value.copy(whitelistPaths = paths)
            return paths
        }

        override suspend fun applyImportedPreferences(preferences: UserPreferences): Boolean {
            state.value = preferences
            return true
        }

        override suspend fun setWhitelistPaths(paths: List<String>) {
            state.value = state.value.copy(whitelistPaths = paths)
        }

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

    private class FakeSafTreeUriStore(
        private val uris: MutableMap<String, String> = mutableMapOf()
    ) : SafTreeUriStore {
        override suspend fun getSafTreeUris(): Map<String, String> = uris.toMap()

        override suspend fun putSafTreeUri(whitelistPath: String, treeUri: String) {
            uris[whitelistPath] = treeUri
        }

        override suspend fun removeSafTreeUri(whitelistPath: String) {
            uris.remove(whitelistPath)
        }

        override suspend fun pruneSafTreeUris(allowedPaths: Set<String>) {
            uris.keys.retainAll(allowedPaths)
        }
    }

    private class FakeFilterRepository : FilterRepository {
        override fun observeRules(): Flow<List<FilterRule>> = flowOf(emptyList())

        override fun observeExcludedTracks(): Flow<List<ExclusionAuditItem>> = flowOf(emptyList())

        override suspend fun upsertRule(rule: FilterRule) = Unit

        override suspend fun toggleRule(ruleId: Long, enabled: Boolean) = Unit

        override suspend fun deleteRule(ruleId: Long) = Unit

        override suspend fun setForceIncluded(trackFingerprint: String, forceInclude: Boolean) =
            Unit
    }

    private class FakeBackupRepository : BackupRepository {
        override suspend fun exportBackupToUri(outputUriString: String): Result<Unit> =
            Result.success(Unit)

        override suspend fun importBackupFromUri(inputUriString: String): Result<ImportResult> =
            Result.failure(UnsupportedOperationException("Not used"))
    }

    private class FakeLibraryRepository : LibraryRepository {
        var scanCalls = 0

        override fun observeVisibleTrackCount(): Flow<Int> = flowOf(0)

        override fun observePagedVisibleTracks(query: String): Flow<PagingData<PagedTrackItem>> =
            emptyFlow()

        override suspend fun getPlayableVisibleTracks(query: String): List<TrackSummary> =
            emptyList()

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

        override suspend fun getTrackDetail(fileId: Long): TrackDetail? = null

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

        override fun observeScanProgress(): Flow<ScanProgress> = flowOf(ScanProgress())

        override suspend fun triggerIncrementalScan(forceFull: Boolean) {
            scanCalls++
        }

        override suspend fun clearTracksForEmptyWhitelist(): Boolean = false
    }

    private class FakeLyricsRepository(
        private val writeAccessMap: Map<String, LyricsDirectoryWriteAccess> = emptyMap()
    ) : LyricsRepository {
        var safChangedCalls = 0

        override fun observeLibraryLyricsOverview(): Flow<List<LyricsTrackOverview>> =
            flowOf(emptyList())

        override fun observeTrackLyricsDetail(fileId: Long): Flow<TrackLyricsDetail?> = flowOf(null)

        override suspend fun readExternalLyricsText(uri: String): Result<String> =
            Result.success("")

        override suspend fun inspectExternalLyricsFile(uri: String): Result<ImportedLyricsPreview> =
            Result.failure(UnsupportedOperationException("Not used"))

        override suspend fun setTrackLyricsSelection(
            fileId: Long,
            mode: LyricsSelectionMode,
            selectedFileName: String?
        ) = Unit

        override suspend fun setTrackLyricsOffset(fileId: Long, offsetMs: Long) = Unit

        override suspend fun adjustTrackLyricsOffset(fileId: Long, deltaMs: Long): Long = deltaMs

        override suspend fun saveExternalLyrics(
            fileId: Long,
            content: String,
            format: LyricsFileFormat,
            overwrite: Boolean,
            selectAfterSave: Boolean
        ): LyricsSaveResult = LyricsSaveResult.Error("Not used")

        override suspend fun deleteExternalLyrics(
            fileId: Long,
            displayName: String
        ): LyricsDeleteResult = LyricsDeleteResult.Deleted

        override suspend fun writeOffsetToExternalLrc(
            fileId: Long,
            displayName: String,
            offsetMs: Long
        ): LyricsSaveResult = LyricsSaveResult.Error("Not used")

        override suspend fun exportLyricsToUri(outputUri: String, content: String): Result<Unit> =
            Result.success(Unit)

        override suspend fun getDirectoryWriteAccess(
            relativePath: String
        ): LyricsDirectoryWriteAccess = LyricsDirectoryWriteAccess.WRITABLE

        override suspend fun getWhitelistWriteAccessMap(
            whitelistPaths: List<String>
        ): Map<String, LyricsDirectoryWriteAccess> = writeAccessMap

        override fun notifySafPermissionsChanged() {
            safChangedCalls++
        }
    }

    private class FakeAddonGateway : AddonGateway {
        private val state = MutableStateFlow<List<InstalledAddon>>(emptyList())

        override val addons: StateFlow<List<InstalledAddon>> = state.asStateFlow()

        override suspend fun refreshAddons() = Unit

        override suspend fun getStatus(packageName: String, addonId: String): Result<AddonStatus> =
            Result.failure(UnsupportedOperationException("Not used"))

        override suspend fun performAction(
            packageName: String,
            addonId: String,
            actionId: String,
            input: String?
        ): Result<AddonActionResponse> = Result.failure(UnsupportedOperationException("Not used"))

        override suspend fun stopAddon(packageName: String, addonId: String): Result<Unit> =
            Result.success(Unit)

        override suspend fun startAddonService(
            packageName: String,
            serviceClassName: String,
            localeTag: String?
        ): AddonStartResult = AddonStartResult.Failed(AddonStartFailureReason.UNKNOWN)
    }
}
