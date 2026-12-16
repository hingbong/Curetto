package app.curetto.player.core.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.util.Log
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import app.curetto.player.core.database.dao.PlayEventDao
import app.curetto.player.core.model.PlayOrderMode
import app.curetto.player.core.model.PlaybackState
import app.curetto.player.core.model.PlayerGateway
import app.curetto.player.core.model.RepeatMode
import app.curetto.player.core.model.TrackSummary
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * UI-facing implementation of [PlayerGateway]. It never touches ExoPlayer directly: all
 * commands and state observation go through a lazily connected Media3 [MediaController].
 *
 * Every controller interaction is marshalled onto the main thread because Media3 requires it.
 * The queue is mirrored from the controller's media items, with a small side map of the full
 * [TrackSummary] objects that were handed to [playTracks]/[enqueueNext]; if an item is not in
 * that map (for example when the queue was changed through another controller) it is
 * reconstructed from the MediaItem metadata and extras.
 */
@Singleton
class PlayerGatewayImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sleepTimerCoordinator: SleepTimerCoordinator,
    private val playEventDao: PlayEventDao
) : PlayerGateway {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val connectMutex = Mutex()
    private val knownTracks = HashMap<String, TrackSummary>()
    private var currentController: MediaController? = null
    private val mutablePlayerState = MutableStateFlow(PlaybackState())
    private val smartQueueRanker = SmartQueueRanker()
    private var originalQueue: List<TrackSummary> = emptyList()
    private var currentOrderMode: PlayOrderMode = PlayOrderMode.SEQUENTIAL

    override val playbackState: StateFlow<PlaybackState> =
        combine(mutablePlayerState, sleepTimerCoordinator.state) { state, sleepTimer ->
            state.copy(sleepTimer = sleepTimer)
        }.stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = mutablePlayerState.value.copy(
                sleepTimer = sleepTimerCoordinator.state.value
            )
        )

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            val controller = currentController ?: return
            if (player !== controller) return
            val queueChanged = events.contains(Player.EVENT_TIMELINE_CHANGED) ||
                events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)
            refreshState(controller, rebuildQueue = queueChanged)
        }
    }

    private val controllerListener = object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) {
            if (currentController === controller) {
                currentController = null
                knownTracks.clear()
                originalQueue = emptyList()
                currentOrderMode = PlayOrderMode.SEQUENTIAL
                mutablePlayerState.value = PlaybackState()
            }
        }
    }

    init {
        scope.launch {
            while (isActive) {
                delay(POSITION_POLL_INTERVAL_MS)
                val controller = currentController
                if (controller != null && controller.isPlaying) {
                    refreshState(controller, rebuildQueue = false)
                }
            }
        }
    }

    override suspend fun playTracks(
        tracks: List<TrackSummary>,
        startIndex: Int,
        isManualSelection: Boolean,
        orderMode: PlayOrderMode?
    ) {
        if (tracks.isEmpty()) return
        withContext(Dispatchers.Main.immediate) {
            val controller = connectedController() ?: return@withContext
            val mode = orderMode ?: currentOrderMode
            val safeStartIndex = startIndex.coerceIn(0, tracks.lastIndex)
            originalQueue = tracks
            currentOrderMode = mode
            knownTracks.clear()
            tracks.forEach { track ->
                knownTracks[track.fileId.toString()] = track
            }
            val orderedTracks = when (mode) {
                PlayOrderMode.SEQUENTIAL -> tracks
                PlayOrderMode.SHUFFLE -> {
                    val selected = tracks[safeStartIndex]
                    val remaining = tracks.filterIndexed { index, _ -> index != safeStartIndex }
                    listOf(selected) + remaining.shuffled()
                }
                PlayOrderMode.SMART_PICK -> {
                    val selected = tracks[safeStartIndex]
                    val remaining = tracks.filterIndexed { index, _ -> index != safeStartIndex }
                    val signals = playEventDao.getSmartPickSignals()
                    listOf(selected) + smartQueueRanker.rank(remaining, signals)
                }
            }
            val start = if (mode == PlayOrderMode.SEQUENTIAL) safeStartIndex else 0
            if (isManualSelection) controller.markManualSelection()
            controller.shuffleModeEnabled = false
            controller.setMediaItems(orderedTracks.map { track -> track.toMediaItem() }, start, 0L)
            controller.prepare()
            controller.play()
            refreshState(controller, rebuildQueue = true)
        }
    }

    override suspend fun playRandom(tracks: List<TrackSummary>, smartPick: Boolean) {
        if (tracks.isEmpty()) return
        val mode = if (smartPick) PlayOrderMode.SMART_PICK else PlayOrderMode.SHUFFLE
        val startIndex = if (smartPick) {
            val signals = playEventDao.getSmartPickSignals()
            val topTrack = smartQueueRanker.rank(tracks, signals).firstOrNull() ?: tracks.first()
            tracks.indexOfFirst { it.fileId == topTrack.fileId }.coerceAtLeast(0)
        } else {
            Random.nextInt(tracks.size)
        }
        playTracks(
            tracks = tracks,
            startIndex = startIndex,
            isManualSelection = false,
            orderMode = mode
        )
    }

    override suspend fun togglePlayPause() {
        withContext(Dispatchers.Main.immediate) {
            val controller = connectedController() ?: return@withContext
            val activelyPlaying = controller.playWhenReady &&
                controller.playbackState != Player.STATE_ENDED &&
                controller.playbackState != Player.STATE_IDLE
            if (activelyPlaying) {
                controller.pause()
            } else {
                if (controller.playbackState == Player.STATE_IDLE) {
                    controller.prepare()
                }
                val ended = controller.playbackState == Player.STATE_ENDED
                if (ended && controller.mediaItemCount > 0) {
                    controller.seekTo(controller.currentMediaItemIndex.coerceAtLeast(0), 0L)
                }
                controller.play()
            }
            refreshState(controller, rebuildQueue = false)
        }
    }

    override suspend fun seekTo(positionMs: Long) {
        withContext(Dispatchers.Main.immediate) {
            val controller = connectedController() ?: return@withContext
            controller.seekTo(positionMs.coerceAtLeast(0L))
            refreshState(controller, rebuildQueue = false)
        }
    }

    override suspend fun skipNext() {
        withContext(Dispatchers.Main.immediate) {
            val controller = connectedController() ?: return@withContext
            controller.seekToNext()
            refreshState(controller, rebuildQueue = false)
        }
    }

    override suspend fun skipPrevious() {
        withContext(Dispatchers.Main.immediate) {
            val controller = connectedController() ?: return@withContext
            controller.seekToPrevious()
            refreshState(controller, rebuildQueue = false)
        }
    }

    override suspend fun skipToQueueIndex(index: Int) {
        withContext(Dispatchers.Main.immediate) {
            val controller = connectedController() ?: return@withContext
            if (index in 0 until controller.mediaItemCount) {
                controller.markManualSelection()
                controller.seekTo(index, 0L)
                controller.play()
                refreshState(controller, rebuildQueue = false)
            }
        }
    }

    override suspend fun setShuffle(enabled: Boolean) {
        setPlayOrderMode(
            if (enabled) PlayOrderMode.SHUFFLE else PlayOrderMode.SEQUENTIAL
        )
    }

    override suspend fun setPlayOrderMode(mode: PlayOrderMode) {
        withContext(Dispatchers.Main.immediate) {
            val controller = connectedController() ?: return@withContext
            if (mode == currentOrderMode) {
                refreshState(controller, rebuildQueue = false)
                return@withContext
            }
            currentOrderMode = mode
            if (controller.mediaItemCount > 0) {
                reorderLiveQueue(controller, mode)
            }
            controller.shuffleModeEnabled = false
            refreshState(controller, rebuildQueue = true)
        }
    }

    override suspend fun cyclePlayOrderMode() {
        val nextMode = withContext(Dispatchers.Main.immediate) {
            when (currentOrderMode) {
                PlayOrderMode.SEQUENTIAL -> PlayOrderMode.SHUFFLE
                PlayOrderMode.SHUFFLE -> PlayOrderMode.SMART_PICK
                PlayOrderMode.SMART_PICK -> PlayOrderMode.SEQUENTIAL
            }
        }
        setPlayOrderMode(nextMode)
    }

    override suspend fun cycleRepeatMode() {
        withContext(Dispatchers.Main.immediate) {
            val controller = connectedController() ?: return@withContext
            val nextMode = when (controller.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
            controller.repeatMode = nextMode
            refreshState(controller, rebuildQueue = false)
        }
    }

    override suspend fun enqueueNext(track: TrackSummary) {
        withContext(Dispatchers.Main.immediate) {
            val controller = connectedController() ?: return@withContext
            val count = controller.mediaItemCount
            val insertIndex = if (count == 0) {
                0
            } else {
                (controller.currentMediaItemIndex + 1).coerceIn(0, count)
            }
            knownTracks[track.fileId.toString()] = track
            if (originalQueue.isEmpty() && count > 0) {
                originalQueue = buildQueue(controller, count)
            }
            val currentId = mutablePlayerState.value.currentTrack?.fileId
            val anchorIndex = originalQueue.indexOfFirst { it.fileId == currentId }
            originalQueue = if (anchorIndex >= 0) {
                originalQueue.toMutableList().apply { add(anchorIndex + 1, track) }
            } else {
                originalQueue + track
            }
            controller.addMediaItem(insertIndex, track.toMediaItem())
            refreshState(controller, rebuildQueue = true)
        }
    }

    override suspend fun removeFromQueue(index: Int) {
        withContext(Dispatchers.Main.immediate) {
            val controller = connectedController() ?: return@withContext
            if (index in 0 until controller.mediaItemCount) {
                val removedMediaId = controller.getMediaItemAt(index).mediaId
                controller.removeMediaItem(index)
                originalQueue = originalQueue.filterNot { it.fileId.toString() == removedMediaId }
                refreshState(controller, rebuildQueue = true)
            }
        }
    }

    override suspend fun setSleepTimerMinutes(minutes: Int) {
        withContext(Dispatchers.Main.immediate) {
            sleepTimerCoordinator.setTimerMinutes(minutes)
        }
    }

    override suspend fun setSleepAfterCurrentTrack() {
        withContext(Dispatchers.Main.immediate) {
            sleepTimerCoordinator.setStopAfterCurrentTrack()
        }
    }

    override suspend fun cancelSleepTimer() {
        withContext(Dispatchers.Main.immediate) {
            sleepTimerCoordinator.cancel()
        }
    }

    /**
     * Must be called on the main thread. Returns the connected controller, connecting (and
     * thereby starting/binding the playback service) on first use.
     */
    private suspend fun connectedController(): MediaController? {
        currentController?.let { return it }
        return connectMutex.withLock {
            currentController ?: connectController()?.also { controller ->
                currentController = controller
                refreshState(controller, rebuildQueue = true)
            }
        }
    }

    private suspend fun connectController(): MediaController? {
        val token = SessionToken(
            context,
            ComponentName(context, CurettoPlaybackService::class.java)
        )
        return try {
            val controller = MediaController.Builder(context, token)
                .setListener(controllerListener)
                .buildAsync()
                .await()
            controller.addListener(playerListener)
            controller
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            Log.w(TAG, "Unable to connect to CurettoPlaybackService", error)
            null
        }
    }

    private fun refreshState(controller: MediaController, rebuildQueue: Boolean) {
        val count = controller.mediaItemCount
        val previousQueue = mutablePlayerState.value.queue
        val queue = if (rebuildQueue || previousQueue.size != count) {
            buildQueue(controller, count)
        } else {
            previousQueue
        }
        if (originalQueue.isEmpty() && queue.isNotEmpty()) {
            originalQueue = queue
        }
        val currentIndex = if (count == 0) -1 else controller.currentMediaItemIndex
        val currentTrack = queue.getOrNull(currentIndex)
        val durationMs = controller.duration.takeIf { it > 0L } ?: currentTrack?.durationMs ?: 0L
        val positionMs = if (currentIndex >= 0) {
            controller.currentPosition.coerceAtLeast(0L)
        } else {
            0L
        }
        mutablePlayerState.value = PlaybackState(
            currentTrack = currentTrack,
            queue = queue,
            currentIndex = currentIndex,
            isPlaying = controller.isPlaying,
            positionMs = positionMs,
            durationMs = durationMs,
            playOrderMode = currentOrderMode,
            shuffleEnabled = currentOrderMode != PlayOrderMode.SEQUENTIAL,
            repeatMode = controller.repeatMode.toDomainRepeatMode()
        )
    }

    private suspend fun reorderLiveQueue(controller: MediaController, mode: PlayOrderMode) {
        val count = controller.mediaItemCount
        if (count <= 0) return
        val currentIdx = controller.currentMediaItemIndex.coerceIn(0, count - 1)
        val visibleQueue = buildQueue(controller, count)
        val currentTrack = visibleQueue.getOrNull(currentIdx) ?: return
        val currentFileId = currentTrack.fileId
        if (mode == PlayOrderMode.SEQUENTIAL) {
            val originalIndex = originalQueue.indexOfFirst { it.fileId == currentFileId }
            if (originalIndex < 0) return
            if (currentIdx + 1 < count) controller.removeMediaItems(currentIdx + 1, count)
            if (currentIdx > 0) controller.removeMediaItems(0, currentIdx)
            val before = originalQueue.subList(0, originalIndex)
            val after = originalQueue.subList(originalIndex + 1, originalQueue.size)
            if (before.isNotEmpty()) {
                controller.addMediaItems(0, before.map { it.toMediaItem() })
            }
            if (after.isNotEmpty()) {
                controller.addMediaItems(after.map { it.toMediaItem() })
            }
            return
        }
        if (currentIdx > 0) controller.removeMediaItems(0, currentIdx)
        val remainingCount = controller.mediaItemCount
        if (remainingCount > 1) controller.removeMediaItems(1, remainingCount)
        val candidates = originalQueue.filter { it.fileId != currentFileId }
        if (candidates.isEmpty()) return
        val ordered = when (mode) {
            PlayOrderMode.SHUFFLE -> candidates.shuffled()
            PlayOrderMode.SMART_PICK -> {
                val signals = playEventDao.getSmartPickSignals()
                smartQueueRanker.rank(candidates, signals)
            }
            PlayOrderMode.SEQUENTIAL -> emptyList()
        }
        if (ordered.isNotEmpty()) {
            ordered.forEach { track -> knownTracks[track.fileId.toString()] = track }
            controller.addMediaItems(ordered.map { it.toMediaItem() })
        }
    }

    private suspend fun MediaController.markManualSelection() {
        try {
            sendCustomCommand(
                SessionCommand(CMD_MARK_MANUAL_SELECTION, Bundle.EMPTY),
                Bundle.EMPTY
            ).await()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            Log.w(TAG, "Unable to mark manual selection", error)
        }
    }

    private fun buildQueue(controller: MediaController, count: Int): List<TrackSummary> =
        (0 until count).map { index ->
            val mediaItem = controller.getMediaItemAt(index)
            knownTracks[mediaItem.mediaId] ?: mediaItem.toFallbackTrackSummary()
        }

    private fun Int.toDomainRepeatMode(): RepeatMode = when (this) {
        Player.REPEAT_MODE_ALL -> RepeatMode.ALL
        Player.REPEAT_MODE_ONE -> RepeatMode.ONE
        else -> RepeatMode.OFF
    }

    private companion object {
        const val TAG = "PlayerGateway"
        const val POSITION_POLL_INTERVAL_MS = 500L
    }
}
