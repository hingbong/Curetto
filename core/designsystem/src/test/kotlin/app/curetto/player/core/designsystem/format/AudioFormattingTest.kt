package app.curetto.player.core.designsystem.format

import app.curetto.player.core.model.TrackSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioFormattingTest {
    @Test
    fun formatsDurationAcrossSecondsHoursAndNegativeValues() {
        assertEquals("0:00", formatDurationMs(0L))
        assertEquals("1:05", formatDurationMs(65_000L))
        assertEquals("1:01:01", formatDurationMs(3_661_000L))
        assertEquals("1:05", formatDurationMs(-65_000L))
        assertEquals("1:01:01", formatDurationMs(-3_661_000L))
    }

    @Test
    fun formatsSampleRatesAndRejectsNonPositiveValues() {
        assertNull(formatSampleRateKHz(0))
        assertNull(formatSampleRateKHz(-44_100))
        assertEquals("44.1kHz", formatSampleRateKHz(44_100))
        assertEquals("96kHz", formatSampleRateKHz(96_000))
        assertEquals("48kHz", formatSampleRateKHz(48_000))
    }

    @Test
    fun formatsAudioSpecWithOptionalSampleRateAndBitDepth() {
        assertEquals(
            "FLAC · 96kHz / 24bit",
            formatAudioSpec(track(format = "flac", sampleRate = 96_000, bitDepth = 24))
        )
        assertEquals(
            "FLAC · 96kHz",
            formatAudioSpec(track(format = "flac", sampleRate = 96_000, bitDepth = 0))
        )
        assertEquals(
            "FLAC · 24bit",
            formatAudioSpec(track(format = "flac", sampleRate = 0, bitDepth = 24))
        )
        assertEquals(
            "FLAC",
            formatAudioSpec(track(format = "flac", sampleRate = 0, bitDepth = 0))
        )
        assertEquals(
            "MP3 · 44.1kHz",
            formatAudioSpec(track(format = " Mp3 ", sampleRate = 44_100, bitDepth = 0))
        )
    }

    @Test
    fun formatArtistsPrefersArtistsThenAlbumArtistsThenFallback() {
        val withArtists = track(
            artists = listOf("Artist A", "Artist B"),
            albumArtists = listOf("Album Artist")
        )
        assertEquals("Artist A / Artist B", formatArtists(withArtists, "Unknown"))

        val withAlbumArtists = track(
            artists = emptyList(),
            albumArtists = listOf("Album Artist A", "Album Artist B")
        )
        assertEquals("Album Artist A / Album Artist B", formatArtists(withAlbumArtists, "Unknown"))

        val withoutArtists = track(artists = emptyList(), albumArtists = emptyList())
        assertEquals("Unknown", formatArtists(withoutArtists, "Unknown"))
        assertEquals("Fallback Artist", formatArtists(withoutArtists, "Fallback Artist"))
    }

    private fun track(
        format: String = "FLAC",
        sampleRate: Int = 44_100,
        bitDepth: Int = 16,
        artists: List<String> = listOf("Artist"),
        albumArtists: List<String> = listOf("Album Artist")
    ): TrackSummary = TrackSummary(
        fileId = 1L,
        trackFingerprint = "fp",
        semanticKey = "title|artist|180",
        contentUri = "content://1",
        relativePath = "Music/sync/",
        fileName = "song.flac",
        title = "Title",
        sortKey = "title",
        artistSortKey = null,
        albumKey = "album",
        albumName = "Album",
        albumArtists = albumArtists,
        artists = artists,
        genres = emptyList(),
        year = null,
        trackNumber = null,
        discNumber = null,
        durationMs = 180_000L,
        format = format,
        sampleRate = sampleRate,
        bitRate = 1_000_000,
        bitDepth = bitDepth,
        hasArtwork = false,
        isHiRes = false,
        dateAddedMs = 0L,
        isExcluded = false,
        isForceIncluded = false
    )
}
