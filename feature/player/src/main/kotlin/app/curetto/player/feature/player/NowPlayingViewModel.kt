package app.curetto.player.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.PlaybackState
import app.curetto.player.core.model.PlayerGateway
import app.curetto.player.core.model.TrackDetail
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class NowPlayingViewModel @Inject constructor(
    private val playerGateway: PlayerGateway,
    private val libraryRepository: LibraryRepository
) : ViewModel() {

    val playbackState: StateFlow<PlaybackState> = playerGateway.playbackState

    private val _trackDetail = MutableStateFlow<TrackDetail?>(null)

    private val currentFileId = playerGateway.playbackState.map { it.currentTrack?.fileId }
        .distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    val lyrics: StateFlow<List<LrcLine>> = currentFileId
        .onEach { fileId ->
            val detail = _trackDetail.value
            if (detail != null && detail.summary.fileId != fileId) {
                _trackDetail.value = null
            }
        }
        .mapLatest { fileId ->
            if (fileId == null) {
                emptyList()
            } else {
                runCatching { libraryRepository.getTrackLyrics(fileId) }
                    .getOrDefault(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val trackDetail: StateFlow<TrackDetail?> =
        combine(_trackDetail, currentFileId) { detail, fileId ->
            detail?.takeIf { it.summary.fileId == fileId }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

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
