package app.curetto.player.feature.library

import app.curetto.player.core.model.TrackSortField
import app.curetto.player.core.model.TrackSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongsDisplayModelTest {
    @Test
    fun titleSortBuildsAdjacentSectionsAndPreservesTrackOrder() {
        val tracks = listOf(
            track(fileId = 1L, title = "Apple", sortKey = "apple"),
            track(fileId = 2L, title = "Apricot", sortKey = "apricot"),
            track(fileId = 3L, title = "Banana", sortKey = "banana"),
            track(fileId = 4L, title = "漢字", sortKey = null),
            track(fileId = 5L, title = "123", sortKey = "123")
        )

        val model = buildSongsDisplayModel(tracks, TrackSortField.TITLE)

        assertTrue(model.showFastIndex)
        assertFalse(model.isFlat)
        assertEquals(listOf("A", "B", "漢", "#"), model.sections.map { it.key })
        assertEquals(
            listOf(listOf(0, 1), listOf(2), listOf(3), listOf(4)),
            model.sections.map { it.trackIndices }
        )
        assertEquals(listOf(0, 1, 2, 3, 4), model.orderedTrackIndices)
        assertEquals(tracks, model.orderedTrackIndices.map { tracks[it] })
        assertEquals(
            listOf(0, 3, 5, 7),
            model.sections.map { it.headerItemIndex }
        )
        assertEquals(
            mapOf("A" to 0, "B" to 3, "漢" to 5, "#" to 7),
            model.sectionStarts
        )
        assertEquals(
            mapOf(1L to 1, 2L to 2, 3L to 4, 4L to 6, 5L to 8),
            model.itemIndicesByFileId
        )
    }

    @Test
    fun artistSortUsesArtistSortKeyThenFirstArtistLocalSortKey() {
        val tracks = listOf(
            track(
                fileId = 1L,
                title = "One",
                artistSortKey = "aaa",
                artists = listOf("Zeta")
            ),
            track(
                fileId = 2L,
                title = "Two",
                artistSortKey = null,
                artists = listOf("あいう")
            ),
            track(
                fileId = 3L,
                title = "Three",
                artistSortKey = null,
                artists = listOf("Beta")
            ),
            track(
                fileId = 4L,
                title = "Four",
                artistSortKey = null,
                artists = listOf("漢字")
            ),
            track(
                fileId = 5L,
                title = "Five",
                artistSortKey = null,
                artists = listOf("Alpha")
            )
        )

        val model = buildSongsDisplayModel(tracks, TrackSortField.ARTIST)

        assertTrue(model.showFastIndex)
        assertEquals(
            listOf("A", "あ", "B", "漢", "A"),
            model.sections.map { it.key }
        )
        assertEquals(
            listOf(listOf(0), listOf(1), listOf(2), listOf(3), listOf(4)),
            model.sections.map { it.trackIndices }
        )
        assertEquals(listOf(0, 1, 2, 3, 4), model.orderedTrackIndices)
        assertEquals(tracks, model.orderedTrackIndices.map { tracks[it] })
        assertEquals(
            mapOf(1L to 1, 2L to 3, 3L to 5, 4L to 7, 5L to 9),
            model.itemIndicesByFileId
        )
    }

    @Test
    fun albumSortGroupsByAlbumNameWithoutFastIndex() {
        val tracks = listOf(
            track(fileId = 1L, title = "One", albumName = "Album A"),
            track(fileId = 2L, title = "Two", albumName = "Album A"),
            track(fileId = 3L, title = "Three", albumName = "Album B"),
            track(fileId = 4L, title = "Four", albumName = " "),
            track(fileId = 5L, title = "Five", albumName = "Album A")
        )

        val model = buildSongsDisplayModel(
            tracks,
            TrackSortField.ALBUM,
            albumFallback = "Unknown album"
        )

        assertFalse(model.showFastIndex)
        assertFalse(model.isFlat)
        assertEquals(
            listOf("Album A", "Album B", "Unknown album", "Album A"),
            model.sections.map { it.key }
        )
        assertEquals(
            listOf(listOf(0, 1), listOf(2), listOf(3), listOf(4)),
            model.sections.map { it.trackIndices }
        )
        assertEquals(listOf(0, 3, 5, 7), model.sections.map { it.headerItemIndex })
        assertEquals(listOf(0, 1, 2, 3, 4), model.orderedTrackIndices)
        assertEquals(tracks, model.orderedTrackIndices.map { tracks[it] })
        assertEquals(
            mapOf(1L to 1, 2L to 2, 3L to 4, 4L to 6, 5L to 8),
            model.itemIndicesByFileId
        )
    }

    @Test
    fun adjacentRunsKeepRepeatedSectionKeysSeparateAndPreserveOrder() {
        val tracks = listOf(
            track(fileId = 1L, title = "Apple", sortKey = "apple"),
            track(fileId = 2L, title = "Banana", sortKey = "banana"),
            track(fileId = 3L, title = "Apricot", sortKey = "apricot")
        )

        val model = buildSongsDisplayModel(tracks, TrackSortField.TITLE)

        assertEquals(listOf("A", "B", "A"), model.sections.map { it.key })
        assertEquals(
            listOf(listOf(0), listOf(1), listOf(2)),
            model.sections.map { it.trackIndices }
        )
        assertEquals(listOf(0, 2, 4), model.sections.map { it.headerItemIndex })
        assertEquals(listOf(0, 1, 2), model.orderedTrackIndices)
        assertEquals(tracks, model.orderedTrackIndices.map { tracks[it] })
        assertEquals(
            mapOf(1L to 1, 2L to 3, 3L to 5),
            model.itemIndicesByFileId
        )
    }

    @Test
    fun linearSortFieldsReturnFlatModelInInputOrder() {
        val tracks = listOf(
            track(fileId = 1L, title = "One", dateAddedMs = 300L, durationMs = 10L),
            track(fileId = 2L, title = "Two", dateAddedMs = 100L, durationMs = 30L),
            track(fileId = 3L, title = "Three", dateAddedMs = 200L, durationMs = 20L)
        )

        listOf(TrackSortField.DATE_ADDED, TrackSortField.DURATION).forEach { field ->
            val model = buildSongsDisplayModel(tracks, field)

            assertTrue(model.isFlat)
            assertFalse(model.showFastIndex)
            assertTrue(model.sections.isEmpty())
            assertEquals(emptyList<String>(), model.sectionLabels)
            assertTrue(model.sectionStarts.isEmpty())
            assertEquals(listOf(0, 1, 2), model.orderedTrackIndices)
            assertEquals(tracks, model.orderedTrackIndices.map { tracks[it] })
            assertEquals(
                mapOf(1L to 0, 2L to 1, 3L to 2),
                model.itemIndicesByFileId
            )
        }
    }

    private fun track(
        fileId: Long,
        title: String,
        sortKey: String? = title.lowercase(),
        artistSortKey: String? = null,
        artists: List<String> = listOf("Artist"),
        albumName: String = "Album",
        dateAddedMs: Long = 0L,
        durationMs: Long = 180_000L
    ): TrackSummary = TrackSummary(
        fileId = fileId,
        trackFingerprint = "fp-$fileId",
        semanticKey = "semantic-$fileId",
        contentUri = "content://track/$fileId",
        relativePath = "Music/sync/",
        fileName = "$fileId.flac",
        title = title,
        sortKey = sortKey,
        artistSortKey = artistSortKey,
        albumKey = "album-$fileId",
        albumName = albumName,
        albumArtists = artists,
        artists = artists,
        genres = emptyList(),
        year = null,
        trackNumber = null,
        discNumber = null,
        durationMs = durationMs,
        format = "FLAC",
        sampleRate = 44_100,
        bitRate = 1_000_000,
        bitDepth = 16,
        hasArtwork = false,
        isHiRes = false,
        dateAddedMs = dateAddedMs,
        isExcluded = false,
        isForceIncluded = false
    )
}
