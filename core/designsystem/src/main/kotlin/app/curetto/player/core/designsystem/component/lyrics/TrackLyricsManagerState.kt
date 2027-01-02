package app.curetto.player.core.designsystem.component.lyrics

import androidx.compose.runtime.Immutable
import app.curetto.player.core.model.LyricsFileFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    val pendingConflictFile: String? = null,
    val pendingPermissionPath: String? = null,
    val errorMessage: String? = null
)

@Immutable
data class LyricsManagerDialogState(
    val fileId: Long? = null,
    val editor: LyricsEditorDraft? = null,
    val preview: LyricsPreviewDraft? = null,
    val pendingDeleteFile: String? = null,
    val pendingConflict: LyricsPendingConflict? = null,
    val pendingPermission: LyricsPendingPermission? = null,
    val importDialog: LyricsImportDialogState? = null
)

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
