package app.curetto.player.core.stats

import app.cash.turbine.test
import app.curetto.player.core.model.PlayEventRecord
import app.curetto.player.core.model.StatsPeriod
import app.curetto.player.core.model.TrackSummary
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class StatsCalculatorFlowTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `rolling report expires without any database emission`() = runTest {
        val week = 7L * 24 * 60 * 60 * 1000
        val rows = listOf(buildEvent("a", 0L), buildEvent("b", 100L))
        StatsCalculator.observe(
            events = MutableStateFlow(rows),
            currentTracks = MutableStateFlow(emptyList<TrackSummary>()),
            period = StatsPeriod.Last7Days,
            nowMs = { week + testScheduler.currentTime }
        ).test {
            assertEquals(2, awaitItem().totalValidPlays)
            assertEquals(1, awaitItem().totalValidPlays)
            assertEquals(0, awaitItem().totalValidPlays)
            cancelAndIgnoreRemainingEvents()
        }
    }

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
            events.value = listOf(
                buildEvent(
                    "fp-1",
                    uuid = "event-1",
                    titleSnapshot = "Snapshot Title",
                    albumNameSnapshot = "Snapshot Album",
                    artistsSnapshot = listOf("Snapshot Artist")
                )
            )
            val second = awaitItem()
            assertEquals(2_000L, second.generatedAtMs)
            assertEquals(1, second.totalValidPlays)
            val snapshotTrack = second.topTracks.single()
            assertNull(snapshotTrack.resolvedTrack)
            assertEquals("Snapshot Title", snapshotTrack.title)
            assertEquals("Snapshot Artist", snapshotTrack.artistDisplay)
            assertEquals("Snapshot Album", snapshotTrack.albumName)
            assertEquals("Snapshot Artist", second.topArtists.single().artistName)
            assertEquals(0, second.topAlbums.size)

            nowMs = 3_000L
            tracks.value = listOf(
                buildTrack(
                    1L,
                    fingerprint = "fp-1",
                    semanticKey = "sem-1",
                    title = "Library Title",
                    albumKey = "album-1",
                    albumName = "Library Album",
                    artists = listOf("Library Artist"),
                    albumArtists = listOf("Library Album Artist")
                )
            )
            val third = awaitItem()
            assertEquals(3_000L, third.generatedAtMs)
            assertEquals(1, third.totalValidPlays)
            val resolvedTrack = third.topTracks.single()
            assertNotNull(resolvedTrack.resolvedTrack)
            assertEquals("Library Title", resolvedTrack.title)
            assertEquals("Library Artist", resolvedTrack.artistDisplay)
            assertEquals("Library Album", resolvedTrack.albumName)
            assertEquals("Library Artist", third.topArtists.single().artistName)
            val album = third.topAlbums.single()
            assertEquals("Library Album", album.albumName)
            assertEquals("Library Album Artist", album.artistDisplay)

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
        val tracks = MutableStateFlow<List<TrackSummary>>(
            listOf(
                buildTrack(
                    fileId = 3L,
                    fingerprint = "fp-later",
                    semanticKey = "sem-later",
                    title = "Later Library Title",
                    albumKey = "album-later",
                    albumName = "Later Album",
                    artists = listOf("Later Artist"),
                    albumArtists = listOf("Later Album Artist")
                )
            )
        )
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
            val laterTrack = third.topTracks.single()
            assertEquals("fp-later", laterTrack.trackFingerprint)
            assertEquals("Later Library Title", laterTrack.title)
            assertEquals("Later Artist", laterTrack.artistDisplay)
            assertEquals("Later Album", laterTrack.albumName)
            assertEquals(3L, laterTrack.resolvedTrack?.fileId)
            assertEquals("Later Artist", third.topArtists.single().artistName)
            val laterAlbum = third.topAlbums.single()
            assertEquals("Later Album", laterAlbum.albumName)
            assertEquals("Later Album Artist", laterAlbum.artistDisplay)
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

    @Test
    fun `zoneIdProvider is re-evaluated on each emission`() = runTest {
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
        var activeZone = ZoneId.of("Asia/Shanghai")

        val flow = StatsCalculator.observe(
            events = events,
            currentTracks = tracks,
            period = StatsPeriod.ThisMonth,
            nowMs = { nowMs },
            zoneIdProvider = { activeZone }
        )
        flow.test {
            assertEquals(0, awaitItem().totalValidPlays)
            activeZone = ZoneId.of("UTC")
            tracks.value = listOf(buildTrack(fileId = 1L, fingerprint = "fp-other"))
            assertEquals(1, awaitItem().totalValidPlays)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
