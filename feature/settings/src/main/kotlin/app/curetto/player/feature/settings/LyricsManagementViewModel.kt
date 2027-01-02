package app.curetto.player.feature.settings

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.lyrics.LyricsImportDialogState
import app.curetto.player.core.designsystem.component.lyrics.LyricsManagerActionController
import app.curetto.player.core.designsystem.component.lyrics.LyricsManagerDialogState
import app.curetto.player.core.designsystem.component.lyrics.LyricsOffsetAdjuster
import app.curetto.player.core.designsystem.component.lyrics.quickInspectRawLyrics
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.model.ImportedLyricsPreview
import app.curetto.player.core.model.LyricsDeleteResult
import app.curetto.player.core.model.LyricsDirectoryWriteAccess
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.LyricsLibraryFilter
import app.curetto.player.core.model.LyricsRepository
import app.curetto.player.core.model.LyricsSaveResult
import app.curetto.player.core.model.LyricsSelectionMode
import app.curetto.player.core.model.LyricsTrackOverview
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.SafTreeUriStore
import app.curetto.player.core.model.TrackLyricsDetail
import app.curetto.player.core.model.WhitelistPathPolicy
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun filterLyricsOverviews(
    items: List<LyricsTrackOverview>,
    filter: LyricsLibraryFilter,
    rawQuery: String
): List<LyricsTrackOverview> {
    val query = rawQuery.trim()
    return items.filter { item ->
        item.matches(filter) && (query.isEmpty() || item.matchesQuery(query))
    }
}

internal fun countLyricsFilters(items: List<LyricsTrackOverview>): Map<LyricsLibraryFilter, Int> =
    LyricsLibraryFilter.entries.associateWith { filter ->
        items.count { item -> item.matches(filter) }
    }

