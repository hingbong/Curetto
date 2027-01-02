package app.curetto.player.core.database

import app.curetto.player.core.database.dao.PlayEventStatsProjection
import app.curetto.player.core.database.dao.TrackLyricsOverviewRow
import app.curetto.player.core.database.entity.PlayEventEntity
import app.curetto.player.core.database.entity.TrackEntity
import app.curetto.player.core.database.entity.TrackExternalLyricsEntity
import app.curetto.player.core.database.entity.TrackLyricsPreferenceEntity
import app.curetto.player.core.database.model.TrackSummaryProjection
import app.curetto.player.core.model.ExternalLyricsSummary
import app.curetto.player.core.model.FilterRule
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.LyricsInfo
import app.curetto.player.core.model.LyricsSelectionMode
import app.curetto.player.core.model.PlayEndReason
import app.curetto.player.core.model.PlayEventRecord
import app.curetto.player.core.model.RuleMatchType
import app.curetto.player.core.model.RuleTargetField
import app.curetto.player.core.model.TrackLyricsPreference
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
            titleSortCategory = 0,
            titleOrderKey = "entity title\u0001entity title",
            titleSectionKey = "E",
            artistSortCategory = 0,
            artistOrderKey = "artist\u0001artist",
            artistSectionKey = "A",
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

    @Test
    fun malformedFilterRuleEnumsAndJsonListsFallBackSafely() {
        val rule = app.curetto.player.core.database.entity.FilterRuleEntity(
            id = 1L,
            name = "Legacy",
            pattern = "foo",
            matchType = "UNKNOWN_MATCH",
            targetField = "UNKNOWN_FIELD",
            maxDurationSec = null,
            isEnabled = true,
            isPreset = false
        ).toDomain()

        assertEquals(RuleMatchType.CONTAINS_IGNORE_CASE, rule.matchType)
        assertEquals(RuleTargetField.TITLE_OR_FILENAME, rule.targetField)
        assertEquals(emptyList<String>(), StringListConverter.toList("{not json"))
    }

    @Test
    fun trackLyricsOverviewRowMapsEverySummaryField() {
        val row = TrackLyricsOverviewRow(
            fileId = 21L,
            trackFingerprint = "fp-21",
            semanticKey = "title|artist|210",
            contentUri = "content://21",
            relativePath = "Music/sync/",
            fileName = "21.flac",
            title = "Lyrics Title",
            sortKey = "lyrics title",
            artistSortKey = "artist",
            albumKey = "album-key",
            albumName = "Lyrics Album",
            albumArtists = listOf("Album Artist"),
            artists = listOf("Artist A"),
            genres = listOf("Rock"),
            year = 2026,
            trackNumber = 2,
            discNumber = 1,
            durationMs = 210_000L,
            format = "FLAC",
            sampleRate = 96_000,
            bitRate = 4_000_000,
            bitDepth = 24,
            hasArtwork = true,
            isHiRes = true,
            dateAddedMs = 1_700_000_000_000L,
            isExcluded = false,
            isForceIncluded = false,
            hasEmbeddedLyrics = true,
            embeddedLyricsTimed = true
        )
        val expected = TrackSummary(
            fileId = 21L,
            trackFingerprint = "fp-21",
            semanticKey = "title|artist|210",
            contentUri = "content://21",
            relativePath = "Music/sync/",
            fileName = "21.flac",
            title = "Lyrics Title",
            sortKey = "lyrics title",
            artistSortKey = "artist",
            albumKey = "album-key",
            albumName = "Lyrics Album",
            albumArtists = listOf("Album Artist"),
            artists = listOf("Artist A"),
            genres = listOf("Rock"),
            year = 2026,
            trackNumber = 2,
            discNumber = 1,
            durationMs = 210_000L,
            format = "FLAC",
            sampleRate = 96_000,
            bitRate = 4_000_000,
            bitDepth = 24,
            hasArtwork = true,
            isHiRes = true,
            dateAddedMs = 1_700_000_000_000L,
            isExcluded = false,
            isForceIncluded = false
        )

        assertEquals(expected, row.toSummary())
    }

    @Test
    fun trackLyricsPreferenceRoundTripPreservesEveryField() {
        val preference = TrackLyricsPreference(
            trackFingerprint = "fp-lyrics",
            semanticKey = "song|artist|180",
            selectionMode = LyricsSelectionMode.EXTERNAL_FILE,
            selectedFileName = "song.ttml",
            offsetMs = -250L,
            updatedAtMs = 1_700_000_000_000L
        )

        val entity = preference.toEntity()

        assertEquals("EXTERNAL_FILE", entity.selectionMode)
        assertEquals(preference, entity.toDomain())
    }

    @Test
    fun unknownLyricsSelectionModeFallsBackToAuto() {
        val entity = TrackLyricsPreferenceEntity(
            trackFingerprint = "fp-legacy",
            semanticKey = "song|artist|180",
            selectionMode = "UNKNOWN_MODE",
            selectedFileName = "song.lrc",
            offsetMs = 100L,
            updatedAtMs = 42L
        )

        val domain = entity.toDomain()

        assertEquals(LyricsSelectionMode.AUTO, domain.selectionMode)
        assertEquals("song.lrc", domain.selectedFileName)
    }

    @Test
    fun trackExternalLyricsEntityToSummaryMapsFieldsAndFallsBackUnknownFormat() {
        val ttmlEntity = TrackExternalLyricsEntity(
            fileId = 1L,
            displayNameLower = "track.ttml",
            displayName = "Track.ttml",
            uri = "content://lyrics/1",
            format = "TTML",
            isTimed = true,
            sizeBytes = 1_024L,
            dateModifiedSec = 100L,
            priority = 10
        )
        val unknownFormatEntity = ttmlEntity.copy(
            displayNameLower = "track.weird",
            displayName = "Track.weird",
            format = "UNKNOWN_FORMAT",
            isTimed = false
        )

        assertEquals(
            ExternalLyricsSummary(
                displayName = "Track.ttml",
                format = LyricsFileFormat.TTML,
                isTimed = true
            ),
            ttmlEntity.toSummary()
        )
        assertEquals(
            ExternalLyricsSummary(
                displayName = "Track.weird",
                format = LyricsFileFormat.LRC,
                isTimed = false
            ),
            unknownFormatEntity.toSummary()
        )
    }
}
