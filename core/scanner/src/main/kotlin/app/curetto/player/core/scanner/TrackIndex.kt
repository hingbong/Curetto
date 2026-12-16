package app.curetto.player.core.scanner

import app.curetto.player.core.database.model.TrackSummaryProjection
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
        .associateBy({ it.trackFingerprint }, { it })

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
            if (expectedDurationMs == null) return exact.first()
            return exact.minByOrNull { abs(it.durationMs - expectedDurationMs) }
        }
        val base = SemanticKeys.baseKey(semanticKey) ?: return null
        if (expectedDurationMs == null) return null
        return bySemanticBase[base].orEmpty()
            .filter { abs(it.durationMs - expectedDurationMs) <= DURATION_TOLERANCE_MS }
            .minByOrNull { abs(it.durationMs - expectedDurationMs) }
    }

    companion object {
        const val DURATION_TOLERANCE_MS: Long = 2000L
    }
}
