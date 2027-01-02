package app.curetto.player.feature.library.components

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.TrackArtistPickerDialog
import app.curetto.player.core.designsystem.component.TrackArtistTargets
import app.curetto.player.core.designsystem.component.TrackDetailBottomSheet
import app.curetto.player.core.designsystem.component.lyrics.LyricsImportConfirmDialog
import app.curetto.player.core.designsystem.component.lyrics.TrackLyricsManagerSheet
import app.curetto.player.core.designsystem.component.lyrics.quickInspectRawLyrics
import app.curetto.player.core.designsystem.saf.buildInitialDocumentTreeUri
import app.curetto.player.core.designsystem.saf.relativePathFromExternalTreeUri
import app.curetto.player.core.designsystem.saf.takePersistableReadWriteGrant
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.designsystem.text.resolve
import app.curetto.player.core.model.ImportedLyricsPreview
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.LyricsDeleteResult
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.LyricsRepository
import app.curetto.player.core.model.LyricsSaveResult
import app.curetto.player.core.model.LyricsSelectionMode
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.SafTreeUriStore
import app.curetto.player.core.model.TrackDetail
import app.curetto.player.core.model.TrackLyricsDetail
import app.curetto.player.core.model.TrackSummary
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private val IMPORT_LYRICS_MIME_TYPES = arrayOf(
    "text/*",
    "application/ttml+xml",
    "application/xml",
    "application/octet-stream",
    "*/*"
)

