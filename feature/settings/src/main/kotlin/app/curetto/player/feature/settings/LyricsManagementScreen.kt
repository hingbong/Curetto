package app.curetto.player.feature.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.CurettoSnackbarHost
import app.curetto.player.core.designsystem.component.lyrics.LyricsBadge
import app.curetto.player.core.designsystem.component.lyrics.LyricsImportConfirmDialog
import app.curetto.player.core.designsystem.component.lyrics.LyricsImportDialogState
import app.curetto.player.core.designsystem.component.lyrics.TrackLyricsManagerSheet
import app.curetto.player.core.designsystem.format.formatArtistsLocalized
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
import app.curetto.player.core.designsystem.text.asString
import app.curetto.player.core.designsystem.text.resolve
import app.curetto.player.core.designsystem.theme.LocalMiniPlayerPadding
import app.curetto.player.core.model.LyricsLibraryFilter
import app.curetto.player.core.model.LyricsSelectionMode
import app.curetto.player.core.model.LyricsTrackOverview
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val LYRICS_IMPORT_MIME_TYPES = arrayOf(
    "text/*",
    "application/xml",
    "application/ttml+xml",
    "application/octet-stream",
    "*/*"
)

/** Full-library lyrics management screen with filter chips, search and per-track manager sheet. */
@Composable
fun LyricsManagementScreen(modifier: Modifier = Modifier, onBack: () -> Unit = {}) {
    val viewModel: LyricsManagementViewModel = hiltViewModel()
    val selectedFilter by viewModel.selectedFilter.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val filterCounts by viewModel.filterCounts.collectAsStateWithLifecycle()
    val filteredTracks by viewModel.filteredTracks.collectAsStateWithLifecycle()
    val selectedTrackDetail by viewModel.selectedTrackDetail.collectAsStateWithLifecycle()
    val pendingImportPreview by viewModel.pendingImportPreview.collectAsStateWithLifecycle()
    val lyricsDialogState by viewModel.lyricsDialogState.collectAsStateWithLifecycle()
    val optimisticLyricsOffset by viewModel.optimisticLyricsOffset.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingExportDraftName by rememberSaveable { mutableStateOf<String?>(null) }
    var exportPreparing by remember { mutableStateOf(false) }
    val searchState = rememberTextFieldState(searchQuery)
    val hasQuery = searchState.text.isNotEmpty()

    LaunchedEffect(viewModel, searchState) {
        snapshotFlow { searchState.text.toString() }.collect { viewModel.onSearchQueryChange(it) }
    }

    LaunchedEffect(viewModel, snackbarHostState, context) {
        viewModel.statusMessage.collect { message ->
            snackbarHostState.showSnackbar(message.resolve(context))
        }
    }

    val importPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importLyricsFromUri(uri.toString())
        }
    }

    val directoryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            handleGrantedLyricsDirectory(context, uri, viewModel)
        }
    }

    val exportPicker = rememberLauncherForActivityResult(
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
                viewModel.reportError(
                    UiText.StringResource(DesignR.string.lyrics_export_interrupted)
                )
            }
        }
    }

    val launchImportPicker: () -> Unit = {
        launchLyricsPickerSafely(viewModel) { importPicker.launch(LYRICS_IMPORT_MIME_TYPES) }
    }
    val launchDirectoryPicker: (String?) -> Unit = { relativePath ->
        launchLyricsPickerSafely(viewModel) {
            directoryPicker.launch(buildInitialDocumentTreeUri(relativePath))
        }
    }
    val launchExportPicker: (String, String) -> Unit = { suggestedFileName, content ->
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
                    exportPicker.launch(suggestedFileName)
                    launched = true
                } catch (_: ActivityNotFoundException) {
                    viewModel.reportError(UiText.StringResource(R.string.saf_picker_unavailable))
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

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.lyrics_management_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(DesignR.drawable.ic_arrow_back),
                            contentDescription = stringResource(DesignR.string.action_back)
                        )
                    }
                }
            )
        },
        snackbarHost = { CurettoSnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        val layoutDirection = LocalLayoutDirection.current
        val bottomPadding = innerPadding.calculateBottomPadding() + LocalMiniPlayerPadding.current
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = innerPadding.calculateStartPadding(layoutDirection),
                    top = innerPadding.calculateTopPadding(),
                    end = innerPadding.calculateEndPadding(layoutDirection)
                )
                .windowInsetsPadding(
                    WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)
                )
        ) {
            OutlinedTextField(
                state = searchState,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                lineLimits = TextFieldLineLimits.SingleLine,
                placeholder = {
                    Text(text = stringResource(R.string.lyrics_management_search_placeholder))
                },
                leadingIcon = {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_search),
                        contentDescription = null
                    )
                },
                trailingIcon = if (hasQuery) {
                    {
                        IconButton(
                            onClick = {
                                searchState.clearText()
                                viewModel.onSearchQueryChange("")
                            }
                        ) {
                            Icon(
                                painter = painterResource(DesignR.drawable.ic_close),
                                contentDescription = stringResource(
                                    R.string.lyrics_management_clear_search
                                )
                            )
                        }
                    }
                } else {
                    null
                }
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LyricsLibraryFilter.entries.forEach { filter ->
                    val count = filterCounts[filter] ?: 0
                    val label = stringResource(
                        R.string.lyrics_management_filter_with_count,
                        lyricsFilterLabel(filter),
                        count
                    )
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = { viewModel.onFilterSelected(filter) },
                        label = { Text(text = label) }
                    )
                }
            }
            if (filteredTracks.isEmpty()) {
                val isFiltered = searchQuery.isNotBlank() ||
                    selectedFilter != LyricsLibraryFilter.ALL
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(
                            start = 24.dp,
                            top = 24.dp,
                            end = 24.dp,
                            bottom = bottomPadding + 24.dp
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            painter = painterResource(DesignR.drawable.ic_lyrics),
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = stringResource(
                                if (isFiltered) {
                                    R.string.lyrics_management_empty_filtered_title
                                } else {
                                    R.string.lyrics_management_empty_title
                                }
                            ),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(
                                if (isFiltered) {
                                    R.string.lyrics_management_empty_filtered_body
                                } else {
                                    R.string.lyrics_management_empty_body
                                }
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        top = 8.dp,
                        end = 16.dp,
                        bottom = bottomPadding + 16.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        Text(
                            text = if (searchQuery.isBlank() &&
                                selectedFilter == LyricsLibraryFilter.ALL
                            ) {
                                pluralStringResource(
                                    R.plurals.lyrics_management_summary_all,
                                    filteredTracks.size,
                                    filteredTracks.size
                                )
                            } else {
                                pluralStringResource(
                                    R.plurals.lyrics_management_summary_matched,
                                    filteredTracks.size,
                                    filteredTracks.size
                                )
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    items(
                        items = filteredTracks,
                        key = { item -> item.track.fileId }
                    ) { item ->
                        LyricsOverviewRow(
                            item = item,
                            onClick = { viewModel.openTrack(item.track.fileId) }
                        )
                    }
                }
            }
        }
    }

    val activeDetail = selectedTrackDetail
    if (activeDetail != null) {
        val displayedOffsetMs = optimisticLyricsOffset
            ?.takeIf { it.first == activeDetail.track.fileId }
            ?.second
            ?: activeDetail.preference.offsetMs
        LaunchedEffect(activeDetail.track.fileId, activeDetail.preference.offsetMs) {
            viewModel.onLyricsOffsetSynced(
                fileId = activeDetail.track.fileId,
                offsetMs = activeDetail.preference.offsetMs
            )
        }
        key(activeDetail.track.fileId) {
            TrackLyricsManagerSheet(
                detail = activeDetail,
                dialogState = lyricsDialogState,
                onDialogStateChange = viewModel::updateLyricsDialogState,
                onDismiss = viewModel::dismissTrack,
                onSelectMode = viewModel::selectLyricsMode,
                onAdjustOffset = viewModel::adjustLyricsOffset,
                onResetOffset = viewModel::resetLyricsOffset,
                onWriteOffsetToLrc = viewModel::submitWriteOffsetToExternalLrc,
                onReadExternalText = viewModel::readExternalLyricsText,
                onInspectRawLyrics = viewModel::inspectRawLyricsText,
                onSaveLyrics = viewModel::submitSaveExternalLyrics,
                onDeleteExternalLyrics = viewModel::submitDeleteExternalLyrics,
                onPickImportFile = launchImportPicker,
                onRequestDirectoryWriteAccess = launchDirectoryPicker,
                onExportLyrics = launchExportPicker,
                onShowMessage = { message ->
                    viewModel.emitStatusMessage(UiText.DynamicString(message))
                },
                displayedOffsetMs = displayedOffsetMs,
                isExportPreparing = exportPreparing
            )
        }
    }

    val importPreview = pendingImportPreview
    if (importPreview != null && activeDetail != null) {
        val existingNames = remember(activeDetail.externalFiles) {
            activeDetail.externalFiles.mapTo(HashSet()) { it.displayName }
        }
        val targetDirectory = activeDetail.matchingWhitelistPath ?: activeDetail.track.relativePath
        LyricsImportConfirmDialog(
            preview = importPreview,
            state = lyricsDialogState.importDialog
                ?: LyricsImportDialogState(selectedFormat = importPreview.suggestedFormat),
            onStateChange = viewModel::updateImportDialogState,
            audioFileName = activeDetail.track.fileName,
            existingExternalNames = existingNames,
            writeAccess = activeDetail.writeAccess,
            isExportPreparing = exportPreparing,
            onConfirmSave = viewModel::submitImportLyricsSave,
            onExport = launchExportPicker,
            onRequestDirectoryWriteAccess = { launchDirectoryPicker(targetDirectory) },
            onDismiss = viewModel::dismissImportPreview
        )
    }

    errorMessage?.let { message ->
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            title = { Text(text = stringResource(R.string.notice_title)) },
            text = { Text(text = message.asString()) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissError) {
                    Text(text = stringResource(DesignR.string.action_ok))
                }
            }
        )
    }
}

