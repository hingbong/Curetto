package app.curetto.player.feature.player

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.core.layout.WindowSizeClass
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.CurettoSnackbarHost
import app.curetto.player.core.designsystem.component.TrackArtistPickerDialog
import app.curetto.player.core.designsystem.component.TrackArtistTargets
import app.curetto.player.core.designsystem.component.TrackDetailBottomSheet
import app.curetto.player.core.designsystem.component.lyrics.LyricsImportConfirmDialog
import app.curetto.player.core.designsystem.component.lyrics.LyricsImportDialogState
import app.curetto.player.core.designsystem.component.lyrics.TrackLyricsManagerSheet
import app.curetto.player.core.designsystem.image.CurettoArtwork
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
import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.PlaybackState
import kotlin.math.abs
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PORTRAIT_ARTWORK_MAX_SIZE = 312.dp
private val IMPORT_LYRICS_MIME_TYPES = arrayOf(
    "text/*",
    "application/ttml+xml",
    "application/xml",
    "application/octet-stream",
    "*/*"
)

/** How close the polled position must be to a seek target before the held fraction is released. */
private const val SEEK_CONVERGE_TOLERANCE_MS = 750L

/** Longest time a seeked fraction is held while waiting for the position to catch up. */
private const val SEEK_HOLD_TIMEOUT_MS = 1_000L

/**
 * Full-screen now playing destination. It owns [NowPlayingViewModel] and only talks to
 * `PlayerGateway` (never to ExoPlayer / MediaController); the app-level theme derives the cover
 * colors. Predictive back and system back are handled by the app's overlay host, which clears
 * [isPresented]; the collapse button and the drag-to-dismiss gesture call [onCollapse].
 */
