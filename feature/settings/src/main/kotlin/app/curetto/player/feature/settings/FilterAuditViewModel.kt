package app.curetto.player.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.curetto.player.core.model.ExclusionAuditItem
import app.curetto.player.core.model.FilterRepository
import app.curetto.player.core.model.TrackSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class FilterAuditViewModel @Inject constructor(private val filterRepository: FilterRepository) :
    ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val excludedTracks: StateFlow<List<ExclusionAuditItem>> =
        combine(
            filterRepository.observeExcludedTracks(),
            _searchQuery
        ) { items, rawQuery ->
            val query = rawQuery.trim()
            if (query.isEmpty()) {
                items
            } else {
                items.filter { item -> item.matchesQuery(query) }
            }
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _statusMessage = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val statusMessage: SharedFlow<String> = _statusMessage.asSharedFlow()

    fun onSearchQueryChange(value: String) {
        _searchQuery.value = value
    }

    fun setForceIncluded(track: TrackSummary) {
        viewModelScope.launch {
            runCatching { filterRepository.setForceIncluded(track.trackFingerprint, true) }
                .onSuccess { _statusMessage.tryEmit("已豁免《${track.title}》") }
                .onFailure { error ->
                    _errorMessage.value = "豁免失败：${error.message ?: "未知错误"}"
                }
        }
    }

    fun dismissError() {
        _errorMessage.value = null
    }

    private fun ExclusionAuditItem.matchesQuery(query: String): Boolean {
        val summary = track
        return summary.title.contains(query, ignoreCase = true) ||
            summary.albumName.contains(query, ignoreCase = true) ||
            summary.fileName.contains(query, ignoreCase = true) ||
            summary.artists.any { artist -> artist.contains(query, ignoreCase = true) } ||
            matchedRuleName?.contains(query, ignoreCase = true) == true
    }
}
