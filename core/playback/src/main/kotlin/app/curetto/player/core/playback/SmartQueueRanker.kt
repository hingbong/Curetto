package app.curetto.player.core.playback

import app.curetto.player.core.database.dao.PlaySignalProjection
import app.curetto.player.core.model.PlayEndReason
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
        val signalIndex = indexSignals(signals, libraryFingerprints(tracks))
        return tracks
            .map { track ->
                val weight = computeWeight(signalIndex.signalsFor(track), now)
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
        val signalIndex = indexSignals(signals, libraryFingerprints(listOf(track)))
        return computeWeight(signalIndex.signalsFor(track), now)
    }

    private fun libraryFingerprints(tracks: List<TrackSummary>): Set<String> =
        tracks.mapNotNullTo(HashSet()) { track ->
            track.trackFingerprint.takeIf { fingerprint -> fingerprint.isNotBlank() }
        }

    private fun indexSignals(
        signals: List<PlaySignalProjection>,
        libraryFingerprints: Set<String>
    ): SignalIndex {
        val signalsByFingerprint = mutableMapOf<String, MutableList<PlaySignalProjection>>()
        val orphanSignalsBySemanticKey =
            mutableMapOf<String, MutableList<PlaySignalProjection>>()
        for (signal in signals) {
            val fingerprint = signal.trackFingerprint
            if (fingerprint.isNotBlank()) {
                val bucket = signalsByFingerprint.getOrPut(fingerprint) { mutableListOf() }
                bucket += signal
            }
            val isOrphan = fingerprint.isBlank() || fingerprint !in libraryFingerprints
            if (isOrphan && signal.semanticKey.isNotBlank()) {
                val bucket = orphanSignalsBySemanticKey
                    .getOrPut(signal.semanticKey) { mutableListOf() }
                bucket += signal
            }
        }
        return SignalIndex(signalsByFingerprint, orphanSignalsBySemanticKey)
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
            if (!signal.isValidPlay &&
                parseEndReason(signal.endReason) == PlayEndReason.SKIPPED
            ) {
                weight -= INVALID_SKIP_PENALTY * exp(-ageDays / INVALID_SKIP_DECAY_DAYS)
            }
            if (lastPlayedMs == null || signal.startedAtMs > lastPlayedMs) {
                lastPlayedMs = signal.startedAtMs
            }
        }
        val cooledWeight = weight * cooldownMultiplier(lastPlayedMs, now)
        return cooledWeight.coerceAtLeast(MIN_WEIGHT_FLOOR)
    }

    private fun parseEndReason(value: String): PlayEndReason =
        PlayEndReason.entries.firstOrNull { it.name == value } ?: PlayEndReason.UNKNOWN

    private fun cooldownMultiplier(lastPlayedMs: Long?, now: Long): Double {
        if (lastPlayedMs == null) return 1.0
        val elapsedMs = (now - lastPlayedMs).coerceAtLeast(0L)
        return when {
            elapsedMs < RECENT_COOLDOWN_WINDOW_MS -> RECENT_COOLDOWN_MULTIPLIER
            elapsedMs < SHORT_COOLDOWN_WINDOW_MS -> SHORT_COOLDOWN_MULTIPLIER
            else -> 1.0
        }
    }

    private class SignalIndex(
        private val signalsByFingerprint: Map<String, List<PlaySignalProjection>>,
        private val orphanSignalsBySemanticKey: Map<String, List<PlaySignalProjection>>
    ) {
        fun signalsFor(track: TrackSummary): List<PlaySignalProjection> {
            val fingerprintMatches = signalsByFingerprint[track.trackFingerprint].orEmpty()
            val orphanMatches = if (track.semanticKey.isBlank()) {
                emptyList()
            } else {
                orphanSignalsBySemanticKey[track.semanticKey].orEmpty()
            }
            if (orphanMatches.isEmpty()) return fingerprintMatches
            return fingerprintMatches + orphanMatches
        }
    }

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
        const val INVALID_SKIP_PENALTY = 0.25
        const val INVALID_SKIP_DECAY_DAYS = 14.0
        const val MIN_WEIGHT_FLOOR = 0.05
    }
}
