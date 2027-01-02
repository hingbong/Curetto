package app.curetto.player.core.designsystem.component.lyrics

import androidx.compose.runtime.Immutable
import app.curetto.player.core.designsystem.R
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.model.LyricsDeleteResult
import app.curetto.player.core.model.LyricsDirectoryWriteAccess
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.LyricsSaveResult
import app.curetto.player.core.model.siblingLyricsFileName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

const val MAX_LYRICS_OFFSET_MS = 3_600_000L

@Immutable
data class LyricsEditorDraft(val text: String, val format: LyricsFileFormat)

@Immutable
data class LyricsPreviewDraft(
    val title: String,
    val text: String,
    val readOnlyNote: String?,
    val extractFormat: LyricsFileFormat?
)

@Immutable
data class LyricsPendingConflict(
    val existingFileName: String,
    val content: String,
    val format: LyricsFileFormat
)

@Immutable
sealed interface LyricsPendingPermission {
    val relativePath: String

    @Immutable
    data class Save(
        override val relativePath: String,
        val suggestedFileName: String,
        val content: String
    ) : LyricsPendingPermission

    @Immutable
    data class Delete(override val relativePath: String) : LyricsPendingPermission

    @Immutable
    data class WriteOffset(override val relativePath: String) : LyricsPendingPermission
}

@Immutable
data class LyricsImportDialogState(
    val selectedFormat: LyricsFileFormat,
    val isSaving: Boolean = false,
    val pendingConflictFile: String? = null,
    val pendingPermissionPath: String? = null,
    val errorMessage: UiText? = null
)

@Immutable
data class LyricsManagerDialogState(
    val fileId: Long? = null,
    val isBusy: Boolean = false,
    val editor: LyricsEditorDraft? = null,
    val preview: LyricsPreviewDraft? = null,
    val pendingDeleteFile: String? = null,
    val pendingConflict: LyricsPendingConflict? = null,
    val pendingPermission: LyricsPendingPermission? = null,
    val importDialog: LyricsImportDialogState? = null
)

/**
 * Coordinates lyrics save, delete, offset-write, and import actions in a ViewModel-owned scope so
 * in-flight mutations survive sheet/dialog disposal and update state atomically.
 */
