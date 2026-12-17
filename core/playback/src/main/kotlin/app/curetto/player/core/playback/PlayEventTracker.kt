package app.curetto.player.core.playback

import app.curetto.player.core.model.PlayEndReason
import app.curetto.player.core.model.PlayEventRecord
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * State machine that turns player callbacks into at most one [PlayEventRecord] per playback
 * session.
 *
 * Listening time is measured exclusively with the monotonic [elapsedRealtimeMs] clock while the
 * player reports `isPlaying == true`. Pauses and buffering do not accrue time, and seeking never
 * adds the jumped-to position (or any extra time) to the session. A session ends when the track
 * changes, repeats, playback ends or stops, or the service is destroyed.
 *
 * This class deliberately has no Android dependencies. The service supplies [elapsedRealtimeMs],
 * [currentTimeMs] and [onRecord]; unit tests drive it with fake clocks.
 */
class PlayEventTracker(
    private val elapsedRealtimeMs: () -> Long,
    private val currentTimeMs: () -> Long,
    private val onRecord: (PlayEventRecord) -> Unit,
    private val zoneId: ZoneId = ZoneId.systemDefault(),
    private val newEventUuid: () -> String = { UUID.randomUUID().toString() }
) {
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
        }
    }

    /**
     * Reports a seek/discontinuity. It must never split the session or add the seeked-to
     * position; it only closes the current monotonic interval so the gap around the seek is not
     * counted if the player stays in the playing state.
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
        if (!isValidPlay && !session.isManualSelection &&
            listenedMs < MIN_TRANSIENT_NON_MANUAL_MS
        ) {
            return
        }
        onRecord(
            PlayEventRecord(
                eventUuid = newEventUuid(),
                trackFingerprint = snapshot.trackFingerprint,
                semanticKey = snapshot.semanticKey,
                titleSnapshot = snapshot.title,
                albumKeySnapshot = snapshot.albumKey,
                albumNameSnapshot = snapshot.albumName,
                artistsSnapshot = snapshot.artists,
                startedAtMs = session.startedAtMs,
                hourOfDay = Instant.ofEpochMilli(session.startedAtMs).atZone(zoneId).hour,
                listenedMs = listenedMs,
                trackDurationMs = trackDurationMs,
                isValidPlay = isValidPlay,
                isHiRes = snapshot.isHiRes,
                isManualSelection = session.isManualSelection,
                endReason = endReason
            )
        )
    }

    private class ActiveSession(
        val snapshot: PlaybackTrackSnapshot,
        val startedAtMs: Long,
        isManualSelection: Boolean = false,
        var listenedMs: Long = 0L
    ) {
        var isManualSelection: Boolean = isManualSelection
    }

    private companion object {
        const val MIN_TRANSIENT_NON_MANUAL_MS = 2_000L
    }
}
