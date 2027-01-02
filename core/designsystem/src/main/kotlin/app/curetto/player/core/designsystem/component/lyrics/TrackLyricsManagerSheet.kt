package app.curetto.player.core.designsystem.component.lyrics

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R
import app.curetto.player.core.designsystem.format.formatArtistsLocalized
import app.curetto.player.core.model.EmbeddedLyricsCandidate
import app.curetto.player.core.model.ExternalLyricsFile
import app.curetto.player.core.model.ImportedLyricsPreview
import app.curetto.player.core.model.LyricsDeleteResult
import app.curetto.player.core.model.LyricsDirectoryWriteAccess
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.LyricsInfo
import app.curetto.player.core.model.LyricsSaveResult
import app.curetto.player.core.model.LyricsSelectionMode
import app.curetto.player.core.model.LyricsSource
import app.curetto.player.core.model.TrackLyricsDetail
import app.curetto.player.core.model.siblingLyricsFileName
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackLyricsManagerSheet(
    detail: TrackLyricsDetail,
    dialogState: LyricsManagerDialogState,
    onDialogStateChange: ((LyricsManagerDialogState) -> LyricsManagerDialogState) -> Unit,
    onDismiss: () -> Unit,
    onSelectMode: (LyricsSelectionMode, String?) -> Unit,
    onAdjustOffset: (deltaMs: Long) -> Unit,
    onResetOffset: () -> Unit,
    onWriteOffsetToLrc: suspend (displayName: String, offsetMs: Long) -> LyricsSaveResult,
    onReadExternalText: suspend (uri: String) -> Result<String>,
    onInspectRawLyrics: (rawText: String, originalFileName: String) -> ImportedLyricsPreview,
    onSaveLyrics: suspend (
        content: String,
        format: LyricsFileFormat,
        overwrite: Boolean
    ) -> LyricsSaveResult,
    onDeleteExternalLyrics: suspend (displayName: String) -> LyricsDeleteResult,
    onPickImportFile: () -> Unit,
    onRequestDirectoryWriteAccess: (String?) -> Unit,
    onExportLyrics: (suggestedFileName: String, content: String) -> Unit,
    onShowMessage: (String) -> Unit,
    displayedOffsetMs: Long = detail.preference.offsetMs
) {
    val context = LocalContext.current
    val currentResources by rememberUpdatedState(LocalResources.current)
    val scope = rememberCoroutineScope()
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    val track = detail.track
    val targetDirectory = detail.matchingWhitelistPath ?: track.relativePath
    val scopedDialogState = if (dialogState.fileId == track.fileId) {
        dialogState
    } else {
        LyricsManagerDialogState(fileId = track.fileId)
    }
    val existingExternalNames = remember(detail.externalFiles) {
        detail.externalFiles.mapTo(HashSet()) { it.displayName }
    }
    val hasAnyTimedSource = detail.activeInfo.isTimed ||
        detail.externalFiles.any { it.isTimed } ||
        detail.embedded?.isTimed == true
    val showOffsetSection = hasAnyTimedSource || displayedOffsetMs != 0L

    var isBusy by remember { mutableStateOf(false) }

    fun updateDialogState(transform: (LyricsManagerDialogState) -> LyricsManagerDialogState) {
        onDialogStateChange { current ->
            val base = if (current.fileId == track.fileId) {
                current
            } else {
                LyricsManagerDialogState(fileId = track.fileId)
            }
            transform(base).copy(fileId = track.fileId)
        }
    }

    val emptyClipboardMessage = stringResource(R.string.lyrics_manager_clipboard_empty)
    val copiedMessage = stringResource(R.string.lyrics_manager_copied)
    val readFailedMessage = stringResource(R.string.lyrics_manager_read_failed)
    val embeddedReadOnlyNote = stringResource(R.string.lyrics_manager_embedded_readonly_note)
    val embeddedTitle = detail.embedded?.formatLabel?.takeIf { it.isNotBlank() }?.let { label ->
        stringResource(R.string.lyrics_manager_embedded_title, label)
    } ?: stringResource(R.string.lyrics_manager_embedded_title_generic)

    fun saveWithConflictHandling(content: String, format: LyricsFileFormat, overwrite: Boolean) {
        if (isBusy) return
        isBusy = true
        scope.launch {
            val result = try {
                onSaveLyrics(content, format, overwrite)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LyricsSaveResult.Error(e.message.orEmpty())
            } finally {
                isBusy = false
            }
            when (result) {
                is LyricsSaveResult.Saved -> {
                    updateDialogState {
                        it.copy(
                            pendingConflict = null,
                            pendingPermission = null,
                            editor = null
                        )
                    }
                    onShowMessage(
                        currentResources.getString(
                            R.string.lyrics_manager_saved,
                            result.fileName
                        )
                    )
                }
                is LyricsSaveResult.Conflict -> {
                    updateDialogState {
                        it.copy(
                            pendingConflict = LyricsPendingConflict(
                                existingFileName = result.existingFileName,
                                content = content,
                                format = format
                            )
                        )
                    }
                }
                is LyricsSaveResult.WritePermissionRequired -> {
                    updateDialogState {
                        it.copy(
                            pendingPermission = LyricsPendingPermission.Save(
                                relativePath = result.relativePath,
                                suggestedFileName = siblingLyricsFileName(track.fileName, format),
                                content = content
                            )
                        )
                    }
                }
                is LyricsSaveResult.Error -> {
                    onShowMessage(
                        currentResources.getString(
                            R.string.lyrics_manager_save_failed,
                            result.message
                        )
                    )
                }
            }
        }
    }

    fun deleteFile(displayName: String) {
        if (isBusy) return
        isBusy = true
        scope.launch {
            val result = try {
                onDeleteExternalLyrics(displayName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LyricsDeleteResult.Error(e.message.orEmpty())
            } finally {
                isBusy = false
            }
            when (result) {
                LyricsDeleteResult.Deleted -> {
                    onShowMessage(
                        currentResources.getString(R.string.lyrics_manager_deleted, displayName)
                    )
                }
                is LyricsDeleteResult.WritePermissionRequired -> {
                    updateDialogState {
                        it.copy(
                            pendingPermission = LyricsPendingPermission.Delete(result.relativePath)
                        )
                    }
                }
                is LyricsDeleteResult.Error -> {
                    onShowMessage(
                        currentResources.getString(
                            R.string.lyrics_manager_delete_failed,
                            result.message
                        )
                    )
                }
            }
        }
    }

    fun readExternalFile(file: ExternalLyricsFile, onLoaded: (String) -> Unit) {
        if (isBusy) return
        isBusy = true
        scope.launch {
            val result = try {
                onReadExternalText(file.uri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                isBusy = false
            }
            result.onSuccess(onLoaded).onFailure { onShowMessage(readFailedMessage) }
        }
    }

    fun writeOffsetToLrc(displayName: String, offsetMs: Long) {
        if (isBusy) return
        if (detail.writeAccess != LyricsDirectoryWriteAccess.WRITABLE) {
            updateDialogState {
                it.copy(
                    pendingPermission = LyricsPendingPermission.WriteOffset(targetDirectory)
                )
            }
            return
        }
        isBusy = true
        scope.launch {
            val result = try {
                onWriteOffsetToLrc(displayName, offsetMs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LyricsSaveResult.Error(e.message.orEmpty())
            } finally {
                isBusy = false
            }
            when (result) {
                is LyricsSaveResult.Saved -> {
                    updateDialogState { it.copy(pendingPermission = null) }
                    onShowMessage(
                        currentResources.getString(
                            R.string.lyrics_offset_written,
                            result.fileName
                        )
                    )
                }
                is LyricsSaveResult.WritePermissionRequired -> {
                    updateDialogState {
                        it.copy(
                            pendingPermission = LyricsPendingPermission.WriteOffset(
                                result.relativePath
                            )
                        )
                    }
                }
                is LyricsSaveResult.Conflict -> {
                    onShowMessage(
                        currentResources.getString(
                            R.string.lyrics_operation_failed,
                            result.existingFileName
                        )
                    )
                }
                is LyricsSaveResult.Error -> {
                    onShowMessage(
                        currentResources.getString(
                            R.string.lyrics_operation_failed,
                            result.message
                        )
                    )
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "header") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.lyrics_manager_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = formatArtistsLocalized(track),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = joinTrackPath(track.relativePath, track.fileName),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (detail.writeAccess != LyricsDirectoryWriteAccess.WRITABLE) {
                item(key = "write_access_warning") {
                    WriteAccessWarningCard(
                        writeAccess = detail.writeAccess,
                        onRequestAccess = { onRequestDirectoryWriteAccess(targetDirectory) }
                    )
                }
            }

            item(key = "quick_actions") {
                QuickActionsRow(
                    enabled = !isBusy,
                    onPasteAndSave = {
                        val pasted = readClipboardText(context)
                        if (pasted.isNullOrBlank()) {
                            onShowMessage(emptyClipboardMessage)
                        } else {
                            val inspected = onInspectRawLyrics(pasted, track.fileName)
                            val format = if (inspected.suggestedFormat == LyricsFileFormat.TTML) {
                                LyricsFileFormat.TTML
                            } else {
                                LyricsFileFormat.LRC
                            }
                            updateDialogState {
                                it.copy(editor = LyricsEditorDraft(text = pasted, format = format))
                            }
                        }
                    },
                    onImportFile = onPickImportFile,
                    onNew = {
                        updateDialogState {
                            it.copy(
                                editor = LyricsEditorDraft(
                                    text = "",
                                    format = LyricsFileFormat.LRC
                                )
                            )
                        }
                    }
                )
            }

            item(key = "sources_header") {
                HorizontalDivider()
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.lyrics_manager_sources_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            item(key = "source_auto") {
                val autoSummary = stringResource(
                    R.string.lyrics_manager_mode_auto_summary,
                    activeSourceLabel(detail.activeInfo)
                )
                SimpleSourceRow(
                    title = stringResource(R.string.lyrics_manager_mode_auto),
                    subtitle = autoSummary,
                    selected = detail.preference.selectionMode == LyricsSelectionMode.AUTO,
                    onClick = { onSelectMode(LyricsSelectionMode.AUTO, null) }
                )
            }

            items(
                items = detail.externalFiles,
                key = { file -> "external_${file.uri}" }
            ) { file ->
                val isSelected =
                    detail.preference.selectionMode == LyricsSelectionMode.EXTERNAL_FILE &&
                        detail.preference.selectedFileName.equals(
                            file.displayName,
                            ignoreCase = true
                        )
                ExternalLyricsSourceRow(
                    file = file,
                    selected = isSelected,
                    actionsEnabled = !isBusy,
                    onSelect = {
                        onSelectMode(LyricsSelectionMode.EXTERNAL_FILE, file.displayName)
                    },
                    onPreview = {
                        readExternalFile(file) { text ->
                            updateDialogState {
                                it.copy(
                                    preview = LyricsPreviewDraft(
                                        title = file.displayName,
                                        text = text,
                                        readOnlyNote = null,
                                        extractFormat = null
                                    )
                                )
                            }
                        }
                    },
                    onEdit = {
                        readExternalFile(file) { text ->
                            updateDialogState {
                                it.copy(
                                    editor = LyricsEditorDraft(
                                        text = text,
                                        format = file.format
                                    )
                                )
                            }
                        }
                    },
                    onCopy = {
                        readExternalFile(file) { text ->
                            copyTextToClipboard(context, file.displayName, text)
                            onShowMessage(copiedMessage)
                        }
                    },
                    onDelete = {
                        updateDialogState { it.copy(pendingDeleteFile = file.displayName) }
                    }
                )
            }

            val embedded = detail.embedded
            if (embedded != null) {
                item(key = "source_embedded") {
                    EmbeddedLyricsSourceRow(
                        title = embeddedTitle,
                        candidate = embedded,
                        selected = detail.preference.selectionMode == LyricsSelectionMode.EMBEDDED,
                        actionsEnabled = !isBusy,
                        onSelect = { onSelectMode(LyricsSelectionMode.EMBEDDED, null) },
                        onPreview = {
                            updateDialogState {
                                it.copy(
                                    preview = LyricsPreviewDraft(
                                        title = embeddedTitle,
                                        text = embedded.rawText,
                                        readOnlyNote = embeddedReadOnlyNote,
                                        extractFormat = embedded.detectedFormat
                                    )
                                )
                            }
                        },
                        onCopy = {
                            copyTextToClipboard(context, embeddedTitle, embedded.rawText)
                            onShowMessage(copiedMessage)
                        },
                        onExtract = {
                            updateDialogState {
                                it.copy(
                                    editor = LyricsEditorDraft(
                                        text = embedded.rawText,
                                        format = embedded.detectedFormat
                                    )
                                )
                            }
                        }
                    )
                }
            }

            item(key = "source_none") {
                SimpleSourceRow(
                    title = stringResource(R.string.lyrics_manager_mode_none),
                    subtitle = stringResource(R.string.lyrics_manager_mode_none_summary),
                    selected = detail.preference.selectionMode == LyricsSelectionMode.NONE,
                    onClick = { onSelectMode(LyricsSelectionMode.NONE, null) }
                )
            }

            if (showOffsetSection) {
                item(key = "timing_offset") {
                    HorizontalDivider()
                    Spacer(modifier = Modifier.height(8.dp))
                    TimingOffsetSection(
                        offsetMs = displayedOffsetMs,
                        activeInfo = detail.activeInfo,
                        enabled = !isBusy,
                        onAdjust = onAdjustOffset,
                        onReset = onResetOffset,
                        onWriteOffsetToLrc = ::writeOffsetToLrc
                    )
                }
            }
        }
    }

    val currentEditor = scopedDialogState.editor
    if (currentEditor != null) {
        LyricsEditorDialog(
            audioFileName = track.fileName,
            text = currentEditor.text,
            onTextChange = { value ->
                updateDialogState { it.copy(editor = it.editor?.copy(text = value)) }
            },
            selectedFormat = currentEditor.format,
            onFormatChange = { format ->
                updateDialogState { it.copy(editor = it.editor?.copy(format = format)) }
            },
            existingExternalNames = existingExternalNames,
            writeAccess = detail.writeAccess,
            isSaving = isBusy,
            onInspectRawLyrics = onInspectRawLyrics,
            onSave = { content, format ->
                saveWithConflictHandling(content, format, overwrite = false)
            },
            onExport = onExportLyrics,
            onRequestDirectoryWriteAccess = { onRequestDirectoryWriteAccess(targetDirectory) },
            onDismiss = { updateDialogState { it.copy(editor = null) } }
        )
    }

    val currentPreview = scopedDialogState.preview
    if (currentPreview != null) {
        LyricsPreviewDialog(
            title = currentPreview.title,
            text = currentPreview.text,
            readOnlyNote = currentPreview.readOnlyNote,
            onCopy = {
                copyTextToClipboard(context, currentPreview.title, currentPreview.text)
                onShowMessage(copiedMessage)
            },
            onExtract = currentPreview.extractFormat?.let { format ->
                {
                    updateDialogState {
                        it.copy(
                            preview = null,
                            editor = LyricsEditorDraft(
                                text = currentPreview.text,
                                format = format
                            )
                        )
                    }
                }
            },
            onDismiss = { updateDialogState { it.copy(preview = null) } }
        )
    }

    val fileToDelete = scopedDialogState.pendingDeleteFile
    if (fileToDelete != null) {
        AlertDialog(
            onDismissRequest = { updateDialogState { it.copy(pendingDeleteFile = null) } },
            title = { Text(stringResource(R.string.lyrics_delete_title)) },
            text = { Text(stringResource(R.string.lyrics_delete_message, fileToDelete)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        updateDialogState { it.copy(pendingDeleteFile = null) }
                        deleteFile(fileToDelete)
                    }
                ) {
                    Text(
                        text = stringResource(R.string.action_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { updateDialogState { it.copy(pendingDeleteFile = null) } }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    val conflict = scopedDialogState.pendingConflict
    if (conflict != null) {
        LyricsConflictDialog(
            existingFileName = conflict.existingFileName,
            onConfirm = {
                updateDialogState { it.copy(pendingConflict = null) }
                saveWithConflictHandling(conflict.content, conflict.format, overwrite = true)
            },
            onDismiss = { updateDialogState { it.copy(pendingConflict = null) } }
        )
    }

    val permission = scopedDialogState.pendingPermission
    if (permission != null) {
        when (permission) {
            is LyricsPendingPermission.Save -> {
                LyricsWritePermissionDialog(
                    relativePath = permission.relativePath,
                    action = LyricsWritePermissionAction.SAVE,
                    onGrantAccess = {
                        updateDialogState { it.copy(pendingPermission = null) }
                        onRequestDirectoryWriteAccess(targetDirectory)
                    },
                    onExport = {
                        updateDialogState { it.copy(pendingPermission = null) }
                        onExportLyrics(permission.suggestedFileName, permission.content)
                    },
                    onDismiss = { updateDialogState { it.copy(pendingPermission = null) } }
                )
            }
            is LyricsPendingPermission.Delete -> {
                LyricsWritePermissionDialog(
                    relativePath = permission.relativePath,
                    action = LyricsWritePermissionAction.DELETE,
                    onGrantAccess = {
                        updateDialogState { it.copy(pendingPermission = null) }
                        onRequestDirectoryWriteAccess(targetDirectory)
                    },
                    onExport = {},
                    onDismiss = { updateDialogState { it.copy(pendingPermission = null) } }
                )
            }
            is LyricsPendingPermission.WriteOffset -> {
                LyricsWritePermissionDialog(
                    relativePath = permission.relativePath,
                    action = LyricsWritePermissionAction.WRITE_OFFSET,
                    onGrantAccess = {
                        updateDialogState { it.copy(pendingPermission = null) }
                        onRequestDirectoryWriteAccess(targetDirectory)
                    },
                    onExport = {},
                    onDismiss = { updateDialogState { it.copy(pendingPermission = null) } }
                )
            }
        }
    }
}

@Composable
private fun WriteAccessWarningCard(
    writeAccess: LyricsDirectoryWriteAccess,
    onRequestAccess: () -> Unit
) {
    val isReadOnly = writeAccess == LyricsDirectoryWriteAccess.READ_ONLY
    val titleRes = if (isReadOnly) {
        R.string.lyrics_manager_write_access_read_only_title
    } else {
        R.string.lyrics_manager_write_access_missing_title
    }
    val bodyRes = if (isReadOnly) {
        R.string.lyrics_manager_write_access_read_only_body
    } else {
        R.string.lyrics_manager_write_access_missing_body
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                text = stringResource(bodyRes),
                style = MaterialTheme.typography.bodySmall
            )
            FilledTonalButton(onClick = onRequestAccess) {
                Text(stringResource(R.string.lyrics_manager_grant_write_access))
            }
        }
    }
}

@Composable
private fun QuickActionsRow(
    enabled: Boolean,
    onPasteAndSave: () -> Unit,
    onImportFile: () -> Unit,
    onNew: () -> Unit
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilledTonalButton(onClick = onPasteAndSave, enabled = enabled) {
            Icon(
                painter = painterResource(R.drawable.ic_content_paste),
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(stringResource(R.string.lyrics_manager_action_paste))
        }
        OutlinedButton(onClick = onImportFile, enabled = enabled) {
            Icon(
                painter = painterResource(R.drawable.ic_file_open),
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(stringResource(R.string.lyrics_manager_action_import))
        }
        OutlinedButton(onClick = onNew, enabled = enabled) {
            Icon(
                painter = painterResource(R.drawable.ic_add),
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(stringResource(R.string.lyrics_manager_action_new))
        }
    }
}

@Composable
private fun SimpleSourceRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    SourceRowContainer(selected = selected, onClick = onClick) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        SelectionIndicator(selected = selected)
    }
}

@Composable
private fun ExternalLyricsSourceRow(
    file: ExternalLyricsFile,
    selected: Boolean,
    actionsEnabled: Boolean,
    onSelect: () -> Unit,
    onPreview: () -> Unit,
    onEdit: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    var menuExpanded by remember { mutableStateOf(false) }

    SourceRowContainer(selected = selected, onClick = onSelect) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = file.displayName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                LyricsBadge(text = file.format.extension.uppercase(Locale.ROOT))
                LyricsBadge(
                    text = stringResource(
                        if (file.isTimed) {
                            R.string.lyrics_manager_badge_timed
                        } else {
                            R.string.lyrics_manager_badge_static
                        }
                    ),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (file.hasTranslation) {
                    LyricsBadge(text = stringResource(R.string.lyrics_manager_badge_translation))
                }
                if (file.hasTransliteration) {
                    LyricsBadge(
                        text = stringResource(R.string.lyrics_manager_badge_transliteration)
                    )
                }
                if (!file.isReadable) {
                    LyricsBadge(
                        text = stringResource(R.string.lyrics_manager_badge_unreadable),
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
                if (file.sizeBytes > 0L) {
                    LyricsBadge(
                        text = Formatter.formatShortFileSize(context, file.sizeBytes),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        SelectionIndicator(selected = selected)
        Box {
            IconButton(
                onClick = { menuExpanded = true },
                enabled = actionsEnabled
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_more_vert),
                    contentDescription = stringResource(R.string.lyrics_manager_more_options)
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false }
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.lyrics_manager_menu_preview)) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_visibility),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onPreview()
                    }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.lyrics_manager_menu_edit)) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_edit),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onEdit()
                    }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.lyrics_manager_menu_copy)) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_content_copy),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onCopy()
                    }
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.lyrics_manager_menu_delete),
                            color = MaterialTheme.colorScheme.error
                        )
                    },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_delete),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    }
                )
            }
        }
    }
}

