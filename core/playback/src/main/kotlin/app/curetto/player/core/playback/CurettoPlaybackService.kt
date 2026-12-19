package app.curetto.player.core.playback

import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import app.curetto.player.core.model.PlayEndReason
import app.curetto.player.core.model.PlayEventRecord
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.StatsRepository
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns the single ExoPlayer instance and exposes it to the rest of the app through Media3.
 *
 * The service keeps no UI state and no artwork cache. All playback commands arrive through
 * [MediaController][androidx.media3.session.MediaController]; the activity and feature modules
 * only talk to it through [app.curetto.player.core.model.PlayerGateway].
 */
@AndroidEntryPoint
@OptIn(UnstableApi::class)
class CurettoPlaybackService : MediaLibraryService() {
    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    @Inject
    lateinit var statsRepository: StatsRepository

    @Inject
    lateinit var sleepTimerCoordinator: SleepTimerCoordinator

    @Inject
    lateinit var sessionActivityIntentFactory: SessionActivityIntentFactory

    private lateinit var exoPlayer: ExoPlayer
    private lateinit var playEventTracker: PlayEventTracker
    private lateinit var artworkBitmapLoader: ArtworkBitmapLoader
    private var mediaSession: MediaLibrarySession? = null
    private var pendingManualSelection = false
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val eventWriterScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeEventWrites = mutableSetOf<Job>()

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val manualSelection = !isNaturalTransition(reason) && pendingManualSelection
            pendingManualSelection = false
            playEventTracker.onTrackChanged(
                mediaItem?.toPlaybackTrackSnapshot(),
                isManualSelection = manualSelection,
                previousEndReason = endReasonForTransition(reason)
            )
            if (isNaturalTransition(reason)) {
                if (sleepTimerCoordinator.consumeStopAfterCurrentTrack()) {
                    exoPlayer.pause()
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playEventTracker.onPlayingChanged(isPlaying)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                playEventTracker.onPlaybackStopped(PlayEndReason.COMPLETED)
                sleepTimerCoordinator.consumeStopAfterCurrentTrack()
            } else if (playbackState == Player.STATE_IDLE) {
                playEventTracker.onPlaybackStopped(PlayEndReason.STOPPED)
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                playEventTracker.onSeek()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        exoPlayer = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        playEventTracker = PlayEventTracker(
            elapsedRealtimeMs = { SystemClock.elapsedRealtime() },
            currentTimeMs = { System.currentTimeMillis() },
            onRecord = { record -> writePlayEvent(record) }
        )
        exoPlayer.addListener(playerListener)
        applyAudioOffloadPreference(enabled = true)
        artworkBitmapLoader = ArtworkBitmapLoader(this)
        mediaSession = MediaLibrarySession.Builder(this, exoPlayer, sessionCallback)
            .setBitmapLoader(artworkBitmapLoader)
            .setSessionActivity(sessionActivityIntentFactory.createNowPlayingPendingIntent())
            .build()
        setMediaNotificationProvider(createNotificationProvider())
        observePreferences()
        observeSleepTimer()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        mediaSession

    override fun onDestroy() {
        playEventTracker.onDestroy()
        sleepTimerCoordinator.cancel()
        serviceScope.cancel()
        exoPlayer.removeListener(playerListener)
        mediaSession?.release()
        mediaSession = null
        artworkBitmapLoader.release()
        exoPlayer.release()
        finishEventWrites()
        super.onDestroy()
    }

    private val sessionCallback = object : MediaLibrarySession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val sessionCommands = MediaSession.ConnectionResult
                .DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                .buildUpon()
                .add(SessionCommand(CMD_MARK_MANUAL_SELECTION, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailableSessionCommands(sessionCommands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            if (customCommand.commandCode == SessionCommand.COMMAND_CODE_CUSTOM &&
                customCommand.customAction == CMD_MARK_MANUAL_SELECTION
            ) {
                pendingManualSelection = true
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }
    }

    private fun observePreferences() {
        serviceScope.launch {
            preferencesRepository.observePreferences()
                .map { preferences -> preferences.audioOffloading }
                .distinctUntilChanged()
                .catch { applyAudioOffloadPreference(enabled = true) }
                .collect { enabled -> applyAudioOffloadPreference(enabled) }
        }
    }

    private fun observeSleepTimer() {
        serviceScope.launch {
            sleepTimerCoordinator.expiryEvents.collect {
                // Ignore an expiry that was superseded by a new timer before it was handled.
                if (!sleepTimerCoordinator.state.value.isActive) {
                    exoPlayer.pause()
                }
            }
        }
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

    private fun createNotificationProvider(): DefaultMediaNotificationProvider {
        val provider = DefaultMediaNotificationProvider.Builder(this)
            .setNotificationId(PLAYBACK_NOTIFICATION_ID)
            .setChannelId(PLAYBACK_CHANNEL_ID)
            .setChannelName(R.string.curetto_playback_channel_name)
            .build()
        provider.setSmallIcon(R.drawable.ic_stat_curetto)
        return provider
    }

    private fun writePlayEvent(record: PlayEventRecord) {
        val job = eventWriterScope.launch {
            withContext(NonCancellable) {
                try {
                    statsRepository.recordPlayEvent(record)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Exception) {
                    Log.w(TAG, "Unable to persist play event", error)
                }
            }
        }
        synchronized(activeEventWrites) { activeEventWrites.add(job) }
        job.invokeOnCompletion {
            synchronized(activeEventWrites) { activeEventWrites.remove(job) }
        }
    }

    private fun finishEventWrites() {
        val pending = synchronized(activeEventWrites) { activeEventWrites.toList() }
        if (pending.isEmpty()) {
            eventWriterScope.cancel()
            return
        }
        eventWriterScope.launch {
            pending.forEach { job -> job.join() }
            eventWriterScope.cancel()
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

    private companion object {
        const val TAG = "CurettoPlayback"
        const val PLAYBACK_NOTIFICATION_ID = 1001
        const val PLAYBACK_CHANNEL_ID = "curetto_playback"
    }
}