class LyricsManagerActionController(
    private val scope: CoroutineScope,
    private val saveInRepository: suspend (
        fileId: Long,
        content: String,
        format: LyricsFileFormat,
        overwrite: Boolean
    ) -> LyricsSaveResult,
    private val deleteInRepository: suspend (
        fileId: Long,
        displayName: String
    ) -> LyricsDeleteResult,
    private val writeOffsetInRepository: suspend (
        fileId: Long,
        displayName: String,
        offsetMs: Long
    ) -> LyricsSaveResult,
    private val onImportSaved: (fileId: Long, fileName: String) -> Unit,
    private val onMutationCommitted: (fileId: Long) -> Unit = {},
    private val onMessage: (UiText) -> Unit
) {
    private val stateLock = Any()
    private val busyFiles = HashSet<Long>()
    private val importSavingFiles = HashSet<Long>()
    private val _dialogState = MutableStateFlow(LyricsManagerDialogState())

    val dialogState: StateFlow<LyricsManagerDialogState> = _dialogState.asStateFlow()

    private fun isFileBusyLocked(fileId: Long): Boolean =
        fileId in busyFiles || fileId in importSavingFiles

    fun resetForFile(fileId: Long?) {
        synchronized(stateLock) {
            _dialogState.value = LyricsManagerDialogState(
                fileId = fileId,
                isBusy = fileId != null && isFileBusyLocked(fileId)
            )
        }
    }

    fun updateDialogState(transform: (LyricsManagerDialogState) -> LyricsManagerDialogState) {
        synchronized(stateLock) {
            _dialogState.update(transform)
        }
    }

    fun openImportDialog(fileId: Long, suggestedFormat: LyricsFileFormat) {
        synchronized(stateLock) {
            _dialogState.update { current ->
                if (current.fileId != fileId) {
                    current
                } else {
                    current.copy(
                        importDialog = LyricsImportDialogState(
                            selectedFormat = suggestedFormat,
                            isSaving = fileId in importSavingFiles
                        )
                    )
                }
            }
        }
    }

    fun dismissImportDialog() {
        synchronized(stateLock) {
            _dialogState.update { it.copy(importDialog = null) }
        }
    }

    fun updateImportDialogState(
        fileId: Long,
        defaultFormat: LyricsFileFormat,
        transform: (LyricsImportDialogState) -> LyricsImportDialogState
    ) {
        synchronized(stateLock) {
            _dialogState.update { current ->
                if (current.fileId != fileId) {
                    current
                } else {
                    val base = current.importDialog ?: LyricsImportDialogState(
                        selectedFormat = defaultFormat
                    )
                    current.copy(importDialog = transform(base))
                }
            }
        }
    }

    fun saveLyrics(
        fileId: Long,
        audioFileName: String,
        content: String,
        format: LyricsFileFormat,
        overwrite: Boolean
    ) {
        synchronized(stateLock) {
            if (isFileBusyLocked(fileId)) return
            busyFiles.add(fileId)
            _dialogState.update { current ->
                if (current.fileId == fileId) {
                    current.copy(
                        isBusy = true,
                        pendingConflict = null,
                        pendingPermission = null
                    )
                } else {
                    current
                }
            }
        }
        scope.launch {
            var committed = false
            var messageToEmit: UiText? = null
            try {
                val result = try {
                    saveInRepository(fileId, content, format, overwrite)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LyricsSaveResult.Error(e.message.orEmpty())
                }
                when (result) {
                    is LyricsSaveResult.Saved -> {
                        committed = true
                        messageToEmit = UiText.StringResource(
                            R.string.lyrics_manager_saved,
                            result.fileName
                        )
                        synchronized(stateLock) {
                            _dialogState.update { current ->
                                if (current.fileId == fileId) {
                                    current.copy(
                                        pendingConflict = null,
                                        pendingPermission = null,
                                        editor = null
                                    )
                                } else {
                                    current
                                }
                            }
                        }
                    }
                    is LyricsSaveResult.Conflict -> {
                        synchronized(stateLock) {
                            _dialogState.update { current ->
                                if (current.fileId == fileId) {
                                    current.copy(
                                        pendingConflict = LyricsPendingConflict(
                                            existingFileName = result.existingFileName,
                                            content = content,
                                            format = format
                                        )
                                    )
                                } else {
                                    current
                                }
                            }
                        }
                    }
                    is LyricsSaveResult.WritePermissionRequired -> {
                        synchronized(stateLock) {
                            _dialogState.update { current ->
                                if (current.fileId == fileId) {
                                    current.copy(
                                        pendingPermission = LyricsPendingPermission.Save(
                                            relativePath = result.relativePath,
                                            suggestedFileName = siblingLyricsFileName(
                                                audioFileName,
                                                format
                                            ),
                                            content = content
                                        )
                                    )
                                } else {
                                    current
                                }
                            }
                        }
                    }
                    is LyricsSaveResult.Error -> {
                        messageToEmit = UiText.StringResource(
                            R.string.lyrics_manager_save_failed,
                            result.message
                        )
                    }
                }
            } finally {
                synchronized(stateLock) {
                    busyFiles.remove(fileId)
                    val stillBusy = isFileBusyLocked(fileId)
                    _dialogState.update { current ->
                        if (current.fileId == fileId) current.copy(isBusy = stillBusy) else current
                    }
                }
            }
            if (committed) {
                onMutationCommitted(fileId)
            }
            messageToEmit?.let(onMessage)
        }
    }

    fun deleteExternalLyrics(fileId: Long, displayName: String) {
        synchronized(stateLock) {
            if (isFileBusyLocked(fileId)) return
            busyFiles.add(fileId)
            _dialogState.update { current ->
                if (current.fileId == fileId) {
                    current.copy(
                        isBusy = true,
                        pendingDeleteFile = null,
                        pendingPermission = null
                    )
                } else {
                    current
                }
            }
        }
        scope.launch {
            var committed = false
            var messageToEmit: UiText? = null
            try {
                val result = try {
                    deleteInRepository(fileId, displayName)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LyricsDeleteResult.Error(e.message.orEmpty())
                }
                when (result) {
                    LyricsDeleteResult.Deleted -> {
                        committed = true
                        messageToEmit = UiText.StringResource(
                            R.string.lyrics_manager_deleted,
                            displayName
                        )
                    }
                    is LyricsDeleteResult.WritePermissionRequired -> {
                        synchronized(stateLock) {
                            _dialogState.update { current ->
                                if (current.fileId == fileId) {
                                    current.copy(
                                        pendingPermission = LyricsPendingPermission.Delete(
                                            result.relativePath
                                        )
                                    )
                                } else {
                                    current
                                }
                            }
                        }
                    }
                    is LyricsDeleteResult.Error -> {
                        messageToEmit = UiText.StringResource(
                            R.string.lyrics_manager_delete_failed,
                            result.message
                        )
                    }
                }
            } finally {
                synchronized(stateLock) {
                    busyFiles.remove(fileId)
                    val stillBusy = isFileBusyLocked(fileId)
                    _dialogState.update { current ->
                        if (current.fileId == fileId) current.copy(isBusy = stillBusy) else current
                    }
                }
            }
            if (committed) {
                onMutationCommitted(fileId)
            }
            messageToEmit?.let(onMessage)
        }
    }

    fun writeOffsetToExternalLrc(
        fileId: Long,
        displayName: String,
        offsetMs: Long,
        writeAccess: LyricsDirectoryWriteAccess,
        targetDirectory: String
    ) {
        if (writeAccess != LyricsDirectoryWriteAccess.WRITABLE) {
            synchronized(stateLock) {
                _dialogState.update { current ->
                    if (current.fileId == fileId) {
                        current.copy(
                            pendingPermission = LyricsPendingPermission.WriteOffset(targetDirectory)
                        )
                    } else {
                        current
                    }
                }
            }
            return
        }
        synchronized(stateLock) {
            if (isFileBusyLocked(fileId)) return
            busyFiles.add(fileId)
            _dialogState.update { current ->
                if (current.fileId == fileId) {
                    current.copy(
                        isBusy = true,
                        pendingPermission = null
                    )
                } else {
                    current
                }
            }
        }
        scope.launch {
            var committed = false
            var messageToEmit: UiText? = null
            try {
                val result = try {
                    writeOffsetInRepository(fileId, displayName, offsetMs)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LyricsSaveResult.Error(e.message.orEmpty())
                }
                when (result) {
                    is LyricsSaveResult.Saved -> {
                        committed = true
                        messageToEmit = UiText.StringResource(
                            R.string.lyrics_offset_written,
                            result.fileName
                        )
                        synchronized(stateLock) {
                            _dialogState.update { current ->
                                if (current.fileId == fileId) {
                                    current.copy(pendingPermission = null)
                                } else {
                                    current
                                }
                            }
                        }
                    }
                    is LyricsSaveResult.WritePermissionRequired -> {
                        synchronized(stateLock) {
                            _dialogState.update { current ->
                                if (current.fileId == fileId) {
                                    current.copy(
                                        pendingPermission = LyricsPendingPermission.WriteOffset(
                                            result.relativePath
                                        )
                                    )
                                } else {
                                    current
                                }
                            }
                        }
                    }
                    is LyricsSaveResult.Conflict -> {
                        messageToEmit = UiText.StringResource(
                            R.string.lyrics_operation_failed,
                            result.existingFileName
                        )
                    }
                    is LyricsSaveResult.Error -> {
                        messageToEmit = UiText.StringResource(
                            R.string.lyrics_operation_failed,
                            result.message
                        )
                    }
                }
            } finally {
                synchronized(stateLock) {
                    busyFiles.remove(fileId)
                    val stillBusy = isFileBusyLocked(fileId)
                    _dialogState.update { current ->
                        if (current.fileId == fileId) current.copy(isBusy = stillBusy) else current
                    }
                }
            }
            if (committed) {
                onMutationCommitted(fileId)
            }
            messageToEmit?.let(onMessage)
        }
    }

    fun saveImportedLyrics(
        fileId: Long,
        content: String,
        fallbackFormat: LyricsFileFormat,
        overwrite: Boolean
    ) {
        val formatAtStart: LyricsFileFormat
        synchronized(stateLock) {
            if (isFileBusyLocked(fileId)) return
            importSavingFiles.add(fileId)
            val current = _dialogState.value
            formatAtStart = current
                .takeIf { it.fileId == fileId }
                ?.importDialog
                ?.selectedFormat
                ?: fallbackFormat
            if (current.fileId == fileId) {
                val base = current.importDialog ?: LyricsImportDialogState(
                    selectedFormat = formatAtStart
                )
                _dialogState.value = current.copy(
                    isBusy = true,
                    importDialog = base.copy(
                        isSaving = true,
                        pendingConflictFile = null,
                        pendingPermissionPath = null,
                        errorMessage = null
                    )
                )
            }
        }
        scope.launch {
            var committed = false
            var savedFileName: String? = null
            try {
                val result = try {
                    saveInRepository(fileId, content, formatAtStart, overwrite)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LyricsSaveResult.Error(e.message.orEmpty())
                }
                if (result is LyricsSaveResult.Saved) {
                    committed = true
                    savedFileName = result.fileName
                }
                synchronized(stateLock) {
                    _dialogState.update { current ->
                        if (current.fileId != fileId) {
                            current
                        } else {
                            when (result) {
                                is LyricsSaveResult.Saved -> current.copy(importDialog = null)
                                is LyricsSaveResult.Conflict -> current.copy(
                                    importDialog = current.importDialog?.copy(
                                        pendingConflictFile = result.existingFileName,
                                        pendingPermissionPath = null,
                                        errorMessage = null
                                    )
                                )
                                is LyricsSaveResult.WritePermissionRequired -> current.copy(
                                    importDialog = current.importDialog?.copy(
                                        pendingConflictFile = null,
                                        pendingPermissionPath = result.relativePath,
                                        errorMessage = null
                                    )
                                )
                                is LyricsSaveResult.Error -> current.copy(
                                    importDialog = current.importDialog?.copy(
                                        pendingConflictFile = null,
                                        pendingPermissionPath = null,
                                        errorMessage = UiText.StringResource(
                                            R.string.lyrics_manager_save_failed,
                                            result.message
                                        )
                                    )
                                )
                            }
                        }
                    }
                }
            } finally {
                synchronized(stateLock) {
                    importSavingFiles.remove(fileId)
                    val stillBusy = isFileBusyLocked(fileId)
                    _dialogState.update { current ->
                        if (current.fileId == fileId) {
                            current.copy(
                                isBusy = stillBusy,
                                importDialog = current.importDialog?.copy(isSaving = false)
                            )
                        } else {
                            current
                        }
                    }
                }
            }
            if (committed) {
                onMutationCommitted(fileId)
                savedFileName?.let { onImportSaved(fileId, it) }
            }
        }
    }
}