@Composable
fun NowPlayingScreen(
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    isPresented: Boolean = true,
    isLyricsExpanded: Boolean? = null,
    onLyricsExpandedChange: ((Boolean) -> Unit)? = null,
    onOpenAlbum: (String) -> Unit = {},
    onOpenArtist: (artistName: String, albumArtistOnly: Boolean) -> Unit = { _, _ -> }
) {
    val viewModel: NowPlayingViewModel = hiltViewModel()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingExportDraftName by rememberSaveable { mutableStateOf<String?>(null) }
    var exportPreparing by remember { mutableStateOf(false) }
    val state by viewModel.playbackState.collectAsStateWithLifecycle()
    val lyrics by viewModel.lyrics.collectAsStateWithLifecycle()
    val trackDetail by viewModel.trackDetail.collectAsStateWithLifecycle()
    val lyricsDetail by viewModel.lyricsDetail.collectAsStateWithLifecycle()
    val lyricsDialogState by viewModel.lyricsDialogState.collectAsStateWithLifecycle()
    val optimisticLyricsOffset by viewModel.optimisticLyricsOffset.collectAsStateWithLifecycle()
    val pendingImportPreview by viewModel.pendingImportPreview.collectAsStateWithLifecycle()
    var artistPickerTargets by remember { mutableStateOf<TrackArtistTargets?>(null) }
    val currentOnOpenArtist by rememberUpdatedState(onOpenArtist)
    val currentOnOpenAlbum by rememberUpdatedState(onOpenAlbum)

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
            when (val picked = handlePickedSafDirectory(context, uri)) {
                SafDirectoryPickResult.UnrecognizedDirectory -> {
                    viewModel.emitLyricsMessage(
                        UiText.StringResource(DesignR.string.lyrics_saf_unrecognized_dir)
                    )
                }
                SafDirectoryPickResult.PermissionDenied -> {
                    viewModel.emitLyricsMessage(
                        UiText.StringResource(DesignR.string.lyrics_saf_grant_failed)
                    )
                }
                is SafDirectoryPickResult.Granted -> {
                    val appContext = context.applicationContext
                    viewModel.onSafDirectoryGranted(
                        relativePath = picked.relativePath,
                        treeUri = picked.treeUri,
                        writeGranted = picked.writeGranted,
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
                viewModel.emitLyricsMessage(
                    UiText.StringResource(DesignR.string.lyrics_export_interrupted)
                )
            }
        }
    }

    LaunchedEffect(viewModel, snackbarHostState, context) {
        viewModel.lyricsStatusMessage.collect { message ->
            snackbarHostState.showSnackbar(message.resolve(context))
        }
    }

    // Bound references are re-created on every evaluation; caching them keeps the callbacks the
    // content receives stable, so a position tick does not invalidate the player subtree.
    val onOpenTrackDetail: () -> Unit = remember(viewModel) { viewModel::openTrackDetail }
    val onDismissTrackDetail: () -> Unit = remember(viewModel) { viewModel::dismissTrackDetail }
    val onOpenLyricsManager: () -> Unit = remember(viewModel) { viewModel::openLyricsManager }
    val onDismissLyricsManager: () -> Unit = remember(viewModel) { viewModel::dismissLyricsManager }
    val onDismissImportPreview: () -> Unit = remember(viewModel) { viewModel::dismissImportPreview }
    val onShowLyricsMessage: (String) -> Unit = remember(viewModel) {
        { message -> viewModel.emitLyricsMessage(message) }
    }
    val onPickImportFile: () -> Unit = remember(importLyricsLauncher, viewModel) {
        {
            try {
                importLyricsLauncher.launch(IMPORT_LYRICS_MIME_TYPES)
            } catch (_: ActivityNotFoundException) {
                viewModel.emitLyricsMessage(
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
                    viewModel.emitLyricsMessage(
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
                            viewModel.emitLyricsMessage(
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
    val onViewArtist: (TrackArtistTargets) -> Unit = remember {
        { targets ->
            when {
                targets.names.size == 1 ->
                    currentOnOpenArtist(targets.names.first(), targets.albumArtistOnly)
                targets.names.size > 1 -> artistPickerTargets = targets
            }
        }
    }
    val onViewAlbum: (String) -> Unit = remember {
        { albumKey ->
            if (albumKey.isNotBlank()) currentOnOpenAlbum(albumKey)
        }
    }
    val onTogglePlayPause: () -> Unit = remember(viewModel) { viewModel::togglePlayPause }
    val onSeek: (Long) -> Unit = remember(viewModel) { viewModel::seekTo }
    val onSkipNext: () -> Unit = remember(viewModel) { viewModel::skipNext }
    val onSkipPrevious: () -> Unit = remember(viewModel) { viewModel::skipPrevious }
    val onCyclePlayOrderMode: () -> Unit = remember(viewModel) { viewModel::cyclePlayOrderMode }
    val onCycleRepeatMode: () -> Unit = remember(viewModel) { viewModel::cycleRepeatMode }
    val onSkipToQueueIndex: (Int, Long?, Long?) -> Unit =
        remember(viewModel) { viewModel::skipToQueueIndex }
    val onRemoveFromQueue: (Int, Long?, Long?) -> Unit =
        remember(viewModel) { viewModel::removeFromQueue }
    val onClearQueue: () -> Unit = remember(viewModel) { viewModel::clearQueue }
    val onSetSleepMinutes: (Int) -> Unit = remember(viewModel) { viewModel::setSleepTimerMinutes }
    val onSleepAfterCurrentTrack: () -> Unit =
        remember(viewModel) { viewModel::setSleepAfterCurrentTrack }
    val onCancelSleepTimer: () -> Unit = remember(viewModel) { viewModel::cancelSleepTimer }
    LaunchedEffect(isPresented, state.currentTrack?.fileId) {
        if (!isPresented) {
            viewModel.dismissTrackDetail()
            viewModel.dismissLyricsManager()
        }
        artistPickerTargets = null
    }
    Box(modifier = modifier.fillMaxSize()) {
        NowPlayingContent(
            state = state,
            lyrics = lyrics,
            isPresented = isPresented,
            externalIsLyricsExpanded = isLyricsExpanded,
            onLyricsExpandedChange = onLyricsExpandedChange,
            onCollapse = onCollapse,
            onOpenTrackDetail = onOpenTrackDetail,
            onOpenLyricsManager = onOpenLyricsManager,
            onViewArtist = onViewArtist,
            onViewAlbum = onViewAlbum,
            onTogglePlayPause = onTogglePlayPause,
            onSeek = onSeek,
            onSkipNext = onSkipNext,
            onSkipPrevious = onSkipPrevious,
            onCyclePlayOrderMode = onCyclePlayOrderMode,
            onCycleRepeatMode = onCycleRepeatMode,
            onSkipToQueueIndex = onSkipToQueueIndex,
            onRemoveFromQueue = onRemoveFromQueue,
            onClearQueue = onClearQueue,
            onSetSleepMinutes = onSetSleepMinutes,
            onSleepAfterCurrentTrack = onSleepAfterCurrentTrack,
            onCancelSleepTimer = onCancelSleepTimer,
            modifier = Modifier.fillMaxSize()
        )
        CurettoSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
        )
    }
    val detail = trackDetail
    if (detail != null) {
        val audioOutput by viewModel.audioOutput.collectAsStateWithLifecycle()
        TrackDetailBottomSheet(
            detail = detail,
            audioOutput = audioOutput,
            onDismiss = onDismissTrackDetail,
            onOpenLyricsManager = onOpenLyricsManager
        )
    }
    val currentLyricsDetail = lyricsDetail
    if (currentLyricsDetail != null) {
        key(currentLyricsDetail.track.fileId) {
            val displayedOffsetMs = optimisticLyricsOffset
                ?.takeIf { it.first == currentLyricsDetail.track.fileId }
                ?.second
                ?: currentLyricsDetail.preference.offsetMs
            LaunchedEffect(
                currentLyricsDetail.track.fileId,
                currentLyricsDetail.preference.offsetMs
            ) {
                viewModel.onLyricsOffsetSynced(
                    currentLyricsDetail.track.fileId,
                    currentLyricsDetail.preference.offsetMs
                )
            }
            TrackLyricsManagerSheet(
                detail = currentLyricsDetail,
                dialogState = lyricsDialogState,
                onDialogStateChange = viewModel::updateLyricsDialogState,
                onDismiss = onDismissLyricsManager,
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
                onShowMessage = onShowLyricsMessage,
                displayedOffsetMs = displayedOffsetMs,
                isExportPreparing = exportPreparing
            )
        }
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
            state = lyricsDialogState.importDialog
                ?: LyricsImportDialogState(selectedFormat = currentImportPreview.suggestedFormat),
            onStateChange = viewModel::updateImportDialogState,
            audioFileName = currentLyricsDetail.track.fileName,
            existingExternalNames = existingExternalNames,
            writeAccess = currentLyricsDetail.writeAccess,
            isExportPreparing = exportPreparing,
            onConfirmSave = viewModel::submitImportLyricsSave,
            onExport = onExportLyrics,
            onRequestDirectoryWriteAccess = { onRequestDirectoryWriteAccess(targetDirectory) },
            onDismiss = onDismissImportPreview
        )
    }
    val pickerTargets = artistPickerTargets
    if (pickerTargets != null) {
        TrackArtistPickerDialog(
            artists = pickerTargets.names,
            onSelectArtist = { artistName ->
                artistPickerTargets = null
                onOpenArtist(artistName, pickerTargets.albumArtistOnly)
            },
            onDismiss = { artistPickerTargets = null }
        )
    }
}

@Composable
private fun NowPlayingContent(
    state: PlaybackState,
    lyrics: List<LrcLine>,
    isPresented: Boolean,
    externalIsLyricsExpanded: Boolean?,
    onLyricsExpandedChange: ((Boolean) -> Unit)?,
    onCollapse: () -> Unit,
    onOpenTrackDetail: () -> Unit,
    onOpenLyricsManager: () -> Unit,
    onViewArtist: (TrackArtistTargets) -> Unit,
    onViewAlbum: (String) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onCyclePlayOrderMode: () -> Unit,
    onCycleRepeatMode: () -> Unit,
    onSkipToQueueIndex: (Int, Long?, Long?) -> Unit,
    onRemoveFromQueue: (Int, Long?, Long?) -> Unit,
    onClearQueue: () -> Unit,
    onSetSleepMinutes: (Int) -> Unit,
    onSleepAfterCurrentTrack: () -> Unit,
    onCancelSleepTimer: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showQueue by rememberSaveable { mutableStateOf(false) }
    var showSleepTimer by rememberSaveable { mutableStateOf(false) }
    var localLyricsExpanded by rememberSaveable { mutableStateOf(false) }
    val isLyricsExpanded = externalIsLyricsExpanded ?: localLyricsExpanded
    val setLyricsExpanded: (Boolean) -> Unit = remember(onLyricsExpandedChange) {
        { expanded: Boolean ->
            if (onLyricsExpandedChange != null) {
                onLyricsExpandedChange(expanded)
            } else {
                localLyricsExpanded = expanded
            }
        }
    }
    val scheme = MaterialTheme.colorScheme
    val windowSizeClass = currentWindowAdaptiveInfoV2().windowSizeClass
    val scrollState = rememberScrollState()
    val topTint = scheme.primaryContainer.copy(alpha = 0.45f)
    val surfaceColor = scheme.surface
    val lowestColor = scheme.surfaceContainerLowest
    val backdropSpec = remember { tween<Color>(durationMillis = 450) }
    val animatedTopTintState = animateColorAsState(
        targetValue = topTint,
        animationSpec = backdropSpec,
        label = "nowPlayingTopTint"
    )
    val animatedSurfaceState = animateColorAsState(
        targetValue = surfaceColor,
        animationSpec = backdropSpec,
        label = "nowPlayingSurface"
    )
    val animatedLowestState = animateColorAsState(
        targetValue = lowestColor,
        animationSpec = backdropSpec,
        label = "nowPlayingLowest"
    )
    val brushCache = remember { GradientBrushCache() }
    val track = state.currentTrack
    LaunchedEffect(isPresented) {
        if (!isPresented) {
            showQueue = false
            showSleepTimer = false
            setLyricsExpanded(false)
        }
    }
    LaunchedEffect(track == null) {
        if (track == null && isLyricsExpanded) {
            setLyricsExpanded(false)
        }
    }
    val durationMs = state.durationMs.takeIf { it > 0L } ?: track?.durationMs ?: 0L
    val positionMs = if (durationMs > 0L) {
        state.positionMs.coerceIn(0L, durationMs)
    } else {
        0L
    }
    // Kept in unkeyed state objects so the callbacks below stay valid across recompositions; the
    // values are cleared when the track changes.
    val dragFractionState = remember { mutableStateOf<Float?>(null) }
    val pendingSeekState = remember { mutableStateOf<Float?>(null) }
    val dragFraction = dragFractionState.value
    val pendingFraction = pendingSeekState.value
    LaunchedEffect(track?.fileId) {
        dragFractionState.value = null
        pendingSeekState.value = null
    }
    val baseFraction = if (durationMs > 0L) {
        positionMs.toFloat() / durationMs.toFloat()
    } else {
        0f
    }
    // While a seek is in flight the polled position still reports the old one, so the dragged
    // fraction stays on screen until the position converges (or the hold times out).
    val heldFraction = dragFraction ?: pendingFraction
    val shownFraction = heldFraction ?: baseFraction
    val shownPositionMs = if (heldFraction != null && durationMs > 0L) {
        (heldFraction * durationMs).toLong()
    } else {
        positionMs
    }
    val onDragUpdate: (Float?) -> Unit = remember {
        { fraction: Float? -> dragFractionState.value = fraction }
    }
    val onSeekToFraction: (Float) -> Unit = remember(onSeek, durationMs) {
        { fraction: Float ->
            if (durationMs > 0L) {
                pendingSeekState.value = fraction
                onSeek((fraction * durationMs).toLong())
            }
        }
    }
    val onSeekToPosition: (Long) -> Unit = remember(onSeek, durationMs) {
        { targetMs: Long ->
            val clamped = if (durationMs > 0L) {
                targetMs.coerceIn(0L, durationMs)
            } else {
                targetMs.coerceAtLeast(0L)
            }
            if (durationMs > 0L) {
                pendingSeekState.value = (clamped.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            }
            onSeek(clamped)
        }
    }
    LaunchedEffect(pendingFraction, positionMs, durationMs) {
        val pending = pendingFraction ?: return@LaunchedEffect
        val targetMs = (pending * durationMs).toLong()
        if (abs(positionMs - targetMs) <= SEEK_CONVERGE_TOLERANCE_MS) {
            pendingSeekState.value = null
        }
    }
    LaunchedEffect(pendingFraction) {
        if (pendingFraction == null) return@LaunchedEffect
        delay(SEEK_HOLD_TIMEOUT_MS)
        pendingSeekState.value = null
    }
    val animateFraction = heldFraction == null
    val onCollapseLyrics: () -> Unit = remember(setLyricsExpanded) { { setLyricsExpanded(false) } }
    val onExpandLyrics: () -> Unit = remember(setLyricsExpanded) { { setLyricsExpanded(true) } }
    val onOpenQueue: () -> Unit = remember { { showQueue = true } }
    val onOpenSleepTimer: () -> Unit = remember { { showSleepTimer = true } }
    val onDismissQueue: () -> Unit = remember { { showQueue = false } }
    val onDismissSleepTimer: () -> Unit = remember { { showSleepTimer = false } }
    val collapseDrag = rememberCollapseDragState(
        enabled = track != null && !isLyricsExpanded,
        isPresented = isPresented,
        scrollState = scrollState,
        onCollapse = onCollapse
    )
    LaunchedEffect(isLyricsExpanded) {
        if (isLyricsExpanded) collapseDrag.offset.snapTo(0f)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(collapseDrag.hostModifier)
            .then(collapseDrag.modifier)
    ) {
        AnimatedContent(
            targetState = track != null && isLyricsExpanded,
            transitionSpec = {
                fadeIn(tween(220)) togetherWith fadeOut(tween(160))
            },
            label = "nowPlayingMode",
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = if (track != null && !isLyricsExpanded) {
                        collapseDrag.offset.value
                    } else {
                        0f
                    }
                }
                .drawBehind {
                    val currentSurface = animatedSurfaceState.value
                    drawRect(color = currentSurface)
                    drawRect(
                        brush = brushCache.getOrCreate(
                            top = animatedTopTintState.value,
                            surface = currentSurface,
                            lowest = animatedLowestState.value,
                            heightPx = size.height
                        )
                    )
                }
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) { showLyrics ->
            if (showLyrics && track != null) {
                ExpandedLyricsContent(
                    track = track,
                    lyrics = lyrics,
                    durationMs = durationMs,
                    shownPositionMs = shownPositionMs,
                    shownFraction = shownFraction,
                    isPlaying = state.isPlaying,
                    playOrderMode = state.playOrderMode,
                    animateFraction = animateFraction,
                    onCollapseLyrics = onCollapseLyrics,
                    onTogglePlayPause = onTogglePlayPause,
                    onSeekToPosition = onSeekToPosition,
                    onDragUpdate = onDragUpdate,
                    onSeekToFraction = onSeekToFraction,
                    onSkipNext = onSkipNext,
                    onSkipPrevious = onSkipPrevious,
                    onCyclePlayOrderMode = onCyclePlayOrderMode,
                    onOpenQueue = onOpenQueue,
                    onOpenLyricsManager = onOpenLyricsManager
                )
            } else {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    // The width decision comes from the window size class the rest of the app
                    // already uses; the compact-landscape check stays on the content box because
                    // no window-size-class breakpoint matches it (see
                    // COMPACT_LANDSCAPE_MAX_HEIGHT).
                    val isWideLayout = windowSizeClass.isWidthAtLeastBreakpoint(
                        WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND
                    ) && track != null
                    val isCompactLandscape =
                        isWideLayout && maxHeight < COMPACT_LANDSCAPE_MAX_HEIGHT
                    if (isWideLayout) {
                        LaunchedEffect(Unit) {
                            scrollState.scrollTo(0)
                        }
                        ExpandedNowPlayingLayout(
                            track = track,
                            lyrics = lyrics,
                            durationMs = durationMs,
                            shownPositionMs = shownPositionMs,
                            shownFraction = shownFraction,
                            animateFraction = animateFraction,
                            isPlaying = state.isPlaying,
                            playOrderMode = state.playOrderMode,
                            repeatMode = state.repeatMode,
                            queueSize = state.queue.size,
                            sleepTimer = state.sleepTimer,
                            compact = isCompactLandscape,
                            collapseDrag = collapseDrag,
                            isPresented = isPresented,
                            onCollapse = onCollapse,
                            onExpandLyrics = onExpandLyrics,
                            onOpenTrackDetail = onOpenTrackDetail,
                            onViewArtist = onViewArtist,
                            onViewAlbum = onViewAlbum,
                            onOpenLyricsManager = onOpenLyricsManager,
                            onTogglePlayPause = onTogglePlayPause,
                            onDragUpdate = onDragUpdate,
                            onSeekToFraction = onSeekToFraction,
                            onSkipNext = onSkipNext,
                            onSkipPrevious = onSkipPrevious,
                            onCyclePlayOrderMode = onCyclePlayOrderMode,
                            onCycleRepeatMode = onCycleRepeatMode,
                            onOpenQueue = onOpenQueue,
                            onOpenSleepTimer = onOpenSleepTimer
                        )
                    } else {
                        val fixedChromeHeight = portraitFixedChromeHeight()
                        val useScrollableFallback = track == null ||
                            maxHeight - fixedChromeHeight < PORTRAIT_ARTWORK_MIN_SIZE
                        LaunchedEffect(useScrollableFallback) {
                            if (!useScrollableFallback) scrollState.scrollTo(0)
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (useScrollableFallback) {
                                        Modifier.verticalScroll(scrollState)
                                    } else {
                                        Modifier
                                    }
                                )
                                .padding(horizontal = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            NowPlayingTopBar(
                                track = track,
                                modifier = collapseDrag.topBarModifier,
                                isPresented = isPresented,
                                onCollapse = onCollapse,
                                onExpandLyrics = onExpandLyrics,
                                onOpenTrackDetail = onOpenTrackDetail,
                                onViewArtist = onViewArtist,
                                onViewAlbum = onViewAlbum,
                                onOpenLyricsManager = onOpenLyricsManager
                            )

                            if (track == null) {
                                Spacer(modifier = Modifier.height(48.dp))
                                Text(
                                    text = stringResource(R.string.now_playing_empty),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = scheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(48.dp))
                                return@Column
                            }

                            Spacer(modifier = Modifier.height(4.dp))
                            if (useScrollableFallback) {
                                BoxWithConstraints(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val artworkSize = minOf(
                                        maxWidth,
                                        PORTRAIT_ARTWORK_MIN_SIZE
                                    )
                                    CurettoArtwork(
                                        contentUri = track.contentUri,
                                        albumKey = track.albumKey,
                                        contentDescription = null,
                                        modifier = Modifier
                                            .size(artworkSize)
                                            .then(collapseDrag.artworkModifier),
                                        shape = RoundedCornerShape(28.dp),
                                        trackScoped = true
                                    )
                                }
                            } else {
                                BoxWithConstraints(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val artworkSize = minOf(
                                        maxWidth,
                                        maxHeight,
                                        PORTRAIT_ARTWORK_MAX_SIZE
                                    ).coerceAtLeast(0.dp)
                                    CurettoArtwork(
                                        contentUri = track.contentUri,
                                        albumKey = track.albumKey,
                                        contentDescription = null,
                                        modifier = Modifier
                                            .size(artworkSize)
                                            .then(collapseDrag.artworkModifier),
                                        shape = RoundedCornerShape(28.dp),
                                        trackScoped = true
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            TrackMetadataAndControls(
                                track = track,
                                lyrics = lyrics,
                                durationMs = durationMs,
                                shownPositionMs = shownPositionMs,
                                shownFraction = shownFraction,
                                animateFraction = animateFraction,
                                isPlaying = state.isPlaying,
                                playOrderMode = state.playOrderMode,
                                repeatMode = state.repeatMode,
                                queueSize = state.queue.size,
                                sleepTimer = state.sleepTimer,
                                onOpenTrackDetail = onOpenTrackDetail,
                                onViewArtist = onViewArtist,
                                onExpandLyrics = onExpandLyrics,
                                onDragUpdate = onDragUpdate,
                                onSeekToFraction = onSeekToFraction,
                                onTogglePlayPause = onTogglePlayPause,
                                onSkipNext = onSkipNext,
                                onSkipPrevious = onSkipPrevious,
                                onCyclePlayOrderMode = onCyclePlayOrderMode,
                                onCycleRepeatMode = onCycleRepeatMode,
                                onOpenQueue = onOpenQueue,
                                onOpenSleepTimer = onOpenSleepTimer
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                        }
                    }
                }
            }
        }
    }

    if (showQueue) {
        QueueBottomSheet(
            queue = state.queue,
            queueEntryIds = state.queueEntryIds,
            currentIndex = state.currentIndex,
            playOrderMode = state.playOrderMode,
            onDismiss = onDismissQueue,
            onSelect = onSkipToQueueIndex,
            onRemove = onRemoveFromQueue,
            onCyclePlayOrderMode = onCyclePlayOrderMode,
            onClear = {
                onClearQueue()
                onCollapse()
            }
        )
    }
    if (showSleepTimer) {
        SleepTimerDialog(
            sleepTimer = state.sleepTimer,
            onDismiss = onDismissSleepTimer,
            onSetMinutes = { minutes ->
                showSleepTimer = false
                onSetSleepMinutes(minutes)
            },
            onStopAfterCurrentTrack = {
                showSleepTimer = false
                onSleepAfterCurrentTrack()
            },
            onCancel = {
                showSleepTimer = false
                onCancelSleepTimer()
            }
        )
    }
}

private class GradientBrushCache {
    private var lastTop: Color = Color.Unspecified
    private var lastSurface: Color = Color.Unspecified
    private var lastLowest: Color = Color.Unspecified
    private var lastHeightPx: Float = -1f
    private var cachedBrush: Brush? = null

    fun getOrCreate(top: Color, surface: Color, lowest: Color, heightPx: Float): Brush {
        val existing = cachedBrush
        if (existing != null &&
            top == lastTop &&
            surface == lastSurface &&
            lowest == lastLowest &&
            heightPx == lastHeightPx
        ) {
            return existing
        }
        val created = Brush.verticalGradient(
            colors = listOf(top, surface, lowest),
            endY = heightPx.coerceAtLeast(1f)
        )
        lastTop = top
        lastSurface = surface
        lastLowest = lowest
        lastHeightPx = heightPx
        cachedBrush = created
        return created
    }
}
