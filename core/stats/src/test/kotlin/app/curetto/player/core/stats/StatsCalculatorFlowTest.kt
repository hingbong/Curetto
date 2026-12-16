package app.curetto.player.core.stats

import app.cash.turbine.test
import app.curetto.player.core.model.PlayEventRecord
import app.curetto.player.core.model.StatsPeriod
import app.curetto.player.core.model.TrackSummary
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
}
