package app.curetto.player.feature.library

import app.curetto.player.core.model.TrackSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumDetailHeaderTest {

    @Test
    fun usesAlbumArtistsWithAlbumArtistOnlyFlagWhenPresent() {
        val tracks = listOf(
            testTrack(
                fileId = 1L,
                albumArtists = listOf(" Various Artists "),
                artists = listOf("Alice")
            ),
            testTrack(
                fileId = 2L,
                albumArtists = listOf("various artists", "  "),
                artists = listOf("Bob")
            )
        )

        val header = albumDetailHeader(tracks, fallbackName = "Fallback")

        assertEquals(listOf("Various Artists"), header.artistTargets.names)
        assertTrue(header.artistTargets.albumArtistOnly)
    }

    @Test
    fun fallsBackToDistinctTrimmedTrackArtistsWhenAlbumArtistsEmpty() {
        val tracks = listOf(
            testTrack(
                fileId = 1L,
                albumArtists = listOf("  "),
                artists = listOf(" Alice ", "bob")
            ),
            testTrack(
                fileId = 2L,
                albumArtists = emptyList(),
                artists = listOf("alice", "", "Carol")
            )
        )

        val header = albumDetailHeader(tracks, fallbackName = "Fallback")

        assertEquals(listOf("Alice", "bob", "Carol"), header.artistTargets.names)
        assertFalse(header.artistTargets.albumArtistOnly)
    }

    @Test
    fun returnsEmptyTargetsWhenBothArtistListsAreEmpty() {
        val tracks = listOf(
            testTrack(fileId = 1L, albumArtists = listOf(" "), artists = emptyList()),
            testTrack(fileId = 2L, albumArtists = emptyList(), artists = listOf(""))
        )

        val header = albumDetailHeader(tracks, fallbackName = "Fallback")

        assertEquals(emptyList<String>(), header.artistTargets.names)
        assertFalse(header.artistTargets.albumArtistOnly)
    }

    private fun testTrack(
        fileId: Long,
        albumArtists: List<String>,
        artists: List<String>,
        albumName: String = "Test Album",
        year: Int? = 2024
    ) = TrackSummary(
        fileId = fileId,
        trackFingerprint = "fp-$fileId",
        semanticKey = "sk-$fileId",
        contentUri = "content://media/external/audio/media/$fileId",
        relativePath = "Music/Test/",
        fileName = "track$fileId.flac",
        title = "Track $fileId",
        sortKey = "track $fileId",
        artistSortKey = null,
        albumKey = "test-album",
        albumName = albumName,
        albumArtists = albumArtists,
        artists = artists,
        genres = emptyList(),
        year = year,
        trackNumber = fileId.toInt(),
        discNumber = 1,
        durationMs = 180_000L,
        format = "flac",
        sampleRate = 48_000,
        bitRate = 1_500_000,
        bitDepth = 24,
        hasArtwork = false,
        isHiRes = false,
        dateAddedMs = 1_000L,
        isExcluded = false,
        isForceIncluded = false
    )
}