@Composable
private fun EmbeddedLyricsSourceRow(
    title: String,
    candidate: EmbeddedLyricsCandidate,
    selected: Boolean,
    actionsEnabled: Boolean,
    onSelect: () -> Unit,
    onPreview: () -> Unit,
    onCopy: () -> Unit,
    onExtract: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    SourceRowContainer(selected = selected, onClick = onSelect) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                LyricsBadge(
                    text = stringResource(R.string.lyrics_manager_badge_readonly),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LyricsBadge(
                    text = stringResource(
                        if (candidate.isTimed) {
                            R.string.lyrics_manager_badge_timed
                        } else {
                            R.string.lyrics_manager_badge_static
                        }
                    ),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LyricsBadge(
                    text = pluralStringResource(
                        R.plurals.lyrics_manager_line_count,
                        candidate.lineCount,
                        candidate.lineCount
                    ),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (candidate.hasTranslation) {
                    LyricsBadge(text = stringResource(R.string.lyrics_manager_badge_translation))
                }
                if (candidate.hasTransliteration) {
                    LyricsBadge(
                        text = stringResource(R.string.lyrics_manager_badge_transliteration)
                    )
                }
            }
        }
        SelectionIndicator(selected = selected)
        Box {
            IconButton(
                onClick = { menuExpanded = true },
                enabled = actionsEnabled
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_more_vert),
                    contentDescription = stringResource(R.string.lyrics_manager_more_options)
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false }
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.lyrics_manager_menu_preview)) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_visibility),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onPreview()
                    }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.lyrics_manager_menu_copy)) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_content_copy),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onCopy()
                    }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.lyrics_manager_menu_extract)) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_file_open),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onExtract()
                    }
                )
            }
        }
    }
}

