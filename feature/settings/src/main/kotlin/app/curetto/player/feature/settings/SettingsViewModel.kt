package app.curetto.player.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.curetto.player.core.model.ArtworkColorMode
import app.curetto.player.core.model.BackupRepository
import app.curetto.player.core.model.FilterRepository
import app.curetto.player.core.model.FilterRule
import app.curetto.player.core.model.GridDensity
import app.curetto.player.core.model.ImportResult
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.RuleMatchType
import app.curetto.player.core.model.RuleTargetField
import app.curetto.player.core.model.UserPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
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
    private val libraryRepository: LibraryRepository
) : ViewModel() {

    val preferences: StateFlow<UserPreferences> = preferencesRepository.observePreferences()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserPreferences())

    val rules: StateFlow<List<FilterRule>> = filterRepository.observeRules()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _operationStatus = MutableStateFlow(BackupOperationStatus.IDLE)
    val operationStatus: StateFlow<BackupOperationStatus> = _operationStatus.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _importResult = MutableStateFlow<ImportResult?>(null)
    val importResult: StateFlow<ImportResult?> = _importResult.asStateFlow()

    private val _statusMessage = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val statusMessage: SharedFlow<String> = _statusMessage.asSharedFlow()

    fun addWhitelistPath(relativePath: String) {
        val normalized = normalizeWhitelistPath(relativePath)
        if (normalized == null) {
            _errorMessage.value =
                "无法识别所选目录，请选择内部存储或存储卡中的文件夹"
            return
        }
        updateWhitelist { current ->
            val updated = appendWhitelistPath(current, normalized)
            if (updated == current) {
                _statusMessage.tryEmit("该目录已在白名单中")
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
                _statusMessage.tryEmit("已是默认目录")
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
            _errorMessage.value = "规则名称和匹配内容不能为空"
            return
        }
        if (!isValidRulePattern(trimmedPattern, matchType)) {
            _errorMessage.value = "正则表达式无效，请检查后重试"
            return
        }
        if (maxDurationSec != null && maxDurationSec <= 0) {
            _errorMessage.value = "最长时长必须为正整数秒"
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
                .onSuccess { _statusMessage.tryEmit("规则已添加") }
                .onFailure { error ->
                    _errorMessage.value =
                        "添加规则失败：${error.message ?: "未知错误"}"
                }
        }
    }

    fun toggleFilterRule(rule: FilterRule, enabled: Boolean) {
        viewModelScope.launch {
            runCatching { filterRepository.toggleRule(rule.id, enabled) }
                .onFailure { error ->
                    _errorMessage.value = "更新规则失败：${error.message ?: "未知错误"}"
                }
        }
    }

    fun deleteFilterRule(rule: FilterRule) {
        if (rule.isPreset) {
            _errorMessage.value = "预置规则不可删除，可关闭开关停用"
            return
        }
        viewModelScope.launch {
            runCatching { filterRepository.deleteRule(rule.id) }
                .onSuccess { _statusMessage.tryEmit("规则已删除") }
                .onFailure { error ->
                    _errorMessage.value =
                        "删除规则失败：${error.message ?: "未知错误"}"
                }
        }
    }

    fun setAudioOffloading(enabled: Boolean) {
        updatePreference("保存音频 Offload 设置失败") {
            preferencesRepository.setAudioOffloading(enabled)
        }
    }

    fun setArtworkColorMode(mode: ArtworkColorMode) {
        updatePreference("保存取色模式失败") {
            preferencesRepository.setArtworkColorMode(mode)
        }
    }

    fun setGridDensity(density: GridDensity) {
        updatePreference("保存网格密度失败") {
            preferencesRepository.setGridDensity(density)
        }
    }

    fun setPinyinFallbackForHan(enabled: Boolean) {
        updatePreference("保存拼音归类设置失败") {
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
                    .onSuccess { _statusMessage.tryEmit("备份已导出") }
                    .onFailure { error ->
                        _errorMessage.value = "导出失败：${error.message ?: "未知错误"}"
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
                        _errorMessage.value = "导入失败：${error.message ?: "未知错误"}"
                    }
            } finally {
                _operationStatus.value = BackupOperationStatus.IDLE
            }
        }
    }

    fun reportError(message: String) {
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
                _errorMessage.value = "读取白名单目录失败"
                return@launch
            }
            val updated = transform(current)
            if (updated == current) return@launch
            runCatching {
                preferencesRepository.setWhitelistPaths(updated)
                libraryRepository.triggerIncrementalScan()
            }
                .onSuccess {
                    _statusMessage.tryEmit("白名单已更新，正在重新扫描曲库")
                }
                .onFailure { error ->
                    _errorMessage.value =
                        "更新白名单失败：${error.message ?: "未知错误"}"
                }
        }
    }

    private fun updatePreference(failurePrefix: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            runCatching { block() }
                .onFailure { error ->
                    _errorMessage.value = "$failurePrefix：${error.message ?: "未知错误"}"
                }
        }
    }
}