/**
 * Serializes lyrics timing offset mutations in FIFO order while exposing an optimistic value so
 * rapid button taps accumulate accurately without losing deltas.
 */
class LyricsOffsetAdjuster(
    private val scope: CoroutineScope,
    private val adjustInRepository: suspend (fileId: Long, deltaMs: Long) -> Long,
    private val setInRepository: suspend (fileId: Long, offsetMs: Long) -> Unit,
    private val onCommitted: (fileId: Long) -> Unit = {},
    private val onError: (Throwable) -> Unit
) {
    private val mutex = Mutex()
    private val stateLock = Any()
    private var activeFileId: Long? = null
    private var pendingOps = 0
    private var sessionToken = 0L
    private val _optimisticOffset = MutableStateFlow<Pair<Long, Long>?>(null)

    val optimisticOffset: StateFlow<Pair<Long, Long>?> = _optimisticOffset.asStateFlow()

    fun adjust(fileId: Long, currentOffsetMs: Long, deltaMs: Long) {
        enqueue(
            fileId = fileId,
            computeNext = { base ->
                ((base ?: currentOffsetMs) + deltaMs).coerceIn(
                    -MAX_LYRICS_OFFSET_MS,
                    MAX_LYRICS_OFFSET_MS
                )
            },
            operation = { adjustInRepository(fileId, deltaMs) }
        )
    }

    fun reset(fileId: Long) {
        enqueue(
            fileId = fileId,
            computeNext = { 0L },
            operation = {
                setInRepository(fileId, 0L)
                0L
            }
        )
    }

    suspend fun <T> runSerialized(block: suspend () -> T): T = mutex.withLock { block() }

    fun onExternalOffsetApplied(fileId: Long, offsetMs: Long) {
        synchronized(stateLock) {
            if ((activeFileId == null || activeFileId == fileId) && pendingOps == 0) {
                activeFileId = fileId
                _optimisticOffset.value = fileId to offsetMs
            }
        }
    }

    fun onRepositorySynced(fileId: Long, syncedOffsetMs: Long) {
        synchronized(stateLock) {
            if (activeFileId == fileId &&
                pendingOps == 0 &&
                _optimisticOffset.value == (fileId to syncedOffsetMs)
            ) {
                _optimisticOffset.value = null
            }
        }
    }

    fun clear() {
        synchronized(stateLock) {
            activeFileId = null
            pendingOps = 0
            sessionToken++
            _optimisticOffset.value = null
        }
    }

    private fun enqueue(fileId: Long, computeNext: (Long?) -> Long, operation: suspend () -> Long) {
        val token: Long
        synchronized(stateLock) {
            if (activeFileId != fileId) {
                activeFileId = fileId
                pendingOps = 0
                sessionToken++
                _optimisticOffset.value = null
            }
            val base = _optimisticOffset.value?.takeIf { it.first == fileId }?.second
            val next = computeNext(base)
            _optimisticOffset.value = fileId to next
            pendingOps++
            token = sessionToken
        }
        scope.launch {
            try {
                val committed = mutex.withLock { operation() }
                var shouldNotify = false
                synchronized(stateLock) {
                    if (sessionToken == token) {
                        pendingOps = (pendingOps - 1).coerceAtLeast(0)
                        if (pendingOps == 0) {
                            _optimisticOffset.value = fileId to committed
                        }
                        shouldNotify = true
                    }
                }
                if (shouldNotify) {
                    onCommitted(fileId)
                }
            } catch (e: CancellationException) {
                synchronized(stateLock) {
                    if (sessionToken == token) {
                        pendingOps = (pendingOps - 1).coerceAtLeast(0)
                        if (pendingOps == 0) {
                            _optimisticOffset.value = null
                        }
                    }
                }
                throw e
            } catch (e: Exception) {
                var shouldReport = false
                synchronized(stateLock) {
                    if (sessionToken == token) {
                        pendingOps = (pendingOps - 1).coerceAtLeast(0)
                        if (pendingOps == 0) {
                            _optimisticOffset.value = null
                        }
                        shouldReport = true
                    }
                }
                if (shouldReport) {
                    onError(e)
                }
            }
        }
    }
}
