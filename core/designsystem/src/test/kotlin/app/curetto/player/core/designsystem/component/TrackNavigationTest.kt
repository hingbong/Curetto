package app.curetto.player.core.designsystem.component

import app.curetto.player.core.model.TrackSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackNavigationTest {

    @Test
    fun resolvesSinglePerformerWithoutAlbumArtistFallback() {
        val track = sampleTrack(
            artists = listOf("Liella!"),
            albumArtists = listOf("Various Artists")
        )
        val targets = resolveTrackArtistTargets(track)
        assertEquals(listOf("Liella!"), targets.names)
        assertFalse(targets.albumArtistOnly)
    }

    @Test
    fun trimsAndDeduplicatesMultiplePerformersCaseInsensitively() {
        val track = sampleTrack(
            artists = listOf("  Kanon ", "Keke", "kanon", "  ", "Sumire")
        )
        val targets = resolveTrackArtistTargets(track)
        assertEquals(listOf("Kanon", "Keke", "Sumire"), targets.names)
        assertFalse(targets.albumArtistOnly)
    }

    @Test
    fun fallsBackToAlbumArtistsWithAlbumArtistOnlyFlag() {
        val track = sampleTrack(
            artists = listOf("   "),
            albumArtists = listOf(" Aqours ", "aqours", "Saint Snow")
        )
        val targets = resolveTrackArtistTargets(track)
        assertEquals(listOf("Aqours", "Saint Snow"), targets.names)
        assertTrue(targets.albumArtistOnly)
    }

    @Test
    fun returnsEmptyTargetsWhenNoArtistsExist() {
        val track = sampleTrack(artists = emptyList(), albumArtists = emptyList())
        val targets = resolveTrackArtistTargets(track)
        assertTrue(targets.names.isEmpty())
        assertTrue(targets.albumArtistOnly)
    }

    @Test
    fun excludesCurrentArtistCaseInsensitively() {
        val singleTrack = sampleTrack(artists = listOf("Liella!"))
        assertTrue(
            resolveTrackArtistTargets(singleTrack, excludeArtistName = "liella!").names.isEmpty()
        )

        val collabTrack = sampleTrack(artists = listOf("Liella!", "Kanon", "Keke"))
        val remaining = resolveTrackArtistTargets(collabTrack, excludeArtistName = " kanon ")
        assertEquals(listOf("Liella!", "Keke"), remaining.names)
        assertFalse(remaining.albumArtistOnly)
    }

    private fun sampleTrack(
        artists: List<String> = emptyList(),
        albumArtists: List<String> = emptyList()
    ): TrackSummary = TrackSummary(
        fileId = 1L,
        trackFingerprint = "fp",
        semanticKey = "sk",
        contentUri = "content://media/audio/1",
        relativePath = "Music/sync/",
        fileName = "song.flac",
        title = "Song",
        sortKey = null,
        artistSortKey = null,
        albumKey = "album::artist",
        albumName = "Album",
        albumArtists = albumArtists,
        artists = artists,
        genres = emptyList(),
        year = 2026,
        trackNumber = 1,
        discNumber = 1,
        durationMs = 180_000L,
        format = "flac",
        sampleRate = 48_000,
        bitRate = 900_000,
        bitDepth = 24,
        hasArtwork = false,
        isHiRes = true,
        dateAddedMs = 0L,
        isExcluded = false,
        isForceIncluded = false
    )
}
