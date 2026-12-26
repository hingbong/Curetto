package app.curetto.player.core.database

import app.curetto.player.core.database.dao.PlayEventStatsProjection
import app.curetto.player.core.database.entity.PlayEventEntity
import app.curetto.player.core.database.entity.TrackEntity
import app.curetto.player.core.database.model.TrackSummaryProjection
import app.curetto.player.core.model.FilterRule
import app.curetto.player.core.model.LyricsInfo
import app.curetto.player.core.model.PlayEndReason
import app.curetto.player.core.model.PlayEventRecord
import app.curetto.player.core.model.RuleMatchType
import app.curetto.player.core.model.RuleTargetField
import app.curetto.player.core.model.TrackSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MappersTest {
    @Test
    fun filterRuleEntityRoundTripPreservesEveryField() {
        val rule = FilterRule(
            id = 7L,
            name = "No vocals",
            pattern = "off vocal",
            matchType = RuleMatchType.REGEX,
            targetField = RuleTargetField.RELATIVE_PATH,
            maxDurationSec = 300,
            isEnabled = false,
            isPreset = true
        )

        val entity = rule.toEntity()

        assertEquals("REGEX", entity.matchType)
        assertEquals("RELATIVE_PATH", entity.targetField)
        assertEquals(rule, entity.toDomain())
    }

    @Test
    fun playEventRoundTripPreservesEveryField() {
        val record = PlayEventRecord(
            eventUuid = "event-1",
            trackFingerprint = "fp-track",
            semanticKey = "title|artist|180",
            titleSnapshot = "Title",
            albumKeySnapshot = "album-key",
            albumNameSnapshot = "Album",
            artistsSnapshot = listOf("Artist A", "Artist B"),
            startedAtMs = 1_700_000_000_000L,
            hourOfDay = 22,
            listenedMs = 35_000L,
            trackDurationMs = 180_000L,
            isValidPlay = true,
            isHiRes = true,
            isManualSelection = true,
            endReason = PlayEndReason.COMPLETED
        )

        val roundTrip = record.toEntity().toRecord()

        assertEquals(record, roundTrip)
        assertEquals(PlayEndReason.COMPLETED, roundTrip.endReason)
    }

    @Test
    fun legacyEndReasonFallsBackToUnknown() {
        val entity = PlayEventEntity(
            eventUuid = "event-legacy",
            trackFingerprint = "fp-track",
            semanticKey = "title|artist|180",
            titleSnapshot = "Title",
            albumKeySnapshot = "album-key",
            albumNameSnapshot = "Album",
            artistsSnapshotJson = """["Artist A"]""",
            startedAtMs = 10L,
            hourOfDay = 9,
            listenedMs = 1_000L,
            trackDurationMs = 180_000L,
            isValidPlay = false,
            isHiRes = false,
            isManualSelection = false,
            endReason = "LEGACY_OR_UNKNOWN"
        )

        val record = entity.toRecord()

        assertEquals(PlayEndReason.UNKNOWN, record.endReason)
        assertEquals(listOf("Artist A"), record.artistsSnapshot)
        assertFalse(record.isValidPlay)
    }

    @Test
    fun statsProjectionReusesCachedArtistsAndMapsFields() {
        val projection = PlayEventStatsProjection(
            trackFingerprint = "fp-stats",
            semanticKey = "title|artist|200",
            titleSnapshot = "Stats Title",
            albumKeySnapshot = "album-key",
            albumNameSnapshot = "Stats Album",
            artistsSnapshotJson = """["Artist A","Artist B"]""",
            startedAtMs = 1_700_000_000_000L,
            hourOfDay = 21,
            listenedMs = 20_000L,
            isHiRes = true
        )
        val cache = mutableMapOf<String, List<String>>()

        val first = projection.toRecord(cache)
        val cached = cache[projection.artistsSnapshotJson]
        val second = projection.toRecord(cache)

        assertNotNull(cached)
        assertSame(cached, first.artistsSnapshot)
        assertSame(first.artistsSnapshot, second.artistsSnapshot)
        assertEquals(1, cache.size)
        assertEquals("", first.eventUuid)
        assertEquals("fp-stats", first.trackFingerprint)
        assertEquals("title|artist|200", first.semanticKey)
        assertEquals("Stats Title", first.titleSnapshot)
        assertEquals("album-key", first.albumKeySnapshot)
        assertEquals("Stats Album", first.albumNameSnapshot)
        assertEquals(listOf("Artist A", "Artist B"), first.artistsSnapshot)
        assertEquals(1_700_000_000_000L, first.startedAtMs)
        assertEquals(21, first.hourOfDay)
        assertEquals(20_000L, first.listenedMs)
        assertEquals(0L, first.trackDurationMs)
        assertTrue(first.isValidPlay)
        assertTrue(first.isHiRes)
        assertFalse(first.isManualSelection)
        assertEquals(PlayEndReason.UNKNOWN, first.endReason)
    }

    @Test
    fun trackSummaryProjectionMapsEveryField() {
        val projection = TrackSummaryProjection(
            fileId = 11L,
            trackFingerprint = "fp-11",
            semanticKey = "title|artist|180",
            contentUri = "content://11",
            relativePath = "Music/sync/",
            fileName = "11.flac",
            title = "Projection Title",
            sortKey = "projection title",
            artistSortKey = "artist",
            albumKey = "album-key",
            albumName = "Projection Album",
            albumArtists = listOf("Album Artist"),
            artists = listOf("Artist A", "Artist B"),
            genres = listOf("Pop", "Rock"),
            year = 2024,
            trackNumber = 3,
            discNumber = 1,
            durationMs = 180_000L,
            format = "FLAC",
            sampleRate = 96_000,
            bitRate = 5_000_000,
            bitDepth = 24,
            hasArtwork = true,
            isHiRes = true,
            dateAddedMs = 1_700_000_000_000L,
            isExcluded = false,
            isForceIncluded = true
        )
        val expected = TrackSummary(
            fileId = 11L,
            trackFingerprint = "fp-11",
            semanticKey = "title|artist|180",
            contentUri = "content://11",
            relativePath = "Music/sync/",
            fileName = "11.flac",
            title = "Projection Title",
            sortKey = "projection title",
            artistSortKey = "artist",
            albumKey = "album-key",
            albumName = "Projection Album",
            albumArtists = listOf("Album Artist"),
            artists = listOf("Artist A", "Artist B"),
            genres = listOf("Pop", "Rock"),
            year = 2024,
            trackNumber = 3,
            discNumber = 1,
            durationMs = 180_000L,
            format = "FLAC",
            sampleRate = 96_000,
            bitRate = 5_000_000,
            bitDepth = 24,
            hasArtwork = true,
            isHiRes = true,
            dateAddedMs = 1_700_000_000_000L,
            isExcluded = false,
            isForceIncluded = true
        )

        assertEquals(expected, projection.toSummary())
    }

    @Test
    fun trackEntityToDetailMapsSummaryAndDetailFields() {
        val entity = TrackEntity(
            fileId = 99L,
            trackFingerprint = "fp-99",
            semanticKey = "title|artist|200",
            contentUri = "content://99",
            relativePath = "Music/sync/Album/",
            fileName = "99.flac",
            title = "Entity Title",
            sortKey = "entity title",
            needsSortKey = true,
            artistSortKey = "artist",
            albumKey = "album-key",
            albumName = "Entity Album",
            albumArtists = listOf("Album Artist"),
            artists = listOf("Artist A"),
            genres = listOf("J-Pop"),
            year = 2025,
            trackNumber = 5,
            discNumber = 2,
            durationMs = 200_000L,
            format = "FLAC",
            sampleRate = 44_100,
            bitRate = 1_411_200,
            bitDepth = 16,
            hasArtwork = true,
            isHiRes = false,
            dateAddedMs = 1_700_000_000_000L,
            isExcluded = true,
            isForceIncluded = false,
            embeddedLyrics = "[00:00.00]la",
            externalLrcUri = "content://lrc/99",
            excludedByRuleId = 5L,
            dateModifiedSec = 123_456L,
            sizeBytes = 987_654L
        )

        val detail = entity.toDetail()
        val expectedSummary = TrackSummary(
            fileId = 99L,
            trackFingerprint = "fp-99",
            semanticKey = "title|artist|200",
            contentUri = "content://99",
            relativePath = "Music/sync/Album/",
            fileName = "99.flac",
            title = "Entity Title",
            sortKey = "entity title",
            artistSortKey = "artist",
            albumKey = "album-key",
            albumName = "Entity Album",
            albumArtists = listOf("Album Artist"),
            artists = listOf("Artist A"),
            genres = listOf("J-Pop"),
            year = 2025,
            trackNumber = 5,
            discNumber = 2,
            durationMs = 200_000L,
            format = "FLAC",
            sampleRate = 44_100,
            bitRate = 1_411_200,
            bitDepth = 16,
            hasArtwork = true,
            isHiRes = false,
            dateAddedMs = 1_700_000_000_000L,
            isExcluded = true,
            isForceIncluded = false
        )

        assertEquals(expectedSummary, detail.summary)
        assertEquals(987_654L, detail.sizeBytes)
        assertEquals("[00:00.00]la", detail.embeddedLyrics)
        assertEquals("content://lrc/99", detail.externalLrcUri)
        assertEquals(5L, detail.excludedByRuleId)
        assertEquals(LyricsInfo(), detail.lyricsInfo)
    }
}