/** Shared ViewModel backing per-track detail and lyrics management sheets in library screens. */
@HiltViewModel
class TrackInspectorViewModel @Inject constructor(
    private val libraryRepository: LibraryRepository,
    private val lyricsRepository: LyricsRepository,
    private val safTreeUriStore: SafTreeUriStore,
    private val preferencesRepository: PreferencesRepository
) : ViewModel() {

    private val _trackDetail = MutableStateFlow<TrackDetail?>(null)
    val trackDetail: StateFlow<TrackDetail?> = _trackDetail.asStateFlow()

    private val lyricsFileId = MutableStateFlow<Long?>(null)

    private val _pendingImportPreview = MutableStateFlow<ImportedLyricsPreview?>(null)
    val pendingImportPreview: StateFlow<ImportedLyricsPreview?> =
        _pendingImportPreview.asStateFlow()

    private val _statusMessage = MutableSharedFlow<UiText>(extraBufferCapacity = 2)
    val statusMessage: SharedFlow<UiText> = _statusMessage.asSharedFlow()

    private var openTrackDetailJob: Job? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    val lyricsDetail: StateFlow<TrackLyricsDetail?> = lyricsFileId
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

    fun openTrackDetail(track: TrackSummary) {
        loadTrackDetail(fileId = track.fileId, fallback = track)
    }

    fun dismissTrackDetail() {
        openTrackDetailJob?.cancel()
        openTrackDetailJob = null
        _trackDetail.value = null
    }

    fun openLyricsManager(fileId: Long) {
        if (lyricsFileId.value != fileId) {
            _pendingImportPreview.value = null
        }
        lyricsFileId.value = fileId
    }

    fun dismissLyricsManager() {
        lyricsFileId.value = null
        _pendingImportPreview.value = null
    }

    fun selectLyricsMode(mode: LyricsSelectionMode, selectedFileName: String?) {
        val fileId = lyricsFileId.value ?: return
        viewModelScope.launch {
            try {
                lyricsRepository.setTrackLyricsSelection(fileId, mode, selectedFileName)
                refreshTrackDetailIfOpen(fileId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emitMessage(
                    UiText.StringResource(
                        DesignR.string.lyrics_operation_failed,
                        e.message.orEmpty()
                    )
                )
            }
        }
    }

    fun setLyricsOffset(offsetMs: Long) {
        val fileId = lyricsFileId.value ?: return
        viewModelScope.launch {
            try {
                lyricsRepository.setTrackLyricsOffset(fileId, offsetMs)
                refreshTrackDetailIfOpen(fileId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emitMessage(
                    UiText.StringResource(
                        DesignR.string.lyrics_operation_failed,
                        e.message.orEmpty()
                    )
                )
            }
        }
    }

    fun writeOffsetToExternalLrc(displayName: String, offsetMs: Long) {
        val fileId = lyricsFileId.value ?: return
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
                        emitMessage(
                            UiText.StringResource(
                                DesignR.string.lyrics_offset_written,
                                result.fileName
                            )
                        )
                    }
                    is LyricsSaveResult.WritePermissionRequired -> {
                        emitMessage(UiText.StringResource(DesignR.string.lyrics_saf_grant_failed))
                    }
                    is LyricsSaveResult.Conflict -> {
                        emitMessage(
                            UiText.StringResource(
                                DesignR.string.lyrics_operation_failed,
                                result.existingFileName
                            )
                        )
                    }
                    is LyricsSaveResult.Error -> {
                        emitMessage(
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
                emitMessage(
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
        val fileId = lyricsFileId.value ?: return LyricsSaveResult.Error("No track selected")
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
        val fileId = lyricsFileId.value ?: return LyricsDeleteResult.Error("No track selected")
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
                        emitMessage(UiText.StringResource(DesignR.string.lyrics_import_read_failed))
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emitMessage(UiText.StringResource(DesignR.string.lyrics_import_read_failed))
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
                        emitMessage(UiText.StringResource(DesignR.string.lyrics_exported))
                    }
                    .onFailure {
                        emitMessage(UiText.StringResource(DesignR.string.lyrics_export_failed))
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emitMessage(UiText.StringResource(DesignR.string.lyrics_export_failed))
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
                lyricsFileId.value?.let(::refreshTrackDetailIfOpen)
                val messageRes = if (writeGranted) {
                    DesignR.string.lyrics_saf_write_granted
                } else {
                    DesignR.string.lyrics_saf_read_only_granted
                }
                emitMessage(UiText.StringResource(messageRes, targetPath))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emitMessage(UiText.StringResource(DesignR.string.lyrics_saf_grant_failed))
            }
        }
    }

    fun emitMessage(message: String) {
        _statusMessage.tryEmit(UiText.DynamicString(message))
    }

    fun emitMessage(message: UiText) {
        _statusMessage.tryEmit(message)
    }

    private fun refreshTrackDetailIfOpen(fileId: Long) {
        val current = _trackDetail.value?.summary ?: return
        if (current.fileId == fileId) {
            loadTrackDetail(fileId = fileId, fallback = current)
        }
    }

    private fun loadTrackDetail(fileId: Long, fallback: TrackSummary) {
        openTrackDetailJob?.cancel()
        openTrackDetailJob = viewModelScope.launch {
            val detail = try {
                libraryRepository.getTrackDetail(fileId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
                ?: TrackDetail(
                    summary = fallback,
                    sizeBytes = 0L,
                    embeddedLyrics = null,
                    externalLrcUri = null,
                    excludedByRuleId = null
                )
            if (!isActive) return@launch
            _trackDetail.value = detail
        }
    }

    override fun onCleared() {
        openTrackDetailJob?.cancel()
        openTrackDetailJob = null
        super.onCleared()
    }
}

@Stable
internal class TrackInspectorState(
    internal val viewModel: TrackInspectorViewModel,
    private val getOnOpenArtist: () -> (String, Boolean) -> Unit
) {
    internal var pendingArtistPicker by mutableStateOf<TrackArtistTargets?>(null)

    fun openArtist(targets: TrackArtistTargets) {
        when {
            targets.names.size == 1 ->
                getOnOpenArtist()(targets.names.first(), targets.albumArtistOnly)
            targets.names.size > 1 -> pendingArtistPicker = targets
        }
    }

    fun selectPickedArtist(artistName: String, albumArtistOnly: Boolean) {
        pendingArtistPicker = null
        getOnOpenArtist()(artistName, albumArtistOnly)
    }

    fun dismissArtistPicker() {
        pendingArtistPicker = null
    }

    fun openTrackDetail(track: TrackSummary) {
        viewModel.openTrackDetail(track)
    }

    fun openLyricsManager(track: TrackSummary) {
        viewModel.openLyricsManager(track.fileId)
    }
}

@Composable
internal fun rememberTrackInspectorState(
    onOpenArtist: (artistName: String, albumArtistOnly: Boolean) -> Unit
): TrackInspectorState {
    val viewModel: TrackInspectorViewModel = hiltViewModel()
    val currentOnOpenArtist by rememberUpdatedState(onOpenArtist)
    return remember(viewModel) {
        TrackInspectorState(
            viewModel = viewModel,
            getOnOpenArtist = { currentOnOpenArtist }
        )
    }
}

@Composable
internal fun TrackInspectorHost(state: TrackInspectorState, snackbarHostState: SnackbarHostState) {
    val viewModel = state.viewModel
    val context = LocalContext.current
    val trackDetail by viewModel.trackDetail.collectAsStateWithLifecycle()
    val lyricsDetail by viewModel.lyricsDetail.collectAsStateWithLifecycle()
    val pendingImportPreview by viewModel.pendingImportPreview.collectAsStateWithLifecycle()
    var pendingExport by remember { mutableStateOf<Pair<String, String>?>(null) }

    val importLyricsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importLyricsFromUri(uri.toString())
        }
    }
    val directoryGrantLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val outcome = takePersistableReadWriteGrant(context, uri)
            val relativePath = relativePathFromExternalTreeUri(uri)
            when {
                !outcome.readGranted -> {
                    viewModel.emitMessage(
                        UiText.StringResource(DesignR.string.lyrics_saf_grant_failed)
                    )
                }
                relativePath == null -> {
                    viewModel.emitMessage(
                        UiText.StringResource(DesignR.string.lyrics_saf_unrecognized_dir)
                    )
                }
                else -> {
                    viewModel.onSafDirectoryGranted(
                        relativePath = relativePath,
                        treeUri = uri.toString(),
                        writeGranted = outcome.writeGranted
                    )
                }
            }
        }
    }
    val exportLyricsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val exportData = pendingExport
        pendingExport = null
        if (uri != null && exportData != null) {
            viewModel.exportLyricsToUri(uri.toString(), exportData.second)
        }
    }

    LaunchedEffect(viewModel, snackbarHostState, context) {
        viewModel.statusMessage.collect { message ->
            snackbarHostState.showSnackbar(message.resolve(context))
        }
    }

    val onPickImportFile: () -> Unit = remember(importLyricsLauncher, viewModel) {
        {
            try {
                importLyricsLauncher.launch(IMPORT_LYRICS_MIME_TYPES)
            } catch (_: ActivityNotFoundException) {
                viewModel.emitMessage(
                    UiText.StringResource(DesignR.string.lyrics_picker_unavailable)
                )
            }
        }
    }
    val onRequestDirectoryWriteAccess: (String?) -> Unit =
        remember(directoryGrantLauncher, viewModel) {
            { relativePath ->
                try {
                    directoryGrantLauncher.launch(buildInitialDocumentTreeUri(relativePath))
                } catch (_: ActivityNotFoundException) {
                    viewModel.emitMessage(
                        UiText.StringResource(DesignR.string.lyrics_picker_unavailable)
                    )
                }
            }
        }
    val onExportLyrics: (String, String) -> Unit = remember(exportLyricsLauncher, viewModel) {
        { suggestedFileName, content ->
            pendingExport = suggestedFileName to content
            try {
                exportLyricsLauncher.launch(suggestedFileName)
            } catch (_: ActivityNotFoundException) {
                pendingExport = null
                viewModel.emitMessage(
                    UiText.StringResource(DesignR.string.lyrics_picker_unavailable)
                )
            }
        }
    }

    val detail = trackDetail
    if (detail != null) {
        TrackDetailBottomSheet(
            detail = detail,
            onDismiss = viewModel::dismissTrackDetail,
            onOpenLyricsManager = { viewModel.openLyricsManager(detail.summary.fileId) }
        )
    }

    val currentLyricsDetail = lyricsDetail
    if (currentLyricsDetail != null) {
        TrackLyricsManagerSheet(
            detail = currentLyricsDetail,
            onDismiss = viewModel::dismissLyricsManager,
            onSelectMode = viewModel::selectLyricsMode,
            onOffsetChange = viewModel::setLyricsOffset,
            onWriteOffsetToLrc = viewModel::writeOffsetToExternalLrc,
            onReadExternalText = viewModel::readExternalLyricsText,
            onInspectRawLyrics = viewModel::inspectRawLyricsText,
            onSaveLyrics = viewModel::saveExternalLyrics,
            onDeleteExternalLyrics = viewModel::deleteExternalLyrics,
            onPickImportFile = onPickImportFile,
            onRequestDirectoryWriteAccess = onRequestDirectoryWriteAccess,
            onExportLyrics = onExportLyrics,
            onShowMessage = viewModel::emitMessage
        )
    }

    val currentImportPreview = pendingImportPreview
    if (currentImportPreview != null && currentLyricsDetail != null) {
        val existingExternalNames = remember(currentLyricsDetail.externalFiles) {
            currentLyricsDetail.externalFiles.mapTo(HashSet()) { it.displayName }
        }
        val targetDirectory =
            currentLyricsDetail.matchingWhitelistPath ?: currentLyricsDetail.track.relativePath
        LyricsImportConfirmDialog(
            preview = currentImportPreview,
            audioFileName = currentLyricsDetail.track.fileName,
            existingExternalNames = existingExternalNames,
            writeAccess = currentLyricsDetail.writeAccess,
            onSave = viewModel::saveExternalLyrics,
            onExport = onExportLyrics,
            onRequestDirectoryWriteAccess = { onRequestDirectoryWriteAccess(targetDirectory) },
            onDismiss = viewModel::dismissImportPreview,
            onSaved = { fileName ->
                viewModel.dismissImportPreview()
                viewModel.emitMessage(
                    UiText.StringResource(DesignR.string.lyrics_manager_saved, fileName)
                )
            }
        )
    }

    val pickerTargets = state.pendingArtistPicker
    if (pickerTargets != null) {
        TrackArtistPickerDialog(
            artists = pickerTargets.names,
            onSelectArtist = { artistName ->
                state.selectPickedArtist(artistName, pickerTargets.albumArtistOnly)
            },
            onDismiss = state::dismissArtistPicker
        )
    }
}
