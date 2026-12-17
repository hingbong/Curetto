package app.curetto.player.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.PlaybackState
import app.curetto.player.core.model.PlayerGateway
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.TrackDetail
import app.curetto.player.core.model.UserPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class NowPlayingViewModel @Inject constructor(
    private val playerGateway: PlayerGateway,
    private val libraryRepository: LibraryRepository,
    preferencesRepository: PreferencesRepository
) : ViewModel() {

    val playbackState: StateFlow<PlaybackState> = playerGateway.playbackState

    val preferences: StateFlow<UserPreferences> = preferencesRepository.observePreferences()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserPreferences())

    private val _lyrics = MutableStateFlow<List<LrcLine>>(emptyList())
    val lyrics: StateFlow<List<LrcLine>> = _lyrics.asStateFlow()

    private val _trackDetail = MutableStateFlow<TrackDetail?>(null)
    val trackDetail: StateFlow<TrackDetail?> = _trackDetail.asStateFlow()

    init {
        // Reload lyrics whenever the current track changes; lyrics are only fetched when needed.
        viewModelScope.launch {
            playerGateway.playbackState
                .map { it.currentTrack?.fileId }
                .distinctUntilChanged()
                .collectLatest { fileId ->
                    _trackDetail.value = null
                    _lyrics.value = if (fileId == null) {
                        emptyList()
                    } else {
                        runCatching { libraryRepository.getTrackLyrics(fileId) }
                            .getOrDefault(emptyList())
                    }
                }
        }
    }

    fun openTrackDetail() {
        val track = playbackState.value.currentTrack ?: return
        viewModelScope.launch {
            val detail = runCatching { libraryRepository.getTrackDetail(track.fileId) }
                .getOrNull()
                ?: TrackDetail(
                    summary = track,
                    sizeBytes = 0L,
                    embeddedLyrics = null,
                    externalLrcUri = null,
                    excludedByRuleId = null
                )
            if (playbackState.value.currentTrack?.fileId == track.fileId) {
                _trackDetail.value = detail
            }
        }
    }

    fun dismissTrackDetail() {
        _trackDetail.value = null
    }

    fun togglePlayPause() {
        viewModelScope.launch { playerGateway.togglePlayPause() }
    }

    fun seekTo(positionMs: Long) {
        val state = playbackState.value
        val durationMs = state.durationMs.takeIf { it > 0L } ?: state.currentTrack?.durationMs ?: 0L
        val clamped = if (durationMs > 0L) {
            positionMs.coerceIn(0L, durationMs)
        } else {
            positionMs.coerceAtLeast(0L)
        }
        viewModelScope.launch { playerGateway.seekTo(clamped) }
    }

    fun skipNext() {
        viewModelScope.launch { playerGateway.skipNext() }
    }

    fun skipPrevious() {
        viewModelScope.launch { playerGateway.skipPrevious() }
    }

    fun cyclePlayOrderMode() {
        viewModelScope.launch { playerGateway.cyclePlayOrderMode() }
    }

    fun cycleRepeatMode() {
        viewModelScope.launch { playerGateway.cycleRepeatMode() }
    }

    fun skipToQueueIndex(index: Int) {
        viewModelScope.launch { playerGateway.skipToQueueIndex(index) }
    }

    fun removeFromQueue(index: Int) {
        viewModelScope.launch { playerGateway.removeFromQueue(index) }
    }

    fun setSleepTimerMinutes(minutes: Int) {
        viewModelScope.launch { playerGateway.setSleepTimerMinutes(minutes) }
    }

    fun setSleepAfterCurrentTrack() {
        viewModelScope.launch { playerGateway.setSleepAfterCurrentTrack() }
    }

    fun cancelSleepTimer() {
        viewModelScope.launch { playerGateway.cancelSleepTimer() }
    }
}