private fun LyricsTrackOverview.matchesQuery(query: String): Boolean {
    val summary = track
    return summary.title.contains(query, ignoreCase = true) ||
        summary.artists.any { artist -> artist.contains(query, ignoreCase = true) } ||
        summary.albumName.contains(query, ignoreCase = true) ||
        summary.fileName.contains(query, ignoreCase = true) ||
        externalFiles.any { file -> file.displayName.contains(query, ignoreCase = true) }
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LyricsManagementViewModel @Inject constructor(
    private val lyricsRepository: LyricsRepository,
    private val safTreeUriStore: SafTreeUriStore,
    private val preferencesRepository: PreferencesRepository
) : ViewModel() {

    private val allOverviews: StateFlow<List<LyricsTrackOverview>> =
        lyricsRepository.observeLibraryLyricsOverview()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _selectedFilter = MutableStateFlow(LyricsLibraryFilter.ALL)
    val selectedFilter: StateFlow<LyricsLibraryFilter> = _selectedFilter.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val filterCounts: StateFlow<Map<LyricsLibraryFilter, Int>> = allOverviews
        .map(::countLyricsFilters)
        .flowOn(Dispatchers.Default)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            LyricsLibraryFilter.entries.associateWith { 0 }
        )

    val filteredTracks: StateFlow<List<LyricsTrackOverview>> =
        combine(
            allOverviews,
            _selectedFilter,
            _searchQuery
        ) { items, filter, rawQuery ->
            filterLyricsOverviews(items, filter, rawQuery)
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private data class LyricsDetailRequest(val fileId: Long, val nonce: Long)

    private val selectedRequest = MutableStateFlow<LyricsDetailRequest?>(null)
    private var nextLyricsRequestNonce = 0L

    val selectedTrackDetail: StateFlow<TrackLyricsDetail?> = selectedRequest
        .flatMapLatest { request ->
            if (request == null) {
                flowOf(null)
            } else {
                lyricsRepository.observeTrackLyricsDetail(request.fileId)
                    .onStart { emit(null) }
                    .catch { error ->
                        if (error is CancellationException) throw error
                        if (selectedRequest.value == request) {
                            selectedRequest.value = null
                            _errorMessage.value = UiText.StringResource(
                                DesignR.string.lyrics_manager_load_failed
                            )
                        }
                        emit(null)
                    }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _pendingImportPreview = MutableStateFlow<ImportedLyricsPreview?>(null)
    val pendingImportPreview: StateFlow<ImportedLyricsPreview?> =
        _pendingImportPreview.asStateFlow()

    private val _statusMessage = MutableSharedFlow<UiText>(extraBufferCapacity = 1)
    val statusMessage: SharedFlow<UiText> = _statusMessage.asSharedFlow()

    private val _errorMessage = MutableStateFlow<UiText?>(null)
    val errorMessage: StateFlow<UiText?> = _errorMessage.asStateFlow()

    private val offsetAdjuster = LyricsOffsetAdjuster(
        scope = viewModelScope,
        adjustInRepository = lyricsRepository::adjustTrackLyricsOffset,
        setInRepository = lyricsRepository::setTrackLyricsOffset,
        onError = { error ->
            _errorMessage.value = failureMessage(
                R.string.lyrics_management_update_failed,
                error
            )
        }
    )

    val optimisticLyricsOffset: StateFlow<Pair<Long, Long>?> = offsetAdjuster.optimisticOffset

    private val lyricsActionController = LyricsManagerActionController(
        scope = viewModelScope,
        saveInRepository = ::saveExternalLyricsForFile,
        deleteInRepository = ::deleteExternalLyricsForFile,
        writeOffsetInRepository = ::writeOffsetToExternalLrcForFile,
        onImportSaved = { fileId, fileName ->
            if (selectedRequest.value?.fileId == fileId) {
                _pendingImportPreview.value = null
            }
            _statusMessage.tryEmit(
                UiText.StringResource(DesignR.string.lyrics_manager_saved, fileName)
            )
        },
        onMessage = { message ->
            _statusMessage.tryEmit(message)
        }
    )

    val lyricsDialogState: StateFlow<LyricsManagerDialogState> = lyricsActionController.dialogState

    private var pendingExportContent: String? = null

    fun onFilterSelected(filter: LyricsLibraryFilter) {
        _selectedFilter.value = filter
    }

    fun onSearchQueryChange(value: String) {
        _searchQuery.value = value
    }

    fun openTrack(fileId: Long) {
        if (selectedRequest.value?.fileId != fileId) {
            _pendingImportPreview.value = null
            lyricsActionController.resetForFile(fileId)
            offsetAdjuster.clear()
        }
        selectedRequest.value = LyricsDetailRequest(
            fileId = fileId,
            nonce = ++nextLyricsRequestNonce
        )
    }

    fun dismissTrack() {
        _pendingImportPreview.value = null
        lyricsActionController.resetForFile(null)
        offsetAdjuster.clear()
        selectedRequest.value = null
    }

    fun updateLyricsDialogState(transform: (LyricsManagerDialogState) -> LyricsManagerDialogState) {
        lyricsActionController.updateDialogState(transform)
    }

    fun selectLyricsMode(mode: LyricsSelectionMode, selectedFileName: String? = null) {
        val fileId = selectedRequest.value?.fileId ?: return
        viewModelScope.launch {
            runSuspendCatching {
                lyricsRepository.setTrackLyricsSelection(
                    fileId = fileId,
                    mode = mode,
                    selectedFileName = selectedFileName
                )
            }.onFailure { error ->
                _errorMessage.value = failureMessage(
                    R.string.lyrics_management_update_failed,
                    error
                )
            }
        }
    }

    fun adjustLyricsOffset(deltaMs: Long) {
        val fileId = selectedRequest.value?.fileId ?: return
        val currentOffsetMs = selectedTrackDetail.value
            ?.takeIf { it.track.fileId == fileId }
            ?.preference
            ?.offsetMs
            ?: 0L
        offsetAdjuster.adjust(fileId, currentOffsetMs, deltaMs)
    }

    fun resetLyricsOffset() {
        val fileId = selectedRequest.value?.fileId ?: return
        offsetAdjuster.reset(fileId)
    }

    fun onLyricsOffsetSynced(fileId: Long, offsetMs: Long) {
        offsetAdjuster.onRepositorySynced(fileId, offsetMs)
    }

    private suspend fun writeOffsetToExternalLrcForFile(
        fileId: Long,
        displayName: String,
        offsetMs: Long
    ): LyricsSaveResult = try {
        offsetAdjuster.runSerialized {
            val result = lyricsRepository.writeOffsetToExternalLrc(
                fileId = fileId,
                displayName = displayName,
                offsetMs = offsetMs
            )
            if (result is LyricsSaveResult.Saved) {
                offsetAdjuster.onExternalOffsetApplied(fileId, 0L)
            }
            result
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        LyricsSaveResult.Error(e.message.orEmpty())
    }

    fun submitWriteOffsetToExternalLrc(
        displayName: String,
        offsetMs: Long,
        writeAccess: LyricsDirectoryWriteAccess,
        targetDirectory: String
    ) {
        val fileId = selectedRequest.value?.fileId ?: return
        lyricsActionController.writeOffsetToExternalLrc(
            fileId = fileId,
            displayName = displayName,
            offsetMs = offsetMs,
            writeAccess = writeAccess,
            targetDirectory = targetDirectory
        )
    }

    suspend fun readExternalLyricsText(uri: String): Result<String> = try {
        lyricsRepository.readExternalLyricsText(uri)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    fun inspectRawLyricsText(rawText: String, originalFileName: String): ImportedLyricsPreview =
        quickInspectRawLyrics(rawText, originalFileName)

    private suspend fun saveExternalLyricsForFile(
        fileId: Long,
        content: String,
        format: LyricsFileFormat,
        overwrite: Boolean
    ): LyricsSaveResult = try {
        lyricsRepository.saveExternalLyrics(
            fileId = fileId,
            content = content,
            format = format,
            overwrite = overwrite,
            selectAfterSave = true
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        LyricsSaveResult.Error(e.message.orEmpty())
    }

    fun submitSaveExternalLyrics(
        audioFileName: String,
        content: String,
        format: LyricsFileFormat,
        overwrite: Boolean
    ) {
        val fileId = selectedRequest.value?.fileId ?: return
        lyricsActionController.saveLyrics(
            fileId = fileId,
            audioFileName = audioFileName,
            content = content,
            format = format,
            overwrite = overwrite
        )
    }

    private suspend fun deleteExternalLyricsForFile(
        fileId: Long,
        displayName: String
    ): LyricsDeleteResult = try {
        lyricsRepository.deleteExternalLyrics(fileId = fileId, displayName = displayName)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        LyricsDeleteResult.Error(e.message.orEmpty())
    }

    fun submitDeleteExternalLyrics(displayName: String) {
        val fileId = selectedRequest.value?.fileId ?: return
        lyricsActionController.deleteExternalLyrics(
            fileId = fileId,
            displayName = displayName
        )
    }

    fun submitImportLyricsSave(overwrite: Boolean) {
        val fileId = selectedRequest.value?.fileId ?: return
        val preview = _pendingImportPreview.value ?: return
        lyricsActionController.saveImportedLyrics(
            fileId = fileId,
            content = preview.rawText,
            fallbackFormat = preview.suggestedFormat,
            overwrite = overwrite
        )
    }

    fun updateImportDialogState(transform: (LyricsImportDialogState) -> LyricsImportDialogState) {
        val fileId = selectedRequest.value?.fileId ?: return
        val defaultFormat = _pendingImportPreview.value?.suggestedFormat ?: LyricsFileFormat.LRC
        lyricsActionController.updateImportDialogState(
            fileId = fileId,
            defaultFormat = defaultFormat,
            transform = transform
        )
    }

    fun importLyricsFromUri(uri: String) {
        val targetFileId = selectedRequest.value?.fileId ?: return
        viewModelScope.launch {
            val result = runSuspendCatching {
                lyricsRepository.inspectExternalLyricsFile(uri)
            }.getOrElse { error -> Result.failure(error) }
            result
                .onSuccess { preview ->
                    if (selectedRequest.value?.fileId == targetFileId) {
                        _pendingImportPreview.value = preview
                        lyricsActionController.openImportDialog(
                            fileId = targetFileId,
                            suggestedFormat = preview.suggestedFormat
                        )
                    }
                }
                .onFailure { error ->
                    _errorMessage.value = failureMessage(
                        R.string.lyrics_management_import_failed,
                        error
                    )
                }
        }
    }

    fun dismissImportPreview() {
        _pendingImportPreview.value = null
        lyricsActionController.dismissImportDialog()
    }

    fun stageExportContent(content: String) {
        pendingExportContent = content
    }

    fun consumePendingExportContent(): String? {
        val content = pendingExportContent
        pendingExportContent = null
        return content
    }

    fun clearPendingExportContent() {
        pendingExportContent = null
    }

    fun exportLyricsToUri(outputUri: String, content: String) {
        viewModelScope.launch {
            val result = runSuspendCatching {
                lyricsRepository.exportLyricsToUri(outputUri, content)
            }.getOrElse { error -> Result.failure(error) }
            result
                .onSuccess {
                    _statusMessage.tryEmit(
                        UiText.StringResource(R.string.lyrics_management_exported)
                    )
                }
                .onFailure { error ->
                    _errorMessage.value = failureMessage(R.string.export_failed, error)
                }
        }
    }

    fun onSafDirectoryGranted(
        relativePath: String,
        treeUri: String,
        writeGranted: Boolean,
        onReleaseUris: (List<String>) -> Unit = {}
    ) {
        val normalized = normalizeWhitelistPath(relativePath)
        if (normalized == null) {
            _errorMessage.value = UiText.StringResource(R.string.unrecognized_directory)
            return
        }
        viewModelScope.launch {
            var previousUris: Map<String, String> = emptyMap()
            var previousUrisRead = false
            var persisted = false
            var rejectedOutsideWhitelist = false
            runSuspendCatching {
                previousUris = try {
                    safTreeUriStore.getSafTreeUris().also { previousUrisRead = true }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyMap()
                }
                val whitelistPaths = preferencesRepository.readPreferences().whitelistPaths
                val whitelistNormalized = whitelistPaths.mapNotNull(WhitelistPathPolicy::normalize)
                val targetPath = whitelistNormalized
                    .firstOrNull { it.equals(normalized, ignoreCase = true) }
                    ?: normalized.takeIf { candidate ->
                        whitelistNormalized.any { root ->
                            candidate.startsWith(root, ignoreCase = true)
                        }
                    }
                if (targetPath == null) {
                    if (previousUrisRead && treeUri !in previousUris.values) {
                        onReleaseUris(listOf(treeUri))
                    }
                    rejectedOutsideWhitelist = true
                    return@runSuspendCatching
                }
                withContext(NonCancellable) {
                    safTreeUriStore.putSafTreeUri(targetPath, treeUri)
                    persisted = true
                    val finalUris = try {
                        safTreeUriStore.getSafTreeUris()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (previousUrisRead && finalUris != null) {
                        val keptUris = finalUris.values.toSet()
                        val urisToRelease = previousUris.values
                            .filterNot { it in keptUris }
                            .distinct()
                        if (urisToRelease.isNotEmpty()) {
                            onReleaseUris(urisToRelease)
                        }
                    }
                    lyricsRepository.notifySafPermissionsChanged()
                }
            }.onSuccess {
                if (rejectedOutsideWhitelist) {
                    _errorMessage.value = UiText.StringResource(
                        DesignR.string.lyrics_saf_outside_whitelist
                    )
                } else {
                    val messageRes = if (writeGranted) {
                        R.string.lyrics_management_write_access_granted
                    } else {
                        R.string.whitelist_readonly_notice
                    }
                    _statusMessage.tryEmit(UiText.StringResource(messageRes))
                }
            }.onFailure { error ->
                if (!persisted && previousUrisRead && treeUri !in previousUris.values) {
                    onReleaseUris(listOf(treeUri))
                }
                _errorMessage.value = failureMessage(
                    R.string.whitelist_permission_failed,
                    error
                )
            }
        }
    }

    fun emitStatusMessage(message: UiText) {
        _statusMessage.tryEmit(message)
    }

    fun reportError(message: UiText) {
        _errorMessage.value = message
    }

    fun dismissError() {
        _errorMessage.value = null
    }

    private fun failureMessage(@StringRes messageRes: Int, error: Throwable): UiText =
        UiText.StringResource(
            messageRes,
            error.message ?: UiText.StringResource(R.string.unknown_error)
        )
}
