package app.curetto.player.feature.player

import app.curetto.player.core.designsystem.component.LyricTimeline
import app.curetto.player.core.model.LrcLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackDetailLyricsTest {
    @Test
    fun keepsTheScrollDeadlineAcrossRotation() {
        val stopped = 10_000L
        val deadline = stopped + remainingLyricsScrollDelay(-1L, stopped)
        assertEquals(100L, remainingLyricsScrollDelay(deadline, stopped + 2_900L))
        assertEquals(0L, remainingLyricsScrollDelay(deadline, stopped + 3_100L))
    }

    @Test
    fun stopsHighlightingTheOpeningLineAtItsEnd() {
        val timeline = LyricTimeline(listOf(LrcLine(0L, "Opening", endTimeMs = 500L)))
        assertEquals(true, timeline.isTimed)
        assertEquals(0, timeline.activeIndexAt(499L))
        assertEquals(-1, timeline.activeIndexAt(500L))
        assertEquals(false, LyricTimeline(listOf(LrcLine(0L, "Plain"))).isTimed)
    }

    @Test
    fun mapsSupportedEmbeddedLyricsFormats() {
        assertEquals("ID3 USLT", embeddedLyricsFormatLabel("mp3"))
        assertEquals("ID3 USLT", embeddedLyricsFormatLabel(" WAV "))
        assertEquals("Vorbis Comment", embeddedLyricsFormatLabel("flac"))
    }

    @Test
    fun returnsNullForFormatsWithoutEmbeddedLyricsReader() {
        assertEquals("MP4 ©lyr", embeddedLyricsFormatLabel("M4A"))
        assertEquals("MP4 ©lyr", embeddedLyricsFormatLabel("alac"))
        assertNull(embeddedLyricsFormatLabel("OGG"))
        assertNull(embeddedLyricsFormatLabel(""))
    }

    @Test
    fun roundsBitrateKbpsWithoutOverflow() {
        assertEquals(0, bitrateKbps(0))
        assertEquals(0, bitrateKbps(-1000))
        assertEquals(0, bitrateKbps(499))
        assertEquals(1, bitrateKbps(500))
        assertEquals(320, bitrateKbps(320_000))
        assertEquals(2_147_484, bitrateKbps(Int.MAX_VALUE))
    }

    @Test
    fun joinTrackPathInsertsMissingSlash() {
        assertEquals("Music/sync/song.flac", joinTrackPath("Music/sync/", "song.flac"))
        assertEquals("Music/sync/song.flac", joinTrackPath("Music/sync", "song.flac"))
        assertEquals("song.flac", joinTrackPath("", "song.flac"))
    }
}
