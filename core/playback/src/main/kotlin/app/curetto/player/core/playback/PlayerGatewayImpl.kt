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
import app.curetto.player.core.database.dao.TrackDao
import app.curetto.player.core.database.toSummary
import app.curetto.player.core.datastore.LocalDeviceStateStore
import app.curetto.player.core.datastore.SavedPlaybackQueue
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.guava.await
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
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class PlayerGatewayImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sleepTimerCoordinator: SleepTimerCoordinator,
    private val playEventDao: PlayEventDao,
    private val trackDao: TrackDao,
    private val localDeviceStateStore: LocalDeviceStateStore
) : PlayerGateway {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val connectMutex = Mutex()
    private val persistMutex = Mutex()
    private val knownTracks = HashMap<String, TrackSummary>()
    private var currentController: MediaController? = null
    private val mutablePlayerState = MutableStateFlow(PlaybackState())
    private val smartQueueRanker = SmartQueueRanker()
    private var originalQueue: List<TrackSummary> = emptyList()
    private var currentOrderMode: PlayOrderMode = PlayOrderMode.SEQUENTIAL
    private var pendingRestoredQueue: Boolean = false
    private var hasLocalQueueInteraction: Boolean = false
    private var lastPersistedQueueIds: List<Long> = emptyList()
    private var lastPersistedCurrentFileId: Long? = null
    private var lastPersistedOrderMode: PlayOrderMode? = null
    private var lastPersistedRepeatMode: RepeatMode? = null
    private var lastPersistedQueue: List<TrackSummary>? = null

    private val hasPlaybackSubscribers = MutableStateFlow(false)

    override val playbackState: StateFlow<PlaybackState> =
        combine(mutablePlayerState, sleepTimerCoordinator.state) { state, sleepTimer ->
            state.copy(sleepTimer = sleepTimer)
        }.onStart {
            hasPlaybackSubscribers.value = true
        }.onCompletion {
            hasPlaybackSubscribers.value = false
        }.stateIn(
            scope = scope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = mutablePlayerState.value.copy(
                sleepTimer = sleepTimerCoordinator.state.value
            )
        )

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            val controller = currentController ?: return
            if (player !== controller) return
            val queueChanged = events.contains(Player.EVENT_TIMELINE_CHANGED)
            refreshState(controller, rebuildQueue = queueChanged)
        }
    }

    private val controllerListener = object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) {
            if (currentController === controller) {
                currentController = null
                pendingRestoredQueue = false
                knownTracks.clear()
                originalQueue = emptyList()
                currentOrderMode = PlayOrderMode.SEQUENTIAL
                mutablePlayerState.value = PlaybackState()
            }
        }
    }

    init {
        scope.launch {
            combine(
                mutablePlayerState.map { state -> state.isPlaying }.distinctUntilChanged(),
                hasPlaybackSubscribers
            ) { isPlaying, subscribed -> isPlaying && subscribed }
                .distinctUntilChanged()
                .flatMapLatest { active ->
                    if (active) positionTicker() else emptyFlow<Unit>()
                }
                .collect {
                    val controller = currentController ?: return@collect
                    if (controller.isPlaying) {
                        refreshState(controller, rebuildQueue = false)
                    }
                }
        }
        scope.launch {
            restoreLastQueue()
        }
    }

    private fun positionTicker(): Flow<Unit> = flow {
        while (true) {
            emit(Unit)
            delay(POSITION_POLL_INTERVAL_MS)
        }
    }

    private suspend fun restoreLastQueue() {
        val saved = withContext(Dispatchers.IO) {
            localDeviceStateStore.getLastPlaybackQueue()
        } ?: return
        if (hasLocalQueueInteraction ||
            currentController != null ||
            mutablePlayerState.value.queue.isNotEmpty()
        ) {
            return
        }
        val restoredQueue = withContext(Dispatchers.IO) {
            val byId = trackDao.getAllTrackProjections()
                .associateBy { projection -> projection.fileId }
            saved.fileIds.mapNotNull { fileId -> byId[fileId]?.toSummary() }
        }
        if (restoredQueue.isEmpty()) {
            if (!hasLocalQueueInteraction &&
                currentController == null &&
                mutablePlayerState.value.queue.isEmpty()
            ) {
                withContext(Dispatchers.IO) {
                    localDeviceStateStore.saveLastPlaybackQueue(null)
                }
            }
            return
        }
        if (hasLocalQueueInteraction ||
            currentController != null ||
            mutablePlayerState.value.queue.isNotEmpty()
        ) {
            return
        }
        val orderMode = PlayOrderMode.entries.firstOrNull { it.name == saved.playOrderMode }
            ?: PlayOrderMode.SEQUENTIAL
        val repeatMode = RepeatMode.entries.firstOrNull { it.name == saved.repeatMode }
            ?: RepeatMode.OFF
        val resolvedIndex = restoredQueue
            .indexOfFirst { it.fileId == saved.currentFileId }
            .takeIf { it >= 0 }
            ?: 0
        val currentTrack = restoredQueue[resolvedIndex]
        knownTracks.clear()
        restoredQueue.forEach { track ->
            knownTracks[track.fileId.toString()] = track
        }
        originalQueue = restoredQueue
        currentOrderMode = orderMode
        pendingRestoredQueue = true
        lastPersistedQueueIds = restoredQueue.map { it.fileId }
        lastPersistedCurrentFileId = currentTrack.fileId
        lastPersistedOrderMode = orderMode
        lastPersistedRepeatMode = repeatMode
        lastPersistedQueue = restoredQueue
        mutablePlayerState.value = PlaybackState(
            currentTrack = currentTrack,
            queue = restoredQueue,
            currentIndex = resolvedIndex,
            isPlaying = false,
            positionMs = 0L,
            durationMs = currentTrack.durationMs,
            repeatMode = repeatMode,
            playOrderMode = orderMode,
            shuffleEnabled = orderMode != PlayOrderMode.SEQUENTIAL
        )
    }

    override suspend fun playTracks(
        tracks: List<TrackSummary>,
        startIndex: Int,
        isManualSelection: Boolean,
        orderMode: PlayOrderMode?
    ) {
        if (tracks.isEmpty()) return
        val snapshotTracks = tracks.toList()
        withContext(Dispatchers.Main.immediate) {
            hasLocalQueueInteraction = true
            pendingRestoredQueue = false
            val controller = connectedController(hydrateRestored = false)
                ?: return@withContext
            val mode = orderMode ?: currentOrderMode
            val safeStartIndex = startIndex.coerceIn(0, snapshotTracks.lastIndex)
            val prepared = withContext(Dispatchers.Default) {
                val orderedTracks = when (mode) {
                    PlayOrderMode.SEQUENTIAL -> snapshotTracks
                    PlayOrderMode.SHUFFLE -> {
                        val selected = snapshotTracks[safeStartIndex]
                        val remaining = snapshotTracks.filterIndexed { index, _ ->
                            index != safeStartIndex
                        }
                        listOf(selected) + remaining.shuffled()
                    }
                    PlayOrderMode.SMART_PICK -> {
                        val selected = snapshotTracks[safeStartIndex]
                        val remaining = snapshotTracks.filterIndexed { index, _ ->
                            index != safeStartIndex
                        }
                        val signals = playEventDao.getSmartPickSignals()
                        listOf(selected) + smartQueueRanker.rank(remaining, signals)
                    }
                }
                val start = if (mode == PlayOrderMode.SEQUENTIAL) safeStartIndex else 0
                orderedTracks.map { track -> track.toMediaItem() } to start
            }
            val mediaItems = prepared.first
            val start = prepared.second
            originalQueue = snapshotTracks
            currentOrderMode = mode
            knownTracks.clear()
            snapshotTracks.forEach { track ->
                knownTracks[track.fileId.toString()] = track
            }
            if (isManualSelection) controller.markManualSelection()
            controller.shuffleModeEnabled = false
            controller.setMediaItems(mediaItems, start, 0L)
            controller.prepare()
            controller.play()
            refreshState(controller, rebuildQueue = true)
            persistSnapshot(mutablePlayerState.value)
        }
    }

    override suspend fun playRandom(tracks: List<TrackSummary>, smartPick: Boolean) {
        if (tracks.isEmpty()) return
        val snapshotTracks = tracks.toList()
        val mode = if (smartPick) PlayOrderMode.SMART_PICK else PlayOrderMode.SHUFFLE
        val startIndex = withContext(Dispatchers.Default) {
            if (smartPick) {
                val signals = playEventDao.getSmartPickSignals()
                val topTrack = smartQueueRanker.rank(snapshotTracks, signals).firstOrNull()
                    ?: snapshotTracks.first()
                snapshotTracks.indexOfFirst { it.fileId == topTrack.fileId }.coerceAtLeast(0)
            } else {
                Random.nextInt(snapshotTracks.size)
            }
        }
        playTracks(
            tracks = snapshotTracks,
            startIndex = startIndex,
            isManualSelection = false,
            orderMode = mode
        )
    }

    override suspend fun togglePlayPause() {
        withContext(Dispatchers.Main.immediate) {
            hasLocalQueueInteraction = true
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
            hasLocalQueueInteraction = true
            val controller = connectedController() ?: return@withContext
            controller.seekTo(positionMs.coerceAtLeast(0L))
            refreshState(controller, rebuildQueue = false)
        }
    }

    override suspend fun skipNext() {
        withContext(Dispatchers.Main.immediate) {
            hasLocalQueueInteraction = true
            val controller = connectedController() ?: return@withContext
            controller.seekToNext()
            refreshState(controller, rebuildQueue = false)
        }
    }

    override suspend fun skipPrevious() {
        withContext(Dispatchers.Main.immediate) {
            hasLocalQueueInteraction = true
            val controller = connectedController() ?: return@withContext
            controller.seekToPrevious()
            refreshState(controller, rebuildQueue = false)
        }
    }

    override suspend fun skipToQueueIndex(index: Int) {
        withContext(Dispatchers.Main.immediate) {
            hasLocalQueueInteraction = true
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
            hasLocalQueueInteraction = true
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
            persistSnapshot(mutablePlayerState.value)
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
            hasLocalQueueInteraction = true
            val controller = connectedController() ?: return@withContext
            val nextMode = when (controller.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
            controller.repeatMode = nextMode
            refreshState(controller, rebuildQueue = false)
            persistSnapshot(mutablePlayerState.value)
        }
    }

    override suspend fun enqueueNext(track: TrackSummary) {
        withContext(Dispatchers.Main.immediate) {
            hasLocalQueueInteraction = true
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
            persistSnapshot(mutablePlayerState.value)
        }
    }

    override suspend fun removeFromQueue(index: Int) {
        withContext(Dispatchers.Main.immediate) {
            hasLocalQueueInteraction = true
            val controller = connectedController() ?: return@withContext
            if (index in 0 until controller.mediaItemCount) {
                val removedMediaId = controller.getMediaItemAt(index).mediaId
                controller.removeMediaItem(index)
                originalQueue = originalQueue.filterNot { it.fileId.toString() == removedMediaId }
                refreshState(controller, rebuildQueue = true)
                persistSnapshot(mutablePlayerState.value)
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
    private suspend fun connectedController(hydrateRestored: Boolean = true): MediaController? {
        currentController?.let { return it }
        return connectMutex.withLock {
            val existing = currentController
            if (existing != null) return@withLock existing
            val controller = connectController() ?: return@withLock null
            if (hydrateRestored) {
                hydrateRestoredQueue(controller)
            } else {
                pendingRestoredQueue = false
            }
            if (!controller.isConnected) return@withLock null
            currentController = controller
            controller.addListener(playerListener)
            refreshState(controller, rebuildQueue = true, persist = hydrateRestored)
            controller
        }
    }

    private suspend fun hydrateRestoredQueue(controller: MediaController) {
        if (!pendingRestoredQueue) return
        if (controller.mediaItemCount > 0) {
            pendingRestoredQueue = false
            return
        }
        val restoredState = mutablePlayerState.value
        val restoredQueue = restoredState.queue
        if (restoredQueue.isEmpty()) {
            pendingRestoredQueue = false
            return
        }
        val restoreIndex = restoredState.currentIndex
        val restoreRepeatMode = restoredState.repeatMode
        val mediaItems = withContext(Dispatchers.Default) {
            restoredQueue.map { track -> track.toMediaItem() }
        }
        if (!pendingRestoredQueue || controller.mediaItemCount > 0) {
            pendingRestoredQueue = false
            return
        }
        val safeIndex = restoreIndex.coerceIn(0, mediaItems.lastIndex)
        controller.shuffleModeEnabled = false
        controller.repeatMode = restoreRepeatMode.toMedia3RepeatMode()
        controller.setMediaItems(mediaItems, safeIndex, 0L)
        controller.prepare()
        pendingRestoredQueue = false
    }

    private suspend fun connectController(): MediaController? {
        val token = SessionToken(
            context,
            ComponentName(context, CurettoPlaybackService::class.java)
        )
        return try {
            MediaController.Builder(context, token)
                .setListener(controllerListener)
                .buildAsync()
                .await()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            Log.w(TAG, "Unable to connect to CurettoPlaybackService", error)
            null
        }
    }

    private fun refreshState(
        controller: MediaController,
        rebuildQueue: Boolean,
        persist: Boolean = true
    ) {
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
        val state = PlaybackState(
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
        mutablePlayerState.value = state
        if (persist && currentController != null) {
            persistSnapshot(state)
        }
    }

    private fun persistSnapshot(state: PlaybackState) {
        if (!hasLocalQueueInteraction && currentController == null) return
        val currentId = state.currentTrack?.fileId
        val orderMode = state.playOrderMode
        val repeatMode = state.repeatMode
        if (state.queue === lastPersistedQueue) {
            if (lastPersistedQueueIds.isNotEmpty()) {
                persistCurrentAndModes(currentId, orderMode, repeatMode)
            }
            return
        }
        val ids = state.queue.map { track -> track.fileId }
        if (ids.isEmpty()) {
            lastPersistedQueue = state.queue
            if (lastPersistedQueueIds.isNotEmpty()) {
                lastPersistedQueueIds = emptyList()
                lastPersistedCurrentFileId = null
                lastPersistedOrderMode = null
                lastPersistedRepeatMode = null
                scope.launch(Dispatchers.IO) {
                    persistMutex.withLock {
                        localDeviceStateStore.saveLastPlaybackQueue(null)
                    }
                }
            }
            return
        }
        if (ids != lastPersistedQueueIds) {
            lastPersistedQueue = state.queue
            lastPersistedQueueIds = ids
            lastPersistedCurrentFileId = currentId
            lastPersistedOrderMode = orderMode
            lastPersistedRepeatMode = repeatMode
            val savedQueue = SavedPlaybackQueue(
                fileIds = ids,
                currentFileId = currentId ?: ids.first(),
                playOrderMode = orderMode.name,
                repeatMode = repeatMode.name
            )
            scope.launch(Dispatchers.IO) {
                persistMutex.withLock {
                    localDeviceStateStore.saveLastPlaybackQueue(savedQueue)
                }
            }
            return
        }
        lastPersistedQueue = state.queue
        persistCurrentAndModes(currentId, orderMode, repeatMode)
    }

    private fun persistCurrentAndModes(
        currentId: Long?,
        orderMode: PlayOrderMode,
        repeatMode: RepeatMode
    ) {
        val persistedCurrentId = currentId
        if (persistedCurrentId != null && persistedCurrentId != lastPersistedCurrentFileId) {
            lastPersistedCurrentFileId = persistedCurrentId
            scope.launch(Dispatchers.IO) {
                persistMutex.withLock {
                    localDeviceStateStore.updateLastQueueCurrentFileId(persistedCurrentId)
                }
            }
        }
        if (orderMode != lastPersistedOrderMode || repeatMode != lastPersistedRepeatMode) {
            lastPersistedOrderMode = orderMode
            lastPersistedRepeatMode = repeatMode
            scope.launch(Dispatchers.IO) {
                persistMutex.withLock {
                    localDeviceStateStore.updateLastQueueModes(orderMode.name, repeatMode.name)
                }
            }
        }
    }

    private suspend fun reorderLiveQueue(controller: MediaController, mode: PlayOrderMode) {
        val count = controller.mediaItemCount
        if (count <= 0) return
        val currentIdx = controller.currentMediaItemIndex.coerceIn(0, count - 1)
        val visibleQueue = buildQueue(controller, count)
        val currentTrack = visibleQueue.getOrNull(currentIdx) ?: return
        val currentFileId = currentTrack.fileId
        val originalSnapshot = originalQueue.toList()
        if (mode == PlayOrderMode.SEQUENTIAL) {
            val originalIndex = originalSnapshot.indexOfFirst { it.fileId == currentFileId }
            if (originalIndex < 0) return
            val before = originalSnapshot.subList(0, originalIndex)
            val after = originalSnapshot.subList(originalIndex + 1, originalSnapshot.size)
            val items = withContext(Dispatchers.Default) {
                val beforeItems = before.map { track -> track.toMediaItem() }
                val afterItems = after.map { track -> track.toMediaItem() }
                beforeItems to afterItems
            }
            if (currentController !== controller) return
            val liveCount = controller.mediaItemCount
            if (liveCount <= 0) return
            val liveIdx = controller.currentMediaItemIndex.coerceIn(0, liveCount - 1)
            if (controller.getMediaItemAt(liveIdx).mediaId != currentFileId.toString()) {
                return
            }
            if (liveIdx + 1 < liveCount) controller.removeMediaItems(liveIdx + 1, liveCount)
            if (liveIdx > 0) controller.removeMediaItems(0, liveIdx)
            val beforeItems = items.first
            val afterItems = items.second
            if (beforeItems.isNotEmpty()) {
                controller.addMediaItems(0, beforeItems)
            }
            if (afterItems.isNotEmpty()) {
                controller.addMediaItems(afterItems)
            }
            return
        }
        if (currentIdx > 0) controller.removeMediaItems(0, currentIdx)
        val remainingCount = controller.mediaItemCount
        if (remainingCount > 1) controller.removeMediaItems(1, remainingCount)
        val candidates = originalSnapshot.filter { it.fileId != currentFileId }
        if (candidates.isEmpty()) return
        val ordered = withContext(Dispatchers.Default) {
            val orderedTracks = when (mode) {
                PlayOrderMode.SHUFFLE -> candidates.shuffled()
                PlayOrderMode.SMART_PICK -> {
                    val signals = playEventDao.getSmartPickSignals()
                    smartQueueRanker.rank(candidates, signals)
                }
                PlayOrderMode.SEQUENTIAL -> emptyList()
            }
            orderedTracks to orderedTracks.map { track -> track.toMediaItem() }
        }
        val orderedTracks = ordered.first
        if (orderedTracks.isNotEmpty()) {
            orderedTracks.forEach { track -> knownTracks[track.fileId.toString()] = track }
            controller.addMediaItems(ordered.second)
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

    private fun RepeatMode.toMedia3RepeatMode(): Int = when (this) {
        RepeatMode.ALL -> Player.REPEAT_MODE_ALL
        RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        RepeatMode.OFF -> Player.REPEAT_MODE_OFF
    }

    private companion object {
        const val TAG = "PlayerGateway"
        const val POSITION_POLL_INTERVAL_MS = 500L
    }
}