@Composable
private fun SourceRowContainer(
    selected: Boolean,
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = content
        )
    }
}

@Composable
private fun SelectionIndicator(selected: Boolean) {
    if (selected) {
        Icon(
            painter = painterResource(R.drawable.ic_check),
            contentDescription = stringResource(R.string.lyrics_manager_selected),
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun TimingOffsetSection(
    offsetMs: Long,
    activeInfo: LyricsInfo,
    enabled: Boolean,
    onAdjust: (Long) -> Unit,
    onReset: () -> Unit,
    onWriteOffsetToLrc: (displayName: String, offsetMs: Long) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_tune),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = stringResource(R.string.lyrics_manager_offset_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = formatLyricsOffsetLabel(offsetMs),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
        }
        Text(
            text = stringResource(R.string.lyrics_manager_offset_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OffsetStepButton(label = "-500ms", enabled = enabled) { onAdjust(-500L) }
            OffsetStepButton(label = "-100ms", enabled = enabled) { onAdjust(-100L) }
            OffsetStepButton(label = "+100ms", enabled = enabled) { onAdjust(100L) }
            OffsetStepButton(label = "+500ms", enabled = enabled) { onAdjust(500L) }
            TextButton(
                onClick = onReset,
                enabled = enabled && offsetMs != 0L
            ) {
                Text(stringResource(R.string.lyrics_manager_offset_reset))
            }
        }
        val activeFileName = activeInfo.activeFileName
        if (activeInfo.source == LyricsSource.EXTERNAL_LRC &&
            activeFileName != null &&
            offsetMs != 0L
        ) {
            FilledTonalButton(
                onClick = { onWriteOffsetToLrc(activeFileName, offsetMs) },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.lyrics_manager_write_offset_to_lrc, activeFileName))
            }
        }
    }
}

