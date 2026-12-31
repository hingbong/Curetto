package app.curetto.player.core.scanner

import app.curetto.player.core.database.model.TrackSummaryProjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackIndexTest {
    @Test
    fun visibleRecordingWinsOverExcludedTie() {
        val key = "song|artist|100"
        val excluded = projection(
            fileId = 1L,
            fingerprint = "excluded",
            semanticKey = key,
            durationMs = 100_000L,
            hasArtwork = true,
            isExcluded = true
        )
        val visible = projection(2L, "visible", key, 100_000L, isExcluded = false)
        for (tracks in listOf(listOf(excluded, visible), listOf(visible, excluded))) {
            val index = TrackIndex(tracks)
            assertEquals(visible, index.resolve("missing", key))
        }
    }

    @Test
    fun artworkDoesNotBreakATieBetweenRecordings() {
        val key = "song|artist|100"
        val mix = projection(1L, "mix", key, 100_000L, hasArtwork = true)
        val live = projection(2L, "live", key, 100_000L)
        for (tracks in listOf(listOf(mix, live), listOf(live, mix))) {
            val index = TrackIndex(tracks)
            assertNull(index.resolve("missing", key))
            assertNull(index.resolve("missing", "song|artist|101"))
            assertEquals(live, index.resolve("live", key))
        }
    }

    @Test
    fun fingerprintHitTakesPrecedenceOverSemanticKey() {
        val byFingerprint = projection(
            fileId = 1L,
            fingerprint = "fp-a",
            semanticKey = "title|artist|100",
            durationMs = 100_000L
        )
        val sameSemantic = projection(
            fileId = 2L,
            fingerprint = "fp-b",
            semanticKey = "title|artist|100",
            durationMs = 100_000L
        )
        val index = TrackIndex(listOf(byFingerprint, sameSemantic))

        assertEquals(1L, index.resolve("fp-a", "title|artist|100")?.fileId)
        assertEquals(1L, index.resolve("fp-a", "missing|key|1")?.fileId)
    }

    @Test
    fun fingerprintMissFallsBackToExactSemanticKeyAndClosestDuration() {
        val exact = projection(
            fileId = 2L,
            fingerprint = "fp-b",
            semanticKey = "title|artist|130",
            durationMs = 130_000L
        )
        val farther = projection(
            fileId = 4L,
            fingerprint = "fp-c",
            semanticKey = "title|artist|130",
            durationMs = 131_000L
        )
        val other = projection(
            fileId = 3L,
            fingerprint = "fp-d",
            semanticKey = "other|artist|130",
            durationMs = 130_000L
        )
        val index = TrackIndex(listOf(exact, farther, other))

        assertEquals(2L, index.resolve("unknown", "title|artist|130")?.fileId)
        assertNull(index.resolve("unknown", "unknown|artist|130"))
    }

    @Test
    fun semanticBaseHonorsTwoSecondToleranceBoundary() {
        val boundaryHit = projection(
            fileId = 11L,
            fingerprint = "fp-hit",
            semanticKey = "title|artist|102",
            durationMs = 102_000L
        )
        val hitIndex = TrackIndex(listOf(boundaryHit))
        assertEquals(
            11L,
            hitIndex.resolve("", "title|artist|100")?.fileId
        )

        val boundaryMiss = projection(
            fileId = 12L,
            fingerprint = "fp-miss",
            semanticKey = "title|artist|102",
            durationMs = 102_001L
        )
        val missIndex = TrackIndex(listOf(boundaryMiss))
        assertNull(missIndex.resolve("", "title|artist|100"))

        val lowerBoundaryHit = projection(
            fileId = 13L,
            fingerprint = "fp-lower-hit",
            semanticKey = "title|artist|98",
            durationMs = 98_000L
        )
        assertEquals(
            13L,
            TrackIndex(listOf(lowerBoundaryHit)).resolve("", "title|artist|100")?.fileId
        )

        val lowerBoundaryMiss = projection(
            fileId = 14L,
            fingerprint = "fp-lower-miss",
            semanticKey = "title|artist|98",
            durationMs = 97_999L
        )
        assertNull(TrackIndex(listOf(lowerBoundaryMiss)).resolve("", "title|artist|100"))
    }

    @Test
    fun semanticBasePicksClosestDurationAmongCandidates() {
        val early = projection(
            fileId = 21L,
            fingerprint = "fp-early",
            semanticKey = "title|artist|101",
            durationMs = 101_500L
        )
        val closest = projection(
            fileId = 22L,
            fingerprint = "fp-closest",
            semanticKey = "title|artist|102",
            durationMs = 101_000L
        )
        val late = projection(
            fileId = 23L,
            fingerprint = "fp-late",
            semanticKey = "title|artist|103",
            durationMs = 102_000L
        )
        val index = TrackIndex(listOf(early, closest, late))

        assertEquals(22L, index.resolve("", "title|artist|100")?.fileId)
    }

    @Test
    fun emptySemanticKeyAndEmptyFingerprintDoNotResolve() {
        val index = TrackIndex(
            listOf(
                projection(
                    fileId = 31L,
                    fingerprint = "",
                    semanticKey = "title|artist|100",
                    durationMs = 100_000L
                )
            )
        )

        assertNull(index.resolve("", ""))
        assertEquals(31L, index.resolve("", "title|artist|100")?.fileId)
    }

    @Test
    fun prefersVisibleThenArtworkWhenBreakingTies() {
        val excludedWithArt = projection(
            fileId = 1L,
            fingerprint = "fp-dup",
            semanticKey = "dup|artist|100",
            durationMs = 100_000L,
            hasArtwork = true,
            isExcluded = true
        )
        val visibleNoArt = projection(
            fileId = 2L,
            fingerprint = "fp-dup",
            semanticKey = "dup|artist|100",
            durationMs = 100_000L,
            hasArtwork = false,
            isExcluded = false
        )
        val visibleWithArt = projection(
            fileId = 3L,
            fingerprint = "fp-dup",
            semanticKey = "dup|artist|100",
            durationMs = 100_000L,
            hasArtwork = true,
            isExcluded = false
        )
        val index = TrackIndex(listOf(excludedWithArt, visibleNoArt, visibleWithArt))
        assertEquals(3L, index.resolve("fp-dup", "dup|artist|100")?.fileId)
        assertEquals(3L, index.resolve("", "dup|artist|100")?.fileId)
        assertEquals(3L, index.resolve("", "dup|artist|101")?.fileId)

        val forceIncluded = excludedWithArt.copy(fileId = 4L, isForceIncluded = true)
        val forceIndex = TrackIndex(listOf(visibleNoArt, forceIncluded))
        assertEquals(4L, forceIndex.resolve("fp-dup", "dup|artist|100")?.fileId)
    }

    private fun projection(
        fileId: Long,
        fingerprint: String,
        semanticKey: String,
        durationMs: Long,
        hasArtwork: Boolean = false,
        isExcluded: Boolean = false,
        isForceIncluded: Boolean = false
    ): TrackSummaryProjection = TrackSummaryProjection(
        fileId = fileId,
        trackFingerprint = fingerprint,
        semanticKey = semanticKey,
        contentUri = "content://$fileId",
        relativePath = "Music/sync/",
        fileName = "$fileId.flac",
        title = "Title",
        sortKey = "title",
        artistSortKey = null,
        albumKey = "album",
        albumName = "Album",
        albumArtists = listOf("Artist"),
        artists = listOf("Artist"),
        genres = emptyList(),
        year = null,
        trackNumber = null,
        discNumber = null,
        durationMs = durationMs,
        format = "FLAC",
        sampleRate = 44_100,
        bitRate = 1_000_000,
        bitDepth = 16,
        hasArtwork = hasArtwork,
        isHiRes = false,
        dateAddedMs = 0L,
        isExcluded = isExcluded,
        isForceIncluded = isForceIncluded
    )
}
