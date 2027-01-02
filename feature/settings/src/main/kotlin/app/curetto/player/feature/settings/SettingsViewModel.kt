package app.curetto.player.feature.settings

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.model.AddonGateway
import app.curetto.player.core.model.AppBuildInfo
import app.curetto.player.core.model.AppThemeMode
import app.curetto.player.core.model.ArtworkColorMode
import app.curetto.player.core.model.BackupRepository
import app.curetto.player.core.model.FilterRepository
import app.curetto.player.core.model.FilterRule
import app.curetto.player.core.model.GridDensity
import app.curetto.player.core.model.ImportResult
import app.curetto.player.core.model.InstalledAddon
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.LyricsDirectoryWriteAccess
import app.curetto.player.core.model.LyricsRepository
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.RuleMatchType
import app.curetto.player.core.model.RuleTargetField
import app.curetto.player.core.model.SafTreeUriStore
import app.curetto.player.core.model.ScanProgress
import app.curetto.player.core.model.UserPreferences
import app.curetto.player.core.model.WhitelistPathPolicy
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Progress of a backup export or import operation. */
enum class BackupOperationStatus {
    IDLE,
    EXPORTING,
    IMPORTING
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val preferencesRepository: PreferencesRepository,
    private val safTreeUriStore: SafTreeUriStore,
    private val filterRepository: FilterRepository,
    private val backupRepository: BackupRepository,
    private val libraryRepository: LibraryRepository,
    private val lyricsRepository: LyricsRepository,
    private val addonGateway: AddonGateway,
    val buildInfo: AppBuildInfo
) : ViewModel() {

    val preferences: StateFlow<UserPreferences> = preferencesRepository.observePreferences()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserPreferences())

    val preferencesRepaired: StateFlow<Boolean> = preferencesRepository
        .observePreferencesRepaired()
        .catch { error ->
            if (error is IOException && !error.javaClass.name.endsWith("CorruptionException")) {
                emit(false)
            } else {
                throw error
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val rules: StateFlow<List<FilterRule>> = filterRepository.observeRules()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val addons: StateFlow<List<InstalledAddon>> = addonGateway.addons

    val scanProgress: StateFlow<ScanProgress> = libraryRepository.observeScanProgress()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ScanProgress())

    private val _operationStatus = MutableStateFlow(BackupOperationStatus.IDLE)
    val operationStatus: StateFlow<BackupOperationStatus> = _operationStatus.asStateFlow()

    private val _errorMessage = MutableStateFlow<UiText?>(null)
    val errorMessage: StateFlow<UiText?> = _errorMessage.asStateFlow()

    private val _importResult = MutableStateFlow<ImportResult?>(null)
    val importResult: StateFlow<ImportResult?> = _importResult.asStateFlow()

    private val _statusMessage = MutableSharedFlow<UiText>(extraBufferCapacity = 1)
    val statusMessage: SharedFlow<UiText> = _statusMessage.asSharedFlow()

    private val _whitelistWriteAccess =
        MutableStateFlow<Map<String, LyricsDirectoryWriteAccess>>(emptyMap())
    val whitelistWriteAccess: StateFlow<Map<String, LyricsDirectoryWriteAccess>> =
        _whitelistWriteAccess.asStateFlow()

    private val whitelistMutex = Mutex()

    init {
        viewModelScope.launch {
            preferencesRepository.observePreferences()
                .map { it.whitelistPaths }
                .distinctUntilChanged()
                .collect { paths ->
                    updateWhitelistWriteAccess(paths)
                }
        }
    }

    fun refreshWhitelistWriteAccess() {
        lyricsRepository.notifySafPermissionsChanged()
        viewModelScope.launch {
            val paths = try {
                preferencesRepository.readPreferences().whitelistPaths
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                preferences.value.whitelistPaths
            }
            updateWhitelistWriteAccess(paths)
        }
    }

    fun refreshAddons() {
        viewModelScope.launch {
            try {
                addonGateway.refreshAddons()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Ignore transient refresh failures; the StateFlow keeps the last known list.
            }
        }
    }

    fun addWhitelistPath(
        relativePath: String,
        treeUri: String? = null,
        writeGranted: Boolean = true,
        onReleaseUris: (List<String>) -> Unit = {}
    ) {
        val normalized = normalizeWhitelistPath(relativePath)
        if (normalized == null) {
            if (treeUri != null) {
                onReleaseUris(listOf(treeUri))
            }
            _errorMessage.value = UiText.StringResource(R.string.unrecognized_directory)
            return
        }
        updateWhitelist(
            forcePersist = true,
            treeUriToSave = treeUri?.let { normalized to it },
            writeGranted = writeGranted,
            onReleaseUris = onReleaseUris
        ) { current ->
            appendWhitelistPath(current, normalized)
        }
    }

    fun removeWhitelistPath(path: String, onReleaseUris: (List<String>) -> Unit = {}) {
        updateWhitelist(onReleaseUris = onReleaseUris) { current ->
            current.filterNot { existing -> existing == path }
        }
    }

    fun resetWhitelist(onReleaseUris: (List<String>) -> Unit = {}) {
        updateWhitelist(
            forcePersist = true,
            onReleaseUris = onReleaseUris
        ) { listOf(DEFAULT_WHITELIST_PATH) }
    }

    fun grantWhitelistDirectoryWriteAccess(
        targetPath: String,
        treeUri: String,
        writeGranted: Boolean,
        onReleaseUris: (List<String>) -> Unit = {}
    ) {
        val normalizedTarget = normalizeWhitelistPath(targetPath)
        if (normalizedTarget == null) {
            onReleaseUris(listOf(treeUri))
            _errorMessage.value = UiText.StringResource(R.string.unrecognized_directory)
            return
        }
        viewModelScope.launch {
            whitelistMutex.withLock {
                var previousUrisRead = false
                var previousUris: Map<String, String> = emptyMap()
                var persisted = false
                try {
                    previousUris = try {
                        safTreeUriStore.getSafTreeUris().also { previousUrisRead = true }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        emptyMap()
                    }
                    val currentPaths = preferencesRepository.readPreferences().whitelistPaths
                    val matchedPath = currentPaths
                        .mapNotNull(WhitelistPathPolicy::normalize)
                        .firstOrNull { it.equals(normalizedTarget, ignoreCase = true) }
                    if (matchedPath == null) {
                        if (previousUrisRead && treeUri !in previousUris.values) {
                            onReleaseUris(listOf(treeUri))
                        }
                        _errorMessage.value = UiText.StringResource(
                            R.string.whitelist_grant_folder_mismatch,
                            targetPath
                        )
                        return@withLock
                    }
                    withContext(NonCancellable) {
                        safTreeUriStore.putSafTreeUri(matchedPath, treeUri)
                        persisted = true
                        val finalUris = try {
                            safTreeUriStore.getSafTreeUris()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        }
                        if (previousUrisRead && finalUris != null) {
                            val keptUris = finalUris.values.toSet()
                            val releasedUris = previousUris.values
                                .filterNot { uri -> uri in keptUris }
                                .distinct()
                            if (releasedUris.isNotEmpty()) {
                                onReleaseUris(releasedUris)
                            }
                        }
                        lyricsRepository.notifySafPermissionsChanged()
                        updateWhitelistWriteAccess(currentPaths)
                    }
                    val statusRes = if (writeGranted) {
                        R.string.lyrics_management_write_access_granted
                    } else {
                        R.string.whitelist_readonly_notice
                    }
                    _statusMessage.tryEmit(UiText.StringResource(statusRes))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (!persisted && previousUrisRead && treeUri !in previousUris.values) {
                        onReleaseUris(listOf(treeUri))
                    }
                    _errorMessage.value = failureMessage(R.string.whitelist_update_failed, error)
                }
            }
        }
    }

    fun triggerScan(forceFull: Boolean = false) {
        if (scanProgress.value.isScanning) return
        viewModelScope.launch {
            runSuspendCatching { libraryRepository.triggerIncrementalScan(forceFull = forceFull) }
                .onFailure { error ->
                    _errorMessage.value = failureMessage(R.string.whitelist_scan_failed, error)
                }
        }
    }

    fun addFilterRule(
        name: String,
        pattern: String,
        matchType: RuleMatchType,
        targetField: RuleTargetField,
        maxDurationSec: Int?
    ) {
        val trimmedName = name.trim()
        val trimmedPattern = pattern.trim()
        if (trimmedName.isEmpty() || trimmedPattern.isEmpty()) {
            _errorMessage.value = UiText.StringResource(R.string.rule_name_pattern_required)
            return
        }
        if (!isValidRulePattern(trimmedPattern, matchType)) {
            _errorMessage.value = UiText.StringResource(R.string.rule_regex_invalid)
            return
        }
        if (maxDurationSec != null && maxDurationSec <= 0) {
            _errorMessage.value = UiText.StringResource(R.string.rule_max_duration_positive)
            return
        }
        val rule = FilterRule(
            name = trimmedName,
            pattern = trimmedPattern,
            matchType = matchType,
            targetField = targetField,
            maxDurationSec = maxDurationSec,
            isEnabled = true,
            isPreset = false
        )
        viewModelScope.launch {
            runSuspendCatching { filterRepository.upsertRule(rule) }
                .onSuccess {
                    _statusMessage.tryEmit(UiText.StringResource(R.string.rule_added))
                }
                .onFailure { error ->
                    _errorMessage.value = failureMessage(R.string.rule_add_failed, error)
                }
        }
    }

    fun toggleFilterRule(rule: FilterRule, enabled: Boolean) {
        viewModelScope.launch {
            runSuspendCatching { filterRepository.toggleRule(rule.id, enabled) }
                .onFailure { error ->
                    _errorMessage.value = failureMessage(R.string.rule_update_failed, error)
                }
        }
    }

    fun deleteFilterRule(rule: FilterRule) {
        if (rule.isPreset) {
            _errorMessage.value = UiText.StringResource(R.string.preset_rule_not_deletable)
            return
        }
        viewModelScope.launch {
            runSuspendCatching { filterRepository.deleteRule(rule.id) }
                .onSuccess {
                    _statusMessage.tryEmit(UiText.StringResource(R.string.rule_deleted))
                }
                .onFailure { error ->
                    _errorMessage.value = failureMessage(R.string.rule_delete_failed, error)
                }
        }
    }

    fun setAudioOffloading(enabled: Boolean) {
        updatePreference(R.string.save_audio_offload_failed) {
            preferencesRepository.setAudioOffloading(enabled)
        }
    }

    fun setArtworkColorMode(mode: ArtworkColorMode) {
        updatePreference(R.string.save_artwork_color_mode_failed) {
            preferencesRepository.setArtworkColorMode(mode)
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        updatePreference(R.string.save_theme_mode_failed) {
            preferencesRepository.setThemeMode(mode)
        }
    }

    fun setGridDensity(density: GridDensity) {
        updatePreference(R.string.save_grid_density_failed) {
            preferencesRepository.setGridDensity(density)
        }
    }

    fun exportBackup(outputUriString: String) {
        if (_operationStatus.value != BackupOperationStatus.IDLE) return
        _operationStatus.value = BackupOperationStatus.EXPORTING
        viewModelScope.launch {
            try {
                val result = runSuspendCatching {
                    backupRepository.exportBackupToUri(outputUriString)
                }.getOrElse { error -> Result.failure(error) }
                result
                    .onSuccess {
                        _statusMessage.tryEmit(UiText.StringResource(R.string.backup_exported))
                    }
                    .onFailure { error ->
                        _errorMessage.value = failureMessage(R.string.export_failed, error)
                    }
            } finally {
                _operationStatus.value = BackupOperationStatus.IDLE
            }
        }
    }

    fun importBackup(inputUriString: String, onReleaseUris: (List<String>) -> Unit = {}) {
        if (_operationStatus.value != BackupOperationStatus.IDLE) return
        _operationStatus.value = BackupOperationStatus.IMPORTING
        viewModelScope.launch {
            try {
                whitelistMutex.withLock {
                    val previousUris = try {
                        safTreeUriStore.getSafTreeUris()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    var importResult: Result<ImportResult>? = null
                    try {
                        val result = runSuspendCatching {
                            backupRepository.importBackupFromUri(inputUriString)
                        }.getOrElse { error -> Result.failure(error) }
                        importResult = result
                        result
                            .onSuccess { imported ->
                                _importResult.value = imported
                                if (imported.whitelistChanged) {
                                    launchIncrementalScan()
                                }
                            }
                            .onFailure { error ->
                                _errorMessage.value = failureMessage(
                                    R.string.import_failed,
                                    error
                                )
                            }
                    } finally {
                        if (importResult?.isFailure != true) {
                            withContext(NonCancellable) {
                                try {
                                    val finalPathList = preferencesRepository
                                        .readPreferences()
                                        .whitelistPaths
                                    val finalPaths = finalPathList.toSet()
                                    safTreeUriStore.pruneSafTreeUris(finalPaths)
                                    if (!previousUris.isNullOrEmpty()) {
                                        val finalUris = safTreeUriStore.getSafTreeUris()
                                        val keptUris = finalUris.values.toSet()
                                        val releasedUris = previousUris.values
                                            .filterNot { uri -> uri in keptUris }
                                            .distinct()
                                        if (releasedUris.isNotEmpty()) {
                                            onReleaseUris(releasedUris)
                                        }
                                    }
                                    lyricsRepository.notifySafPermissionsChanged()
                                    updateWhitelistWriteAccess(finalPathList)
                                } catch (_: Exception) {
                                    // Best-effort cleanup; keep grants if state cannot be read.
                                }
                            }
                        }
                    }
                }
            } finally {
                _operationStatus.value = BackupOperationStatus.IDLE
            }
        }
    }

    fun reportError(message: UiText) {
        _errorMessage.value = message
    }

    fun dismissError() {
        _errorMessage.value = null
    }

    fun dismissImportResult() {
        _importResult.value = null
    }

    private suspend fun releaseUriIfUnreferenced(
        uri: String,
        onReleaseUris: (List<String>) -> Unit
    ) {
        val storedValues = try {
            safTreeUriStore.getSafTreeUris().values.toSet()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Cannot verify whether another path still references this URI; avoid revoking it.
            return
        }
        if (uri !in storedValues) {
            onReleaseUris(listOf(uri))
        }
    }

    private fun updateWhitelist(
        forcePersist: Boolean = false,
        treeUriToSave: Pair<String, String>? = null,
        writeGranted: Boolean = true,
        onReleaseUris: (List<String>) -> Unit = {},
        transform: (List<String>) -> List<String>
    ) {
        viewModelScope.launch {
            var newUriPersisted = false
            var transactionCompleted = false
            try {
                whitelistMutex.withLock {
                    val previousPaths = preferencesRepository.readPreferences().whitelistPaths
                    val wasRepaired = preferencesRepository.observePreferencesRepaired().first()
                    val previousUris = safTreeUriStore.getSafTreeUris()
                    var whitelistUpdated = false
                    var updated = previousPaths
                    var pathAdded = true
                    try {
                        withContext(NonCancellable) {
                            updated = preferencesRepository.updateWhitelistPaths(
                                forcePersist = forcePersist,
                                transform = transform
                            )
                            whitelistUpdated = true
                            pathAdded = treeUriToSave == null || treeUriToSave.first in updated
                            if (treeUriToSave != null && pathAdded) {
                                safTreeUriStore.putSafTreeUri(
                                    treeUriToSave.first,
                                    treeUriToSave.second
                                )
                                newUriPersisted = true
                            }
                            safTreeUriStore.pruneSafTreeUris(updated.toSet())
                            val finalUris = safTreeUriStore.getSafTreeUris()
                            val keptUris = finalUris.values.toSet()
                            val candidateUris =
                                previousUris.values + listOfNotNull(treeUriToSave?.second)
                            val releasedUris = candidateUris
                                .filterNot { uri -> uri in keptUris }
                                .distinct()
                            if (releasedUris.isNotEmpty()) {
                                onReleaseUris(releasedUris)
                            }
                            lyricsRepository.notifySafPermissionsChanged()
                            transactionCompleted = true
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        withContext(NonCancellable) {
                            val rollbackSucceeded = if (whitelistUpdated) {
                                try {
                                    val restored = preferencesRepository.restoreWhitelistPaths(
                                        paths = previousPaths,
                                        repairedFromCorruption = wasRepaired
                                    )
                                    restored == previousPaths
                                } catch (_: Exception) {
                                    // Best-effort rollback; original failure is surfaced below.
                                    false
                                }
                            } else {
                                true
                            }
                            if (rollbackSucceeded && newUriPersisted && treeUriToSave != null) {
                                val restoredMapping = try {
                                    val previousUri = previousUris[treeUriToSave.first]
                                    if (previousUri != null &&
                                        treeUriToSave.first in previousPaths
                                    ) {
                                        safTreeUriStore.putSafTreeUri(
                                            treeUriToSave.first,
                                            previousUri
                                        )
                                    } else {
                                        safTreeUriStore.removeSafTreeUri(treeUriToSave.first)
                                    }
                                    true
                                } catch (_: Exception) {
                                    false
                                }
                                if (restoredMapping) {
                                    newUriPersisted = false
                                }
                            }
                            if (rollbackSucceeded && treeUriToSave == null) {
                                val previousPathsNormalized =
                                    previousPaths.mapNotNull(WhitelistPathPolicy::normalize)
                                previousUris.forEach { (path, uri) ->
                                    val normalizedKey = WhitelistPathPolicy.normalize(path)
                                    if (normalizedKey != null &&
                                        previousPathsNormalized.any { root ->
                                            normalizedKey.startsWith(root, ignoreCase = true)
                                        }
                                    ) {
                                        try {
                                            safTreeUriStore.putSafTreeUri(path, uri)
                                        } catch (_: Exception) {
                                            // Best-effort restore of removed SAF mapping.
                                        }
                                    }
                                }
                            }
                            if (rollbackSucceeded && treeUriToSave != null && !newUriPersisted) {
                                releaseUriIfUnreferenced(treeUriToSave.second, onReleaseUris)
                            }
                            lyricsRepository.notifySafPermissionsChanged()
                        }
                        _errorMessage.value = failureMessage(
                            R.string.whitelist_update_failed,
                            error
                        )
                        return@withLock
                    }
                    updateWhitelistWriteAccess(updated)
                    if (!pathAdded) {
                        _errorMessage.value = UiText.StringResource(
                            R.string.whitelist_limit_reached,
                            WhitelistPathPolicy.MAX_PATHS
                        )
                    } else if (updated.isNotEmpty()) {
                        val statusRes = if (!writeGranted) {
                            R.string.whitelist_readonly_notice
                        } else {
                            R.string.whitelist_updated
                        }
                        _statusMessage.tryEmit(UiText.StringResource(statusRes))
                        launchIncrementalScan()
                    } else if (!wasRepaired) {
                        try {
                            val cleared = libraryRepository.clearTracksForEmptyWhitelist()
                            if (cleared) {
                                _statusMessage.tryEmit(
                                    UiText.StringResource(R.string.whitelist_cleared)
                                )
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            _errorMessage.value = failureMessage(
                                R.string.whitelist_update_failed,
                                error
                            )
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                if (!transactionCompleted && treeUriToSave != null && !newUriPersisted) {
                    withContext(NonCancellable) {
                        whitelistMutex.withLock {
                            releaseUriIfUnreferenced(treeUriToSave.second, onReleaseUris)
                        }
                    }
                }
                throw cancelled
            } catch (error: Exception) {
                if (!transactionCompleted && treeUriToSave != null && !newUriPersisted) {
                    withContext(NonCancellable) {
                        whitelistMutex.withLock {
                            releaseUriIfUnreferenced(treeUriToSave.second, onReleaseUris)
                        }
                    }
                }
                _errorMessage.value = failureMessage(R.string.whitelist_update_failed, error)
            }
        }
    }

    private suspend fun updateWhitelistWriteAccess(paths: List<String>) {
        val map = try {
            lyricsRepository.getWhitelistWriteAccessMap(paths)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return
        }
        _whitelistWriteAccess.value = map
    }

    private fun launchIncrementalScan() {
        viewModelScope.launch {
            runSuspendCatching { libraryRepository.triggerIncrementalScan() }
                .onFailure { error ->
                    _errorMessage.value = failureMessage(R.string.whitelist_update_failed, error)
                }
        }
    }

    private fun updatePreference(@StringRes failureRes: Int, block: suspend () -> Unit) {
        viewModelScope.launch {
            runSuspendCatching { block() }
                .onFailure { error ->
                    _errorMessage.value = failureMessage(failureRes, error)
                }
        }
    }

    private fun failureMessage(@StringRes messageRes: Int, error: Throwable): UiText =
        UiText.StringResource(
            messageRes,
            error.message ?: UiText.StringResource(R.string.unknown_error)
        )
}
