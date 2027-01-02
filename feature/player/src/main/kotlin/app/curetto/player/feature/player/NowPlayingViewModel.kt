package app.curetto.player.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.lyrics.LyricsImportDialogState
import app.curetto.player.core.designsystem.component.lyrics.LyricsManagerDialogState
import app.curetto.player.core.designsystem.component.lyrics.LyricsOffsetAdjuster
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.model.AudioOutputInfo
import app.curetto.player.core.model.ImportedLyricsPreview
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.LyricsDeleteResult
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.LyricsRepository
import app.curetto.player.core.model.LyricsSaveResult
import app.curetto.player.core.model.LyricsSelectionMode
import app.curetto.player.core.model.PlaybackState
import app.curetto.player.core.model.PlayerGateway
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.SafTreeUriStore
import app.curetto.player.core.model.TrackDetail
import app.curetto.player.core.model.TrackLyricsDetail
import app.curetto.player.core.model.WhitelistPathPolicy
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@HiltViewModel
class NowPlayingViewModel @Inject constructor(
    private val playerGateway: PlayerGateway,
    private val libraryRepository: LibraryRepository,
    private val lyricsRepository: LyricsRepository,
    private val safTreeUriStore: SafTreeUriStore,
    private val preferencesRepository: PreferencesRepository
) : ViewModel() {

    val playbackState: StateFlow<PlaybackState> = playerGateway.playbackState

    val audioOutput: StateFlow<AudioOutputInfo?> = playerGateway.audioOutput

    private val _trackDetail = MutableStateFlow<TrackDetail?>(null)
    private var openTrackDetailJob: Job? = null

    private val lyricsManagerFileId = MutableStateFlow<Long?>(null)

    private val _lyricsDialogState = MutableStateFlow(LyricsManagerDialogState())
    val lyricsDialogState: StateFlow<LyricsManagerDialogState> = _lyricsDialogState.asStateFlow()

    private val _pendingImportPreview = MutableStateFlow<ImportedLyricsPreview?>(null)
    val pendingImportPreview: StateFlow<ImportedLyricsPreview?> =
        _pendingImportPreview.asStateFlow()

    private var pendingExportContent: String? = null

    private val _lyricsStatusMessage = MutableSharedFlow<UiText>(extraBufferCapacity = 1)
    val lyricsStatusMessage: SharedFlow<UiText> = _lyricsStatusMessage.asSharedFlow()

    private val offsetAdjuster = LyricsOffsetAdjuster(
        scope = viewModelScope,
        adjustInRepository = lyricsRepository::adjustTrackLyricsOffset,
        setInRepository = lyricsRepository::setTrackLyricsOffset,
        onCommitted = ::refreshTrackDetailIfOpen,
        onError = { error ->
            emitLyricsMessage(
                UiText.StringResource(
                    DesignR.string.lyrics_operation_failed,
                    error.message.orEmpty()
                )
            )
        }
    )

    val optimisticLyricsOffset: StateFlow<Pair<Long, Long>?> = offsetAdjuster.optimisticOffset

    private val currentFileId = playerGateway.playbackState.map { it.currentTrack?.fileId }
        .distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    val lyrics: StateFlow<List<LrcLine>> = currentFileId
        .flatMapLatest { fileId ->
            if (fileId == null) {
                flowOf(emptyList())
            } else {
                libraryRepository.observeTrackLyrics(fileId)
                    .onStart { emit(emptyList()) }
                    .catch { emit(emptyList()) }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val lyricsDetail: StateFlow<TrackLyricsDetail?> =
        lyricsManagerFileId
            .flatMapLatest { fileId ->
                if (fileId == null) {
                    flowOf(null)
                } else {
                    lyricsRepository.observeTrackLyricsDetail(fileId)
                        .onStart { emit(null) }
                        .catch { emit(null) }
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val trackDetail: StateFlow<TrackDetail?> =
        combine(_trackDetail, currentFileId) { detail, fileId ->
            detail?.takeIf { it.summary.fileId == fileId }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch {
            lyricsDetail
                .map { detail -> detail?.let { it.track.fileId to it.activeInfo } }
                .distinctUntilChanged()
                .collect { pair ->
                    if (pair != null) {
                        refreshTrackDetailIfOpen(pair.first)
                    }
                }
        }
    }

    fun openTrackDetail() {
        val track = playbackState.value.currentTrack ?: return
        openTrackDetailJob?.cancel()
        openTrackDetailJob = viewModelScope.launch {
            val detail = try {
                libraryRepository.getTrackDetail(track.fileId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
                ?: TrackDetail(
                    summary = track,
                    sizeBytes = 0L,
                    embeddedLyrics = null,
                    externalLrcUri = null,
                    excludedByRuleId = null
                )
            if (!isActive) return@launch
            if (playbackState.value.currentTrack?.fileId == track.fileId) {
                _trackDetail.value = detail
            }
        }
    }

    fun dismissTrackDetail() {
        openTrackDetailJob?.cancel()
        openTrackDetailJob = null
        _trackDetail.value = null
    }

    fun openLyricsManager() {
        val fileId = playbackState.value.currentTrack?.fileId ?: return
        if (lyricsManagerFileId.value != fileId) {
            _pendingImportPreview.value = null
            _lyricsDialogState.value = LyricsManagerDialogState(fileId = fileId)
            offsetAdjuster.clear()
        }
        lyricsManagerFileId.value = fileId
    }

    fun dismissLyricsManager() {
        lyricsManagerFileId.value = null
        _pendingImportPreview.value = null
        _lyricsDialogState.value = LyricsManagerDialogState()
        offsetAdjuster.clear()
    }

    fun updateLyricsDialogState(transform: (LyricsManagerDialogState) -> LyricsManagerDialogState) {
        _lyricsDialogState.update(transform)
    }

    fun selectLyricsMode(mode: LyricsSelectionMode, selectedFileName: String?) {
        val fileId = lyricsManagerFileId.value ?: return
        viewModelScope.launch {
            try {
                lyricsRepository.setTrackLyricsSelection(fileId, mode, selectedFileName)
                refreshTrackDetailIfOpen(fileId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emitLyricsMessage(
                    UiText.StringResource(
                        DesignR.string.lyrics_operation_failed,
                        e.message.orEmpty()
                    )
                )
            }
        }
    }

    fun adjustLyricsOffset(deltaMs: Long) {
        val fileId = lyricsManagerFileId.value ?: return
        val currentOffset = lyricsDetail.value
            ?.takeIf { it.track.fileId == fileId }
            ?.preference
            ?.offsetMs
            ?: 0L
        offsetAdjuster.adjust(fileId, currentOffset, deltaMs)
    }

    fun resetLyricsOffset() {
        val fileId = lyricsManagerFileId.value ?: return
        offsetAdjuster.reset(fileId)
    }

    fun onLyricsOffsetSynced(fileId: Long, offsetMs: Long) {
        offsetAdjuster.onRepositorySynced(fileId, offsetMs)
    }

    suspend fun writeOffsetToExternalLrc(displayName: String, offsetMs: Long): LyricsSaveResult {
        val fileId = lyricsManagerFileId.value
            ?: return LyricsSaveResult.Error("No track selected")
        return try {
            offsetAdjuster.runSerialized {
                val result = lyricsRepository.writeOffsetToExternalLrc(
                    fileId = fileId,
                    displayName = displayName,
                    offsetMs = offsetMs
                )
                if (result is LyricsSaveResult.Saved) {
                    offsetAdjuster.onExternalOffsetApplied(fileId, 0L)
                    refreshTrackDetailIfOpen(fileId)
                }
                result
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LyricsSaveResult.Error(e.message.orEmpty())
        }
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

    suspend fun saveExternalLyrics(
        content: String,
        format: LyricsFileFormat,
        overwrite: Boolean
    ): LyricsSaveResult {
        val fileId = lyricsManagerFileId.value
            ?: return LyricsSaveResult.Error("No track selected")
        return try {
            val result = lyricsRepository.saveExternalLyrics(
                fileId = fileId,
                content = content,
                format = format,
                overwrite = overwrite,
                selectAfterSave = true
            )
            if (result is LyricsSaveResult.Saved) {
                refreshTrackDetailIfOpen(fileId)
            }
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LyricsSaveResult.Error(e.message.orEmpty())
        }
    }

    suspend fun deleteExternalLyrics(displayName: String): LyricsDeleteResult {
        val fileId = lyricsManagerFileId.value
            ?: return LyricsDeleteResult.Error("No track selected")
        return try {
            val result = lyricsRepository.deleteExternalLyrics(fileId, displayName)
            if (result is LyricsDeleteResult.Deleted) {
                refreshTrackDetailIfOpen(fileId)
            }
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LyricsDeleteResult.Error(e.message.orEmpty())
        }
    }

    fun importLyricsFromUri(uri: String) {
        viewModelScope.launch {
            try {
                lyricsRepository.inspectExternalLyricsFile(uri)
                    .onSuccess { preview ->
                        _pendingImportPreview.value = preview
                        _lyricsDialogState.update {
                            it.copy(
                                importDialog = LyricsImportDialogState(
                                    selectedFormat = preview.suggestedFormat
                                )
                            )
                        }
                    }
                    .onFailure {
                        emitLyricsMessage(
                            UiText.StringResource(DesignR.string.lyrics_import_read_failed)
                        )
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emitLyricsMessage(UiText.StringResource(DesignR.string.lyrics_import_read_failed))
            }
        }
    }

    fun dismissImportPreview() {
        _pendingImportPreview.value = null
        _lyricsDialogState.update { it.copy(importDialog = null) }
    }

    fun stageExportContent(content: String) {
        pendingExportContent = content
    }

    fun consumePendingExportContent(): String? = pendingExportContent.also {
        pendingExportContent = null
    }

    fun clearPendingExportContent() {
        pendingExportContent = null
    }

    fun exportLyricsToUri(outputUri: String, content: String) {
        viewModelScope.launch {
            try {
                lyricsRepository.exportLyricsToUri(outputUri, content)
                    .onSuccess {
                        emitLyricsMessage(UiText.StringResource(DesignR.string.lyrics_exported))
                    }
                    .onFailure {
                        emitLyricsMessage(
                            UiText.StringResource(DesignR.string.lyrics_export_failed)
                        )
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emitLyricsMessage(UiText.StringResource(DesignR.string.lyrics_export_failed))
            }
        }
    }

    fun onSafDirectoryGranted(
        relativePath: String,
        treeUri: String,
        writeGranted: Boolean,
        onReleaseUris: (List<String>) -> Unit = {}
    ) {
        val normalized = WhitelistPathPolicy.normalize(relativePath) ?: return
        viewModelScope.launch {
            var persisted = false
            val previousUris = try {
                safTreeUriStore.getSafTreeUris()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyMap()
            }
            try {
                val whitelistPaths = try {
                    preferencesRepository.readPreferences().whitelistPaths
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
                val targetPath = whitelistPaths
                    .mapNotNull(WhitelistPathPolicy::normalize)
                    .firstOrNull { candidate -> candidate.equals(normalized, ignoreCase = true) }
                    ?: normalized
                safTreeUriStore.putSafTreeUri(targetPath, treeUri)
                persisted = true
                val finalUris = try {
                    safTreeUriStore.getSafTreeUris()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (finalUris != null) {
                    val keptUris = finalUris.values.toSet()
                    val released = previousUris.values.filterNot { it in keptUris }.distinct()
                    if (released.isNotEmpty()) {
                        onReleaseUris(released)
                    }
                }
                lyricsRepository.notifySafPermissionsChanged()
                val openFileId = lyricsManagerFileId.value
                val playingFileId = playbackState.value.currentTrack?.fileId
                openFileId?.let(::refreshTrackDetailIfOpen)
                if (playingFileId != null && playingFileId != openFileId) {
                    refreshTrackDetailIfOpen(playingFileId)
                }
                val messageRes = if (writeGranted) {
                    DesignR.string.lyrics_saf_write_granted
                } else {
                    DesignR.string.lyrics_saf_read_only_granted
                }
                emitLyricsMessage(UiText.StringResource(messageRes, targetPath))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (!persisted && treeUri !in previousUris.values) {
                    onReleaseUris(listOf(treeUri))
                }
                emitLyricsMessage(UiText.StringResource(DesignR.string.lyrics_saf_grant_failed))
            }
        }
    }

    fun emitLyricsMessage(message: String) {
        _lyricsStatusMessage.tryEmit(UiText.DynamicString(message))
    }

    fun emitLyricsMessage(message: UiText) {
        _lyricsStatusMessage.tryEmit(message)
    }

    private fun refreshTrackDetailIfOpen(fileId: Long) {
        if (_trackDetail.value?.summary?.fileId == fileId) {
            openTrackDetail()
        }
    }

    override fun onCleared() {
        openTrackDetailJob?.cancel()
        openTrackDetailJob = null
        super.onCleared()
    }

    fun togglePlayPause() {
        viewModelScope.launch { playerGateway.togglePlayPause() }
    }

    fun seekTo(positionMs: Long) {
        val state = playbackState.value
        val durationMs = state.durationMs.takeIf { it > 0L } ?: state.currentTrack?.durationMs ?: 0L
        val clamped = if (durationMs > 0L) {
            positionMs.coerceIn(0L, durationMs)
        } else {
            positionMs.coerceAtLeast(0L)
        }
        viewModelScope.launch { playerGateway.seekTo(clamped) }
    }

    fun skipNext() {
        viewModelScope.launch { playerGateway.skipNext() }
    }

    fun skipPrevious() {
        viewModelScope.launch { playerGateway.skipPrevious() }
    }

    fun cyclePlayOrderMode() {
        viewModelScope.launch { playerGateway.cyclePlayOrderMode() }
    }

    fun cycleRepeatMode() {
        viewModelScope.launch { playerGateway.cycleRepeatMode() }
    }

    fun skipToQueueIndex(index: Int, expectedFileId: Long? = null, expectedEntryId: Long? = null) {
        viewModelScope.launch {
            playerGateway.skipToQueueIndex(
                index = index,
                expectedFileId = expectedFileId,
                expectedEntryId = expectedEntryId
            )
        }
    }

    fun removeFromQueue(index: Int, expectedFileId: Long? = null, expectedEntryId: Long? = null) {
        viewModelScope.launch {
            playerGateway.removeFromQueue(
                index = index,
                expectedFileId = expectedFileId,
                expectedEntryId = expectedEntryId
            )
        }
    }

    fun clearQueue() {
        viewModelScope.launch { playerGateway.clearQueue() }
    }

    fun setSleepTimerMinutes(minutes: Int) {
        viewModelScope.launch { playerGateway.setSleepTimerMinutes(minutes) }
    }

    fun setSleepAfterCurrentTrack() {
        viewModelScope.launch { playerGateway.setSleepAfterCurrentTrack() }
    }

    fun cancelSleepTimer() {
        viewModelScope.launch { playerGateway.cancelSleepTimer() }
    }
}
