package app.curetto.player.core.playback

import app.curetto.player.core.model.PlayEndReason
import app.curetto.player.core.model.PlayEventRecord
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.ReceiveChannel

internal suspend fun drainPlayEvents(
    events: ReceiveChannel<PlayEventRecord>,
    onFailure: (Exception) -> Unit,
    write: suspend (PlayEventRecord) -> Unit
) {
    for (event in events) {
        try {
            write(event)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onFailure(e)
        }
    }
}

/** Checkpoints and the final record share one UUID for each playback session. */
class PlayEventTracker(
    private val elapsedRealtimeMs: () -> Long,
    private val currentTimeMs: () -> Long,
    private val onRecord: (PlayEventRecord) -> Unit,
    private val zoneIdProvider: () -> ZoneId = { ZoneId.systemDefault() },
    private val newEventUuid: () -> String = { UUID.randomUUID().toString() }
) {
    constructor(
        elapsedRealtimeMs: () -> Long,
        currentTimeMs: () -> Long,
        onRecord: (PlayEventRecord) -> Unit,
        zoneId: ZoneId,
        newEventUuid: () -> String = { UUID.randomUUID().toString() }
    ) : this(
        elapsedRealtimeMs = elapsedRealtimeMs,
        currentTimeMs = currentTimeMs,
        onRecord = onRecord,
        zoneIdProvider = { zoneId },
        newEventUuid = newEventUuid
    )
    private var pendingSnapshot: PlaybackTrackSnapshot? = null
    private var pendingManualSelection: Boolean = false
    private var activeSession: ActiveSession? = null
    private var listeningSinceMs: Long? = null
    private var playing: Boolean = false

    /**
     * Reports the track now selected by the player, or `null` when the queue became empty.
     * Finalizes the previous session (if one is active) and arms the next one.
     */
    fun onTrackChanged(
        snapshot: PlaybackTrackSnapshot?,
        isManualSelection: Boolean = false,
        previousEndReason: PlayEndReason = PlayEndReason.UNKNOWN
    ) {
        finalizeActive(previousEndReason)
        pendingSnapshot = snapshot
        pendingManualSelection = snapshot != null && isManualSelection
        if (snapshot != null && playing) {
            startSession(snapshot)
        }
    }

    /** Marks the currently armed or active session as initiated by the user. */
    fun markCurrentSessionManual() {
        val session = activeSession
        if (session != null) {
            session.isManualSelection = true
        } else if (pendingSnapshot != null) {
            pendingManualSelection = true
        }
    }

    /** Reports a change of [androidx.media3.common.Player.isPlaying]. */
    fun onPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) {
            playing = true
            val session = activeSession
            if (session != null) {
                if (listeningSinceMs == null) {
                    listeningSinceMs = elapsedRealtimeMs()
                }
            } else {
                val pending = pendingSnapshot
                if (pending != null) {
                    startSession(pending)
                }
            }
        } else {
            if (playing) {
                flushListening()
                playing = false
            }
            listeningSinceMs = null
            val session = activeSession
            if (session != null && session.listenedMs == 0L) {
                // Discard a zero-listened session so a pause right after transition cannot stamp
                // startedAtMs/hourOfDay long before audible listening resumes.
                pendingSnapshot = session.snapshot
                pendingManualSelection = pendingManualSelection || session.isManualSelection
                activeSession = null
            } else if (session != null) {
                checkpointIfQualified()
            }
        }
    }

    fun nextCheckpointDelayMs(intervalMs: Long): Long? {
        val session = activeSession ?: return null
        if (!playing) return null
        flushListening()
        val target = if (session.eventUuid == null) {
            PlayValidity.thresholdMs(session.snapshot.durationMs)
        } else {
            session.lastCheckpointedListenedMs + intervalMs
        }
        return (target - session.listenedMs).coerceAtLeast(1L)
    }

    /**
     * Emits an intermediate checkpoint once the active session qualifies as a valid play so an
     * abrupt process kill cannot lose it. Later checkpoints and finalization reuse the same
     * `eventUuid` so storage updates that single row in place.
     */
    fun checkpointIfQualified() {
        val session = activeSession ?: return
        if (playing) {
            flushListening()
        }
        val listenedMs = session.listenedMs
        val trackDurationMs = session.snapshot.durationMs.coerceAtLeast(0L)
        if (!PlayValidity.isValidPlayback(listenedMs, trackDurationMs)) return
        if (listenedMs <= session.lastCheckpointedListenedMs) return
        val eventUuid = session.eventUuid ?: newEventUuid().also { session.eventUuid = it }
        session.lastCheckpointedListenedMs = listenedMs
        onRecord(
            buildRecord(
                session = session,
                eventUuid = eventUuid,
                endReason = PlayEndReason.STOPPED,
                isValidPlay = true
            )
        )
    }

    /**
     * Backfills a missing (`<= 0L`) track duration once the player resolves it, so short-track
     * validity is evaluated against the real duration rather than treating it as unknown.
     */
    fun onDurationResolved(durationMs: Long) {
        if (durationMs <= 0L) return
        val session = activeSession
        if (session != null && session.snapshot.durationMs <= 0L) {
            session.snapshot = session.snapshot.copy(durationMs = durationMs)
        }
        val pending = pendingSnapshot
        if (pending != null && pending.durationMs <= 0L) {
            pendingSnapshot = pending.copy(durationMs = durationMs)
        }
    }

    /**
     * Reports a seek/discontinuity. It must never split the session or add the seeked-to
     * position; it only closes the current monotonic interval so the gap around the seek is not
     * counted if the player leaves the playing state. While still playing, [flushListening]
     * advances the anchor in place and intentionally acts as a continuity checkpoint.
     */
    fun onSeek() {
        if (playing && activeSession != null) {
            flushListening()
        }
    }

    /** Reports natural end of playback, stop or a player error. */
    fun onPlaybackStopped(endReason: PlayEndReason = PlayEndReason.STOPPED) {
        finalizeActive(endReason)
    }

    /** Reports service destruction. Safe to call multiple times; never records twice. */
    fun onDestroy(endReason: PlayEndReason = PlayEndReason.STOPPED) {
        finalizeActive(endReason)
    }

    private fun startSession(snapshot: PlaybackTrackSnapshot) {
        activeSession = ActiveSession(
            snapshot = snapshot,
            startedAtMs = currentTimeMs(),
            isManualSelection = pendingManualSelection
        )
        pendingManualSelection = false
        listeningSinceMs = if (playing) elapsedRealtimeMs() else null
    }

    private fun flushListening() {
        val session = activeSession ?: return
        val since = listeningSinceMs ?: return
        val now = elapsedRealtimeMs()
        if (now > since) {
            session.listenedMs += now - since
        }
        listeningSinceMs = if (playing) now else null
    }

    private fun finalizeActive(endReason: PlayEndReason) {
        flushListening()
        val session = activeSession ?: return
        activeSession = null
        listeningSinceMs = null
        val listenedMs = session.listenedMs
        if (listenedMs <= 0L) return
        val snapshot = session.snapshot
        val trackDurationMs = snapshot.durationMs.coerceAtLeast(0L)
        val isValidPlay = PlayValidity.isValidPlayback(listenedMs, trackDurationMs)
        val isExplicitSkip = endReason == PlayEndReason.SKIPPED &&
            listenedMs >= MIN_EXPLICIT_SKIP_MS
        if (!isValidPlay && !session.isManualSelection && !isExplicitSkip &&
            listenedMs < MIN_TRANSIENT_NON_MANUAL_MS
        ) {
            return
        }
        val eventUuid = session.eventUuid ?: newEventUuid()
        onRecord(
            buildRecord(
                session = session,
                eventUuid = eventUuid,
                endReason = endReason,
                isValidPlay = isValidPlay
            )
        )
    }

    private fun buildRecord(
        session: ActiveSession,
        eventUuid: String,
        endReason: PlayEndReason,
        isValidPlay: Boolean
    ): PlayEventRecord {
        val snapshot = session.snapshot
        val trackDurationMs = snapshot.durationMs.coerceAtLeast(0L)
        return PlayEventRecord(
            eventUuid = eventUuid,
            trackFingerprint = snapshot.trackFingerprint,
            semanticKey = snapshot.semanticKey,
            titleSnapshot = snapshot.title,
            albumKeySnapshot = snapshot.albumKey,
            albumNameSnapshot = snapshot.albumName,
            artistsSnapshot = snapshot.artists,
            startedAtMs = session.startedAtMs,
            hourOfDay = Instant.ofEpochMilli(session.startedAtMs).atZone(zoneIdProvider()).hour,
            listenedMs = session.listenedMs,
            trackDurationMs = trackDurationMs,
            isValidPlay = isValidPlay,
            isHiRes = snapshot.isHiRes,
            isManualSelection = session.isManualSelection,
            endReason = endReason
        )
    }

    private class ActiveSession(
        var snapshot: PlaybackTrackSnapshot,
        val startedAtMs: Long,
        isManualSelection: Boolean = false,
        var listenedMs: Long = 0L,
        var eventUuid: String? = null,
        var lastCheckpointedListenedMs: Long = -1L
    ) {
        var isManualSelection: Boolean = isManualSelection
    }

    private companion object {
        const val MIN_TRANSIENT_NON_MANUAL_MS = 2_000L
        const val MIN_EXPLICIT_SKIP_MS = 500L
    }
}