@Composable
private fun LyricsOverviewRow(item: LyricsTrackOverview, onClick: () -> Unit) {
    val track = item.track
    val formats = remember(item.externalFiles) {
        item.externalFiles.map { it.format }.distinct()
    }
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CurettoArtwork(
                contentUri = if (track.hasArtwork) track.contentUri else null,
                albumKey = track.albumKey,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                shape = RoundedCornerShape(12.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = formatArtistsLocalized(track),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    formats.forEach { format ->
                        LyricsBadge(text = format.extension.uppercase(Locale.ROOT))
                    }
                    if (item.hasEmbeddedLyrics) {
                        LyricsBadge(
                            text = stringResource(R.string.lyrics_management_badge_embedded)
                        )
                    }
                    if (!item.hasAnyLyrics) {
                        LyricsBadge(
                            text = stringResource(R.string.lyrics_management_badge_missing),
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )
                    } else if (!item.hasTimedLyrics) {
                        LyricsBadge(
                            text = stringResource(R.string.lyrics_management_badge_static),
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (item.selectionMode != LyricsSelectionMode.AUTO) {
                        LyricsBadge(
                            text = stringResource(R.string.lyrics_management_badge_manual),
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    if (item.offsetMs != 0L) {
                        LyricsBadge(
                            text = formatOffsetBadge(item.offsetMs),
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun lyricsFilterLabel(filter: LyricsLibraryFilter): String = when (filter) {
    LyricsLibraryFilter.ALL -> stringResource(R.string.lyrics_management_filter_all)
    LyricsLibraryFilter.MISSING -> stringResource(R.string.lyrics_management_filter_missing)
    LyricsLibraryFilter.MULTIPLE_SOURCES ->
        stringResource(R.string.lyrics_management_filter_multiple)
    LyricsLibraryFilter.EXTERNAL_ONLY ->
        stringResource(R.string.lyrics_management_filter_external_only)
    LyricsLibraryFilter.EMBEDDED_ONLY ->
        stringResource(R.string.lyrics_management_filter_embedded_only)
    LyricsLibraryFilter.STATIC_ONLY ->
        stringResource(R.string.lyrics_management_filter_static_only)
    LyricsLibraryFilter.MANUAL_SELECTION ->
        stringResource(R.string.lyrics_management_filter_manual)
}

private fun formatOffsetBadge(offsetMs: Long): String {
    val absMs = abs(offsetMs)
    val seconds = absMs / 1000.0
    val formatted = when {
        absMs % 100L == 0L -> String.format(Locale.ROOT, "%.1fs", seconds)
        absMs % 10L == 0L -> String.format(Locale.ROOT, "%.2fs", seconds)
        else -> String.format(Locale.ROOT, "%.3fs", seconds)
    }
    return if (offsetMs > 0L) "+$formatted" else "-$formatted"
}

private fun launchLyricsPickerSafely(
    viewModel: LyricsManagementViewModel,
    onUnavailable: () -> Unit = {},
    launch: () -> Unit
) {
    try {
        launch()
    } catch (_: ActivityNotFoundException) {
        onUnavailable()
        viewModel.reportError(UiText.StringResource(R.string.saf_picker_unavailable))
    }
}

private fun handleGrantedLyricsDirectory(
    context: Context,
    uri: Uri,
    viewModel: LyricsManagementViewModel
) {
    when (val result = handlePickedSafDirectory(context, uri)) {
        SafDirectoryPickResult.UnrecognizedDirectory -> {
            viewModel.reportError(UiText.StringResource(R.string.unrecognized_directory))
        }
        SafDirectoryPickResult.PermissionDenied -> {
            viewModel.reportError(UiText.StringResource(R.string.whitelist_permission_failed))
        }
        is SafDirectoryPickResult.Granted -> {
            val appContext = context.applicationContext
            viewModel.onSafDirectoryGranted(
                relativePath = result.relativePath,
                treeUri = result.treeUri,
                writeGranted = result.writeGranted,
                onReleaseUris = { uris -> releasePersistableReadWriteGrants(appContext, uris) }
            )
        }
    }
}
