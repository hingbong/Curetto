package app.curetto.player.feature.settings

import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.lyrics.LyricsPendingPermission
import app.curetto.player.core.designsystem.component.lyrics.quickInspectRawLyrics
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.model.AlbumSortField
import app.curetto.player.core.model.AppThemeMode
import app.curetto.player.core.model.ArtistSortField
import app.curetto.player.core.model.ArtworkColorMode
import app.curetto.player.core.model.GridDensity
import app.curetto.player.core.model.ImportedLyricsPreview
import app.curetto.player.core.model.LyricsDeleteResult
import app.curetto.player.core.model.LyricsDirectoryWriteAccess
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.LyricsInfo
import app.curetto.player.core.model.LyricsRepository
import app.curetto.player.core.model.LyricsSaveResult
import app.curetto.player.core.model.LyricsSelectionMode
import app.curetto.player.core.model.LyricsTrackOverview
import app.curetto.player.core.model.PlaylistSortField
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.SafTreeUriStore
import app.curetto.player.core.model.SortDirection
import app.curetto.player.core.model.TrackLyricsDetail
import app.curetto.player.core.model.TrackLyricsPreference
import app.curetto.player.core.model.TrackSortField
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.core.model.UserPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LyricsManagementViewModelTest {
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
    fun submitActionsCatchRepositoryExceptionsAndSurfaceStatusMessages() = runTest(testDispatcher) {
        val repo = FakeLyricsRepository().apply {
            readExternalError = RuntimeException("read boom")
            saveExternalError = RuntimeException("save boom")
            deleteExternalError = RuntimeException("delete boom")
            writeOffsetError = RuntimeException("offset boom")
        }
        val viewModel = createViewModel(lyricsRepository = repo)
        val messages = mutableListOf<UiText>()
        val messageJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.statusMessage.collect { messages.add(it) }
        }
        viewModel.openTrack(1L)

        val readResult = viewModel.readExternalLyricsText("content://lyrics/1.lrc")
        assertTrue(readResult.isFailure)
        assertEquals("read boom", readResult.exceptionOrNull()?.message)

        viewModel.submitSaveExternalLyrics(
            audioFileName = "song.flac",
            content = "[00:01.00]hi",
            format = LyricsFileFormat.LRC,
            overwrite = false
        )
        advanceUntilIdle()
        assertFalse(viewModel.lyricsDialogState.value.isBusy)

        viewModel.submitDeleteExternalLyrics("song.lrc")
        advanceUntilIdle()
        assertFalse(viewModel.lyricsDialogState.value.isBusy)

        viewModel.submitWriteOffsetToExternalLrc(
            displayName = "song.lrc",
            offsetMs = 250L,
            writeAccess = LyricsDirectoryWriteAccess.WRITABLE,
            targetDirectory = "Music/sync/"
        )
        advanceUntilIdle()
        assertFalse(viewModel.lyricsDialogState.value.isBusy)

        assertEquals(
            listOf(
                UiText.StringResource(DesignR.string.lyrics_manager_save_failed, "save boom"),
                UiText.StringResource(
                    DesignR.string.lyrics_manager_delete_failed,
                    "delete boom"
                ),
                UiText.StringResource(DesignR.string.lyrics_operation_failed, "offset boom")
            ),
            messages
        )
        messageJob.cancel()
    }

    @Test
    fun adjustLyricsOffsetAccumulatesRapidDeltasAndResetSetsZero() = runTest(testDispatcher) {
        val repo = FakeLyricsRepository(initialOffsetMs = 100L)
        val viewModel = createViewModel(lyricsRepository = repo)
        val detailJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.selectedTrackDetail.collect {}
        }
        viewModel.openTrack(1L)
        advanceUntilIdle()

        viewModel.adjustLyricsOffset(250L)
        viewModel.adjustLyricsOffset(250L)
        viewModel.adjustLyricsOffset(-100L)
        advanceUntilIdle()

        assertEquals(listOf(250L, 250L, -100L), repo.adjustedDeltas)
        assertEquals(500L, repo.currentOffsetMs)
        assertEquals(1L to 500L, viewModel.optimisticLyricsOffset.value)

        viewModel.resetLyricsOffset()
        advanceUntilIdle()

        assertEquals(0L, repo.currentOffsetMs)
        assertEquals(listOf(0L), repo.setOffsets)
        assertEquals(1L to 0L, viewModel.optimisticLyricsOffset.value)
        detailJob.cancel()
    }

    @Test
    fun submitWriteOffsetChecksWriteAccessAndResetsOptimisticOffsetOnSaved() =
        runTest(testDispatcher) {
            val repo = FakeLyricsRepository(initialOffsetMs = 300L)
            val viewModel = createViewModel(lyricsRepository = repo)
            viewModel.openTrack(1L)

            viewModel.submitWriteOffsetToExternalLrc(
                displayName = "song.lrc",
                offsetMs = 300L,
                writeAccess = LyricsDirectoryWriteAccess.READ_ONLY,
                targetDirectory = "Music/sync/"
            )
            advanceUntilIdle()
            assertEquals(
                LyricsPendingPermission.WriteOffset("Music/sync/"),
                viewModel.lyricsDialogState.value.pendingPermission
            )
            assertEquals(0, repo.writeOffsetCalls)
            assertNull(viewModel.errorMessage.value)

            repo.writeOffsetResult = LyricsSaveResult.WritePermissionRequired(
                access = LyricsDirectoryWriteAccess.READ_ONLY,
                relativePath = "Music/sync/"
            )
            viewModel.submitWriteOffsetToExternalLrc(
                displayName = "song.lrc",
                offsetMs = 300L,
                writeAccess = LyricsDirectoryWriteAccess.WRITABLE,
                targetDirectory = "Music/sync/"
            )
            advanceUntilIdle()
            assertEquals(
                LyricsPendingPermission.WriteOffset("Music/sync/"),
                viewModel.lyricsDialogState.value.pendingPermission
            )
            assertEquals(1, repo.writeOffsetCalls)
            assertNull(viewModel.errorMessage.value)

            viewModel.adjustLyricsOffset(200L)
            advanceUntilIdle()
            assertEquals(1L to 500L, viewModel.optimisticLyricsOffset.value)

            repo.writeOffsetResult = LyricsSaveResult.Saved(
                fileName = "song.lrc",
                uri = "content://lyrics/song.lrc"
            )
            viewModel.submitWriteOffsetToExternalLrc(
                displayName = "song.lrc",
                offsetMs = 500L,
                writeAccess = LyricsDirectoryWriteAccess.WRITABLE,
                targetDirectory = "Music/sync/"
            )
            advanceUntilIdle()
            assertNull(viewModel.lyricsDialogState.value.pendingPermission)
            assertEquals(1L to 0L, viewModel.optimisticLyricsOffset.value)
            assertEquals(2, repo.writeOffsetCalls)
            assertNull(viewModel.errorMessage.value)
        }

    @Test
    fun onSafDirectoryGrantedReleasesOnlyUnreferencedReplacedUris() = runTest(testDispatcher) {
        val store = FakeSafTreeUriStore(
            mutableMapOf(
                "Music/a/" to "content://tree/old-unique",
                "Music/b/" to "content://tree/shared",
                "Music/c/" to "content://tree/shared"
            )
        )
        val releasedBatches = mutableListOf<List<String>>()
        val prefs = FakePreferencesRepository(
            UserPreferences(whitelistPaths = listOf("Music/a/", "Music/b/", "Music/c/"))
        )
        val viewModel = createViewModel(safTreeUriStore = store, preferencesRepository = prefs)

        viewModel.onSafDirectoryGranted(
            relativePath = "Music/a/",
            treeUri = "content://tree/new-a",
            writeGranted = true,
            onReleaseUris = { uris -> releasedBatches += uris }
        )
        advanceUntilIdle()

        assertEquals(listOf(listOf("content://tree/old-unique")), releasedBatches)

        viewModel.onSafDirectoryGranted(
            relativePath = "Music/b/",
            treeUri = "content://tree/new-b",
            writeGranted = true,
            onReleaseUris = { uris -> releasedBatches += uris }
        )
        advanceUntilIdle()

        assertEquals(listOf(listOf("content://tree/old-unique")), releasedBatches)
    }

    @Test
    fun onSafDirectoryGrantedFailureReleasesNewlyPickedUnreferencedUri() = runTest(testDispatcher) {
        val store = FakeSafTreeUriStore(
            mutableMapOf("Music/a/" to "content://tree/existing")
        ).apply {
            putError = RuntimeException("persist failed")
        }
        val releasedBatches = mutableListOf<List<String>>()
        val prefs = FakePreferencesRepository(
            UserPreferences(whitelistPaths = listOf("Music/a/"))
        )
        val viewModel = createViewModel(safTreeUriStore = store, preferencesRepository = prefs)

        viewModel.onSafDirectoryGranted(
            relativePath = "Music/a/",
            treeUri = "content://tree/new-fail",
            writeGranted = true,
            onReleaseUris = { uris -> releasedBatches += uris }
        )
        advanceUntilIdle()

        assertEquals(listOf(listOf("content://tree/new-fail")), releasedBatches)
        assertTrue(viewModel.errorMessage.value != null)
    }

    @Test
    fun onSafDirectoryGrantedDoesNotReleaseNewUriWhenPreviousReadThrows() =
        runTest(testDispatcher) {
            val store = FakeSafTreeUriStore(
                mutableMapOf("Music/a/" to "content://tree/existing")
            ).apply {
                getError = RuntimeException("read failed")
                putError = RuntimeException("persist failed")
            }
            val releasedBatches = mutableListOf<List<String>>()
            val prefs = FakePreferencesRepository(
                UserPreferences(whitelistPaths = listOf("Music/a/"))
            )
            val viewModel = createViewModel(
                safTreeUriStore = store,
                preferencesRepository = prefs
            )

            viewModel.onSafDirectoryGranted(
                relativePath = "Music/a/",
                treeUri = "content://tree/new-unknown",
                writeGranted = true,
                onReleaseUris = { uris -> releasedBatches += uris }
            )
            advanceUntilIdle()

            assertTrue(releasedBatches.isEmpty())
            assertNotNull(viewModel.errorMessage.value)
        }

    @Test
    fun onSafDirectoryGrantedAcceptsWhitelistedSubdirectoryAndRejectsOutsideWhitelist() =
        runTest(testDispatcher) {
            val store = FakeSafTreeUriStore()
            val prefs = FakePreferencesRepository(
                UserPreferences(whitelistPaths = listOf("Music/sync/"))
            )
            val releasedBatches = mutableListOf<List<String>>()
            val viewModel = createViewModel(
                safTreeUriStore = store,
                preferencesRepository = prefs
            )

            viewModel.onSafDirectoryGranted(
                relativePath = "Music/sync/Albums/",
                treeUri = "content://tree/sub",
                writeGranted = true,
                onReleaseUris = { uris -> releasedBatches += uris }
            )
            advanceUntilIdle()

            assertEquals(
                mapOf("Music/sync/Albums/" to "content://tree/sub"),
                store.getSafTreeUris()
            )
            assertTrue(releasedBatches.isEmpty())
            assertNull(viewModel.errorMessage.value)

            viewModel.onSafDirectoryGranted(
                relativePath = "Music/outside/",
                treeUri = "content://tree/outside",
                writeGranted = true,
                onReleaseUris = { uris -> releasedBatches += uris }
            )
            advanceUntilIdle()

            assertEquals(
                mapOf("Music/sync/Albums/" to "content://tree/sub"),
                store.getSafTreeUris()
            )
            assertEquals(listOf(listOf("content://tree/outside")), releasedBatches)
            assertEquals(
                UiText.StringResource(DesignR.string.lyrics_saf_outside_whitelist),
                viewModel.errorMessage.value
            )
        }

    @Test
    fun selectedTrackDetailRecoversFromErrorAndReopeningSameTrackResubscribes() =
        runTest(testDispatcher) {
            val repo = FakeLyricsRepository().apply {
                failNextDetailObserve = true
            }
            val viewModel = createViewModel(lyricsRepository = repo)
            val detailJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.selectedTrackDetail.collect {}
            }

            viewModel.openTrack(1L)
            advanceUntilIdle()

            assertNull(viewModel.selectedTrackDetail.value)
            assertEquals(
                UiText.StringResource(DesignR.string.lyrics_manager_load_failed),
                viewModel.errorMessage.value
            )

            viewModel.dismissError()
            viewModel.openTrack(1L)
            advanceUntilIdle()

            assertEquals(1L, viewModel.selectedTrackDetail.value?.track?.fileId)
            assertEquals(2, repo.detailObserveCount)
            assertNull(viewModel.errorMessage.value)
            detailJob.cancel()
        }

    @Test
    fun submitSaveExternalLyricsDeduplicatesWhileBusyAndUpdatesDialogState() =
        runTest(testDispatcher) {
            val deferred = CompletableDeferred<LyricsSaveResult>()
            val repo = FakeLyricsRepository().apply {
                saveExternalDeferred = deferred
            }
            val viewModel = createViewModel(lyricsRepository = repo)
            viewModel.openTrack(1L)

            viewModel.submitSaveExternalLyrics(
                audioFileName = "song.flac",
                content = "[00:01.00]hello",
                format = LyricsFileFormat.LRC,
                overwrite = false
            )
            runCurrent()

            assertTrue(viewModel.lyricsDialogState.value.isBusy)

            viewModel.submitSaveExternalLyrics(
                audioFileName = "song.flac",
                content = "[00:02.00]duplicate",
                format = LyricsFileFormat.LRC,
                overwrite = false
            )
            viewModel.submitDeleteExternalLyrics("song.lrc")
            runCurrent()
            assertEquals(1, repo.saveExternalCalls)
            assertEquals(0, repo.deleteExternalCalls)

            deferred.complete(LyricsSaveResult.Saved("song.lrc", "content://lyrics/song.lrc"))
            advanceUntilIdle()

            assertFalse(viewModel.lyricsDialogState.value.isBusy)
        }

    @Test
    fun submitImportLyricsSaveReplaceClearsConflictThenHandlesError() = runTest(testDispatcher) {
        val repo = FakeLyricsRepository()
        val viewModel = createViewModel(lyricsRepository = repo)
        viewModel.openTrack(1L)
        viewModel.importLyricsFromUri("content://lyrics/1.lrc")
        advanceUntilIdle()

        repo.saveExternalResult = LyricsSaveResult.Conflict("song.lrc", "content://lyrics/song.lrc")
        viewModel.submitImportLyricsSave(overwrite = false)
        advanceUntilIdle()
        assertEquals(
            "song.lrc",
            viewModel.lyricsDialogState.value.importDialog?.pendingConflictFile
        )

        val replaceDeferred = CompletableDeferred<LyricsSaveResult>()
        repo.saveExternalDeferred = replaceDeferred
        viewModel.submitImportLyricsSave(overwrite = true)
        runCurrent()

        val inFlight = viewModel.lyricsDialogState.value.importDialog
        assertNotNull(inFlight)
        assertTrue(inFlight!!.isSaving)
        assertNull(inFlight.pendingConflictFile)

        replaceDeferred.complete(LyricsSaveResult.Error("disk full"))
        advanceUntilIdle()

        val afterError = viewModel.lyricsDialogState.value.importDialog
        assertNotNull(afterError)
        assertFalse(afterError!!.isSaving)
        assertNull(afterError.pendingConflictFile)
        assertNotNull(afterError.errorMessage)
    }

    @Test
    fun submitImportLyricsSaveReplaceClearsConflictThenHandlesWritePermissionRequired() =
        runTest(testDispatcher) {
            val repo = FakeLyricsRepository()
            val viewModel = createViewModel(lyricsRepository = repo)
            viewModel.openTrack(1L)
            viewModel.importLyricsFromUri("content://lyrics/1.lrc")
            advanceUntilIdle()

            repo.saveExternalResult =
                LyricsSaveResult.Conflict("song.lrc", "content://lyrics/song.lrc")
            viewModel.submitImportLyricsSave(overwrite = false)
            advanceUntilIdle()
            assertEquals(
                "song.lrc",
                viewModel.lyricsDialogState.value.importDialog?.pendingConflictFile
            )

            val replaceDeferred = CompletableDeferred<LyricsSaveResult>()
            repo.saveExternalDeferred = replaceDeferred
            viewModel.submitImportLyricsSave(overwrite = true)
            runCurrent()

            val inFlight = viewModel.lyricsDialogState.value.importDialog
            assertNotNull(inFlight)
            assertTrue(inFlight!!.isSaving)
            assertNull(inFlight.pendingConflictFile)

            replaceDeferred.complete(
                LyricsSaveResult.WritePermissionRequired(
                    access = LyricsDirectoryWriteAccess.READ_ONLY,
                    relativePath = "Music/sync/"
                )
            )
            advanceUntilIdle()

            val afterPermission = viewModel.lyricsDialogState.value.importDialog
            assertNotNull(afterPermission)
            assertFalse(afterPermission!!.isSaving)
            assertNull(afterPermission.pendingConflictFile)
            assertEquals("Music/sync/", afterPermission.pendingPermissionPath)
        }

    @Test
    fun submitImportLyricsSaveReplaceClearsConflictThenClearsDialogAndPreviewOnSaved() =
        runTest(testDispatcher) {
            val repo = FakeLyricsRepository()
            val viewModel = createViewModel(lyricsRepository = repo)
            viewModel.openTrack(1L)
            viewModel.importLyricsFromUri("content://lyrics/1.lrc")
            advanceUntilIdle()

            repo.saveExternalResult =
                LyricsSaveResult.Conflict("song.lrc", "content://lyrics/song.lrc")
            viewModel.submitImportLyricsSave(overwrite = false)
            advanceUntilIdle()
            assertEquals(
                "song.lrc",
                viewModel.lyricsDialogState.value.importDialog?.pendingConflictFile
            )

            val replaceDeferred = CompletableDeferred<LyricsSaveResult>()
            repo.saveExternalDeferred = replaceDeferred
            viewModel.submitImportLyricsSave(overwrite = true)
            runCurrent()

            val inFlight = viewModel.lyricsDialogState.value.importDialog
            assertNotNull(inFlight)
            assertTrue(inFlight!!.isSaving)
            assertNull(inFlight.pendingConflictFile)

            replaceDeferred.complete(LyricsSaveResult.Saved("song.lrc", "content://lyrics/song"))
            advanceUntilIdle()

            assertNull(viewModel.lyricsDialogState.value.importDialog)
            assertNull(viewModel.pendingImportPreview.value)
        }

    @Test
    fun pendingExportContentLifecycleWorks() {
        val viewModel = createViewModel()

        assertNull(viewModel.consumePendingExportContent())

        viewModel.stageExportContent("[00:01.00]Hello")
        assertEquals("[00:01.00]Hello", viewModel.consumePendingExportContent())
        assertNull(viewModel.consumePendingExportContent())

        viewModel.stageExportContent("[00:02.00]Cancelled")
        viewModel.clearPendingExportContent()
        assertNull(viewModel.consumePendingExportContent())
    }

    @Test
    fun inspectRawLyricsTextMatchesSharedQuickInspect() {
        val viewModel = createViewModel()
        val lrcSample = "[ti:Title]\n[00:01.00]Line one\n[00:02.50]Line two"
        val ttmlSample =
            "<tt><body begin=\"0ms\"><p begin=\"0s\" role=\"x-translation\">Hi</p></body></tt>"

        assertEquals(
            quickInspectRawLyrics(lrcSample, "song.lrc"),
            viewModel.inspectRawLyricsText(lrcSample, "song.lrc")
        )
        assertEquals(
            quickInspectRawLyrics(ttmlSample, "song.ttml"),
            viewModel.inspectRawLyricsText(ttmlSample, "song.ttml")
        )
    }

    private fun createViewModel(
        lyricsRepository: LyricsRepository = FakeLyricsRepository(),
        safTreeUriStore: SafTreeUriStore = FakeSafTreeUriStore(),
        preferencesRepository: PreferencesRepository = FakePreferencesRepository()
    ): LyricsManagementViewModel = LyricsManagementViewModel(
        lyricsRepository = lyricsRepository,
        safTreeUriStore = safTreeUriStore,
        preferencesRepository = preferencesRepository
    )

    private class FakeLyricsRepository(initialOffsetMs: Long = 0L) : LyricsRepository {
        var currentOffsetMs: Long = initialOffsetMs
        val adjustedDeltas = mutableListOf<Long>()
        val setOffsets = mutableListOf<Long>()
        var readExternalError: RuntimeException? = null
        var saveExternalError: RuntimeException? = null
        var saveExternalResult: LyricsSaveResult? = null
        var saveExternalDeferred: CompletableDeferred<LyricsSaveResult>? = null
        var deleteExternalError: RuntimeException? = null
        var writeOffsetError: RuntimeException? = null
        var writeOffsetResult: LyricsSaveResult = LyricsSaveResult.Saved(
            fileName = "song.lrc",
            uri = "content://lyrics/song.lrc"
        )
        var saveExternalCalls = 0
        var deleteExternalCalls = 0
        var writeOffsetCalls = 0
        var failNextDetailObserve = false
        var detailObserveCount = 0

        private val detailFlow = MutableStateFlow(sampleDetail(initialOffsetMs))

        override fun observeLibraryLyricsOverview(): Flow<List<LyricsTrackOverview>> =
            flowOf(emptyList())

        override fun observeTrackLyricsDetail(fileId: Long): Flow<TrackLyricsDetail?> {
            detailObserveCount++
            if (failNextDetailObserve) {
                failNextDetailObserve = false
                return flow { throw RuntimeException("load boom") }
            }
            return detailFlow.asStateFlow()
        }

        override suspend fun readExternalLyricsText(uri: String): Result<String> {
            readExternalError?.let { throw it }
            return Result.success("[00:01.00]hello")
        }

        override suspend fun inspectExternalLyricsFile(uri: String): Result<ImportedLyricsPreview> =
            Result.success(quickInspectRawLyrics("[00:01.00]hello", "song.lrc"))

        override suspend fun setTrackLyricsSelection(
            fileId: Long,
            mode: LyricsSelectionMode,
            selectedFileName: String?
        ) = Unit

        override suspend fun setTrackLyricsOffset(fileId: Long, offsetMs: Long) {
            setOffsets += offsetMs
            currentOffsetMs = offsetMs
            detailFlow.value = detailFlow.value.copy(
                preference = detailFlow.value.preference.copy(offsetMs = offsetMs)
            )
        }

        override suspend fun adjustTrackLyricsOffset(fileId: Long, deltaMs: Long): Long {
            adjustedDeltas += deltaMs
            currentOffsetMs += deltaMs
            detailFlow.value = detailFlow.value.copy(
                preference = detailFlow.value.preference.copy(offsetMs = currentOffsetMs)
            )
            return currentOffsetMs
        }

        override suspend fun saveExternalLyrics(
            fileId: Long,
            content: String,
            format: LyricsFileFormat,
            overwrite: Boolean,
            selectAfterSave: Boolean
        ): LyricsSaveResult {
            saveExternalCalls++
            saveExternalDeferred?.let { return it.await() }
            saveExternalError?.let { throw it }
            return saveExternalResult
                ?: LyricsSaveResult.Saved("song.${format.extension}", "content://lyrics/song")
        }

        override suspend fun deleteExternalLyrics(
            fileId: Long,
            displayName: String
        ): LyricsDeleteResult {
            deleteExternalCalls++
            deleteExternalError?.let { throw it }
            return LyricsDeleteResult.Deleted
        }

        override suspend fun writeOffsetToExternalLrc(
            fileId: Long,
            displayName: String,
            offsetMs: Long
        ): LyricsSaveResult {
            writeOffsetCalls++
            writeOffsetError?.let { throw it }
            return writeOffsetResult
        }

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
        private val uris: MutableMap<String, String> = mutableMapOf()
    ) : SafTreeUriStore {
        var getError: RuntimeException? = null
        var putError: RuntimeException? = null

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

    private class FakePreferencesRepository(
        private val initial: UserPreferences = UserPreferences()
    ) : PreferencesRepository {
        private val state = MutableStateFlow(initial)

        override fun observePreferences(): Flow<UserPreferences> = state.asStateFlow()

        override fun observePreferencesRepaired(): Flow<Boolean> = flowOf(false)

        override suspend fun readPreferences(): UserPreferences = state.value

        override suspend fun updateWhitelistPaths(
            forcePersist: Boolean,
            transform: (List<String>) -> List<String>
        ): List<String> {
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

        override suspend fun setAudioOffloading(enabled: Boolean) {
            state.value = state.value.copy(audioOffloading = enabled)
        }

        override suspend fun setArtworkColorMode(mode: ArtworkColorMode) {
            state.value = state.value.copy(artworkColorMode = mode)
        }

        override suspend fun setThemeMode(mode: AppThemeMode) {
            state.value = state.value.copy(themeMode = mode)
        }

        override suspend fun setGridDensity(density: GridDensity) {
            state.value = state.value.copy(gridDensity = density)
        }

        override suspend fun setTrackSort(field: TrackSortField, direction: SortDirection) {
            state.value = state.value.copy(
                trackSortField = field,
                trackSortDirection = direction
            )
        }

        override suspend fun setAlbumSort(field: AlbumSortField, direction: SortDirection) {
            state.value = state.value.copy(
                albumSortField = field,
                albumSortDirection = direction
            )
        }

        override suspend fun setArtistSort(field: ArtistSortField, direction: SortDirection) {
            state.value = state.value.copy(
                artistSortField = field,
                artistSortDirection = direction
            )
        }

        override suspend fun setPlaylistSort(field: PlaylistSortField, direction: SortDirection) {
            state.value = state.value.copy(
                playlistSortField = field,
                playlistSortDirection = direction
            )
        }
    }

    private companion object {
        fun sampleDetail(offsetMs: Long): TrackLyricsDetail = TrackLyricsDetail(
            track = TrackSummary(
                fileId = 1L,
                trackFingerprint = "fp-1",
                semanticKey = "sk-1",
                contentUri = "content://media/external/audio/media/1",
                relativePath = "Music/sync/",
                fileName = "song.flac",
                title = "Song",
                sortKey = null,
                artistSortKey = null,
                albumKey = "album-1",
                albumName = "Album",
                albumArtists = listOf("Artist"),
                artists = listOf("Artist"),
                genres = emptyList(),
                year = 2026,
                trackNumber = 1,
                discNumber = 1,
                durationMs = 180_000L,
                format = "FLAC",
                sampleRate = 44_100,
                bitRate = 1_000_000,
                bitDepth = 16,
                hasArtwork = false,
                isHiRes = false,
                dateAddedMs = 1_000L,
                isExcluded = false,
                isForceIncluded = false
            ),
            activeInfo = LyricsInfo(offsetMs = offsetMs, isTimed = true),
            preference = TrackLyricsPreference(
                trackFingerprint = "fp-1",
                offsetMs = offsetMs
            ),
            externalFiles = emptyList(),
            embedded = null,
            writeAccess = LyricsDirectoryWriteAccess.WRITABLE,
            matchingWhitelistPath = "Music/sync/"
        )
    }
}
