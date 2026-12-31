package app.curetto.player.core.playback

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import app.curetto.player.core.database.dao.TrackDao
import app.curetto.player.core.datastore.LocalDeviceStateStore
import app.curetto.player.core.model.PlayEndReason
import app.curetto.player.core.model.PlayEventRecord
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.SiblingArtworkResolver
import app.curetto.player.core.model.StatsRepository
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.guava.asListenableFuture
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns the single ExoPlayer instance and exposes it to the rest of the app through Media3.
 *
 * The service keeps no UI state. All playback commands arrive through
 * [MediaController][androidx.media3.session.MediaController]; the activity and feature modules
 * only talk to it through [app.curetto.player.core.model.PlayerGateway].
 *
 * It extends [MediaSessionService] rather than `MediaLibraryService` because Curetto publishes no
 * browsable content tree. SystemUI, Bluetooth AVRCP, wired media buttons and external Media3
 * controllers may connect with standard session and player commands, while custom internal
 * commands remain restricted to this app's own UID.
 */
@AndroidEntryPoint
@OptIn(UnstableApi::class, ExperimentalApi::class)
class CurettoPlaybackService : MediaSessionService() {
    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    @Inject
    lateinit var statsRepository: StatsRepository

    @Inject
    lateinit var sleepTimerCoordinator: SleepTimerCoordinator

    @Inject
    lateinit var sessionActivityIntentFactory: SessionActivityIntentFactory

    @Inject
    lateinit var localDeviceStateStore: LocalDeviceStateStore

    @Inject
    lateinit var trackDao: TrackDao

    @Inject
    lateinit var audioOutputMonitor: AudioOutputMonitor

    @Inject
    lateinit var siblingArtworkResolver: SiblingArtworkResolver

