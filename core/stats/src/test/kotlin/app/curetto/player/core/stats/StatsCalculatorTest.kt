package app.curetto.player.core.stats

import app.curetto.player.core.model.StatsPeriod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsCalculatorTest {
    @Test
    fun `single track albums in different folders rank separately`() {
        val keys = listOf("best of::Music/Ａ", "best of::Music/A")
        val tracks = keys.mapIndexed { index, key ->
            buildTrack(index.toLong(), albumKey = key, albumArtists = emptyList())
        }
        val report = StatsCalculator.calculate(
            StatsPeriod.AllTime,
            tracks.map { buildEvent(it.trackFingerprint) },
            tracks,
            0L
        )
        assertEquals(keys.toSet(), report.topAlbums.map { it.albumKey }.toSet())
        assertTrue(report.topAlbums.all { it.validPlayCount == 1 })
    }

    @Test
    fun `a slash in a tagged album artist does not split its album`() {
        val tracks = listOf("AC/DC", "ac/dc").mapIndexed { index, credit ->
            buildTrack(index.toLong(), albumKey = "best of::$credit", albumArtists = listOf(credit))
        }
        val report = StatsCalculator.calculate(
            StatsPeriod.AllTime,
            tracks.map { buildEvent(it.trackFingerprint) },
            tracks,
            0L
        )
        assertEquals(2, report.topAlbums.single().distinctTracksPlayed)
    }

    @Test
    fun `offline albums keep known folders and fold artist names`() {
        val folderKey = "best of::Music/Ａ"
        val track = buildTrack(albumKey = folderKey, albumArtists = emptyList())
        val events = listOf(
            buildEvent("missing-1", albumKeySnapshot = "best of::AC/DC"),
            buildEvent("missing-2", albumKeySnapshot = "best of::ac/dc"),
            buildEvent("missing-3", albumKeySnapshot = folderKey),
            buildEvent(track.trackFingerprint)
        )
        val report = StatsCalculator.calculate(StatsPeriod.AllTime, events, listOf(track), 0L)
        assertEquals(2, report.topAlbums.size)
        assertEquals(2, report.topAlbums.single { it.albumKey == folderKey }.distinctTracksPlayed)
        assertTrue(report.topAlbums.all { it.validPlayCount == 2 })
    }

    @Test
    fun `invalid events are excluded from every metric`() {
        val events = listOf(
            buildEvent(
                fingerprint = "fp-a",
                uuid = "a-valid",
                albumKeySnapshot = "album-1",
                albumNameSnapshot = "Album 1",
                artistsSnapshot = listOf("Artist A"),
                startedAtMs = 1_000L,
                hourOfDay = 9,
                listenedMs = 60_000L,
                isHiRes = true
            ),
            buildEvent(
                fingerprint = "fp-a",
                uuid = "a-invalid",
                startedAtMs = 2_000L,
                hourOfDay = 23,
                listenedMs = 900_000L,
                isValidPlay = false,
                isHiRes = false
            ),
            buildEvent(
                fingerprint = "fp-b",
                uuid = "b-invalid",
                albumKeySnapshot = "album-2",
                startedAtMs = 3_000L,
                hourOfDay = 20,
                listenedMs = 500_000L,
                isValidPlay = false
            )
        )
        val tracks = listOf(
            buildTrack(
                fileId = 1L,
                fingerprint = "fp-a",
                semanticKey = "sem-a",
                albumKey = "album-1",
                albumName = "Album 1"
            ),
            buildTrack(
                fileId = 2L,
                fingerprint = "fp-b",
                semanticKey = "sem-b",
                albumKey = "album-2",
                albumName = "Album 2"
            )
        )

        val report = StatsCalculator.calculate(
            period = StatsPeriod.Last7Days,
            events = events,
            currentTracks = tracks,
            generatedAtMs = 777L
        )

        assertEquals(StatsPeriod.Last7Days, report.period)
        assertEquals(777L, report.generatedAtMs)
        assertEquals(60_000L, report.totalListenedMs)
        assertEquals(1, report.totalValidPlays)
        assertEquals(1, report.distinctTracksPlayed)
        assertEquals(1f, report.hiResPlayRatio, 0.0001f)
        assertEquals("07:00 - 10:00", report.peakHourRangeLabel)

        assertEquals(1, report.topTracks.size)
        val topTrack = report.topTracks.single()
        assertEquals("fp-a", topTrack.trackFingerprint)
        assertEquals(1, topTrack.validPlayCount)
        assertEquals(60_000L, topTrack.totalListenedMs)
        assertNotNull(topTrack.resolvedTrack)
        assertEquals(1L, topTrack.resolvedTrack?.fileId)

        assertEquals(1, report.topArtists.size)
        val topArtist = report.topArtists.single()
        assertEquals("Artist 1", topArtist.artistName)
        assertEquals(1, topArtist.validPlayCount)
        assertEquals(60_000L, topArtist.totalListenedMs)
        assertNull(topArtist.artworkUri)

        assertEquals(1, report.topAlbums.size)
        val topAlbum = report.topAlbums.single()
        assertEquals("album-1", topAlbum.albumKey)
        assertEquals("Album 1", topAlbum.albumName)
        assertEquals(1, topAlbum.validPlayCount)
        assertEquals(1, topAlbum.distinctTracksPlayed)
        assertEquals(60_000L, topAlbum.totalListenedMs)
    }

    @Test
    fun `top tracks sort by valid plays then listened time then title`() {
        val events = listOf(
            buildEvent(
                "fp-c",
                uuid = "c-1",
                titleSnapshot = "Alpha",
                startedAtMs = 1,
                listenedMs = 60_000
            ),
            buildEvent(
                "fp-c",
                uuid = "c-2",
                titleSnapshot = "Alpha",
                startedAtMs = 2,
                listenedMs = 60_000
            ),
            buildEvent(
                "fp-b",
                uuid = "b-1",
                titleSnapshot = "Beta",
                startedAtMs = 3,
                listenedMs = 50_000
            ),
            buildEvent(
                "fp-b",
                uuid = "b-2",
                titleSnapshot = "Beta",
                startedAtMs = 4,
                listenedMs = 50_000
            ),
            buildEvent(
                "fp-a",
                uuid = "a-1",
                titleSnapshot = "Zeta",
                startedAtMs = 5,
                listenedMs = 30_000
            ),
            buildEvent(
                "fp-a",
                uuid = "a-2",
                titleSnapshot = "Zeta",
                startedAtMs = 6,
                listenedMs = 40_000
            ),
            buildEvent(
                "fp-d",
                uuid = "d-1",
                titleSnapshot = "Delta",
                startedAtMs = 7,
                listenedMs = 200_000
            ),
            buildEvent(
                "fp-e",
                uuid = "e-1",
                titleSnapshot = "Echo",
                startedAtMs = 8,
                listenedMs = 200_000
            ),
            buildEvent(
                "fp-f",
                uuid = "f-1",
                titleSnapshot = "Foxtrot",
                startedAtMs = 9,
                listenedMs = 10_000
            )
        )

        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = events,
            currentTracks = emptyList(),
            generatedAtMs = 0L
        )

        assertEquals(
            listOf("Alpha", "Beta", "Zeta", "Delta", "Echo", "Foxtrot"),
            report.topTracks.map { it.title }
        )
        assertEquals(
            listOf(2, 2, 2, 1, 1, 1),
            report.topTracks.map { it.validPlayCount }
        )
        assertEquals(
            listOf(120_000L, 100_000L, 70_000L, 200_000L, 200_000L, 10_000L),
            report.topTracks.map { it.totalListenedMs }
        )
        assertEquals(9, report.totalValidPlays)
        assertEquals(700_000L, report.totalListenedMs)
        assertEquals(6, report.distinctTracksPlayed)
    }

    @Test
    fun `top artists credit only the lead artist and fall back to unknown artist`() {
        val events = listOf(
            buildEvent(
                "fp-1",
                uuid = "e1",
                artistsSnapshot = listOf("A", "B"),
                startedAtMs = 1,
                listenedMs = 60_000
            ),
            buildEvent(
                "fp-2",
                uuid = "e2",
                artistsSnapshot = listOf("A", "A"),
                startedAtMs = 2,
                listenedMs = 40_000
            ),
            buildEvent(
                "fp-3",
                uuid = "e3",
                artistsSnapshot = emptyList(),
                startedAtMs = 3,
                listenedMs = 50_000
            ),
            buildEvent(
                "fp-4",
                uuid = "e4",
                artistsSnapshot = listOf("B", "C"),
                startedAtMs = 4,
                listenedMs = 50_000
            )
        )

        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = events,
            currentTracks = emptyList(),
            generatedAtMs = 0L
        )

        assertEquals(
            listOf("A", "B", "Unknown Artist"),
            report.topArtists.map { it.artistName }
        )
        assertEquals(listOf(2, 1, 1), report.topArtists.map { it.validPlayCount })
        assertEquals(
            listOf(100_000L, 50_000L, 50_000L),
            report.topArtists.map { it.totalListenedMs }
        )
        assertTrue(report.topArtists.all { it.artworkUri == null })
    }

    @Test
    fun `group credits do not award plays to every member`() {
        val walkure = listOf("Walküre", "JUNNA", "Minori Suzuki")
        val events = listOf(
            buildEvent(
                "fp-1",
                uuid = "e1",
                artistsSnapshot = walkure,
                startedAtMs = 1,
                listenedMs = 60_000
            ),
            buildEvent(
                "fp-2",
                uuid = "e2",
                artistsSnapshot = walkure,
                startedAtMs = 2,
                listenedMs = 60_000
            ),
            buildEvent(
                "fp-3",
                uuid = "e3",
                artistsSnapshot = listOf("JUNNA"),
                startedAtMs = 3,
                listenedMs = 30_000
            )
        )

        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = events,
            currentTracks = emptyList(),
            generatedAtMs = 0L
        )

        assertEquals(listOf("Walküre", "JUNNA"), report.topArtists.map { it.artistName })
        assertEquals(listOf(2, 1), report.topArtists.map { it.validPlayCount })
        assertEquals(listOf(120_000L, 30_000L), report.topArtists.map { it.totalListenedMs })
    }

    @Test
    fun `top artists are limited to ten`() {
        val names = ('A'..'L').map { it.toString() }
        val events = names.mapIndexed { index, name ->
            buildEvent(
                "fp-$index",
                uuid = "e-$index",
                artistsSnapshot = listOf(name, "Shared Credit"),
                startedAtMs = index.toLong(),
                listenedMs = 30_000
            )
        }

        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = events,
            currentTracks = emptyList(),
            generatedAtMs = 0L
        )

        assertEquals(
            listOf("A", "B", "C", "D", "E", "F", "G", "H", "I", "J"),
            report.topArtists.map { it.artistName }
        )
        assertTrue(report.topArtists.none { it.artistName == "Shared Credit" })
    }

    @Test
    fun `top albums require two tracks unless the library album has one track`() {
        val events = listOf(
            buildEvent(
                "fp-s",
                uuid = "s1",
                albumKeySnapshot = "album-single",
                albumNameSnapshot = "Single Album",
                artistsSnapshot = listOf("Artist S"),
                startedAtMs = 1,
                listenedMs = 30_000
            ),
            buildEvent(
                "fp-s",
                uuid = "s2",
                albumKeySnapshot = "album-single",
                albumNameSnapshot = "Single Album",
                artistsSnapshot = listOf("Artist S"),
                startedAtMs = 2,
                listenedMs = 40_000
            ),
            buildEvent(
                "fp-m1",
                uuid = "m1",
                albumKeySnapshot = "album-multi",
                albumNameSnapshot = "Multi Album",
                artistsSnapshot = listOf("Artist M"),
                startedAtMs = 3,
                listenedMs = 50_000
            ),
            buildEvent(
                "fp-m2",
                uuid = "m2",
                albumKeySnapshot = "album-multi",
                albumNameSnapshot = "Multi Album",
                artistsSnapshot = listOf("Artist M"),
                startedAtMs = 4,
                listenedMs = 60_000
            ),
            buildEvent(
                "fp-m2",
                uuid = "m-invalid",
                albumKeySnapshot = "album-multi",
                albumNameSnapshot = "Multi Album",
                artistsSnapshot = listOf("Artist M"),
                startedAtMs = 5,
                listenedMs = 100_000,
                isValidPlay = false
            ),
            buildEvent(
                "fp-x",
                uuid = "x1",
                albumKeySnapshot = "album-missing",
                albumNameSnapshot = "Missing Album",
                startedAtMs = 6,
                listenedMs = 90_000
            ),
            buildEvent(
                "fp-q1",
                uuid = "q1",
                albumKeySnapshot = "album-two",
                albumNameSnapshot = "Two Album",
                startedAtMs = 7,
                listenedMs = 200_000
            ),
            buildEvent(
                "fp-p1",
                uuid = "p1",
                albumKeySnapshot = "album-third",
                albumNameSnapshot = "Third Album",
                startedAtMs = 8,
                listenedMs = 20_000
            ),
            buildEvent(
                "fp-p2",
                uuid = "p2",
                albumKeySnapshot = "album-third",
                albumNameSnapshot = "Third Album",
                startedAtMs = 9,
                listenedMs = 20_000
            )
        )
        val tracks = listOf(
            buildTrack(
                1L,
                fingerprint = "fp-s",
                semanticKey = "sem-s",
                albumKey = "album-single",
                albumName = "Single Album"
            ),
            buildTrack(
                2L,
                fingerprint = "fp-m1",
                semanticKey = "sem-m1",
                albumKey = "album-multi",
                albumName = "Multi Album"
            ),
            buildTrack(
                3L,
                fingerprint = "fp-m2",
                semanticKey = "sem-m2",
                albumKey = "album-multi",
                albumName = "Multi Album"
            ),
            buildTrack(
                4L,
                fingerprint = "fp-q1",
                semanticKey = "sem-q1",
                albumKey = "album-two",
                albumName = "Two Album"
            ),
            buildTrack(
                5L,
                fingerprint = "fp-q2",
                semanticKey = "sem-q2",
                albumKey = "album-two",
                albumName = "Two Album"
            ),
            buildTrack(
                6L,
                fingerprint = "fp-p1",
                semanticKey = "sem-p1",
                albumKey = "album-third",
                albumName = "Third Album"
            ),
            buildTrack(
                7L,
                fingerprint = "fp-p2",
                semanticKey = "sem-p2",
                albumKey = "album-third",
                albumName = "Third Album"
            )
        )

        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = events,
            currentTracks = tracks,
            generatedAtMs = 0L
        )

        assertEquals(
            listOf("album-multi", "album-single", "album-third"),
            report.topAlbums.map { it.albumKey }
        )
        val multi = report.topAlbums[0]
        assertEquals("Multi Album", multi.albumName)
        assertEquals(2, multi.distinctTracksPlayed)
        assertEquals(2, multi.validPlayCount)
        assertEquals(110_000L, multi.totalListenedMs)

        val single = report.topAlbums[1]
        assertEquals("album-single", single.albumKey)
        assertEquals(1, single.distinctTracksPlayed)
        assertEquals(2, single.validPlayCount)
        assertEquals(70_000L, single.totalListenedMs)

        val third = report.topAlbums[2]
        assertEquals("album-third", third.albumKey)
        assertEquals(2, third.distinctTracksPlayed)
        assertEquals(40_000L, third.totalListenedMs)
    }

    @Test
    fun `latest event snapshot and resolved track drive the rankings`() {
        val events = listOf(
            buildEvent(
                "fp-a",
                uuid = "a1",
                semanticKey = "sem-a",
                titleSnapshot = "First Title",
                albumKeySnapshot = "album-a",
                albumNameSnapshot = "First Album",
                artistsSnapshot = listOf("Latest Artist", "Featured"),
                startedAtMs = 1_000,
                listenedMs = 10_000
            ),
            buildEvent(
                "fp-a",
                uuid = "a2",
                semanticKey = "sem-a",
                titleSnapshot = "Latest Title",
                albumKeySnapshot = "album-a",
                albumNameSnapshot = "Latest Album",
                artistsSnapshot = listOf("Latest Artist", "Featured"),
                startedAtMs = 2_000,
                listenedMs = 30_000
            ),
            buildEvent(
                "fp-deleted",
                uuid = "b1",
                semanticKey = "sem-fallback",
                titleSnapshot = "Fallback Title",
                albumKeySnapshot = "album-b",
                albumNameSnapshot = "Fallback Album",
                artistsSnapshot = listOf("Fallback Artist"),
                startedAtMs = 3_000,
                listenedMs = 50_000
            ),
            buildEvent(
                "fp-noart",
                uuid = "d1",
                semanticKey = "sem-noart",
                titleSnapshot = "No Art Title",
                albumKeySnapshot = "album-c",
                albumNameSnapshot = "No Art Album",
                artistsSnapshot = listOf("No Art Artist"),
                startedAtMs = 4_000,
                listenedMs = 20_000
            ),
            buildEvent(
                "fp-gone",
                uuid = "c1",
                semanticKey = "sem-gone",
                titleSnapshot = "Gone Title",
                albumKeySnapshot = "album-b",
                albumNameSnapshot = "Gone Album",
                artistsSnapshot = listOf("Gone Artist"),
                startedAtMs = 5_000,
                listenedMs = 60_000
            )
        )
        val tracks = listOf(
            buildTrack(
                10L,
                fingerprint = "fp-a",
                semanticKey = "sem-a",
                title = "Library Title",
                albumKey = "album-a",
                albumName = "Library Album",
                artists = listOf("Library Artist"),
                albumArtists = listOf("Library Album Artist"),
                hasArtwork = true,
                contentUri = "content://art/a"
            ),
            buildTrack(
                11L,
                fingerprint = "fp-g",
                semanticKey = "sem-fallback",
                title = "Library Fallback Title",
                albumKey = "album-b",
                albumName = "Library Fallback Album",
                artists = listOf("Library Fallback Artist"),
                albumArtists = listOf("Library Fallback Album Artist"),
                hasArtwork = true,
                contentUri = "content://art/b"
            ),
            buildTrack(
                12L,
                fingerprint = "fp-noart",
                semanticKey = "sem-noart",
                title = "No Art Library Title",
                albumKey = "album-c",
                albumName = "No Art Library Album",
                artists = listOf("No Art Library Artist"),
                albumArtists = emptyList(),
                hasArtwork = false,
                contentUri = "content://art/c"
            )
        )

        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = events,
            currentTracks = tracks,
            generatedAtMs = 0L
        )

        val resolvedTrack = report.topTracks[0]
        assertEquals("Library Title", resolvedTrack.title)
        assertEquals("Library Artist", resolvedTrack.artistDisplay)
        assertEquals("Library Album", resolvedTrack.albumName)
        assertEquals(2, resolvedTrack.validPlayCount)
        assertEquals(40_000L, resolvedTrack.totalListenedMs)
        assertEquals(10L, resolvedTrack.resolvedTrack?.fileId)

        assertEquals(
            listOf("fp-gone", "fp-deleted", "fp-noart"),
            report.topTracks.drop(1).map { it.trackFingerprint }
        )
        val deletedTrack = report.topTracks[1]
        assertNull(deletedTrack.resolvedTrack)
        assertEquals("Gone Title", deletedTrack.title)
        assertEquals("Gone Artist", deletedTrack.artistDisplay)
        assertEquals("Gone Album", deletedTrack.albumName)

        val relinkedTrack = report.topTracks[2]
        assertEquals(11L, relinkedTrack.resolvedTrack?.fileId)
        assertEquals("Library Fallback Title", relinkedTrack.title)
        assertEquals("Library Fallback Artist", relinkedTrack.artistDisplay)
        assertEquals("Library Fallback Album", relinkedTrack.albumName)

        val noArtTrack = report.topTracks[3]
        assertEquals(12L, noArtTrack.resolvedTrack?.fileId)
        assertEquals("No Art Library Title", noArtTrack.title)
        assertEquals("No Art Library Artist", noArtTrack.artistDisplay)
        assertEquals("No Art Library Album", noArtTrack.albumName)
        assertNull(noArtTrack.resolvedTrack?.takeIf { it.hasArtwork })

        val artists = report.topArtists.associateBy { it.artistName }
        val libraryArtist = artists.getValue("Library Artist")
        assertEquals(2, libraryArtist.validPlayCount)
        assertEquals(40_000L, libraryArtist.totalListenedMs)
        assertEquals("content://art/a", libraryArtist.artworkUri)
        val goneArtist = artists.getValue("Gone Artist")
        assertEquals(1, goneArtist.validPlayCount)
        assertEquals(60_000L, goneArtist.totalListenedMs)
        assertNull(goneArtist.artworkUri)
        val fallbackArtist = artists.getValue("Library Fallback Artist")
        assertEquals(1, fallbackArtist.validPlayCount)
        assertEquals(50_000L, fallbackArtist.totalListenedMs)
        assertEquals("content://art/b", fallbackArtist.artworkUri)
        val noArtArtist = artists.getValue("No Art Library Artist")
        assertEquals(1, noArtArtist.validPlayCount)
        assertEquals(20_000L, noArtArtist.totalListenedMs)
        assertNull(noArtArtist.artworkUri)
        assertNull(artists["Latest Artist"])
        assertNull(artists["Featured"])
        assertNull(artists["Fallback Artist"])
        assertNull(artists["No Art Artist"])
        assertEquals(
            listOf(
                "Library Artist",
                "Gone Artist",
                "Library Fallback Artist",
                "No Art Library Artist"
            ),
            report.topArtists.map { it.artistName }
        )

        assertEquals(
            listOf("album-b", "album-a", "album-c"),
            report.topAlbums.map { it.albumKey }
        )
        val albumB = report.topAlbums[0]
        assertEquals("Library Fallback Album", albumB.albumName)
        assertEquals("Library Fallback Album Artist", albumB.artistDisplay)
        assertEquals("content://art/b", albumB.artworkUri)
        assertEquals(2, albumB.distinctTracksPlayed)
        assertEquals(2, albumB.validPlayCount)
        assertEquals(110_000L, albumB.totalListenedMs)
        val albumA = report.topAlbums[1]
        assertEquals("Library Album", albumA.albumName)
        assertEquals("Library Album Artist", albumA.artistDisplay)
        assertEquals("content://art/a", albumA.artworkUri)
        assertEquals(1, albumA.distinctTracksPlayed)
        assertEquals(2, albumA.validPlayCount)
        assertEquals(40_000L, albumA.totalListenedMs)
        val albumC = report.topAlbums[2]
        assertEquals("No Art Library Album", albumC.albumName)
        assertEquals("No Art Library Artist", albumC.artistDisplay)
        assertNull(albumC.artworkUri)
        assertEquals(1, albumC.distinctTracksPlayed)
        assertEquals(1, albumC.validPlayCount)
        assertEquals(20_000L, albumC.totalListenedMs)
    }

    @Test
    fun `hi res ratio counts only valid events`() {
        val events = listOf(
            buildEvent("fp-1", uuid = "1", isValidPlay = true, isHiRes = true),
            buildEvent("fp-2", uuid = "2", isValidPlay = true, isHiRes = false),
            buildEvent("fp-3", uuid = "3", isValidPlay = true, isHiRes = true),
            buildEvent("fp-4", uuid = "4", isValidPlay = false, isHiRes = false)
        )

        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = events,
            currentTracks = emptyList(),
            generatedAtMs = 0L
        )

        assertEquals(3, report.totalValidPlays)
        assertEquals(2f / 3f, report.hiResPlayRatio, 0.0001f)
    }

    @Test
    fun `empty events produce a zeroed report`() {
        val period = StatsPeriod.Custom(5L, 6L)
        val report = StatsCalculator.calculate(
            period = period,
            events = emptyList(),
            currentTracks = listOf(buildTrack(1L)),
            generatedAtMs = 123L
        )

        assertEquals(period, report.period)
        assertEquals(123L, report.generatedAtMs)
        assertEquals(0L, report.totalListenedMs)
        assertEquals(0, report.totalValidPlays)
        assertEquals(0, report.distinctTracksPlayed)
        assertEquals(0f, report.hiResPlayRatio, 0.0001f)
        assertEquals(StatsCalculator.NO_PEAK_HOUR_LABEL, report.peakHourRangeLabel)
        assertTrue(report.topTracks.isEmpty())
        assertTrue(report.topArtists.isEmpty())
        assertTrue(report.topAlbums.isEmpty())
    }

    @Test
    fun `peak hour window wraps past midnight`() {
        val events = listOf(
            buildEvent("fp-1", uuid = "1", hourOfDay = 22),
            buildEvent("fp-2", uuid = "2", hourOfDay = 23),
            buildEvent("fp-3", uuid = "3", hourOfDay = 0)
        )

        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = events,
            currentTracks = emptyList(),
            generatedAtMs = 0L
        )

        assertEquals("22:00 - 01:00", report.peakHourRangeLabel)
    }

    @Test
    fun `peak hour ties pick the earliest window`() {
        val events = listOf(
            buildEvent("fp-1", uuid = "1", hourOfDay = 12),
            buildEvent("fp-2", uuid = "2", hourOfDay = 13)
        )

        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = events,
            currentTracks = emptyList(),
            generatedAtMs = 0L
        )

        assertEquals("11:00 - 14:00", report.peakHourRangeLabel)
    }

    @Test
    fun `peak hour at twenty three uses the earliest covering window`() {
        val events = listOf(buildEvent("fp-1", uuid = "1", hourOfDay = 23))

        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = events,
            currentTracks = emptyList(),
            generatedAtMs = 0L
        )

        assertEquals("21:00 - 00:00", report.peakHourRangeLabel)
    }

    @Test
    fun `tracks without any play event are not ranked`() {
        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = listOf(buildEvent("fp-1", uuid = "1", isValidPlay = false, listenedMs = 0)),
            currentTracks = listOf(buildTrack(1L)),
            generatedAtMs = 0L
        )

        assertTrue(report.topTracks.isEmpty())
        assertTrue(report.topArtists.isEmpty())
        assertTrue(report.topAlbums.isEmpty())
        assertEquals(0L, report.totalListenedMs)
        assertEquals(StatsCalculator.NO_PEAK_HOUR_LABEL, report.peakHourRangeLabel)
    }

    @Test
    fun `relinked re-encoded track plays merge under the current library fingerprint`() {
        val events = listOf(
            buildEvent(
                fingerprint = "fp-mp3",
                uuid = "mp3-1",
                semanticKey = "sem-song",
                titleSnapshot = "Song (MP3)",
                albumKeySnapshot = "album-old",
                albumNameSnapshot = "Old Album",
                artistsSnapshot = listOf("Old Artist"),
                startedAtMs = 1_000L,
                listenedMs = 60_000L
            ),
            buildEvent(
                fingerprint = "fp-flac",
                uuid = "flac-1",
                semanticKey = "sem-song",
                titleSnapshot = "Song (FLAC)",
                albumKeySnapshot = "album-1",
                albumNameSnapshot = "Snapshot Album",
                artistsSnapshot = listOf("Snapshot Artist"),
                startedAtMs = 2_000L,
                listenedMs = 120_000L
            )
        )
        val tracks = listOf(
            buildTrack(
                fileId = 7L,
                fingerprint = "fp-flac",
                semanticKey = "sem-song",
                title = "Current Song",
                albumKey = "album-1",
                albumName = "Current Album",
                artists = listOf("Current Artist"),
                albumArtists = listOf("Current Album Artist"),
                hasArtwork = true,
                contentUri = "content://art/song"
            )
        )

        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = events,
            currentTracks = tracks,
            generatedAtMs = 0L
        )

        assertEquals(1, report.topTracks.size)
        val track = report.topTracks.single()
        assertEquals("fp-flac", track.trackFingerprint)
        assertEquals("Current Song", track.title)
        assertEquals("Current Artist", track.artistDisplay)
        assertEquals("Current Album", track.albumName)
        assertEquals(2, track.validPlayCount)
        assertEquals(180_000L, track.totalListenedMs)
        assertEquals(7L, track.resolvedTrack?.fileId)
        val artist = report.topArtists.single()
        assertEquals("Current Artist", artist.artistName)
        assertEquals(2, artist.validPlayCount)
        assertEquals(180_000L, artist.totalListenedMs)
        assertEquals("content://art/song", artist.artworkUri)
        assertEquals(1, report.topAlbums.size)
        val album = report.topAlbums.single()
        assertEquals("album-1", album.albumKey)
        assertEquals("Current Album", album.albumName)
        assertEquals("Current Album Artist", album.artistDisplay)
        assertEquals("content://art/song", album.artworkUri)
        assertEquals(1, album.distinctTracksPlayed)
        assertEquals(2, album.validPlayCount)
        assertEquals(180_000L, album.totalListenedMs)
    }

    @Test
    fun `moved album folder plays merge under the current library album key`() {
        val events = listOf(
            buildEvent(
                fingerprint = "fp-1",
                uuid = "old-1",
                albumKeySnapshot = "album-old",
                albumNameSnapshot = "Compilation (old folder)",
                artistsSnapshot = listOf("Artist 1"),
                startedAtMs = 1_000L,
                listenedMs = 30_000L
            ),
            buildEvent(
                fingerprint = "fp-2",
                uuid = "old-2",
                albumKeySnapshot = "album-old",
                albumNameSnapshot = "Compilation (old folder)",
                artistsSnapshot = listOf("Artist 2"),
                startedAtMs = 2_000L,
                listenedMs = 40_000L
            ),
            buildEvent(
                fingerprint = "fp-1",
                uuid = "new-1",
                albumKeySnapshot = "album-new",
                albumNameSnapshot = "Compilation (snapshot)",
                artistsSnapshot = listOf("Artist 1"),
                startedAtMs = 3_000L,
                listenedMs = 50_000L
            )
        )
        val tracks = listOf(
            buildTrack(
                fileId = 1L,
                fingerprint = "fp-1",
                semanticKey = "sem-1",
                title = "Track 1",
                albumKey = "album-new",
                albumName = "Compilation",
                artists = listOf("Artist 1"),
                albumArtists = listOf("Compilation Album Artist")
            ),
            buildTrack(
                fileId = 2L,
                fingerprint = "fp-2",
                semanticKey = "sem-2",
                title = "Track 2",
                albumKey = "album-new",
                albumName = "Compilation",
                artists = listOf("Artist 2"),
                albumArtists = listOf("Compilation Album Artist")
            )
        )

        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = events,
            currentTracks = tracks,
            generatedAtMs = 0L
        )

        assertEquals(listOf("album-new"), report.topAlbums.map { it.albumKey })
        val album = report.topAlbums.single()
        assertEquals("Compilation", album.albumName)
        assertEquals("Compilation Album Artist", album.artistDisplay)
        assertEquals(2, album.distinctTracksPlayed)
        assertEquals(3, album.validPlayCount)
        assertEquals(120_000L, album.totalListenedMs)
        assertEquals(
            listOf("fp-1", "fp-2"),
            report.topTracks.map { it.trackFingerprint }
        )
        assertEquals(
            listOf("Track 1", "Track 2"),
            report.topTracks.map { it.title }
        )
    }

    @Test
    fun `exact semantic key relinks old fingerprint plays into one current track`() {
        val events = listOf(
            buildEvent(
                fingerprint = "fp-old",
                uuid = "exact-old",
                semanticKey = "song|artist|180",
                startedAtMs = 1_000L
            ),
            buildEvent(
                fingerprint = "fp-new",
                uuid = "exact-new",
                semanticKey = "song|artist|180",
                startedAtMs = 2_000L
            )
        )
        val tracks = listOf(
            buildTrack(
                fileId = 1L,
                fingerprint = "fp-new",
                semanticKey = "song|artist|180",
                durationMs = 180_200L,
                title = "Current Song"
            )
        )

        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = events,
            currentTracks = tracks,
            generatedAtMs = 0L
        )

        assertEquals(1, report.distinctTracksPlayed)
        assertEquals(1, report.topTracks.size)
        val topTrack = report.topTracks.single()
        assertEquals(2, topTrack.validPlayCount)
        assertEquals("fp-new", topTrack.resolvedTrack?.trackFingerprint)
        assertEquals("Current Song", topTrack.title)
    }

    @Test
    fun `semantic base key relinks within duration tolerance but not beyond it`() {
        val reencodedReport = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = listOf(
                buildEvent(
                    fingerprint = "fp-old",
                    uuid = "reencoded-old",
                    semanticKey = "song|artist|180",
                    startedAtMs = 1_000L
                ),
                buildEvent(
                    fingerprint = "fp-new",
                    uuid = "reencoded-new",
                    semanticKey = "song|artist|181",
                    startedAtMs = 2_000L
                )
            ),
            currentTracks = listOf(
                buildTrack(
                    fileId = 1L,
                    fingerprint = "fp-new",
                    semanticKey = "song|artist|181",
                    durationMs = 181_000L,
                    title = "Re-encoded Song"
                )
            ),
            generatedAtMs = 0L
        )

        assertEquals(1, reencodedReport.distinctTracksPlayed)
        assertEquals(1, reencodedReport.topTracks.size)
        val mergedTrack = reencodedReport.topTracks.single()
        assertEquals(2, mergedTrack.validPlayCount)
        assertEquals("fp-new", mergedTrack.resolvedTrack?.trackFingerprint)

        val outOfToleranceReport = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = listOf(
                buildEvent(
                    fingerprint = "fp-other-old",
                    uuid = "other-old",
                    semanticKey = "other|artist|180",
                    startedAtMs = 1_000L
                ),
                buildEvent(
                    fingerprint = "fp-other-new",
                    uuid = "other-new",
                    semanticKey = "other|artist|200",
                    startedAtMs = 2_000L
                )
            ),
            currentTracks = listOf(
                buildTrack(
                    fileId = 2L,
                    fingerprint = "fp-other-new",
                    semanticKey = "other|artist|200",
                    durationMs = 200_000L,
                    title = "Other Current"
                )
            ),
            generatedAtMs = 0L
        )

        assertEquals(2, outOfToleranceReport.distinctTracksPlayed)
        assertEquals(2, outOfToleranceReport.topTracks.size)
        val tracksByFingerprint = outOfToleranceReport.topTracks.associateBy { it.trackFingerprint }
        val unresolvedTrack = tracksByFingerprint.getValue("fp-other-old")
        assertNull(unresolvedTrack.resolvedTrack)
        assertEquals(1, unresolvedTrack.validPlayCount)
        val currentTrack = tracksByFingerprint.getValue("fp-other-new")
        assertEquals("fp-other-new", currentTrack.resolvedTrack?.trackFingerprint)
    }

    @Test
    fun `exact semantic key duplicate candidates pick closest duration`() {
        val events = listOf(
            buildEvent(
                fingerprint = "fp-missing",
                uuid = "dup-event",
                semanticKey = "dup|artist|180",
                startedAtMs = 1_000L
            )
        )
        val tracks = listOf(
            buildTrack(
                fileId = 1L,
                fingerprint = "fp-dup-900",
                semanticKey = "dup|artist|180",
                durationMs = 180_900L,
                title = "Farther Candidate"
            ),
            buildTrack(
                fileId = 2L,
                fingerprint = "fp-dup-100",
                semanticKey = "dup|artist|180",
                durationMs = 180_100L,
                title = "Closer Candidate"
            )
        )

        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = events,
            currentTracks = tracks,
            generatedAtMs = 0L
        )

        assertEquals(1, report.distinctTracksPlayed)
        assertEquals(1, report.topTracks.size)
        val topTrack = report.topTracks.single()
        assertEquals("fp-dup-100", topTrack.resolvedTrack?.trackFingerprint)
        assertEquals("Closer Candidate", topTrack.title)
    }

    @Test
    fun `single track album exemption counts only visible library tracks`() {
        val playedEvent = buildEvent(
            fingerprint = "fp-visible",
            uuid = "album-play",
            semanticKey = "visible|artist|180",
            albumKeySnapshot = "alb-x",
            albumNameSnapshot = "Album X",
            startedAtMs = 1_000L
        )
        val twoVisibleReport = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = listOf(playedEvent),
            currentTracks = listOf(
                buildTrack(
                    fileId = 1L,
                    fingerprint = "fp-visible",
                    semanticKey = "visible|artist|180",
                    albumKey = "alb-x",
                    albumName = "Album X"
                ),
                buildTrack(
                    fileId = 2L,
                    fingerprint = "fp-second-visible",
                    semanticKey = "second|artist|180",
                    albumKey = "alb-x",
                    albumName = "Album X"
                )
            ),
            generatedAtMs = 0L
        )
        assertTrue(twoVisibleReport.topAlbums.none { it.albumKey == "alb-x" })

        val excludedCompanionReport = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = listOf(playedEvent),
            currentTracks = listOf(
                buildTrack(
                    fileId = 1L,
                    fingerprint = "fp-visible",
                    semanticKey = "visible|artist|180",
                    albumKey = "alb-x",
                    albumName = "Album X"
                ),
                buildTrack(
                    fileId = 2L,
                    fingerprint = "fp-excluded",
                    semanticKey = "second|artist|180",
                    albumKey = "alb-x",
                    albumName = "Album X",
                    isExcluded = true,
                    isForceIncluded = false
                )
            ),
            generatedAtMs = 0L
        )
        assertEquals(
            listOf("alb-x"),
            excludedCompanionReport.topAlbums.map { it.albumKey }
        )
        assertEquals(1, excludedCompanionReport.topAlbums.single().distinctTracksPlayed)

        val forceIncludedCompanionReport = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = listOf(playedEvent),
            currentTracks = listOf(
                buildTrack(
                    fileId = 1L,
                    fingerprint = "fp-visible",
                    semanticKey = "visible|artist|180",
                    albumKey = "alb-x",
                    albumName = "Album X"
                ),
                buildTrack(
                    fileId = 2L,
                    fingerprint = "fp-force-included",
                    semanticKey = "second|artist|180",
                    albumKey = "alb-x",
                    albumName = "Album X",
                    isExcluded = true,
                    isForceIncluded = true
                )
            ),
            generatedAtMs = 0L
        )
        assertTrue(forceIncludedCompanionReport.topAlbums.none { it.albumKey == "alb-x" })
    }

    @Test
    fun `album keys normalize case and whitespace during aggregation`() {
        val events = listOf(
            buildEvent(
                fingerprint = "fp-1",
                uuid = "u1",
                albumKeySnapshot = "Album::Artist",
                albumNameSnapshot = "Album",
                startedAtMs = 1_000L,
                listenedMs = 30_000L
            ),
            buildEvent(
                fingerprint = "fp-2",
                uuid = "u2",
                albumKeySnapshot = "album::  artist  ",
                albumNameSnapshot = "Album",
                startedAtMs = 2_000L,
                listenedMs = 40_000L
            )
        )
        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = events,
            currentTracks = emptyList(),
            generatedAtMs = 0L
        )
        val album = report.topAlbums.single()
        assertEquals(2, album.distinctTracksPlayed)
        assertEquals(2, album.validPlayCount)
        assertEquals(70_000L, album.totalListenedMs)
    }

    @Test
    fun `blank album keys are skipped and blank track identities stay distinct`() {
        val events = listOf(
            buildEvent(
                fingerprint = "",
                uuid = "anon-1",
                semanticKey = "",
                albumKeySnapshot = "",
                albumNameSnapshot = "",
                listenedMs = 10_000L
            ),
            buildEvent(
                fingerprint = "",
                uuid = "anon-2",
                semanticKey = "   ",
                albumKeySnapshot = "   ",
                albumNameSnapshot = "",
                listenedMs = 20_000L
            )
        )
        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = events,
            currentTracks = emptyList(),
            generatedAtMs = 0L
        )
        assertEquals(2, report.distinctTracksPlayed)
        assertEquals(2, report.topTracks.size)
        assertTrue(report.topAlbums.isEmpty())
    }

    @Test
    fun `negative durations clamp to zero and totals saturate at max value`() {
        val events = listOf(
            buildEvent(
                fingerprint = "fp-neg",
                uuid = "neg",
                listenedMs = -5_000L
            ),
            buildEvent(
                fingerprint = "fp-max-1",
                uuid = "max-1",
                listenedMs = Long.MAX_VALUE - 10L
            ),
            buildEvent(
                fingerprint = "fp-max-2",
                uuid = "max-2",
                listenedMs = 1_000L
            )
        )
        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = events,
            currentTracks = emptyList(),
            generatedAtMs = 0L
        )
        assertEquals(Long.MAX_VALUE, report.totalListenedMs)
        val negTrack = report.topTracks.first { it.trackFingerprint == "fp-neg" }
        assertEquals(0L, negTrack.totalListenedMs)
    }

    @Test
    fun `track resolution prefers visible and artwork bearing copies and keeps earlier artwork`() {
        val events = listOf(
            buildEvent(
                fingerprint = "fp-dup",
                uuid = "u1",
                startedAtMs = 1_000L,
                listenedMs = 30_000L,
                artistsSnapshot = listOf("Snapshot Artist")
            ),
            buildEvent(
                fingerprint = "fp-deleted",
                uuid = "u2",
                startedAtMs = 2_000L,
                listenedMs = 30_000L,
                artistsSnapshot = listOf("Visible Artist")
            )
        )
        val tracks = listOf(
            buildTrack(
                fileId = 1L,
                fingerprint = "fp-dup",
                title = "Excluded Copy",
                artists = listOf("Visible Artist"),
                hasArtwork = true,
                contentUri = "content://art/excluded",
                isExcluded = true,
                isForceIncluded = false
            ),
            buildTrack(
                fileId = 2L,
                fingerprint = "fp-dup",
                title = "Visible No Art",
                artists = listOf("Visible Artist"),
                hasArtwork = false,
                contentUri = "content://art/no-art"
            ),
            buildTrack(
                fileId = 3L,
                fingerprint = "fp-dup",
                title = "Visible With Art",
                artists = listOf("Visible Artist"),
                hasArtwork = true,
                contentUri = "content://art/visible"
            )
        )
        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = events,
            currentTracks = tracks,
            generatedAtMs = 0L
        )
        assertEquals(
            3L,
            report.topTracks.first { it.trackFingerprint == "fp-dup" }
                .resolvedTrack?.fileId
        )
        assertEquals("content://art/visible", report.topArtists.single().artworkUri)
    }

    @Test
    fun `resolved track with blank artist entries falls back to snapshot artist`() {
        val events = listOf(
            buildEvent(
                fingerprint = "fp-blank-artist",
                uuid = "ba-1",
                artistsSnapshot = listOf("Fallback Artist")
            )
        )
        val tracks = listOf(
            buildTrack(
                fileId = 1L,
                fingerprint = "fp-blank-artist",
                artists = listOf("", "   ")
            )
        )
        val report = StatsCalculator.calculate(
            period = StatsPeriod.AllTime,
            events = events,
            currentTracks = tracks,
            generatedAtMs = 0L
        )
        assertEquals("Fallback Artist", report.topArtists.single().artistName)
    }
}
