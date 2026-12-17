package app.curetto.player.core.scanner

import app.curetto.player.core.model.TrackSummary
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySearchMatchTest {
    @Test
    fun matchesTitleIgnoringCaseAndTrimsQuery() {
        val track = track(title = "Midnight Sun")

        assertTrue(track.matchesSearchQuery("midnight"))
        assertTrue(track.matchesSearchQuery("SUN"))
        assertTrue(track.matchesSearchQuery("  midnight  "))
    }

    @Test
    fun matchesAlbumFileNameAndArtists() {
        val track = track(
            title = "Track",
            albumName = "Starlight Collection",
            fileName = "sunset-take.flac",
            artists = listOf("Alpha", "Beta Two"),
            albumArtists = listOf("Gamma Ensemble")
        )

        assertTrue(track.matchesSearchQuery("starlight"))
        assertTrue(track.matchesSearchQuery("take.flac"))
        assertTrue(track.matchesSearchQuery("beta"))
        assertTrue(track.matchesSearchQuery("gamma"))
    }

    @Test
    fun blankAndUnmatchedQueriesReturnFalse() {
        val track = track(title = "Midnight Sun")

        assertFalse(track.matchesSearchQuery(""))
        assertFalse(track.matchesSearchQuery("   "))
        assertFalse(track.matchesSearchQuery("does-not-exist"))
    }

    private fun track(
        title: String,
        albumName: String = "Album",
        fileName: String = "song.flac",
        artists: List<String> = listOf("Artist"),
        albumArtists: List<String> = listOf("Album Artist")
    ): TrackSummary = TrackSummary(
        fileId = 1L,
        trackFingerprint = "fp",
        semanticKey = "title|artist|180",
        contentUri = "content://1",
        relativePath = "Music/sync/",
        fileName = fileName,
        title = title,
        sortKey = "title",
        artistSortKey = null,
        albumKey = "album",
        albumName = albumName,
        albumArtists = albumArtists,
        artists = artists,
        genres = emptyList(),
        year = null,
        trackNumber = null,
        discNumber = null,
        durationMs = 180_000L,
        format = "FLAC",
        sampleRate = 44_100,
        bitRate = 1_000_000,
        bitDepth = 16,
        hasArtwork = false,
        isHiRes = false,
        dateAddedMs = 0L,
        isExcluded = false,
        isForceIncluded = false
    )
}
