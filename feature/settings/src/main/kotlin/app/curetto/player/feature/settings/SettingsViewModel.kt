package app.curetto.player.feature.settings

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.model.AddonGateway
import app.curetto.player.core.model.AppBuildInfo
import app.curetto.player.core.model.AppLanguage
import app.curetto.player.core.model.AppLanguageGateway
import app.curetto.player.core.model.ArtworkColorMode
import app.curetto.player.core.model.BackupRepository
import app.curetto.player.core.model.FilterRepository
import app.curetto.player.core.model.FilterRule
import app.curetto.player.core.model.GridDensity
import app.curetto.player.core.model.ImportResult
import app.curetto.player.core.model.InstalledAddon
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.RuleMatchType
import app.curetto.player.core.model.RuleTargetField
import app.curetto.player.core.model.UserPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Progress of a backup export or import operation. */
enum class BackupOperationStatus {
    IDLE,
    EXPORTING,
    IMPORTING
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val preferencesRepository: PreferencesRepository,
    private val filterRepository: FilterRepository,
    private val backupRepository: BackupRepository,
    private val libraryRepository: LibraryRepository,
    private val appLanguageGateway: AppLanguageGateway,
    private val addonGateway: AddonGateway,
    val buildInfo: AppBuildInfo
) : ViewModel() {

    val preferences: StateFlow<UserPreferences> = preferencesRepository.observePreferences()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserPreferences())

    val rules: StateFlow<List<FilterRule>> = filterRepository.observeRules()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val addons: StateFlow<List<InstalledAddon>> = addonGateway.addons

    private val _currentLanguage = MutableStateFlow(appLanguageGateway.currentLanguage())
    val currentLanguage: StateFlow<AppLanguage> = _currentLanguage.asStateFlow()

    private val _operationStatus = MutableStateFlow(BackupOperationStatus.IDLE)
    val operationStatus: StateFlow<BackupOperationStatus> = _operationStatus.asStateFlow()

    private val _errorMessage = MutableStateFlow<UiText?>(null)
    val errorMessage: StateFlow<UiText?> = _errorMessage.asStateFlow()

    private val _importResult = MutableStateFlow<ImportResult?>(null)
    val importResult: StateFlow<ImportResult?> = _importResult.asStateFlow()

    private val _statusMessage = MutableSharedFlow<UiText>(extraBufferCapacity = 1)
    val statusMessage: SharedFlow<UiText> = _statusMessage.asSharedFlow()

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

    fun setAppLanguage(language: AppLanguage) {
        appLanguageGateway.setLanguage(language)
        _currentLanguage.value = language
    }

    fun addWhitelistPath(relativePath: String) {
        val normalized = normalizeWhitelistPath(relativePath)
        if (normalized == null) {
            _errorMessage.value = UiText.StringResource(R.string.unrecognized_directory)
            return
        }
        updateWhitelist { current ->
            val updated = appendWhitelistPath(current, normalized)
            if (updated == current) {
                _statusMessage.tryEmit(
                    UiText.StringResource(R.string.whitelist_already_contains)
                )
            }
            updated
        }
    }

    fun removeWhitelistPath(path: String) {
        updateWhitelist { current -> current.filterNot { existing -> existing == path } }
    }

    fun resetWhitelist() {
        updateWhitelist { current ->
            val defaults = listOf(DEFAULT_WHITELIST_PATH)
            if (current == defaults) {
                _statusMessage.tryEmit(
                    UiText.StringResource(R.string.whitelist_already_default)
                )
                current
            } else {
                defaults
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
            runCatching { filterRepository.upsertRule(rule) }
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
            runCatching { filterRepository.toggleRule(rule.id, enabled) }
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
            runCatching { filterRepository.deleteRule(rule.id) }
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

    fun setGridDensity(density: GridDensity) {
        updatePreference(R.string.save_grid_density_failed) {
            preferencesRepository.setGridDensity(density)
        }
    }

    fun setPinyinFallbackForHan(enabled: Boolean) {
        updatePreference(R.string.save_pinyin_fallback_failed) {
            preferencesRepository.setPinyinFallbackForHan(enabled)
        }
    }

    fun exportBackup(outputUriString: String) {
        if (_operationStatus.value != BackupOperationStatus.IDLE) return
        _operationStatus.value = BackupOperationStatus.EXPORTING
        viewModelScope.launch {
            try {
                val result = runCatching { backupRepository.exportBackupToUri(outputUriString) }
                    .getOrElse { error -> Result.failure(error) }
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

    fun importBackup(inputUriString: String) {
        if (_operationStatus.value != BackupOperationStatus.IDLE) return
        _operationStatus.value = BackupOperationStatus.IMPORTING
        viewModelScope.launch {
            try {
                val result = runCatching { backupRepository.importBackupFromUri(inputUriString) }
                    .getOrElse { error -> Result.failure(error) }
                result
                    .onSuccess { imported -> _importResult.value = imported }
                    .onFailure { error ->
                        _errorMessage.value = failureMessage(R.string.import_failed, error)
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

    private fun updateWhitelist(transform: (List<String>) -> List<String>) {
        viewModelScope.launch {
            val current = runCatching {
                preferencesRepository.observePreferences().first().whitelistPaths
            }.getOrNull()
            if (current == null) {
                _errorMessage.value = UiText.StringResource(R.string.whitelist_read_failed)
                return@launch
            }
            val updated = transform(current)
            if (updated == current) return@launch
            runCatching {
                preferencesRepository.setWhitelistPaths(updated)
                libraryRepository.triggerIncrementalScan()
            }
                .onSuccess {
                    _statusMessage.tryEmit(UiText.StringResource(R.string.whitelist_updated))
                }
                .onFailure { error ->
                    _errorMessage.value = failureMessage(R.string.whitelist_update_failed, error)
                }
        }
    }

    private fun updatePreference(@StringRes failureRes: Int, block: suspend () -> Unit) {
        viewModelScope.launch {
            runCatching { block() }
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
