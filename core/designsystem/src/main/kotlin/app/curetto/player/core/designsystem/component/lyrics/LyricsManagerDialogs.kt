package app.curetto.player.core.designsystem.component.lyrics

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R
import app.curetto.player.core.designsystem.component.fixedLineHeightSlot
import app.curetto.player.core.designsystem.text.asString
import app.curetto.player.core.model.ImportedLyricsPreview
import app.curetto.player.core.model.LyricsDirectoryWriteAccess
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.siblingLyricsFileName
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val DIALOG_FORMAT_OPTIONS = listOf(
    LyricsFileFormat.LRC,
    LyricsFileFormat.TTML,
    LyricsFileFormat.TXT
)

@Composable
fun LyricsBadge(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = containerColor,
        contentColor = contentColor
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(horizontal = 6.dp, vertical = 2.dp)
                .fixedLineHeightSlot(MaterialTheme.typography.labelSmall)
        )
    }
}

@Composable
fun LyricsEditorDialog(
    audioFileName: String,
    text: String,
    onTextChange: (String) -> Unit,
    selectedFormat: LyricsFileFormat,
    onFormatChange: (LyricsFileFormat) -> Unit,
    existingExternalNames: Set<String>,
    writeAccess: LyricsDirectoryWriteAccess,
    isSaving: Boolean,
    isExportPreparing: Boolean = false,
    onInspectRawLyrics: (rawText: String, originalFileName: String) -> ImportedLyricsPreview,
    onSave: (content: String, format: LyricsFileFormat) -> Unit,
    onExport: (fileName: String, content: String) -> Unit,
    onRequestDirectoryWriteAccess: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val existingNamesLower = remember(existingExternalNames) {
        existingExternalNames.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
    }
    val targetFileName = remember(audioFileName, selectedFormat) {
        siblingLyricsFileName(audioFileName, selectedFormat)
    }
    val willOverwrite = targetFileName.lowercase(Locale.ROOT) in existingNamesLower
    val currentInspect by rememberUpdatedState(onInspectRawLyrics)
    var preview by remember { mutableStateOf<ImportedLyricsPreview?>(null) }
    LaunchedEffect(text, targetFileName) {
        if (text.isBlank()) {
            preview = null
        } else {
            if (preview != null) {
                delay(120L)
            }
            val inspect = currentInspect
            preview = withContext(Dispatchers.Default) {
                inspect(text, targetFileName)
            }
        }
    }
    val isWritable = writeAccess == LyricsDirectoryWriteAccess.WRITABLE

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = { Text(stringResource(R.string.lyrics_editor_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LyricsFormatChips(
                    selectedFormat = selectedFormat,
                    enabled = !isSaving,
                    onSelect = onFormatChange
                )
                Text(
                    text = stringResource(R.string.lyrics_editor_target_file, targetFileName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (willOverwrite) {
                    Text(
                        text = stringResource(R.string.lyrics_editor_overwrite_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                val currentPreview = preview
                if (currentPreview != null) {
                    LyricsParsedSummaryBadges(
                        lineCount = currentPreview.lineCount,
                        isTimed = currentPreview.isTimed,
                        hasTranslation = currentPreview.hasTranslation,
                        hasTransliteration = currentPreview.hasTransliteration
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        enabled = !isSaving,
                        onClick = {
                            val pasted = readClipboardText(context)
                            if (!pasted.isNullOrEmpty()) {
                                onTextChange(pasted)
                            }
                        }
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_content_paste),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.lyrics_editor_paste))
                    }
                    TextButton(
                        enabled = !isSaving && text.isNotEmpty(),
                        onClick = { onTextChange("") }
                    ) {
                        Text(stringResource(R.string.lyrics_editor_clear))
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = onTextChange,
                    enabled = !isSaving,
                    label = { Text(stringResource(R.string.lyrics_editor_text_label)) },
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace
                    ),
                    minLines = 6,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!isWritable) {
                    OutlinedButton(
                        onClick = { onExport(targetFileName, text) },
                        enabled = text.isNotBlank() && !isSaving && !isExportPreparing,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.lyrics_manager_save_elsewhere))
                    }
                }
            }
        },
        confirmButton = {
            if (isWritable) {
                TextButton(
                    onClick = { onSave(text, selectedFormat) },
                    enabled = text.isNotBlank() && !isSaving
                ) {
                    Text(stringResource(R.string.action_save))
                }
            } else {
                TextButton(
                    onClick = onRequestDirectoryWriteAccess,
                    enabled = !isSaving
                ) {
                    Text(stringResource(R.string.lyrics_manager_grant_write_access))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSaving
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
fun LyricsImportConfirmDialog(
    preview: ImportedLyricsPreview,
    state: LyricsImportDialogState,
    onStateChange: ((LyricsImportDialogState) -> LyricsImportDialogState) -> Unit,
    audioFileName: String,
    existingExternalNames: Set<String>,
    writeAccess: LyricsDirectoryWriteAccess,
    isExportPreparing: Boolean = false,
    onConfirmSave: (overwrite: Boolean) -> Unit,
    onExport: (fileName: String, content: String) -> Unit,
    onRequestDirectoryWriteAccess: () -> Unit,
    onDismiss: () -> Unit
) {
    val selectedFormat = state.selectedFormat
    val isSaving = state.isSaving

    val existingNamesLower = remember(existingExternalNames) {
        existingExternalNames.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
    }
    val targetFileName = remember(audioFileName, selectedFormat) {
        siblingLyricsFileName(audioFileName, selectedFormat)
    }
    val willOverwrite = targetFileName.lowercase(Locale.ROOT) in existingNamesLower
    val isWritable = writeAccess == LyricsDirectoryWriteAccess.WRITABLE

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = { Text(stringResource(R.string.lyrics_import_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(
                        R.string.lyrics_import_original_file,
                        preview.originalFileName
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                LyricsParsedSummaryBadges(
                    lineCount = preview.lineCount,
                    isTimed = preview.isTimed,
                    hasTranslation = preview.hasTranslation,
                    hasTransliteration = preview.hasTransliteration
                )
                LyricsFormatChips(
                    selectedFormat = selectedFormat,
                    enabled = !isSaving,
                    onSelect = { format -> onStateChange { it.copy(selectedFormat = format) } }
                )
                Text(
                    text = stringResource(R.string.lyrics_editor_target_file, targetFileName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (willOverwrite) {
                    Text(
                        text = stringResource(R.string.lyrics_editor_overwrite_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                state.errorMessage?.let { error ->
                    Text(
                        text = error.asString(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                ) {
                    Text(
                        text = preview.rawText.ifBlank {
                            stringResource(R.string.lyrics_preview_empty)
                        },
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp)
                    )
                }
                if (!isWritable) {
                    OutlinedButton(
                        onClick = { onExport(targetFileName, preview.rawText) },
                        enabled = preview.rawText.isNotBlank() && !isSaving && !isExportPreparing,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.lyrics_manager_save_elsewhere))
                    }
                }
            }
        },
        confirmButton = {
            if (isWritable) {
                TextButton(
                    onClick = { onConfirmSave(false) },
                    enabled = preview.rawText.isNotBlank() && !isSaving
                ) {
                    Text(stringResource(R.string.action_save))
                }
            } else {
                TextButton(
                    onClick = onRequestDirectoryWriteAccess,
                    enabled = !isSaving
                ) {
                    Text(stringResource(R.string.lyrics_manager_grant_write_access))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSaving
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )

    val conflictFile = state.pendingConflictFile
    if (conflictFile != null) {
        LyricsConflictDialog(
            existingFileName = conflictFile,
            onConfirm = { onConfirmSave(true) },
            onDismiss = { onStateChange { it.copy(pendingConflictFile = null) } }
        )
    }

    val permissionPath = state.pendingPermissionPath
    if (permissionPath != null) {
        LyricsWritePermissionDialog(
            relativePath = permissionPath,
            action = LyricsWritePermissionAction.SAVE,
            isExportPreparing = isExportPreparing,
            onGrantAccess = {
                onStateChange { it.copy(pendingPermissionPath = null) }
                onRequestDirectoryWriteAccess()
            },
            onExport = {
                onStateChange { it.copy(pendingPermissionPath = null) }
                onExport(targetFileName, preview.rawText)
            },
            onDismiss = { onStateChange { it.copy(pendingPermissionPath = null) } }
        )
    }
}

@Composable
fun LyricsPreviewDialog(
    title: String,
    text: String,
    readOnlyNote: String? = null,
    onCopy: () -> Unit,
    onExtract: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = title.ifBlank { stringResource(R.string.lyrics_preview_title_fallback) },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!readOnlyNote.isNullOrBlank()) {
                    Text(
                        text = readOnlyNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                ) {
                    Text(
                        text = text.ifBlank { stringResource(R.string.lyrics_preview_empty) },
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onCopy,
                        enabled = text.isNotBlank(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_content_copy),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.lyrics_manager_menu_copy))
                    }
                    if (onExtract != null) {
                        OutlinedButton(
                            onClick = onExtract,
                            enabled = text.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.lyrics_manager_menu_extract))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

@Composable
internal fun LyricsConflictDialog(
    existingFileName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.lyrics_conflict_title)) },
        text = {
            Text(stringResource(R.string.lyrics_conflict_message, existingFileName))
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.lyrics_conflict_replace))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

internal enum class LyricsWritePermissionAction {
    SAVE,
    DELETE,
    WRITE_OFFSET
}

@Composable
internal fun LyricsWritePermissionDialog(
    relativePath: String,
    action: LyricsWritePermissionAction,
    isExportPreparing: Boolean = false,
    onGrantAccess: () -> Unit,
    onExport: () -> Unit,
    onDismiss: () -> Unit
) {
    val allowExport = action == LyricsWritePermissionAction.SAVE
    val titleRes = when (action) {
        LyricsWritePermissionAction.SAVE -> R.string.lyrics_permission_dialog_save_title
        LyricsWritePermissionAction.DELETE -> R.string.lyrics_permission_dialog_delete_title
        LyricsWritePermissionAction.WRITE_OFFSET ->
            R.string.lyrics_permission_dialog_write_offset_title
    }
    val messageRes = when (action) {
        LyricsWritePermissionAction.SAVE -> R.string.lyrics_permission_dialog_save_message
        LyricsWritePermissionAction.DELETE -> R.string.lyrics_permission_dialog_delete_message
        LyricsWritePermissionAction.WRITE_OFFSET ->
            R.string.lyrics_permission_dialog_write_offset_message
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(titleRes)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(messageRes, relativePath))
                if (allowExport) {
                    OutlinedButton(
                        onClick = onExport,
                        enabled = !isExportPreparing,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.lyrics_manager_save_elsewhere))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onGrantAccess) {
                Text(stringResource(R.string.lyrics_manager_grant_write_access))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
internal fun LyricsParsedSummaryBadges(
    lineCount: Int,
    isTimed: Boolean,
    hasTranslation: Boolean,
    hasTransliteration: Boolean,
    modifier: Modifier = Modifier
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        LyricsBadge(
            text = pluralStringResource(R.plurals.lyrics_manager_line_count, lineCount, lineCount),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LyricsBadge(
            text = stringResource(
                if (isTimed) {
                    R.string.lyrics_manager_badge_timed
                } else {
                    R.string.lyrics_manager_badge_static
                }
            ),
            containerColor = if (isTimed) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHighest
            },
            contentColor = if (isTimed) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
        if (hasTranslation) {
            LyricsBadge(text = stringResource(R.string.lyrics_manager_badge_translation))
        }
        if (hasTransliteration) {
            LyricsBadge(text = stringResource(R.string.lyrics_manager_badge_transliteration))
        }
    }
}

@Composable
private fun LyricsFormatChips(
    selectedFormat: LyricsFileFormat,
    enabled: Boolean,
    onSelect: (LyricsFileFormat) -> Unit
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        for (format in DIALOG_FORMAT_OPTIONS) {
            FilterChip(
                selected = selectedFormat == format,
                onClick = { onSelect(format) },
                enabled = enabled,
                label = { Text(format.extension.uppercase(Locale.ROOT)) }
            )
        }
    }
}

internal fun readClipboardText(context: Context): String? {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: return null
    val clip = clipboard.primaryClip ?: return null
    if (clip.itemCount <= 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()
}

internal fun copyTextToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}
