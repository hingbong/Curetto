package app.curetto.player.core.scanner

import app.curetto.player.core.model.AlbumSortField
import app.curetto.player.core.model.AlbumSummary
import app.curetto.player.core.model.ArtistSortField
import app.curetto.player.core.model.ArtistSummary
import app.curetto.player.core.model.PlaylistSortField
import app.curetto.player.core.model.PlaylistSummary
import app.curetto.player.core.model.SortDirection
import app.curetto.player.core.model.TrackSortField
import app.curetto.player.core.model.TrackSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class LibrarySortComparatorsTest {
    @Test
    fun titleSortHonorsDirectionAndKeepsFileIdStableOnTies() {
        val beta = track(fileId = 1L, title = "Beta", sortKey = "beta")
        val alpha = track(fileId = 2L, title = "Alpha", sortKey = "alpha")
        val tieLow = track(fileId = 3L, title = "Same", sortKey = "same")
        val tieHigh = track(fileId = 4L, title = "Same", sortKey = "same")
        val input = listOf(beta, alpha, tieHigh, tieLow)

        assertEquals(
            listOf(alpha, beta, tieLow, tieHigh),
            sortedTracks(input, TrackSortField.TITLE, SortDirection.ASCENDING)
        )
        assertEquals(
            listOf(tieLow, tieHigh, beta, alpha),
            sortedTracks(input, TrackSortField.TITLE, SortDirection.DESCENDING)
        )
    }

    @Test
    fun titleSortReversesTitlesWhenSortKeysMatch() {
        val first = track(fileId = 5L, title = "Aaa", sortKey = "same")
        val second = track(fileId = 6L, title = "Bbb", sortKey = "same")

        assertEquals(
            listOf(first, second),
            sortedTracks(
                listOf(second, first),
                TrackSortField.TITLE,
                SortDirection.ASCENDING
            )
        )
        assertEquals(
            listOf(second, first),
            sortedTracks(
                listOf(first, second),
                TrackSortField.TITLE,
                SortDirection.DESCENDING
            )
        )
    }

    @Test
    fun dateAddedDescendingKeepsSameTimestampTracksInNaturalTitleOrder() {
        val olderFirst = track(
            fileId = 1L,
            title = "A",
            sortKey = "a",
            dateAddedMs = 100L
        )
        val olderSecond = track(
            fileId = 2L,
            title = "B",
            sortKey = "b",
            dateAddedMs = 100L
        )
        val newer = track(fileId = 3L, title = "C", sortKey = "c", dateAddedMs = 200L)
        val input = listOf(olderSecond, newer, olderFirst)

        assertEquals(
            listOf(newer, olderFirst, olderSecond),
            sortedTracks(input, TrackSortField.DATE_ADDED, SortDirection.DESCENDING)
        )
        assertEquals(
            listOf(olderFirst, olderSecond, newer),
            sortedTracks(input, TrackSortField.DATE_ADDED, SortDirection.ASCENDING)
        )
    }

    @Test
    fun durationDescendingKeepsSameLengthTracksInNaturalTitleOrder() {
        val shortFirst = track(
            fileId = 1L,
            title = "A",
            sortKey = "a",
            durationMs = 100_000L
        )
        val shortSecond = track(
            fileId = 2L,
            title = "B",
            sortKey = "b",
            durationMs = 100_000L
        )
        val long = track(fileId = 3L, title = "C", sortKey = "c", durationMs = 300_000L)
        val input = listOf(shortSecond, long, shortFirst)

        assertEquals(
            listOf(long, shortFirst, shortSecond),
            sortedTracks(input, TrackSortField.DURATION, SortDirection.DESCENDING)
        )
        assertEquals(
            listOf(shortFirst, shortSecond, long),
            sortedTracks(input, TrackSortField.DURATION, SortDirection.ASCENDING)
        )
    }

    @Test
    fun artistSortPrefersExplicitArtistSortKeyAndAppliesDirection() {
        val explicitKey = track(
            fileId = 1L,
            title = "Zeta Track",
            artist = "Zeta",
            artistSortKey = "aaa"
        )
        val fallbackKey = track(
            fileId = 2L,
            title = "Alpha Track",
            artist = "Alpha",
            artistSortKey = null
        )
        val input = listOf(fallbackKey, explicitKey)

        assertEquals(
            listOf(explicitKey, fallbackKey),
            sortedTracks(input, TrackSortField.ARTIST, SortDirection.ASCENDING)
        )
        assertEquals(
            listOf(fallbackKey, explicitKey),
            sortedTracks(input, TrackSortField.ARTIST, SortDirection.DESCENDING)
        )
    }

    @Test
    fun artistSortTieBreaksByAlbumThenDiscAndTrackNaturally() {
        val alphaDisc2 = track(
            fileId = 1L,
            title = "Alpha Disc 2",
            artist = "Same",
            artistSortKey = "same",
            albumName = "Alpha",
            discNumber = 2,
            trackNumber = 1
        )
        val alphaDisc1Track2 = track(
            fileId = 2L,
            title = "Alpha Disc 1 Track 2",
            artist = "Same",
            artistSortKey = "same",
            albumName = "Alpha",
            discNumber = 1,
            trackNumber = 2
        )
        val alphaDisc1Track1 = track(
            fileId = 3L,
            title = "Alpha Disc 1 Track 1",
            artist = "Same",
            artistSortKey = "same",
            albumName = "Alpha",
            discNumber = 1,
            trackNumber = 1
        )
        val beta = track(
            fileId = 4L,
            title = "Beta",
            artist = "Same",
            artistSortKey = "same",
            albumName = "Beta",
            discNumber = 1,
            trackNumber = 1
        )
        val input = listOf(beta, alphaDisc2, alphaDisc1Track2, alphaDisc1Track1)

        assertEquals(
            listOf(alphaDisc1Track1, alphaDisc1Track2, alphaDisc2, beta),
            sortedTracks(input, TrackSortField.ARTIST, SortDirection.DESCENDING)
        )
    }

    @Test
    fun albumTrackSortHonorsDirectionAndTieBreaksByDiscAndTrack() {
        val beta = track(fileId = 1L, title = "Beta Track", albumName = "Beta")
        val alphaDisc2 = track(
            fileId = 2L,
            title = "Alpha Disc 2",
            albumName = "Alpha",
            discNumber = 2,
            trackNumber = 1
        )
        val alphaDisc1Track2 = track(
            fileId = 3L,
            title = "Alpha Disc 1 Track 2",
            albumName = "Alpha",
            discNumber = 1,
            trackNumber = 2
        )
        val alphaDisc1Track1 = track(
            fileId = 4L,
            title = "Alpha Disc 1 Track 1",
            albumName = "Alpha",
            discNumber = 1,
            trackNumber = 1
        )
        val input = listOf(beta, alphaDisc2, alphaDisc1Track2, alphaDisc1Track1)

        assertEquals(
            listOf(alphaDisc1Track1, alphaDisc1Track2, alphaDisc2, beta),
            sortedTracks(input, TrackSortField.ALBUM, SortDirection.ASCENDING)
        )
        assertEquals(
            listOf(beta, alphaDisc1Track1, alphaDisc1Track2, alphaDisc2),
            sortedTracks(input, TrackSortField.ALBUM, SortDirection.DESCENDING)
        )
    }

    @Test
    fun albumTitleSortHonorsDirection() {
        val alpha = album(albumKey = "album-a", albumName = "Alpha")
        val beta = album(albumKey = "album-b", albumName = "Beta")
        val input = listOf(beta, alpha)

        assertEquals(
            listOf(alpha, beta),
            sortedAlbums(input, AlbumSortField.TITLE, SortDirection.ASCENDING)
        )
        assertEquals(
            listOf(beta, alpha),
            sortedAlbums(input, AlbumSortField.TITLE, SortDirection.DESCENDING)
        )
    }

    @Test
    fun albumArtistSortTieBreaksByAlbumNameNaturally() {
        val artistAlbumB = album(
            albumKey = "amy-b",
            albumName = "B",
            displayArtist = "Amy"
        )
        val artistAlbumA = album(
            albumKey = "amy-a",
            albumName = "A",
            displayArtist = "Amy"
        )
        val artistZ = album(
            albumKey = "zed-a",
            albumName = "A",
            displayArtist = "Zed"
        )
        val input = listOf(artistZ, artistAlbumB, artistAlbumA)

        assertEquals(
            listOf(artistAlbumA, artistAlbumB, artistZ),
            sortedAlbums(input, AlbumSortField.ARTIST, SortDirection.ASCENDING)
        )
        assertEquals(
            listOf(artistZ, artistAlbumA, artistAlbumB),
            sortedAlbums(input, AlbumSortField.ARTIST, SortDirection.DESCENDING)
        )
    }

    @Test
    fun albumYearSortAlwaysPutsMissingYearsLast() {
        val year2010 = album(
            albumKey = "y-2010",
            albumName = "Tens",
            year = 2010
        )
        val year2020Alpha = album(
            albumKey = "y-2020-a",
            albumName = "Alpha",
            year = 2020
        )
        val year2020Bravo = album(
            albumKey = "y-2020-b",
            albumName = "Bravo",
            year = 2020
        )
        val missing = album(
            albumKey = "y-none",
            albumName = "Unknown",
            year = null
        )
        val input = listOf(missing, year2020Bravo, year2010, year2020Alpha)

        assertEquals(
            listOf(year2010, year2020Alpha, year2020Bravo, missing),
            sortedAlbums(input, AlbumSortField.YEAR, SortDirection.ASCENDING)
        )
        assertEquals(
            listOf(year2020Alpha, year2020Bravo, year2010, missing),
            sortedAlbums(input, AlbumSortField.YEAR, SortDirection.DESCENDING)
        )
    }

    @Test
    fun albumTrackCountSortHonorsDirectionAndTieBreaksByAlbumName() {
        val five = album(albumKey = "five", albumName = "Zeta", trackCount = 5)
        val twoAlpha = album(albumKey = "two-a", albumName = "Alpha", trackCount = 2)
        val twoBravo = album(albumKey = "two-b", albumName = "Bravo", trackCount = 2)
        val input = listOf(five, twoBravo, twoAlpha)

        assertEquals(
            listOf(twoAlpha, twoBravo, five),
            sortedAlbums(input, AlbumSortField.TRACK_COUNT, SortDirection.ASCENDING)
        )
        assertEquals(
            listOf(five, twoAlpha, twoBravo),
            sortedAlbums(input, AlbumSortField.TRACK_COUNT, SortDirection.DESCENDING)
        )
    }

    @Test
    fun artistNameSortHonorsDirectionAndUsesStoredSortKey() {
        val alphaByKey = ArtistSummary(
            name = "Zeta",
            sortKey = "aaa",
            trackCount = 1,
            albumCount = 1,
            artworkUri = null
        )
        val betaByKey = ArtistSummary(
            name = "Alpha",
            sortKey = "zzz",
            trackCount = 1,
            albumCount = 1,
            artworkUri = null
        )
        val input = listOf(betaByKey, alphaByKey)

        assertEquals(
            listOf(alphaByKey, betaByKey),
            sortedArtists(input, ArtistSortField.NAME, SortDirection.ASCENDING)
        )
        assertEquals(
            listOf(betaByKey, alphaByKey),
            sortedArtists(input, ArtistSortField.NAME, SortDirection.DESCENDING)
        )
    }

    @Test
    fun artistTrackCountSortTieBreaksByNameAscending() {
        val fiveZeta = artist(name = "Zeta", trackCount = 5, albumCount = 1)
        val fiveAlpha = artist(name = "Alpha", trackCount = 5, albumCount = 1)
        val twoBravo = artist(name = "Bravo", trackCount = 2, albumCount = 1)
        val input = listOf(fiveZeta, twoBravo, fiveAlpha)

        assertEquals(
            listOf(twoBravo, fiveAlpha, fiveZeta),
            sortedArtists(input, ArtistSortField.TRACK_COUNT, SortDirection.ASCENDING)
        )
        assertEquals(
            listOf(fiveAlpha, fiveZeta, twoBravo),
            sortedArtists(input, ArtistSortField.TRACK_COUNT, SortDirection.DESCENDING)
        )
    }

    @Test
    fun artistAlbumCountSortTieBreaksByNameAscending() {
        val threeAlbums = artist(name = "Zeta", trackCount = 1, albumCount = 3)
        val oneAlbumAlpha = artist(name = "Alpha", trackCount = 1, albumCount = 1)
        val oneAlbumBravo = artist(name = "Bravo", trackCount = 1, albumCount = 1)
        val input = listOf(threeAlbums, oneAlbumBravo, oneAlbumAlpha)

        assertEquals(
            listOf(oneAlbumAlpha, oneAlbumBravo, threeAlbums),
            sortedArtists(input, ArtistSortField.ALBUM_COUNT, SortDirection.ASCENDING)
        )
        assertEquals(
            listOf(threeAlbums, oneAlbumAlpha, oneAlbumBravo),
            sortedArtists(input, ArtistSortField.ALBUM_COUNT, SortDirection.DESCENDING)
        )
    }

    @Test
    fun playlistNameSortHonorsDirection() {
        val alpha = playlist(id = 1L, name = "Alpha", trackCount = 1, updatedAtMs = 10L)
        val beta = playlist(id = 2L, name = "Beta", trackCount = 2, updatedAtMs = 20L)
        val input = listOf(beta, alpha)

        assertEquals(
            listOf(alpha, beta),
            sortedPlaylists(input, PlaylistSortField.NAME, SortDirection.ASCENDING)
        )
        assertEquals(
            listOf(beta, alpha),
            sortedPlaylists(input, PlaylistSortField.NAME, SortDirection.DESCENDING)
        )
    }

    @Test
    fun playlistUpdatedAtSortTieBreaksByNameAscending() {
        val newer = playlist(id = 1L, name = "Zeta", trackCount = 1, updatedAtMs = 200L)
        val olderAlpha = playlist(id = 2L, name = "Alpha", trackCount = 1, updatedAtMs = 100L)
        val olderBravo = playlist(id = 3L, name = "Bravo", trackCount = 1, updatedAtMs = 100L)
        val input = listOf(olderBravo, newer, olderAlpha)

        assertEquals(
            listOf(newer, olderAlpha, olderBravo),
            sortedPlaylists(input, PlaylistSortField.UPDATED_AT, SortDirection.DESCENDING)
        )
        assertEquals(
            listOf(olderAlpha, olderBravo, newer),
            sortedPlaylists(input, PlaylistSortField.UPDATED_AT, SortDirection.ASCENDING)
        )
    }

    @Test
    fun playlistTrackCountSortTieBreaksByNameAscending() {
        val five = playlist(id = 1L, name = "Zeta", trackCount = 5, updatedAtMs = 10L)
        val twoAlpha = playlist(id = 2L, name = "Alpha", trackCount = 2, updatedAtMs = 10L)
        val twoBravo = playlist(id = 3L, name = "Bravo", trackCount = 2, updatedAtMs = 10L)
        val input = listOf(five, twoBravo, twoAlpha)

        assertEquals(
            listOf(twoAlpha, twoBravo, five),
            sortedPlaylists(input, PlaylistSortField.TRACK_COUNT, SortDirection.ASCENDING)
        )
        assertEquals(
            listOf(five, twoAlpha, twoBravo),
            sortedPlaylists(input, PlaylistSortField.TRACK_COUNT, SortDirection.DESCENDING)
        )
    }

    private fun sortedTracks(
        tracks: List<TrackSummary>,
        field: TrackSortField,
        direction: SortDirection,
        pinyinFallback: Boolean = false
    ): List<TrackSummary> = tracks.sortedWith { left, right ->
        LibrarySortComparators.compareTracks(
            left,
            right,
            field,
            direction,
            pinyinFallback
        )
    }

    private fun sortedAlbums(
        albums: List<AlbumSummary>,
        field: AlbumSortField,
        direction: SortDirection,
        pinyinFallback: Boolean = false
    ): List<AlbumSummary> = albums.sortedWith { left, right ->
        LibrarySortComparators.compareAlbums(
            left,
            right,
            field,
            direction,
            pinyinFallback
        )
    }

    private fun sortedArtists(
        artists: List<ArtistSummary>,
        field: ArtistSortField,
        direction: SortDirection
    ): List<ArtistSummary> = artists.sortedWith { left, right ->
        LibrarySortComparators.compareArtists(left, right, field, direction)
    }

    private fun sortedPlaylists(
        playlists: List<PlaylistSummary>,
        field: PlaylistSortField,
        direction: SortDirection
    ): List<PlaylistSummary> = playlists.sortedWith { left, right ->
        LibrarySortComparators.comparePlaylists(left, right, field, direction)
    }

    private fun track(
        fileId: Long,
        title: String,
        sortKey: String? = title.lowercase(),
        artist: String = "Artist",
        artistSortKey: String? = null,
        albumName: String = "Album",
        dateAddedMs: Long = 0L,
        durationMs: Long = 180_000L,
        discNumber: Int? = null,
        trackNumber: Int? = null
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
        albumKey = "album-${albumName.lowercase()}",
        albumName = albumName,
        albumArtists = listOf(artist),
        artists = listOf(artist),
        genres = emptyList(),
        year = null,
        trackNumber = trackNumber,
        discNumber = discNumber,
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

    private fun album(
        albumKey: String,
        albumName: String,
        displayArtist: String = "Artist",
        year: Int? = null,
        trackCount: Int = 1
    ): AlbumSummary = AlbumSummary(
        albumKey = albumKey,
        albumName = albumName,
        displayArtist = displayArtist,
        year = year,
        trackCount = trackCount,
        totalDurationMs = 0L,
        artworkUri = null,
        hasHiResTrack = false
    )

    private fun artist(name: String, trackCount: Int, albumCount: Int): ArtistSummary =
        ArtistSummary(
            name = name,
            sortKey = name.lowercase(),
            trackCount = trackCount,
            albumCount = albumCount,
            artworkUri = null
        )

    private fun playlist(
        id: Long,
        name: String,
        trackCount: Int,
        updatedAtMs: Long
    ): PlaylistSummary = PlaylistSummary(
        id = id,
        playlistUuid = "uuid-$id",
        name = name,
        trackCount = trackCount,
        artworkUri = null,
        updatedAtMs = updatedAtMs
    )
}
