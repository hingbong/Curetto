package app.curetto.player.core.playback

import app.curetto.player.core.model.PlayEndReason
import app.curetto.player.core.model.PlayEventRecord
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayEventTrackerTest {
    private val fixedZone = ZoneId.of("UTC")
    private var elapsedMs = 0L
    private var wallMs = Instant.parse("2026-01-15T22:30:00Z").toEpochMilli()
    private val records = mutableListOf<PlayEventRecord>()
    private var uuidCounter = 0

    private fun newTracker(): PlayEventTracker = PlayEventTracker(
        elapsedRealtimeMs = { elapsedMs },
        currentTimeMs = { wallMs },
        onRecord = { record -> records += record },
        zoneId = fixedZone,
        newEventUuid = {
            uuidCounter += 1
            "event-$uuidCounter"
        }
    )

    private fun advance(millis: Long) {
        elapsedMs += millis
        wallMs += millis
    }

    private fun snapshot(
        fingerprint: String = "fp-track-a",
        semanticKey: String = "semantic-a",
        title: String = "Track A",
        albumKey: String = "album-a",
        albumName: String = "Album A",
        artists: List<String> = listOf("Artist A"),
        durationMs: Long = 180_000L,
        isHiRes: Boolean = true
    ): PlaybackTrackSnapshot = PlaybackTrackSnapshot(
        trackFingerprint = fingerprint,
        semanticKey = semanticKey,
        title = title,
        albumKey = albumKey,
        albumName = albumName,
        artists = artists,
        durationMs = durationMs,
        isHiRes = isHiRes
    )

    @Test
    fun `resuming at 29 seconds leaves one second to the first checkpoint`() {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot())
        tracker.onPlayingChanged(true)
        advance(29_000L)
        tracker.onPlayingChanged(false)
        advance(90_000L)
        tracker.onPlayingChanged(true)
        assertEquals(1000L, tracker.nextCheckpointDelayMs(30_000L))
        advance(1000L)
        tracker.checkpointIfQualified()
        assertEquals(30_000L, records.single().listenedMs)
        assertEquals(30_000L, tracker.nextCheckpointDelayMs(30_000L))
        advance(500L)
        tracker.onTrackChanged(snapshot(durationMs = 10_000L))
        assertEquals(records.first().eventUuid, records.last().eventUuid)
        assertEquals(30_500L, records.last().listenedMs)
        assertEquals(8000L, tracker.nextCheckpointDelayMs(30_000L))
    }

    @Test
    fun `a slow checkpoint finishes before the final write`() = runTest {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot())
        tracker.onPlayingChanged(true)
        advance(30_000L)
        tracker.checkpointIfQualified()
        advance(5_000L)
        tracker.onPlayingChanged(false)
        tracker.onPlaybackStopped(PlayEndReason.COMPLETED)

        val pending = Channel<PlayEventRecord>(Channel.UNLIMITED)
        records.forEach { pending.trySend(it) }
        pending.close()
        val rows = mutableMapOf<String, PlayEventRecord>()
        drainPlayEvents(pending, onFailure = { throw it }) { record ->
            if (record.listenedMs == 30_000L) delay(500L)
            rows[record.eventUuid] = record
        }

        assertEquals(3, records.size)
        assertEquals(35_000L, rows.values.single().listenedMs)
        assertEquals(PlayEndReason.COMPLETED, rows.values.single().endReason)
    }

    @Test
    fun `a failed checkpoint does not discard the final write`() = runTest {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot())
        tracker.onPlayingChanged(true)
        advance(30_000L)
        tracker.checkpointIfQualified()
        advance(5_000L)
        tracker.onPlaybackStopped(PlayEndReason.COMPLETED)

        val pending = Channel<PlayEventRecord>(Channel.UNLIMITED)
        records.forEach { pending.trySend(it) }
        pending.close()
        var failures = 0
        val saved = mutableListOf<PlayEventRecord>()
        drainPlayEvents(pending, onFailure = { failures++ }) { record ->
            if (record.listenedMs == 30_000L) error("Write failed")
            saved.add(record)
        }
        assertEquals(1, failures)
        assertEquals(PlayEndReason.COMPLETED, saved.single().endReason)
    }

    @Test
    fun `paused time is excluded and one event is recorded`() {
        val tracker = newTracker()
        val trackA = snapshot()
        val trackB = snapshot(fingerprint = "fp-track-b", semanticKey = "semantic-b", title = "B")
        tracker.onTrackChanged(trackA)
        tracker.onPlayingChanged(true)
        advance(10_000L)
        tracker.onPlayingChanged(false)
        advance(60_000L)
        tracker.onPlayingChanged(true)
        advance(25_000L)
        tracker.onTrackChanged(trackB)

        assertEquals(1, records.size)
        val record = records.single()
        assertEquals("event-1", record.eventUuid)
        assertEquals("fp-track-a", record.trackFingerprint)
        assertEquals("semantic-a", record.semanticKey)
        assertEquals("Track A", record.titleSnapshot)
        assertEquals("album-a", record.albumKeySnapshot)
        assertEquals("Album A", record.albumNameSnapshot)
        assertEquals(listOf("Artist A"), record.artistsSnapshot)
        assertEquals(35_000L, record.listenedMs)
        assertEquals(180_000L, record.trackDurationMs)
        assertTrue(record.isValidPlay)
        assertTrue(record.isHiRes)
        assertEquals(22, record.hourOfDay)
        assertEquals(
            Instant.parse("2026-01-15T22:30:00Z").toEpochMilli(),
            record.startedAtMs
        )

        advance(10_000L)
        tracker.onDestroy()
        assertEquals(2, records.size)
        val second = records[1]
        assertEquals("fp-track-b", second.trackFingerprint)
        assertEquals(10_000L, second.listenedMs)
        assertFalse(second.isValidPlay)
    }

    @Test
    fun `repeated seeks neither split the session nor add position jumps`() {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot())
        tracker.onPlayingChanged(true)
        advance(5_000L)
        tracker.onSeek()
        tracker.onSeek()
        advance(3_000L)
        tracker.onSeek()
        tracker.onTrackChanged(null)

        assertEquals(1, records.size)
        assertEquals(8_000L, records.single().listenedMs)
        assertFalse(records.single().isValidPlay)
    }

    @Test
    fun `short track becomes valid at eighty percent listened`() {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot(durationMs = 20_000L))
        tracker.onPlayingChanged(true)
        advance(16_000L)
        tracker.onPlaybackStopped()

        assertEquals(1, records.size)
        assertTrue(records.single().isValidPlay)
        assertEquals(16_000L, records.single().listenedMs)
    }

    @Test
    fun `short track below eighty percent is recorded as invalid`() {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot(durationMs = 20_000L))
        tracker.onPlayingChanged(true)
        advance(15_999L)
        tracker.onPlaybackStopped()

        assertEquals(1, records.size)
        assertFalse(records.single().isValidPlay)
    }

    @Test
    fun `zero listened sessions are skipped`() {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot())
        tracker.onPlaybackStopped()
        tracker.onDestroy()
        tracker.onPlayingChanged(true)
        tracker.onPlayingChanged(false)

        assertTrue(records.isEmpty())
    }

    @Test
    fun `finalizing repeatedly records the session exactly once`() {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot())
        tracker.onPlayingChanged(true)
        advance(31_000L)
        tracker.onPlaybackStopped()
        tracker.onPlaybackStopped()
        tracker.onDestroy()
        tracker.onPlayingChanged(false)
        tracker.onDestroy()

        assertEquals(1, records.size)
        assertEquals(31_000L, records.single().listenedMs)
        assertTrue(records.single().isValidPlay)
    }

    @Test
    fun `each natural transition starts a fresh session`() {
        val tracker = newTracker()
        val trackA = snapshot()
        val trackB = snapshot(fingerprint = "fp-track-b", semanticKey = "semantic-b", title = "B")
        tracker.onTrackChanged(trackA)
        tracker.onPlayingChanged(true)
        advance(31_000L)
        tracker.onTrackChanged(trackB)
        advance(31_000L)
        tracker.onTrackChanged(trackA)
        advance(31_000L)
        tracker.onDestroy()

        assertEquals(3, records.size)
        assertEquals(
            listOf("fp-track-a", "fp-track-b", "fp-track-a"),
            records.map { it.trackFingerprint }
        )
        assertEquals(listOf("event-1", "event-2", "event-3"), records.map { it.eventUuid })
        assertTrue(records.all { it.listenedMs == 31_000L })
        assertTrue(records.all { it.isValidPlay })
    }

    @Test
    fun `session start time is when playback actually starts`() {
        val tracker = newTracker()
        val selectionWallMs = wallMs
        tracker.onTrackChanged(snapshot())
        advance(5_000L)
        tracker.onPlayingChanged(true)
        advance(30_000L)
        tracker.onDestroy()

        assertEquals(1, records.size)
        assertEquals(selectionWallMs + 5_000L, records.single().startedAtMs)
        assertEquals(30_000L, records.single().listenedMs)
    }

    @Test
    fun `resuming after playback stopped opens a new session`() {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot())
        tracker.onPlayingChanged(true)
        advance(31_000L)
        tracker.onPlaybackStopped()
        tracker.onPlayingChanged(false)
        tracker.onPlayingChanged(true)
        advance(4_000L)
        tracker.onDestroy()

        assertEquals(2, records.size)
        assertEquals(31_000L, records[0].listenedMs)
        assertTrue(records[0].isValidPlay)
        assertEquals(4_000L, records[1].listenedMs)
        assertFalse(records[1].isValidPlay)
    }

    @Test
    fun `last snapshot metadata is used for the event`() {
        val tracker = newTracker()
        tracker.onTrackChanged(
            snapshot(
                artists = listOf("アーティスト", "Second Artist"),
                isHiRes = false
            )
        )
        tracker.onPlayingChanged(true)
        advance(30_000L)
        tracker.onDestroy()

        val record = records.single()
        assertEquals(listOf("アーティスト", "Second Artist"), record.artistsSnapshot)
        assertFalse(record.isHiRes)
    }

    @Test
    fun `manual selection is recorded only for the selected session`() {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot(), isManualSelection = true)
        tracker.onPlayingChanged(true)
        advance(31_000L)
        tracker.onTrackChanged(
            snapshot(fingerprint = "fp-track-b", semanticKey = "semantic-b", title = "B")
        )
        advance(31_000L)
        tracker.onDestroy()

        assertEquals(2, records.size)
        assertTrue(records[0].isManualSelection)
        assertFalse(records[1].isManualSelection)
    }

    @Test
    fun `marking a pending session manual applies when playback starts`() {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot())
        tracker.markCurrentSessionManual()
        tracker.onPlayingChanged(true)
        advance(31_000L)
        tracker.onDestroy()

        assertEquals(1, records.size)
        assertTrue(records.single().isManualSelection)
    }

    @Test
    fun `non-manual sub two second session is dropped`() {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot())
        tracker.onPlayingChanged(true)
        advance(1_999L)
        tracker.onPlaybackStopped()

        assertTrue(records.isEmpty())
    }

    @Test
    fun `non-manual explicit skip after half second is recorded`() {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot())
        tracker.onPlayingChanged(true)
        advance(800L)
        tracker.onTrackChanged(
            snapshot(fingerprint = "fp-track-b", semanticKey = "semantic-b", title = "B"),
            previousEndReason = PlayEndReason.SKIPPED
        )

        val record = records.single()
        assertEquals(800L, record.listenedMs)
        assertEquals(PlayEndReason.SKIPPED, record.endReason)
        assertFalse(record.isValidPlay)
        assertFalse(record.isManualSelection)
    }

    @Test
    fun `non-manual rapid pass-through skip below half second is dropped`() {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot())
        tracker.onPlayingChanged(true)
        advance(300L)
        tracker.onTrackChanged(
            snapshot(fingerprint = "fp-track-b", semanticKey = "semantic-b", title = "B"),
            previousEndReason = PlayEndReason.SKIPPED
        )

        assertTrue(records.isEmpty())
    }

    @Test
    fun `manual sub two second session is recorded`() {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot(), isManualSelection = true)
        tracker.onPlayingChanged(true)
        advance(1_999L)
        tracker.onPlaybackStopped()

        val record = records.single()
        assertEquals(1_999L, record.listenedMs)
        assertTrue(record.isManualSelection)
        assertFalse(record.isValidPlay)
    }

    @Test
    fun `valid sub two second short track is recorded`() {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot(durationMs = 1L))
        tracker.onPlayingChanged(true)
        advance(1L)
        tracker.onPlaybackStopped()

        val record = records.single()
        assertEquals(1L, record.listenedMs)
        assertTrue(record.isValidPlay)
        assertFalse(record.isManualSelection)
    }

    @Test
    fun `explicit transition end reasons are recorded on the ending session`() {
        val reasons = listOf(
            PlayEndReason.COMPLETED,
            PlayEndReason.SKIPPED,
            PlayEndReason.REPLACED
        )
        for (reason in reasons) {
            records.clear()
            val tracker = newTracker()
            tracker.onTrackChanged(snapshot())
            tracker.onPlayingChanged(true)
            advance(31_000L)
            tracker.onTrackChanged(
                snapshot(fingerprint = "fp-track-b", semanticKey = "semantic-b", title = "B"),
                previousEndReason = reason
            )

            assertEquals(1, records.size)
            assertEquals(reason, records.single().endReason)
        }
    }

    @Test
    fun `transition defaults to unknown end reason`() {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot())
        tracker.onPlayingChanged(true)
        advance(31_000L)
        tracker.onTrackChanged(null)

        assertEquals(PlayEndReason.UNKNOWN, records.single().endReason)
    }

    @Test
    fun `playback stopped defaults to stopped end reason`() {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot())
        tracker.onPlayingChanged(true)
        advance(31_000L)
        tracker.onPlaybackStopped()

        assertEquals(PlayEndReason.STOPPED, records.single().endReason)
    }

    @Test
    fun `playback stopped records explicit completed end reason`() {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot())
        tracker.onPlayingChanged(true)
        advance(31_000L)
        tracker.onPlaybackStopped(PlayEndReason.COMPLETED)

        assertEquals(PlayEndReason.COMPLETED, records.single().endReason)
    }

    @Test
    fun `destroy defaults to stopped end reason`() {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot())
        tracker.onPlayingChanged(true)
        advance(31_000L)
        tracker.onDestroy()

        assertEquals(PlayEndReason.STOPPED, records.single().endReason)
    }

    @Test
    fun `pausing immediately with zero listened time discards stale active session`() {
        val tracker = newTracker()
        val nightMs = wallMs
        tracker.onTrackChanged(snapshot(), isManualSelection = true)
        tracker.onPlayingChanged(true)
        tracker.onPlayingChanged(false)
        // Simulate resuming eight hours later.
        advance(8L * 60L * 60L * 1_000L)
        tracker.onPlayingChanged(true)
        advance(31_000L)
        tracker.onDestroy()

        val record = records.single()
        assertEquals(nightMs + 8L * 60L * 60L * 1_000L, record.startedAtMs)
        assertEquals(6, record.hourOfDay)
        assertEquals(31_000L, record.listenedMs)
        assertTrue(record.isManualSelection)
    }

    @Test
    fun `dynamic zoneIdProvider reflects timezone changes at finalization`() {
        var currentZone = ZoneId.of("UTC")
        val tracker = PlayEventTracker(
            elapsedRealtimeMs = { elapsedMs },
            currentTimeMs = { wallMs },
            onRecord = { record -> records += record },
            zoneIdProvider = { currentZone },
            newEventUuid = { "event-tz" }
        )
        tracker.onTrackChanged(snapshot())
        tracker.onPlayingChanged(true)
        currentZone = ZoneId.of("Asia/Tokyo")
        advance(31_000L)
        tracker.onDestroy()

        val record = records.single()
        // 22:30 UTC is 07:30 JST the next morning.
        assertEquals(7, record.hourOfDay)
    }

    @Test
    fun `onDurationResolved backfills missing duration for short track validity`() {
        val tracker = newTracker()
        tracker.onTrackChanged(snapshot(durationMs = 0L))
        tracker.onPlayingChanged(true)
        tracker.onDurationResolved(20_000L)
        advance(16_000L)
        tracker.onPlaybackStopped()

        val record = records.single()
        assertEquals(20_000L, record.trackDurationMs)
        assertTrue(record.isValidPlay)
    }
}
