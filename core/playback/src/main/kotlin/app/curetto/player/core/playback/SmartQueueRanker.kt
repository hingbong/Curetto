package app.curetto.player.core.playback

import app.curetto.player.core.database.dao.PlaySignalProjection
import app.curetto.player.core.model.TrackSummary
import kotlin.math.exp
import kotlin.math.pow
import kotlin.random.Random

/**
 * Builds a weighted random queue for Smart Pick.
 *
 * Every play signal contributes a decaying valid-play weight and an extra weight for manual
 * selections. Tracks never played still keep a small base weight, and any track played within the
 * last twelve hours is penalized so the same song does not repeat back to back. Ordering uses an
 * Efraimidis-Spirakis weighted random permutation without replacement.
 */
class SmartQueueRanker(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val random: Random = Random.Default
) {
    fun rank(tracks: List<TrackSummary>, signals: List<PlaySignalProjection>): List<TrackSummary> {
        if (tracks.size <= 1) return tracks
        val now = nowMs()
        val signalsByKey = signals.groupBy { it.signalKey() }
        return tracks
            .map { track ->
                val weight = computeWeight(signalsByKey[track.signalKey()].orEmpty(), now)
                track to weightedKey(weight)
            }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    internal fun weightFor(
        track: TrackSummary,
        signals: List<PlaySignalProjection>,
        now: Long = nowMs()
    ): Double {
        val key = track.signalKey()
        return computeWeight(signals.filter { it.signalKey() == key }, now)
    }

    private fun weightedKey(weight: Double): Double =
        random.nextDouble().coerceAtLeast(MIN_RANDOM).pow(1.0 / weight)

    private fun computeWeight(signals: List<PlaySignalProjection>, now: Long): Double {
        var weight = BASE_WEIGHT
        var lastPlayedMs: Long? = null
        for (signal in signals) {
            val ageDays = (now - signal.startedAtMs).coerceAtLeast(0L) / MILLIS_PER_DAY
            if (signal.isValidPlay) {
                weight += VALID_PLAY_WEIGHT * exp(-ageDays / VALID_PLAY_DECAY_DAYS)
            }
            if (signal.isManualSelection) {
                weight += MANUAL_SELECTION_WEIGHT * exp(-ageDays / MANUAL_SELECTION_DECAY_DAYS)
            }
            if (lastPlayedMs == null || signal.startedAtMs > lastPlayedMs) {
                lastPlayedMs = signal.startedAtMs
            }
        }
        return weight * cooldownMultiplier(lastPlayedMs, now)
    }

    private fun cooldownMultiplier(lastPlayedMs: Long?, now: Long): Double {
        if (lastPlayedMs == null) return 1.0
        val elapsedMs = (now - lastPlayedMs).coerceAtLeast(0L)
        return when {
            elapsedMs < RECENT_COOLDOWN_WINDOW_MS -> RECENT_COOLDOWN_MULTIPLIER
            elapsedMs < SHORT_COOLDOWN_WINDOW_MS -> SHORT_COOLDOWN_MULTIPLIER
            else -> 1.0
        }
    }

    private fun PlaySignalProjection.signalKey(): String =
        trackFingerprint.ifBlank { semanticKey }

    private fun TrackSummary.signalKey(): String =
        trackFingerprint.ifBlank { semanticKey }

    private companion object {
        const val BASE_WEIGHT = 0.35
        const val VALID_PLAY_WEIGHT = 1.0
        const val MANUAL_SELECTION_WEIGHT = 1.8
        const val VALID_PLAY_DECAY_DAYS = 30.0
        const val MANUAL_SELECTION_DECAY_DAYS = 21.0
        const val MIN_RANDOM = 1e-12
        const val MILLIS_PER_DAY = 86_400_000.0
        const val RECENT_COOLDOWN_WINDOW_MS = 2L * 60L * 60L * 1_000L
        const val SHORT_COOLDOWN_WINDOW_MS = 12L * 60L * 60L * 1_000L
        const val RECENT_COOLDOWN_MULTIPLIER = 0.10
        const val SHORT_COOLDOWN_MULTIPLIER = 0.45
    }
}
