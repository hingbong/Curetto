package app.curetto.player.feature.settings

import app.curetto.player.core.model.ExternalLyricsSummary
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.LyricsLibraryFilter
import app.curetto.player.core.model.LyricsSelectionMode
import app.curetto.player.core.model.LyricsTrackOverview
import app.curetto.player.core.model.TrackSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsManagementFilterTest {
    private val missing = overview(
        fileId = 1L,
        title = "Silent Horizon",
        artists = listOf("Aria"),
        albumName = "Dawn",
        fileName = "silent_horizon.flac"
    )
    private val externalOnlyTimed = overview(
        fileId = 2L,
        title = "Neon Rain",
        artists = listOf("Kenji"),
        albumName = "Midnight City",
        fileName = "neon_rain.mp3",
        externalFiles = listOf(
            ExternalLyricsSummary(
                displayName = "neon_rain_jp.ttml",
                format = LyricsFileFormat.TTML,
                isTimed = true
            )
        )
    )
    private val embeddedOnlyStatic = overview(
        fileId = 3L,
        title = "Paper Cranes",
        artists = listOf("Mina"),
        albumName = "Folded Sky",
        fileName = "paper_cranes.flac",
        hasEmbeddedLyrics = true,
        embeddedIsTimed = false
    )
    private val multipleSources = overview(
        fileId = 4L,
        title = "Glass Harbor",
        artists = listOf("Sora", "Ren"),
        albumName = "Tides",
        fileName = "glass_harbor.m4a",
        hasEmbeddedLyrics = true,
        embeddedIsTimed = true,
        externalFiles = listOf(
            ExternalLyricsSummary(
                displayName = "glass_harbor.lrc",
                format = LyricsFileFormat.LRC,
                isTimed = true
            )
        ),
        selectionMode = LyricsSelectionMode.EXTERNAL_FILE,
        selectedFileName = "glass_harbor.lrc"
    )
    private val externalStaticWithOffset = overview(
        fileId = 5L,
        title = "Amber Echo",
        artists = listOf("Yui"),
        albumName = "Autumn Notes",
        fileName = "amber_echo.wav",
        externalFiles = listOf(
            ExternalLyricsSummary(
                displayName = "amber_echo_alt.txt",
                format = LyricsFileFormat.TXT,
                isTimed = false
            )
        ),
        offsetMs = 250L
    )
    private val allItems = listOf(
        missing,
        externalOnlyTimed,
        embeddedOnlyStatic,
        multipleSources,
        externalStaticWithOffset
    )

    @Test
    fun countsEveryFilterBucketAccurately() {
        val counts = countLyricsFilters(allItems)

        assertEquals(5, counts[LyricsLibraryFilter.ALL])
        assertEquals(1, counts[LyricsLibraryFilter.MISSING])
        assertEquals(1, counts[LyricsLibraryFilter.MULTIPLE_SOURCES])
        assertEquals(2, counts[LyricsLibraryFilter.EXTERNAL_ONLY])
        assertEquals(1, counts[LyricsLibraryFilter.EMBEDDED_ONLY])
        assertEquals(2, counts[LyricsLibraryFilter.STATIC_ONLY])
        assertEquals(2, counts[LyricsLibraryFilter.MANUAL_SELECTION])
    }

    @Test
    fun filtersByEachLyricsLibraryFilter() {
        assertEquals(
            listOf(1L, 2L, 3L, 4L, 5L),
            filterLyricsOverviews(allItems, LyricsLibraryFilter.ALL, "").ids()
        )
        assertEquals(
            listOf(1L),
            filterLyricsOverviews(allItems, LyricsLibraryFilter.MISSING, "").ids()
        )
        assertEquals(
            listOf(4L),
            filterLyricsOverviews(allItems, LyricsLibraryFilter.MULTIPLE_SOURCES, "").ids()
        )
        assertEquals(
            listOf(2L, 5L),
            filterLyricsOverviews(allItems, LyricsLibraryFilter.EXTERNAL_ONLY, "").ids()
        )
        assertEquals(
            listOf(3L),
            filterLyricsOverviews(allItems, LyricsLibraryFilter.EMBEDDED_ONLY, "").ids()
        )
        assertEquals(
            listOf(3L, 5L),
            filterLyricsOverviews(allItems, LyricsLibraryFilter.STATIC_ONLY, "").ids()
        )
        assertEquals(
            listOf(4L, 5L),
            filterLyricsOverviews(allItems, LyricsLibraryFilter.MANUAL_SELECTION, "").ids()
        )
    }

    @Test
    fun searchesAcrossTitleArtistAlbumFileNameAndExternalLyricsName() {
        assertEquals(
            listOf(1L),
            filterLyricsOverviews(allItems, LyricsLibraryFilter.ALL, "  SILENT  ").ids()
        )
        assertEquals(
            listOf(4L),
            filterLyricsOverviews(allItems, LyricsLibraryFilter.ALL, "ren").ids()
        )
        assertEquals(
            listOf(2L),
            filterLyricsOverviews(allItems, LyricsLibraryFilter.ALL, "midnight city").ids()
        )
        assertEquals(
            listOf(3L),
            filterLyricsOverviews(allItems, LyricsLibraryFilter.ALL, "paper_cranes.flac").ids()
        )
        assertEquals(
            listOf(5L),
            filterLyricsOverviews(allItems, LyricsLibraryFilter.ALL, "amber_echo_alt.txt").ids()
        )
        assertEquals(
            listOf(2L),
            filterLyricsOverviews(allItems, LyricsLibraryFilter.EXTERNAL_ONLY, "_jp.ttml").ids()
        )
        assertEquals(
            emptyList<Long>(),
            filterLyricsOverviews(allItems, LyricsLibraryFilter.EMBEDDED_ONLY, "neon").ids()
        )
    }

    private fun List<LyricsTrackOverview>.ids(): List<Long> = map { it.track.fileId }

    private fun overview(
        fileId: Long,
        title: String,
        artists: List<String>,
        albumName: String,
        fileName: String,
        hasEmbeddedLyrics: Boolean = false,
        embeddedIsTimed: Boolean = false,
        externalFiles: List<ExternalLyricsSummary> = emptyList(),
        selectionMode: LyricsSelectionMode = LyricsSelectionMode.AUTO,
        selectedFileName: String? = null,
        offsetMs: Long = 0L
    ): LyricsTrackOverview = LyricsTrackOverview(
        track = TrackSummary(
            fileId = fileId,
            trackFingerprint = "fp-$fileId",
            semanticKey = "sk-$fileId",
            contentUri = "content://media/external/audio/media/$fileId",
            relativePath = "Music/sync/",
            fileName = fileName,
            title = title,
            sortKey = null,
            artistSortKey = null,
            albumKey = "album-$fileId",
            albumName = albumName,
            albumArtists = artists,
            artists = artists,
            genres = emptyList(),
            year = 2026,
            trackNumber = 1,
            discNumber = 1,
            durationMs = 180_000L,
            format = fileName.substringAfterLast('.').uppercase(),
            sampleRate = 44_100,
            bitRate = 320_000,
            bitDepth = 16,
            hasArtwork = false,
            isHiRes = false,
            dateAddedMs = 1_000L,
            isExcluded = false,
            isForceIncluded = false
        ),
        hasEmbeddedLyrics = hasEmbeddedLyrics,
        embeddedIsTimed = embeddedIsTimed,
        externalFiles = externalFiles,
        selectionMode = selectionMode,
        selectedFileName = selectedFileName,
        offsetMs = offsetMs
    )
}
