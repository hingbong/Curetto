package app.curetto.player.feature.settings

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.model.ImportedLyricsPreview
import app.curetto.player.core.model.LyricsDeleteResult
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.LyricsLibraryFilter
import app.curetto.player.core.model.LyricsRepository
import app.curetto.player.core.model.LyricsSaveResult
import app.curetto.player.core.model.LyricsSelectionMode
import app.curetto.player.core.model.LyricsTrackOverview
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.SafTreeUriStore
import app.curetto.player.core.model.TrackLyricsDetail
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private val TTML_ROOT_REGEX = Regex("<(?:[a-zA-Z0-9_]+:)?tt[\\s>]", RegexOption.IGNORE_CASE)
private val TTML_BEGIN_ATTR_REGEX = Regex("\\bbegin\\s*=", RegexOption.IGNORE_CASE)
private val TTML_PARAGRAPH_REGEX = Regex("<(?:[a-zA-Z0-9_]+:)?p\\b", RegexOption.IGNORE_CASE)
private val TTML_TRANSLATION_REGEX = Regex(
    "role\\s*=\\s*[\"']x-translation[\"']",
    RegexOption.IGNORE_CASE
)
private val TTML_ROMAN_REGEX = Regex("role\\s*=\\s*[\"']x-roman[\"']", RegexOption.IGNORE_CASE)
private val LRC_TIMESTAMP_REGEX = Regex("\\[\\d{1,3}:\\d{2}(?:[.:]\\d{1,3})?]")

internal fun filterLyricsOverviews(
    items: List<LyricsTrackOverview>,
    filter: LyricsLibraryFilter,
    rawQuery: String
): List<LyricsTrackOverview> {
    val query = rawQuery.trim()
    return items.filter { item ->
        item.matches(filter) && (query.isEmpty() || item.matchesQuery(query))
    }
}

internal fun countLyricsFilters(items: List<LyricsTrackOverview>): Map<LyricsLibraryFilter, Int> =
    LyricsLibraryFilter.entries.associateWith { filter ->
        items.count { item -> item.matches(filter) }
    }

