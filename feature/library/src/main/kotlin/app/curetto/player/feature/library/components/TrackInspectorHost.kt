package app.curetto.player.feature.library.components

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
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
import app.curetto.player.core.designsystem.component.lyrics.LyricsImportDialogState
import app.curetto.player.core.designsystem.component.lyrics.LyricsManagerActionController
import app.curetto.player.core.designsystem.component.lyrics.LyricsManagerDialogState
import app.curetto.player.core.designsystem.component.lyrics.LyricsOffsetAdjuster
import app.curetto.player.core.designsystem.component.lyrics.TrackLyricsManagerSheet
import app.curetto.player.core.designsystem.component.lyrics.quickInspectRawLyrics
import app.curetto.player.core.designsystem.saf.SafDirectoryPickResult
import app.curetto.player.core.designsystem.saf.bestEffortDeleteExportDocument
import app.curetto.player.core.designsystem.saf.buildInitialDocumentTreeUri
import app.curetto.player.core.designsystem.saf.consumeLyricsExportDraft
import app.curetto.player.core.designsystem.saf.deleteLyricsExportDraft
import app.curetto.player.core.designsystem.saf.handlePickedSafDirectory
import app.curetto.player.core.designsystem.saf.releasePersistableReadWriteGrants
import app.curetto.player.core.designsystem.saf.stageLyricsExportDraft
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.designsystem.text.resolve
import app.curetto.player.core.model.ImportedLyricsPreview
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.LyricsDirectoryWriteAccess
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
import kotlinx.coroutines.NonCancellable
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
import kotlinx.coroutines.withContext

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

    private data class LyricsDetailRequest(val fileId: Long, val nonce: Long)

    private val _trackDetail = MutableStateFlow<TrackDetail?>(null)
    val trackDetail: StateFlow<TrackDetail?> = _trackDetail.asStateFlow()

    private val lyricsRequest = MutableStateFlow<LyricsDetailRequest?>(null)
    private var nextLyricsRequestNonce = 0L

    private val _pendingImportPreview = MutableStateFlow<ImportedLyricsPreview?>(null)
    val pendingImportPreview: StateFlow<ImportedLyricsPreview?> =
        _pendingImportPreview.asStateFlow()

    private val offsetAdjuster = LyricsOffsetAdjuster(
        scope = viewModelScope,
        adjustInRepository = lyricsRepository::adjustTrackLyricsOffset,
        setInRepository = lyricsRepository::setTrackLyricsOffset,
        onCommitted = ::refreshTrackDetailIfOpen,
        onError = { error ->
            emitMessage(
                UiText.StringResource(
                    DesignR.string.lyrics_operation_failed,
                    error.message.orEmpty()
                )
            )
        }
    )

    private val lyricsActionController = LyricsManagerActionController(
        scope = viewModelScope,
        saveInRepository = { fileId, content, format, overwrite ->
            lyricsRepository.saveExternalLyrics(
                fileId = fileId,
                content = content,
                format = format,
                overwrite = overwrite,
                selectAfterSave = true
            )
        },
        deleteInRepository = lyricsRepository::deleteExternalLyrics,
        writeOffsetInRepository = { fileId, displayName, offsetMs ->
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
        },
        onImportSaved = { fileId, fileName ->
            if (lyricsRequest.value?.fileId == fileId) {
                _pendingImportPreview.value = null
            }
            emitMessage(UiText.StringResource(DesignR.string.lyrics_manager_saved, fileName))
        },
        onMutationCommitted = ::refreshTrackDetailIfOpen,
        onMessage = ::emitMessage
    )

    val lyricsDialogState: StateFlow<LyricsManagerDialogState> = lyricsActionController.dialogState

    val optimisticLyricsOffset: StateFlow<Pair<Long, Long>?> = offsetAdjuster.optimisticOffset

    private val _statusMessage = MutableSharedFlow<UiText>(extraBufferCapacity = 2)
    val statusMessage: SharedFlow<UiText> = _statusMessage.asSharedFlow()

    private var openTrackDetailJob: Job? = null
    private var pendingExportContent: String? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    val lyricsDetail: StateFlow<TrackLyricsDetail?> = lyricsRequest
        .flatMapLatest { request ->
            if (request == null) {
                flowOf(null)
            } else {
                lyricsRepository.observeTrackLyricsDetail(request.fileId)
                    .onStart { emit(null) }
                    .catch { error ->
                        if (error is CancellationException) throw error
                        if (lyricsRequest.value == request) {
                            lyricsRequest.value = null
                            emitMessage(
                                UiText.StringResource(DesignR.string.lyrics_manager_load_failed)
                            )
                        }
                        emit(null)
                    }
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
        if (lyricsRequest.value?.fileId != fileId) {
            _pendingImportPreview.value = null
            lyricsActionController.resetForFile(fileId)
            offsetAdjuster.clear()
        }
        lyricsRequest.value = LyricsDetailRequest(
            fileId = fileId,
            nonce = ++nextLyricsRequestNonce
        )
    }

    fun dismissLyricsManager() {
        lyricsRequest.value = null
        _pendingImportPreview.value = null
        lyricsActionController.resetForFile(null)
        offsetAdjuster.clear()
    }

    fun updateLyricsDialogState(transform: (LyricsManagerDialogState) -> LyricsManagerDialogState) {
        lyricsActionController.updateDialogState(transform)
    }

    fun selectLyricsMode(mode: LyricsSelectionMode, selectedFileName: String?) {
        val fileId = lyricsRequest.value?.fileId ?: return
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

    fun adjustLyricsOffset(deltaMs: Long) {
        val fileId = lyricsRequest.value?.fileId ?: return
        val currentOffsetMs = lyricsDetail.value
            ?.takeIf { it.track.fileId == fileId }
            ?.preference
            ?.offsetMs
            ?: 0L
        offsetAdjuster.adjust(
            fileId = fileId,
            currentOffsetMs = currentOffsetMs,
            deltaMs = deltaMs
        )
    }

    fun resetLyricsOffset() {
        val fileId = lyricsRequest.value?.fileId ?: return
        offsetAdjuster.reset(fileId)
    }

    fun onLyricsOffsetSynced(fileId: Long, offsetMs: Long) {
        offsetAdjuster.onRepositorySynced(fileId, offsetMs)
    }

    fun submitWriteOffsetToExternalLrc(
        displayName: String,
        offsetMs: Long,
        writeAccess: LyricsDirectoryWriteAccess,
        targetDirectory: String
    ) {
        val fileId = lyricsRequest.value?.fileId ?: return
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

    fun submitSaveExternalLyrics(
        audioFileName: String,
        content: String,
        format: LyricsFileFormat,
        overwrite: Boolean
    ) {
        val fileId = lyricsRequest.value?.fileId ?: return
        lyricsActionController.saveLyrics(
            fileId = fileId,
            audioFileName = audioFileName,
            content = content,
            format = format,
            overwrite = overwrite
        )
    }

    fun submitDeleteExternalLyrics(displayName: String) {
        val fileId = lyricsRequest.value?.fileId ?: return
        lyricsActionController.deleteExternalLyrics(fileId = fileId, displayName = displayName)
    }

    fun submitImportLyricsSave(overwrite: Boolean) {
        val fileId = lyricsRequest.value?.fileId ?: return
        val preview = _pendingImportPreview.value ?: return
        lyricsActionController.saveImportedLyrics(
            fileId = fileId,
            content = preview.rawText,
            fallbackFormat = preview.suggestedFormat,
            overwrite = overwrite
        )
    }

    fun updateImportDialogState(transform: (LyricsImportDialogState) -> LyricsImportDialogState) {
        val fileId = lyricsRequest.value?.fileId ?: return
        val preview = _pendingImportPreview.value ?: return
        lyricsActionController.updateImportDialogState(
            fileId = fileId,
            defaultFormat = preview.suggestedFormat,
            transform = transform
        )
    }

    fun importLyricsFromUri(uri: String) {
        val targetFileId = lyricsRequest.value?.fileId ?: return
        viewModelScope.launch {
            try {
                lyricsRepository.inspectExternalLyricsFile(uri)
                    .onSuccess { preview ->
                        if (lyricsRequest.value?.fileId == targetFileId) {
                            _pendingImportPreview.value = preview
                            lyricsActionController.openImportDialog(
                                fileId = targetFileId,
                                suggestedFormat = preview.suggestedFormat
                            )
                        }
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

    fun onSafDirectoryGranted(
        relativePath: String,
        treeUri: String,
        writeGranted: Boolean,
        onReleaseUris: (List<String>) -> Unit = {}
    ) {
        val normalized = WhitelistPathPolicy.normalize(relativePath) ?: return
        viewModelScope.launch {
            var previousUrisRead = false
            val previousUris = try {
                safTreeUriStore.getSafTreeUris().also { previousUrisRead = true }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyMap()
            }
            var persisted = false
            try {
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
                    emitMessage(
                        UiText.StringResource(DesignR.string.lyrics_saf_outside_whitelist)
                    )
                    return@launch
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
                        val obsoleteUris = previousUris.values
                            .filterNot { it in keptUris }
                            .distinct()
                        if (obsoleteUris.isNotEmpty()) {
                            onReleaseUris(obsoleteUris)
                        }
                    }
                    lyricsRepository.notifySafPermissionsChanged()
                }
                lyricsRequest.value?.fileId?.let(::refreshTrackDetailIfOpen)
                val messageRes = if (writeGranted) {
                    DesignR.string.lyrics_saf_write_granted
                } else {
                    DesignR.string.lyrics_saf_read_only_granted
                }
                emitMessage(UiText.StringResource(messageRes, targetPath))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (!persisted && previousUrisRead && treeUri !in previousUris.values) {
                    onReleaseUris(listOf(treeUri))
                }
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
    val coroutineScope = rememberCoroutineScope()
    var pendingExportDraftName by rememberSaveable { mutableStateOf<String?>(null) }
    var exportPreparing by remember { mutableStateOf(false) }
    val trackDetail by viewModel.trackDetail.collectAsStateWithLifecycle()
    val lyricsDetail by viewModel.lyricsDetail.collectAsStateWithLifecycle()
    val pendingImportPreview by viewModel.pendingImportPreview.collectAsStateWithLifecycle()
    val lyricsDialogState by viewModel.lyricsDialogState.collectAsStateWithLifecycle()
    val optimisticLyricsOffset by viewModel.optimisticLyricsOffset.collectAsStateWithLifecycle()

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
            when (val result = handlePickedSafDirectory(context, uri)) {
                SafDirectoryPickResult.PermissionDenied -> {
                    viewModel.emitMessage(
                        UiText.StringResource(DesignR.string.lyrics_saf_grant_failed)
                    )
                }
                SafDirectoryPickResult.UnrecognizedDirectory -> {
                    viewModel.emitMessage(
                        UiText.StringResource(DesignR.string.lyrics_saf_unrecognized_dir)
                    )
                }
                is SafDirectoryPickResult.Granted -> {
                    val appContext = context.applicationContext
                    viewModel.onSafDirectoryGranted(
                        relativePath = result.relativePath,
                        treeUri = result.treeUri,
                        writeGranted = result.writeGranted,
                        onReleaseUris = { uris ->
                            releasePersistableReadWriteGrants(appContext, uris)
                        }
                    )
                }
            }
        }
    }
    val exportLyricsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val draftName = pendingExportDraftName
        pendingExportDraftName = null
        val inMemory = viewModel.consumePendingExportContent()
        val appContext = context.applicationContext
        if (uri == null) {
            coroutineScope.launch {
                deleteLyricsExportDraft(appContext, draftName)
            }
            return@rememberLauncherForActivityResult
        }
        if (inMemory != null) {
            viewModel.exportLyricsToUri(uri.toString(), inMemory)
            coroutineScope.launch {
                deleteLyricsExportDraft(appContext, draftName)
            }
            return@rememberLauncherForActivityResult
        }
        coroutineScope.launch {
            val content = consumeLyricsExportDraft(appContext, draftName)
            if (content != null) {
                viewModel.exportLyricsToUri(uri.toString(), content)
            } else {
                bestEffortDeleteExportDocument(appContext, uri)
                viewModel.emitMessage(
                    UiText.StringResource(DesignR.string.lyrics_export_interrupted)
                )
            }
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
    val onExportLyrics: (String, String) -> Unit =
        remember(exportLyricsLauncher, viewModel, coroutineScope, context) {
            { suggestedFileName, content ->
                if (!exportPreparing) {
                    exportPreparing = true
                    val appContext = context.applicationContext
                    coroutineScope.launch {
                        var draftName: String? = null
                        var launched = false
                        try {
                            viewModel.stageExportContent(content)
                            draftName = stageLyricsExportDraft(appContext, content)
                            pendingExportDraftName = draftName
                            exportLyricsLauncher.launch(suggestedFileName)
                            launched = true
                        } catch (_: ActivityNotFoundException) {
                            viewModel.emitMessage(
                                UiText.StringResource(DesignR.string.lyrics_picker_unavailable)
                            )
                        } finally {
                            if (!launched) {
                                viewModel.clearPendingExportContent()
                                pendingExportDraftName = null
                                withContext(NonCancellable) {
                                    deleteLyricsExportDraft(appContext, draftName)
                                }
                            }
                            exportPreparing = false
                        }
                    }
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
        val fileId = currentLyricsDetail.track.fileId
        val displayedOffsetMs = optimisticLyricsOffset
            ?.takeIf { it.first == fileId }
            ?.second
            ?: currentLyricsDetail.preference.offsetMs
        LaunchedEffect(fileId, currentLyricsDetail.preference.offsetMs) {
            viewModel.onLyricsOffsetSynced(fileId, currentLyricsDetail.preference.offsetMs)
        }
        key(fileId) {
            TrackLyricsManagerSheet(
                detail = currentLyricsDetail,
                dialogState = lyricsDialogState,
                onDialogStateChange = viewModel::updateLyricsDialogState,
                onDismiss = viewModel::dismissLyricsManager,
                onSelectMode = viewModel::selectLyricsMode,
                onAdjustOffset = viewModel::adjustLyricsOffset,
                onResetOffset = viewModel::resetLyricsOffset,
                onWriteOffsetToLrc = viewModel::submitWriteOffsetToExternalLrc,
                onReadExternalText = viewModel::readExternalLyricsText,
                onInspectRawLyrics = viewModel::inspectRawLyricsText,
                onSaveLyrics = viewModel::submitSaveExternalLyrics,
                onDeleteExternalLyrics = viewModel::submitDeleteExternalLyrics,
                onPickImportFile = onPickImportFile,
                onRequestDirectoryWriteAccess = onRequestDirectoryWriteAccess,
                onExportLyrics = onExportLyrics,
                onShowMessage = viewModel::emitMessage,
                displayedOffsetMs = displayedOffsetMs,
                isExportPreparing = exportPreparing
            )
        }
    }

    val currentImportPreview = pendingImportPreview
    if (currentImportPreview != null && currentLyricsDetail != null) {
        val importDialogState = lyricsDialogState.importDialog
            ?: LyricsImportDialogState(selectedFormat = currentImportPreview.suggestedFormat)
        val existingExternalNames = remember(currentLyricsDetail.externalFiles) {
            currentLyricsDetail.externalFiles.mapTo(HashSet()) { it.displayName }
        }
        val targetDirectory =
            currentLyricsDetail.matchingWhitelistPath ?: currentLyricsDetail.track.relativePath
        LyricsImportConfirmDialog(
            preview = currentImportPreview,
            state = importDialogState,
            onStateChange = viewModel::updateImportDialogState,
            audioFileName = currentLyricsDetail.track.fileName,
            existingExternalNames = existingExternalNames,
            writeAccess = currentLyricsDetail.writeAccess,
            isExportPreparing = exportPreparing,
            onConfirmSave = viewModel::submitImportLyricsSave,
            onExport = onExportLyrics,
            onRequestDirectoryWriteAccess = { onRequestDirectoryWriteAccess(targetDirectory) },
            onDismiss = viewModel::dismissImportPreview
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
