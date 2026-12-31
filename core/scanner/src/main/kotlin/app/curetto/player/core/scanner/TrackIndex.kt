package app.curetto.player.core.scanner

import app.curetto.player.core.database.model.TrackSummaryProjection
import app.curetto.player.core.model.SemanticKeys
import kotlin.math.abs

/**
 * In-memory index used to resolve playlist entries and backup entries against the current
 * library: fingerprint first, then semanticKey, and as a last resort the semantic base
 * (title|firstArtist) allowing the recorded duration to differ by at most
 * [DURATION_TOLERANCE_MS] (used after re-encoding).
 */
class TrackIndex(projections: List<TrackSummaryProjection>) {
    private val byFingerprint: Map<String, TrackSummaryProjection> = projections
        .filter { it.trackFingerprint.isNotEmpty() }
        .groupBy { it.trackFingerprint }
        .mapValues { (_, candidates) -> candidates.preferredCandidate() }

    private val bySemanticKey: Map<String, List<TrackSummaryProjection>> = projections
        .filter { it.semanticKey.isNotEmpty() }
        .groupBy { it.semanticKey }

    private val bySemanticBase: Map<String, List<TrackSummaryProjection>> = projections
        .filter { it.semanticKey.isNotEmpty() }
        .groupBy { SemanticKeys.baseKey(it.semanticKey).orEmpty() }

    fun resolve(trackFingerprint: String, semanticKey: String): TrackSummaryProjection? {
        if (trackFingerprint.isNotEmpty()) {
            byFingerprint[trackFingerprint]?.let { return it }
        }
        if (semanticKey.isEmpty()) return null
        val expectedDurationMs = SemanticKeys.durationMs(semanticKey)
        val exact = bySemanticKey[semanticKey]
        if (!exact.isNullOrEmpty()) {
            return exact.bestMatch(expectedDurationMs)
        }
        val base = SemanticKeys.baseKey(semanticKey) ?: return null
        if (expectedDurationMs == null) return null
        return bySemanticBase[base].orEmpty()
            .filter { abs(it.durationMs - expectedDurationMs) <= DURATION_TOLERANCE_MS }
            .bestMatch(expectedDurationMs)
    }

    private fun List<TrackSummaryProjection>.preferredCandidate(): TrackSummaryProjection =
        minWith(PREFERRED_ORDER)

    private fun List<TrackSummaryProjection>.bestMatch(
        expectedDurationMs: Long?
    ): TrackSummaryProjection? {
        fun distance(track: TrackSummaryProjection): Long =
            expectedDurationMs?.let { abs(track.durationMs - it) } ?: 0L

        fun isVisible(track: TrackSummaryProjection): Boolean =
            !track.isExcluded || track.isForceIncluded

        val best = minWithOrNull(
            compareBy<TrackSummaryProjection> { distance(it) }.then(PREFERRED_ORDER)
        ) ?: return null
        val closest = distance(best)
        val bestVisible = isVisible(best)
        for (other in this) {
            if (other.fileId == best.fileId ||
                distance(other) != closest ||
                isVisible(other) != bestVisible
            ) {
                continue
            }
            if (best.trackFingerprint.isBlank() ||
                other.trackFingerprint != best.trackFingerprint
            ) {
                return null
            }
        }
        return best
    }

    companion object {
        const val DURATION_TOLERANCE_MS: Long = SemanticKeys.DURATION_TOLERANCE_MS

        private val PREFERRED_ORDER: Comparator<TrackSummaryProjection> =
            compareByDescending<TrackSummaryProjection> { !it.isExcluded || it.isForceIncluded }
                .thenByDescending { it.hasArtwork }
    }
}
