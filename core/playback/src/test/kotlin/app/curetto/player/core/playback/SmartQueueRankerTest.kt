package app.curetto.player.core.playback

import app.curetto.player.core.database.dao.PlaySignalProjection
import app.curetto.player.core.model.TrackSummary
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartQueueRankerTest {
    private val nowMs = 1_700_000_000_000L

    private fun ranker(vararg randomValues: Double): SmartQueueRanker = SmartQueueRanker(
        nowMs = { nowMs },
        random = if (randomValues.isEmpty()) {
            FixedRandom(0.5)
        } else {
            SequenceRandom(randomValues.toList())
        }
    )

    private fun track(fingerprint: String, title: String = fingerprint): TrackSummary =
        TrackSummary(
            fileId = fingerprint.hashCode().toLong(),
            trackFingerprint = fingerprint,
            semanticKey = "semantic-$fingerprint",
            contentUri = "content://$fingerprint",
            relativePath = "Music/sync/$fingerprint.flac",
            fileName = "$fingerprint.flac",
            title = title,
            sortKey = fingerprint,
            albumKey = "album",
            albumName = "Album",
            albumArtists = listOf("Artist"),
            artists = listOf("Artist"),
            genres = emptyList(),
            year = null,
            trackNumber = null,
            discNumber = null,
            durationMs = 180_000L,
            format = "flac",
            sampleRate = 44_100,
            bitRate = 1_000,
            bitDepth = 16,
            hasArtwork = false,
            isHiRes = false,
            dateAddedMs = 0L,
            isExcluded = false,
            isForceIncluded = false
        )

    private fun signal(
        fingerprint: String,
        ageMs: Long,
        isValidPlay: Boolean = true,
        isManualSelection: Boolean = false
    ): PlaySignalProjection = PlaySignalProjection(
        trackFingerprint = fingerprint,
        semanticKey = "semantic-$fingerprint",
        startedAtMs = nowMs - ageMs,
        isValidPlay = isValidPlay,
        isManualSelection = isManualSelection
    )

    private fun hours(count: Long): Long = count * 60L * 60L * 1_000L

    private fun days(count: Long): Long = hours(count) * 24L

    @Test
    fun `more valid plays produce a higher weight`() {
        val track = track("a")
        val unplayed = ranker().weightFor(track, emptyList(), nowMs)
        val once = ranker().weightFor(track, listOf(signal("a", days(1))), nowMs)
        val many = ranker().weightFor(
            track,
            List(5) { signal("a", days(1)) },
            nowMs
        )

        assertEquals(0.35, unplayed, 1e-9)
        assertTrue(once > unplayed)
        assertTrue(many > once)
    }

    @Test
    fun `manual selections weigh more than passive valid plays`() {
        val track = track("a")
        val validPlay = ranker().weightFor(
            track,
            listOf(signal("a", days(1), isValidPlay = true)),
            nowMs
        )
        val manualPick = ranker().weightFor(
            track,
            listOf(
                signal(
                    "a",
                    days(1),
                    isValidPlay = false,
                    isManualSelection = true
                )
            ),
            nowMs
        )

        assertTrue(manualPick > validPlay)
    }

    @Test
    fun `older play signals decay while recent history dominates`() {
        val track = track("a")
        val recent = ranker().weightFor(track, listOf(signal("a", days(1))), nowMs)
        val stale = ranker().weightFor(track, listOf(signal("a", days(60))), nowMs)

        assertTrue(recent > stale)
    }

    @Test
    fun `two hour cooldown penalizes recently played tracks`() {
        val track = track("a")
        val oneHour = ranker().weightFor(track, listOf(signal("a", hours(1))), nowMs)
        val threeHours = ranker().weightFor(track, listOf(signal("a", hours(3))), nowMs)
        val thirteenHours = ranker().weightFor(track, listOf(signal("a", hours(13))), nowMs)

        assertTrue(oneHour < threeHours)
        assertTrue(threeHours < thirteenHours)
    }

    @Test
    fun `unplayed tracks keep a floor weight and can rank first`() {
        val unplayed = track("unplayed")
        val heavy = track("heavy")
        val signals = List(10) { signal("heavy", days(10)) } +
            listOf(signal("heavy", days(1)))
        val ranked = ranker(0.99, 0.5).rank(listOf(unplayed, heavy), signals)

        assertEquals(unplayed, ranked.first())
        assertEquals(setOf(unplayed, heavy), ranked.toSet())
        assertTrue(
            ranker().weightFor(unplayed, signals, nowMs) > 0.0
        )
    }

    @Test
    fun `ranking is a permutation that follows weights with equal random draws`() {
        val low = track("low")
        val high = track("high")
        val signals = List(5) { signal("high", days(2)) }
        val ranked = ranker().rank(listOf(low, high), signals)

        assertEquals(listOf(high, low), ranked)
        assertEquals(2, ranked.size)
        assertEquals(2, ranked.toSet().size)
    }

    private open class FixedRandom(private val value: Double) : Random() {
        override fun nextBits(bitCount: Int): Int = 0

        override fun nextDouble(): Double = value
    }

    private class SequenceRandom(private val values: List<Double>) : Random() {
        private var index = 0

        override fun nextBits(bitCount: Int): Int = 0

        override fun nextDouble(): Double {
            val value = values.getOrElse(index) { values.last() }
            index++
            return value
        }
    }
}
