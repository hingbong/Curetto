package app.curetto.player.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.curetto.player.core.designsystem.text.UiText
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

    private val _errorMessage = MutableStateFlow<UiText?>(null)
    val errorMessage: StateFlow<UiText?> = _errorMessage.asStateFlow()

    private val _statusMessage = MutableSharedFlow<UiText>(extraBufferCapacity = 1)
    val statusMessage: SharedFlow<UiText> = _statusMessage.asSharedFlow()

    fun onSearchQueryChange(value: String) {
        _searchQuery.value = value
    }

    fun setForceIncluded(track: TrackSummary) {
        viewModelScope.launch {
            runCatching { filterRepository.setForceIncluded(track.trackFingerprint, true) }
                .onSuccess {
                    _statusMessage.tryEmit(
                        UiText.StringResource(R.string.audit_exempted, track.title)
                    )
                }
                .onFailure { error ->
                    _errorMessage.value = UiText.StringResource(
                        R.string.audit_exempt_failed,
                        error.message ?: UiText.StringResource(R.string.unknown_error)
                    )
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