private fun LyricsTrackOverview.matchesQuery(query: String): Boolean {
    val summary = track
    return summary.title.contains(query, ignoreCase = true) ||
        summary.artists.any { artist -> artist.contains(query, ignoreCase = true) } ||
        summary.albumName.contains(query, ignoreCase = true) ||
        summary.fileName.contains(query, ignoreCase = true) ||
        externalFiles.any { file -> file.displayName.contains(query, ignoreCase = true) }
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LyricsManagementViewModel @Inject constructor(
    private val lyricsRepository: LyricsRepository,
    private val safTreeUriStore: SafTreeUriStore,
    private val preferencesRepository: PreferencesRepository
) : ViewModel() {

    private val allOverviews: StateFlow<List<LyricsTrackOverview>> =
        lyricsRepository.observeLibraryLyricsOverview()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _selectedFilter = MutableStateFlow(LyricsLibraryFilter.ALL)
    val selectedFilter: StateFlow<LyricsLibraryFilter> = _selectedFilter.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val filterCounts: StateFlow<Map<LyricsLibraryFilter, Int>> = allOverviews
        .map(::countLyricsFilters)
        .flowOn(Dispatchers.Default)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            LyricsLibraryFilter.entries.associateWith { 0 }
        )

    val filteredTracks: StateFlow<List<LyricsTrackOverview>> =
        combine(
            allOverviews,
            _selectedFilter,
            _searchQuery
        ) { items, filter, rawQuery ->
            filterLyricsOverviews(items, filter, rawQuery)
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val selectedFileId = MutableStateFlow<Long?>(null)
    val selectedTrackDetail: StateFlow<TrackLyricsDetail?> = selectedFileId
        .flatMapLatest { fileId ->
            if (fileId == null) {
                flowOf(null)
            } else {
                lyricsRepository.observeTrackLyricsDetail(fileId)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _pendingImportPreview = MutableStateFlow<ImportedLyricsPreview?>(null)
    val pendingImportPreview: StateFlow<ImportedLyricsPreview?> =
        _pendingImportPreview.asStateFlow()

    private val _statusMessage = MutableSharedFlow<UiText>(extraBufferCapacity = 1)
    val statusMessage: SharedFlow<UiText> = _statusMessage.asSharedFlow()

    private val _errorMessage = MutableStateFlow<UiText?>(null)
    val errorMessage: StateFlow<UiText?> = _errorMessage.asStateFlow()

    private var pendingExportContent: String? = null

    fun onFilterSelected(filter: LyricsLibraryFilter) {
        _selectedFilter.value = filter
    }

    fun onSearchQueryChange(value: String) {
        _searchQuery.value = value
    }

    fun openTrack(fileId: Long) {
        if (selectedFileId.value != fileId) {
            _pendingImportPreview.value = null
        }
        selectedFileId.value = fileId
    }

    fun dismissTrack() {
        _pendingImportPreview.value = null
        selectedFileId.value = null
    }

    fun selectLyricsMode(mode: LyricsSelectionMode, selectedFileName: String? = null) {
        val fileId = selectedFileId.value ?: return
        viewModelScope.launch {
            runSuspendCatching {
                lyricsRepository.setTrackLyricsSelection(
                    fileId = fileId,
                    mode = mode,
                    selectedFileName = selectedFileName
                )
            }.onFailure { error ->
                _errorMessage.value = failureMessage(
                    R.string.lyrics_management_update_failed,
                    error
                )
            }
        }
    }

    fun setLyricsOffset(offsetMs: Long) {
        val fileId = selectedFileId.value ?: return
        viewModelScope.launch {
            runSuspendCatching {
                lyricsRepository.setTrackLyricsOffset(fileId, offsetMs)
            }.onFailure { error ->
                _errorMessage.value = failureMessage(
                    R.string.lyrics_management_update_failed,
                    error
                )
            }
        }
    }

    fun writeOffsetToExternalLrc(displayName: String, offsetMs: Long) {
        val fileId = selectedFileId.value ?: return
        viewModelScope.launch {
            runSuspendCatching {
                lyricsRepository.writeOffsetToExternalLrc(fileId, displayName, offsetMs)
            }.onSuccess { result ->
                when (result) {
                    is LyricsSaveResult.Saved -> {
                        _statusMessage.tryEmit(
                            UiText.StringResource(
                                R.string.lyrics_management_offset_written,
                                result.fileName
                            )
                        )
                    }
                    is LyricsSaveResult.WritePermissionRequired -> {
                        _errorMessage.value = UiText.StringResource(
                            R.string.lyrics_management_write_permission_required,
                            result.relativePath
                        )
                    }
                    is LyricsSaveResult.Conflict -> {
                        _errorMessage.value = UiText.StringResource(
                            R.string.lyrics_management_save_failed,
                            result.existingFileName
                        )
                    }
                    is LyricsSaveResult.Error -> {
                        _errorMessage.value = UiText.StringResource(
                            R.string.lyrics_management_save_failed,
                            result.message
                        )
                    }
                }
            }.onFailure { error ->
                _errorMessage.value = failureMessage(
                    R.string.lyrics_management_save_failed,
                    error
                )
            }
        }
    }

    suspend fun readExternalLyricsText(uri: String): Result<String> =
        lyricsRepository.readExternalLyricsText(uri)

    fun inspectRawLyricsText(rawText: String, originalFileName: String): ImportedLyricsPreview {
        val isTtml = TTML_ROOT_REGEX.containsMatchIn(rawText)
        val hasLrcTimestamps = !isTtml && LRC_TIMESTAMP_REGEX.containsMatchIn(rawText)
        val suggestedFormat = if (isTtml) LyricsFileFormat.TTML else LyricsFileFormat.LRC
        val isTimed = if (isTtml) {
            TTML_BEGIN_ATTR_REGEX.containsMatchIn(rawText)
        } else {
            hasLrcTimestamps
        }
        val lineCount = if (isTtml) {
            TTML_PARAGRAPH_REGEX.findAll(rawText).count().takeIf { it > 0 }
                ?: rawText.lineSequence().count { it.isNotBlank() }
        } else {
            rawText.lineSequence().count { it.isNotBlank() }
        }
        val hasTranslation = isTtml && TTML_TRANSLATION_REGEX.containsMatchIn(rawText)
        val hasTransliteration = isTtml && TTML_ROMAN_REGEX.containsMatchIn(rawText)
        return ImportedLyricsPreview(
            sourceUri = "",
            originalFileName = originalFileName,
            rawText = rawText,
            suggestedFormat = suggestedFormat,
            isTimed = isTimed,
            lineCount = lineCount,
            hasTranslation = hasTranslation,
            hasTransliteration = hasTransliteration
        )
    }

    suspend fun saveExternalLyrics(
        content: String,
        format: LyricsFileFormat,
        overwrite: Boolean
    ): LyricsSaveResult {
        val fileId = selectedFileId.value
            ?: return LyricsSaveResult.Error("No track selected")
        return lyricsRepository.saveExternalLyrics(
            fileId = fileId,
            content = content,
            format = format,
            overwrite = overwrite,
            selectAfterSave = true
        )
    }

    suspend fun deleteExternalLyrics(displayName: String): LyricsDeleteResult {
        val fileId = selectedFileId.value
            ?: return LyricsDeleteResult.Error("No track selected")
        return lyricsRepository.deleteExternalLyrics(fileId = fileId, displayName = displayName)
    }

    fun importLyricsFromUri(uri: String) {
        viewModelScope.launch {
            val result = runSuspendCatching {
                lyricsRepository.inspectExternalLyricsFile(uri)
            }.getOrElse { error -> Result.failure(error) }
            result
                .onSuccess { preview -> _pendingImportPreview.value = preview }
                .onFailure { error ->
                    _errorMessage.value = failureMessage(
                        R.string.lyrics_management_import_failed,
                        error
                    )
                }
        }
    }

    fun dismissImportPreview() {
        _pendingImportPreview.value = null
    }

    fun stageExportContent(content: String) {
        pendingExportContent = content
    }

    fun consumePendingExportContent(): String? {
        val content = pendingExportContent
        pendingExportContent = null
        return content
    }

    fun exportLyricsToUri(outputUri: String, content: String) {
        viewModelScope.launch {
            val result = runSuspendCatching {
                lyricsRepository.exportLyricsToUri(outputUri, content)
            }.getOrElse { error -> Result.failure(error) }
            result
                .onSuccess {
                    _statusMessage.tryEmit(
                        UiText.StringResource(R.string.lyrics_management_exported)
                    )
                }
                .onFailure { error ->
                    _errorMessage.value = failureMessage(R.string.export_failed, error)
                }
        }
    }

    fun onSafDirectoryGranted(relativePath: String, treeUri: String, writeGranted: Boolean) {
        val normalized = normalizeWhitelistPath(relativePath)
        if (normalized == null) {
            _errorMessage.value = UiText.StringResource(R.string.unrecognized_directory)
            return
        }
        viewModelScope.launch {
            runSuspendCatching {
                val whitelistPaths = preferencesRepository.readPreferences().whitelistPaths
                val keyPath = whitelistPaths.firstOrNull { candidate ->
                    candidate.equals(normalized, ignoreCase = true)
                } ?: normalized
                safTreeUriStore.putSafTreeUri(keyPath, treeUri)
                lyricsRepository.notifySafPermissionsChanged()
            }.onSuccess {
                val messageRes = if (writeGranted) {
                    R.string.lyrics_management_write_access_granted
                } else {
                    R.string.whitelist_readonly_notice
                }
                _statusMessage.tryEmit(UiText.StringResource(messageRes))
            }.onFailure { error ->
                _errorMessage.value = failureMessage(
                    R.string.whitelist_permission_failed,
                    error
                )
            }
        }
    }

    fun emitStatusMessage(message: UiText) {
        _statusMessage.tryEmit(message)
    }

    fun reportError(message: UiText) {
        _errorMessage.value = message
    }

    fun dismissError() {
        _errorMessage.value = null
    }

    private fun failureMessage(@StringRes messageRes: Int, error: Throwable): UiText =
        UiText.StringResource(
            messageRes,
            error.message ?: UiText.StringResource(R.string.unknown_error)
        )
}
