package app.curetto.player.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.curetto.player.core.designsystem.R as DesignR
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

    private val _isLyricsManagerOpen = MutableStateFlow(false)
    val isLyricsManagerOpen: StateFlow<Boolean> = _isLyricsManagerOpen.asStateFlow()

    private val _pendingImportPreview = MutableStateFlow<ImportedLyricsPreview?>(null)
    val pendingImportPreview: StateFlow<ImportedLyricsPreview?> =
        _pendingImportPreview.asStateFlow()

    private val _lyricsStatusMessage = MutableSharedFlow<UiText>(extraBufferCapacity = 1)
    val lyricsStatusMessage: SharedFlow<UiText> = _lyricsStatusMessage.asSharedFlow()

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
        combine(_isLyricsManagerOpen, currentFileId) { isOpen, fileId ->
            if (isOpen) fileId else null
        }
            .distinctUntilChanged()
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
            currentFileId.collect { fileId ->
                _pendingImportPreview.value = null
                if (fileId == null) {
                    _isLyricsManagerOpen.value = false
                }
            }
        }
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
        if (playbackState.value.currentTrack == null) return
        _isLyricsManagerOpen.value = true
    }

    fun dismissLyricsManager() {
        _isLyricsManagerOpen.value = false
        _pendingImportPreview.value = null
    }

    fun selectLyricsMode(mode: LyricsSelectionMode, selectedFileName: String?) {
        val fileId = playbackState.value.currentTrack?.fileId ?: return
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

    fun setLyricsOffset(offsetMs: Long) {
        val fileId = playbackState.value.currentTrack?.fileId ?: return
        viewModelScope.launch {
            try {
                lyricsRepository.setTrackLyricsOffset(fileId, offsetMs)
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

    fun writeOffsetToExternalLrc(displayName: String, offsetMs: Long) {
        val fileId = playbackState.value.currentTrack?.fileId ?: return
        viewModelScope.launch {
            try {
                when (
                    val result = lyricsRepository.writeOffsetToExternalLrc(
                        fileId = fileId,
                        displayName = displayName,
                        offsetMs = offsetMs
                    )
                ) {
                    is LyricsSaveResult.Saved -> {
                        refreshTrackDetailIfOpen(fileId)
                        emitLyricsMessage(
                            UiText.StringResource(
                                DesignR.string.lyrics_offset_written,
                                result.fileName
                            )
                        )
                    }
                    is LyricsSaveResult.WritePermissionRequired -> {
                        emitLyricsMessage(
                            UiText.StringResource(DesignR.string.lyrics_saf_grant_failed)
                        )
                    }
                    is LyricsSaveResult.Conflict -> {
                        emitLyricsMessage(
                            UiText.StringResource(
                                DesignR.string.lyrics_operation_failed,
                                result.existingFileName
                            )
                        )
                    }
                    is LyricsSaveResult.Error -> {
                        emitLyricsMessage(
                            UiText.StringResource(
                                DesignR.string.lyrics_operation_failed,
                                result.message
                            )
                        )
                    }
                }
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
        val fileId = playbackState.value.currentTrack?.fileId
            ?: return LyricsSaveResult.Error("No track playing")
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
        val fileId = playbackState.value.currentTrack?.fileId
            ?: return LyricsDeleteResult.Error("No track playing")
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

    fun onSafDirectoryGranted(relativePath: String, treeUri: String, writeGranted: Boolean) {
        val normalized = WhitelistPathPolicy.normalize(relativePath) ?: return
        viewModelScope.launch {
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
                lyricsRepository.notifySafPermissionsChanged()
                playbackState.value.currentTrack?.fileId?.let(::refreshTrackDetailIfOpen)
                val messageRes = if (writeGranted) {
                    DesignR.string.lyrics_saf_write_granted
                } else {
                    DesignR.string.lyrics_saf_read_only_granted
                }
                emitLyricsMessage(UiText.StringResource(messageRes, targetPath))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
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