@Composable
private fun OffsetStepButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(text = label, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun activeSourceLabel(info: LyricsInfo): String {
    val fileName = info.activeFileName?.takeIf { it.isNotBlank() }
    val sourceLabel = when (info.source) {
        LyricsSource.EXTERNAL_LRC -> stringResource(R.string.lyrics_manager_source_external_lrc)
        LyricsSource.EXTERNAL_TTML -> stringResource(R.string.lyrics_manager_source_external_ttml)
        LyricsSource.EXTERNAL_TXT -> stringResource(R.string.lyrics_manager_source_external_txt)
        LyricsSource.EMBEDDED -> stringResource(R.string.lyrics_manager_source_embedded)
        LyricsSource.NONE -> stringResource(R.string.lyrics_manager_source_none)
    }
    return if (fileName != null && info.source != LyricsSource.EMBEDDED &&
        info.source != LyricsSource.NONE
    ) {
        "$sourceLabel · $fileName"
    } else {
        sourceLabel
    }
}

@Composable
private fun formatLyricsOffsetLabel(offsetMs: Long): String {
    if (offsetMs == 0L) return stringResource(R.string.lyrics_manager_offset_none)
    val signed = formatSignedSeconds(offsetMs)
    return if (offsetMs > 0L) {
        stringResource(R.string.lyrics_manager_offset_earlier, signed)
    } else {
        stringResource(R.string.lyrics_manager_offset_later, signed)
    }
}

private fun formatSignedSeconds(offsetMs: Long): String {
    val absMs = abs(offsetMs)
    val seconds = absMs / 1000.0
    val formatted = when {
        absMs % 100L == 0L -> String.format(Locale.ROOT, "%.1fs", seconds)
        absMs % 10L == 0L -> String.format(Locale.ROOT, "%.2fs", seconds)
        else -> String.format(Locale.ROOT, "%.3fs", seconds)
    }
    return if (offsetMs > 0L) "+$formatted" else "-$formatted"
}

private fun joinTrackPath(relativePath: String, fileName: String): String {
    val trimmedPath = relativePath.trim().trim('/')
    return if (trimmedPath.isEmpty()) fileName else "$trimmedPath/$fileName"
}