    private lateinit var exoPlayer: ExoPlayer
    private lateinit var playEventTracker: PlayEventTracker
    private lateinit var artworkBitmapLoader: ArtworkBitmapLoader
    private var mediaSession: MediaSession? = null
    private var pendingManualSelection = false
    private var pendingManualMediaId: String? = null
    private var pendingManualSelectionAtMs = 0L
    private var consecutivePlayerErrors = 0
    private val alarmManager: AlarmManager? by lazy { getSystemService(AlarmManager::class.java) }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val eventWriterScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val eventWrites = Channel<PlayEventRecord>(Channel.UNLIMITED)
    private val statePersistenceScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO.limitedParallelism(1)
    )
    private var lastStatePersistJob: Job? = null
    private var playEventCheckpointJob: Job? = null

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val manualSelection = consumePendingManualSelection(reason, mediaItem)
            if (isNaturalTransition(reason) &&
                sleepTimerCoordinator.consumeStopAfterCurrentTrack()
            ) {
                exoPlayer.pauseAtEndOfMediaItems = false
                playEventTracker.onPlaybackStopped(endReasonForTransition(reason))
                exoPlayer.pause()
                playEventTracker.onPlayingChanged(false)
                playEventTracker.onTrackChanged(
                    mediaItem?.toPlaybackTrackSnapshot(),
                    isManualSelection = false,
                    previousEndReason = PlayEndReason.UNKNOWN
                )
                persistServiceQueueState()
                return
            }
            playEventTracker.onTrackChanged(
                mediaItem?.toPlaybackTrackSnapshot(),
                isManualSelection = manualSelection,
                previousEndReason = endReasonForTransition(reason)
            )
            if (exoPlayer.isPlaying) startPlayEventCheckpoints()
            persistServiceQueueState()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady &&
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM &&
                sleepTimerCoordinator.consumeStopAfterCurrentTrack()
            ) {
                exoPlayer.pauseAtEndOfMediaItems = false
                playEventTracker.onPlaybackStopped(PlayEndReason.COMPLETED)
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                consecutivePlayerErrors = 0
                val durationMs = exoPlayer.duration
                if (durationMs > 0L) {
                    playEventTracker.onDurationResolved(durationMs)
                }
            }
            playEventTracker.onPlayingChanged(isPlaying)
            if (isPlaying) {
                startPlayEventCheckpoints()
            } else {
                stopPlayEventCheckpoints()
                persistServiceQueueState()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                consecutivePlayerErrors = 0
                val durationMs = exoPlayer.duration
                if (durationMs > 0L) {
                    playEventTracker.onDurationResolved(durationMs)
                    if (exoPlayer.isPlaying) startPlayEventCheckpoints()
                }
            } else if (playbackState == Player.STATE_ENDED) {
                playEventTracker.onPlaybackStopped(PlayEndReason.COMPLETED)
                if (sleepTimerCoordinator.consumeStopAfterCurrentTrack()) {
                    exoPlayer.pauseAtEndOfMediaItems = false
                }
            } else if (playbackState == Player.STATE_IDLE) {
                audioOutputMonitor.clear()
                playEventTracker.onPlaybackStopped(PlayEndReason.STOPPED)
            }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            mediaSession?.setMediaButtonPreferences(buildMediaButtonPreferences(repeatMode))
            persistServiceQueueState()
        }

        override fun onPlayerError(error: PlaybackException) {
            val mediaId = exoPlayer.currentMediaItem?.mediaId
            Log.w(TAG, "Playback error on mediaId=$mediaId code=${error.errorCodeName}", error)
            playEventTracker.onPlaybackStopped(PlayEndReason.STOPPED)
            val maxRetries = minOf(MAX_CONSECUTIVE_PLAYER_ERRORS, exoPlayer.mediaItemCount)
            if (exoPlayer.hasNextMediaItem() && consecutivePlayerErrors < maxRetries) {
                val shouldResume = exoPlayer.playWhenReady
                consecutivePlayerErrors += 1
                exoPlayer.seekToNextMediaItem()
                exoPlayer.prepare()
                if (shouldResume) {
                    exoPlayer.play()
                }
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                playEventTracker.onSeek()
                persistServiceQueueState()
            }
        }
    }

    private val analyticsListener = object : AnalyticsListener {
        override fun onAudioTrackInitialized(
            eventTime: AnalyticsListener.EventTime,
            audioTrackConfig: AudioSink.AudioTrackConfig
        ) {
            audioOutputMonitor.onAudioTrackInitialized(
                encoding = audioTrackConfig.encoding,
                sampleRateHz = audioTrackConfig.sampleRate,
                channelConfig = audioTrackConfig.channelConfig,
                isOffload = audioTrackConfig.offload
            )
        }

        override fun onAudioTrackReleased(
            eventTime: AnalyticsListener.EventTime,
            audioTrackConfig: AudioSink.AudioTrackConfig
        ) {
            audioOutputMonitor.onAudioTrackReleased(
                encoding = audioTrackConfig.encoding,
                sampleRateHz = audioTrackConfig.sampleRate,
                channelConfig = audioTrackConfig.channelConfig,
                isOffload = audioTrackConfig.offload
            )
        }
    }

    private val audioOffloadListener = object : ExoPlayer.AudioOffloadListener {
        override fun onSleepingForOffloadChanged(isSleepingForOffload: Boolean) {
            audioOutputMonitor.onSleepingForOffloadChanged(isSleepingForOffload)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val renderersFactory = DefaultRenderersFactory(this)
            .setEnableAudioFloatOutput(true)
        exoPlayer = ExoPlayer.Builder(this, renderersFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                true
            )
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setHandleAudioBecomingNoisy(true)
            .experimentalSetDynamicSchedulingEnabled(true)
            .build()
        eventWriterScope.launch {
            try {
                drainPlayEvents(
                    eventWrites,
                    onFailure = { Log.w(TAG, "Unable to persist play event", it) },
                    write = statsRepository::recordPlayEvent
                )
            } finally {
                eventWriterScope.cancel()
            }
        }
        playEventTracker = PlayEventTracker(
            elapsedRealtimeMs = { SystemClock.elapsedRealtime() },
            currentTimeMs = { System.currentTimeMillis() },
            onRecord = { record -> eventWrites.trySend(record) }
        )
        exoPlayer.addListener(playerListener)
        exoPlayer.addAnalyticsListener(analyticsListener)
        exoPlayer.addAudioOffloadListener(audioOffloadListener)
        applyAudioOffloadPreference(enabled = true)
        artworkBitmapLoader = ArtworkBitmapLoader(this, siblingArtworkResolver)
        mediaSession = MediaSession.Builder(this, exoPlayer)
            .setCallback(sessionCallback)
            .setMediaButtonPreferences(buildMediaButtonPreferences(exoPlayer.repeatMode))
            // Media3 asks for the same artwork on every notification update, so the loader is
            // wrapped in CacheBitmapLoader as recommended by MediaSession.Builder.setBitmapLoader.
            .setBitmapLoader(CacheBitmapLoader(artworkBitmapLoader))
            .setSessionActivity(sessionActivityIntentFactory.createNowPlayingPendingIntent())
            .build()
        mutableSessionActive.value = true
        setMediaNotificationProvider(createNotificationProvider())
        observePreferences()
        observeSleepTimer()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SLEEP_TIMER_EXPIRED) {
            if (sleepTimerCoordinator.onAlarmWakeup()) {
                exoPlayer.pause()
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onDestroy() {
        cancelSleepTimerAlarm()
        stopPlayEventCheckpoints()
        persistServiceQueueState(ignoreInternalController = true)
        playEventTracker.onDestroy()
        sleepTimerCoordinator.cancel()
        serviceScope.cancel()
        exoPlayer.removeListener(playerListener)
        exoPlayer.removeAnalyticsListener(analyticsListener)
        exoPlayer.removeAudioOffloadListener(audioOffloadListener)
        audioOutputMonitor.clear()
        mutableSessionActive.value = false
        mediaSession?.release()
        mediaSession = null
        artworkBitmapLoader.release()
        exoPlayer.release()
        eventWrites.close()
        finishStatePersistence()
        super.onDestroy()
    }

    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnectAsync(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaSession.ConnectionResult> {
            val isInternalController = controller.uid == Process.myUid()
            val sessionCommandsBuilder = MediaSession.ConnectionResult
                .DEFAULT_SESSION_COMMANDS
                .buildUpon()
                .add(SessionCommand(CMD_CYCLE_REPEAT_MODE, Bundle.EMPTY))
            if (isInternalController) {
                sessionCommandsBuilder.add(SessionCommand(CMD_MARK_MANUAL_SELECTION, Bundle.EMPTY))
            }
            val availablePlayerCommands = if (isInternalController) {
                MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
            } else {
                MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
                    .buildUpon()
                    .remove(Player.COMMAND_SET_MEDIA_ITEM)
                    .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                    .remove(Player.COMMAND_SET_SHUFFLE_MODE)
                    .build()
            }
            return CompletableDeferred(
                MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                    .setAvailableSessionCommands(sessionCommandsBuilder.build())
                    .setAvailablePlayerCommands(availablePlayerCommands)
                    .build()
            ).asListenableFuture()
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = serviceScope.future {
            val result = loadSavedPlaybackQueue(localDeviceStateStore, trackDao)
            if (result !is SavedQueueLoadResult.Restored) {
                throw UnsupportedOperationException("No saved playback queue to resume")
            }
            val restored = result.queue
            val mediaItems = withContext(Dispatchers.Default) {
                restored.queue.map { track -> track.toMediaItem() }
            }
            exoPlayer.repeatMode = restored.repeatMode.toMedia3RepeatMode()
            mediaSession.setMediaButtonPreferences(
                buildMediaButtonPreferences(exoPlayer.repeatMode)
            )
            MediaSession.MediaItemsWithStartPosition(
                mediaItems,
                restored.currentIndex,
                restored.positionMs
            )
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            if (customCommand.commandCode == SessionCommand.COMMAND_CODE_CUSTOM &&
                customCommand.customAction == CMD_CYCLE_REPEAT_MODE
            ) {
                exoPlayer.repeatMode = when (exoPlayer.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
                return CompletableDeferred(
                    SessionResult(SessionResult.RESULT_SUCCESS)
                ).asListenableFuture()
            }
            if (customCommand.commandCode == SessionCommand.COMMAND_CODE_CUSTOM &&
                customCommand.customAction == CMD_MARK_MANUAL_SELECTION
            ) {
                if (controller.uid != Process.myUid()) {
                    Log.w(TAG, "Denied $CMD_MARK_MANUAL_SELECTION from uid=${controller.uid}")
                    return CompletableDeferred(
                        SessionResult(SessionError.ERROR_PERMISSION_DENIED)
                    ).asListenableFuture()
                }
                val expectedMediaId = args.getString(ARG_EXPECTED_MEDIA_ID)
                    ?.takeIf { it.isNotBlank() }
                if (args.getBoolean(ARG_MARK_CURRENT_SESSION, false)) {
                    // Re-selecting the current item produces no transition, so the armed session
                    // has to be marked here instead of leaving the flag for the next skip.
                    val currentMediaId = exoPlayer.currentMediaItem?.mediaId
                    if (expectedMediaId == null || expectedMediaId == currentMediaId) {
                        playEventTracker.markCurrentSessionManual()
                    }
                } else {
                    pendingManualSelection = true
                    pendingManualMediaId = expectedMediaId
                    pendingManualSelectionAtMs = SystemClock.elapsedRealtime()
                }
                return CompletableDeferred(
                    SessionResult(SessionResult.RESULT_SUCCESS)
                ).asListenableFuture()
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }
    }

    private fun consumePendingManualSelection(reason: Int, mediaItem: MediaItem?): Boolean {
        val wasPending = pendingManualSelection
        val expectedMediaId = pendingManualMediaId
        val armedAtMs = pendingManualSelectionAtMs
        pendingManualSelection = false
        pendingManualMediaId = null
        pendingManualSelectionAtMs = 0L
        if (!wasPending || isNaturalTransition(reason)) return false
        val ageMs = SystemClock.elapsedRealtime() - armedAtMs
        if (ageMs > MANUAL_SELECTION_MAX_AGE_MS) return false
        return expectedMediaId == null || expectedMediaId == mediaItem?.mediaId
    }

    private fun observePreferences() {
        serviceScope.launch {
            preferencesRepository.observePreferences()
                .map { preferences -> preferences.audioOffloading }
                .distinctUntilChanged()
                .retryWhen { error, attempt ->
                    Log.w(TAG, "Unable to read the audio offload preference", error)
                    val backoffMs = minOf(
                        PREFERENCE_READ_RETRY_DELAY_MS shl attempt.coerceAtMost(4).toInt(),
                        MAX_PREFERENCE_READ_RETRY_DELAY_MS
                    )
                    delay(backoffMs)
                    true
                }
                .collect { enabled -> applyAudioOffloadPreference(enabled) }
        }
    }

    private fun observeSleepTimer() {
        serviceScope.launch {
            sleepTimerCoordinator.stopAfterCurrentTrack.collect { stopAfterCurrent ->
                exoPlayer.pauseAtEndOfMediaItems = stopAfterCurrent
            }
        }
        serviceScope.launch {
            sleepTimerCoordinator.countdownDeadlineElapsedMs.collect { deadlineElapsedMs ->
                if (deadlineElapsedMs != null) {
                    scheduleSleepTimerAlarm(deadlineElapsedMs)
                } else {
                    cancelSleepTimerAlarm()
                }
            }
        }
        serviceScope.launch {
            sleepTimerCoordinator.expiryEvents.collect {
                // Ignore an expiry superseded by a new timer, or when there is no queue to pause.
                if (!sleepTimerCoordinator.state.value.isActive && exoPlayer.mediaItemCount > 0) {
                    exoPlayer.pause()
                }
            }
        }
    }

    private fun sleepTimerPendingIntent(): PendingIntent {
        val intent = Intent(this, CurettoPlaybackService::class.java).apply {
            action = ACTION_SLEEP_TIMER_EXPIRED
        }
        return PendingIntent.getService(
            this,
            SLEEP_TIMER_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun scheduleSleepTimerAlarm(deadlineElapsedMs: Long) {
        val manager = alarmManager ?: return
        manager.setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            deadlineElapsedMs,
            sleepTimerPendingIntent()
        )
    }

    private fun cancelSleepTimerAlarm() {
        alarmManager?.cancel(sleepTimerPendingIntent())
    }

    private fun applyAudioOffloadPreference(enabled: Boolean) {
        val offloadPreferences = AudioOffloadPreferences.Builder()
            .setAudioOffloadMode(
                if (enabled) {
                    AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
                } else {
                    AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
                }
            )
            .setIsGaplessSupportRequired(enabled)
            .build()
        exoPlayer.setTrackSelectionParameters(
            exoPlayer.trackSelectionParameters.buildUpon()
                .setAudioOffloadPreferences(offloadPreferences)
                .build()
        )
    }

    private fun buildMediaButtonPreferences(repeatMode: Int): List<CommandButton> {
        val (icon, labelRes) = when (repeatMode) {
            Player.REPEAT_MODE_ALL ->
                CommandButton.ICON_REPEAT_ALL to R.string.notification_repeat_all
            Player.REPEAT_MODE_ONE ->
                CommandButton.ICON_REPEAT_ONE to R.string.notification_repeat_one
            else -> CommandButton.ICON_REPEAT_OFF to R.string.notification_repeat_off
        }
        return listOf(
            CommandButton.Builder(icon)
                .setDisplayName(getString(labelRes))
                .setSessionCommand(SessionCommand(CMD_CYCLE_REPEAT_MODE, Bundle.EMPTY))
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build()
        )
    }

    private fun createNotificationProvider(): DefaultMediaNotificationProvider {
        val provider = DefaultMediaNotificationProvider.Builder(this)
            .setNotificationId(PLAYBACK_NOTIFICATION_ID)
            .setChannelId(PLAYBACK_CHANNEL_ID)
            .setChannelName(R.string.curetto_playback_channel_name)
            .build()
        provider.setSmallIcon(R.drawable.ic_stat_curetto)
        return provider
    }

    private fun startPlayEventCheckpoints() {
        stopPlayEventCheckpoints()
        playEventCheckpointJob = serviceScope.launch {
            while (true) {
                val waitMs = playEventTracker.nextCheckpointDelayMs(
                    PLAY_EVENT_CHECKPOINT_INTERVAL_MS
                ) ?: break
                delay(waitMs)
                playEventTracker.checkpointIfQualified()
            }
        }
    }

    private fun stopPlayEventCheckpoints() {
        playEventCheckpointJob?.cancel()
        playEventCheckpointJob = null
    }

    private fun hasInternalController(): Boolean =
        mediaSession?.connectedControllers?.any { it.uid == Process.myUid() } == true

    private fun persistServiceQueueState(ignoreInternalController: Boolean = false) {
        if (!ignoreInternalController && hasInternalController()) return
        if (exoPlayer.mediaItemCount <= 0) return
        val currentFileId = exoPlayer.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        val currentIndex = exoPlayer.currentMediaItemIndex
        val repeatMode = exoPlayer.repeatMode.toDomainRepeatMode()
        val positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
        val job = statePersistenceScope.launch {
            withContext(NonCancellable) {
                try {
                    localDeviceStateStore.updateLastQueueServiceState(
                        currentFileId = currentFileId,
                        currentIndex = currentIndex,
                        repeatMode = repeatMode,
                        positionMs = positionMs
                    )
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Exception) {
                    Log.w(TAG, "Unable to persist headless playback state", error)
                }
            }
        }
        lastStatePersistJob = job
    }

    private fun finishStatePersistence() {
        val pending = lastStatePersistJob
        if (pending == null || pending.isCompleted) {
            statePersistenceScope.cancel()
            return
        }
        statePersistenceScope.launch {
            pending.join()
            statePersistenceScope.cancel()
        }
    }

    private fun isNaturalTransition(reason: Int): Boolean =
        reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
            reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT

    private fun endReasonForTransition(reason: Int): PlayEndReason = when (reason) {
        Player.MEDIA_ITEM_TRANSITION_REASON_AUTO,
        Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> PlayEndReason.COMPLETED
        Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> PlayEndReason.SKIPPED
        Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED -> PlayEndReason.REPLACED
        else -> PlayEndReason.UNKNOWN
    }

    companion object {
        private const val TAG = "CurettoPlayback"
        private const val PLAYBACK_NOTIFICATION_ID = 1001
        private const val PLAYBACK_CHANNEL_ID = "curetto_playback"
        private const val SLEEP_TIMER_REQUEST_CODE = 1002
        private const val MANUAL_SELECTION_MAX_AGE_MS = 5_000L
        private const val MAX_CONSECUTIVE_PLAYER_ERRORS = 3
        private const val PLAY_EVENT_CHECKPOINT_INTERVAL_MS = 30_000L
        private const val PREFERENCE_READ_RETRY_DELAY_MS = 1_000L
        private const val MAX_PREFERENCE_READ_RETRY_DELAY_MS = 10_000L
        private val mutableSessionActive = MutableStateFlow(false)
        internal val isSessionActive: StateFlow<Boolean> = mutableSessionActive.asStateFlow()
    }
}
