package app.curetto.player.core.stats

import app.cash.turbine.test
import app.curetto.player.core.model.PlayEventRecord
import app.curetto.player.core.model.StatsPeriod
import app.curetto.player.core.model.TrackSummary
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class StatsCalculatorFlowTest {
    @Test
    fun `observe recomputes when events or library tracks change`() = runTest {
        val events = MutableStateFlow<List<PlayEventRecord>>(emptyList())
        val tracks = MutableStateFlow<List<TrackSummary>>(emptyList())
        var nowMs = 1_000L
        val flow = StatsCalculator.observe(
            events = events,
            currentTracks = tracks,
            period = StatsPeriod.AllTime,
            nowMs = { nowMs }
        )

        flow.test {
            val first = awaitItem()
            assertEquals(1_000L, first.generatedAtMs)
            assertEquals(0, first.totalValidPlays)
            assertNull(first.topTracks.firstOrNull())

            nowMs = 2_000L
            events.value = listOf(buildEvent("fp-1", uuid = "event-1"))
            val second = awaitItem()
            assertEquals(2_000L, second.generatedAtMs)
            assertEquals(1, second.totalValidPlays)
            assertNull(second.topTracks.single().resolvedTrack)

            nowMs = 3_000L
            tracks.value = listOf(buildTrack(1L, fingerprint = "fp-1", semanticKey = "sem-1"))
            val third = awaitItem()
            assertEquals(3_000L, third.generatedAtMs)
            assertEquals(1, third.totalValidPlays)
            assertNotNull(third.topTracks.single().resolvedTrack)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `last seven days window ages out plays and admits plays at now`() = runTest {
        val dayMs = 24L * 60L * 60L * 1000L
        val startMs = 10L * dayMs
        var nowMs = startMs
        val expired = buildEvent(
            fingerprint = "fp-expired",
            uuid = "expired",
            startedAtMs = startMs - 7L * dayMs - 1L
        )
        val atStart = buildEvent(
            fingerprint = "fp-at-start",
            uuid = "at-start",
            startedAtMs = startMs
        )
        val events = MutableStateFlow(listOf(expired))
        val tracks = MutableStateFlow<List<TrackSummary>>(emptyList())
        val flow = StatsCalculator.observe(
            events = events,
            currentTracks = tracks,
            period = StatsPeriod.Last7Days,
            nowMs = { nowMs }
        )

        flow.test {
            val first = awaitItem()
            assertEquals(0, first.totalValidPlays)

            events.value = listOf(expired, atStart)
            val second = awaitItem()
            assertEquals(1, second.totalValidPlays)
            assertEquals("fp-at-start", second.topTracks.single().trackFingerprint)

            nowMs = startMs + 7L * dayMs + 1L
            events.value = listOf(
                expired,
                atStart,
                buildEvent(
                    fingerprint = "fp-later",
                    uuid = "later",
                    startedAtMs = nowMs
                )
            )
            val third = awaitItem()
            assertEquals(1, third.totalValidPlays)
            assertEquals("fp-later", third.topTracks.single().trackFingerprint)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `this month live filter uses the injected zone id`() = runTest {
        val nowMs = Instant.parse("2026-02-28T20:00:00Z").toEpochMilli()
        val events = MutableStateFlow(
            listOf(
                buildEvent(
                    fingerprint = "fp-1",
                    uuid = "event-1",
                    startedAtMs = Instant.parse("2026-02-28T10:00:00Z").toEpochMilli()
                )
            )
        )
        val tracks = MutableStateFlow<List<TrackSummary>>(emptyList())

        val shanghaiFlow = StatsCalculator.observe(
            events = events,
            currentTracks = tracks,
            period = StatsPeriod.ThisMonth,
            nowMs = { nowMs },
            zoneId = ZoneId.of("Asia/Shanghai")
        )
        shanghaiFlow.test {
            assertEquals(0, awaitItem().totalValidPlays)
            cancelAndIgnoreRemainingEvents()
        }

        val utcFlow = StatsCalculator.observe(
            events = events,
            currentTracks = tracks,
            period = StatsPeriod.ThisMonth,
            nowMs = { nowMs },
            zoneId = ZoneId.of("UTC")
        )
        utcFlow.test {
            assertEquals(1, awaitItem().totalValidPlays)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
