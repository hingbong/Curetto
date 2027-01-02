package app.curetto.player.core.scanner

import app.curetto.player.core.model.LyricsFileFormat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.kxml2.io.KXmlParser
import org.xmlpull.v1.XmlPullParser

class MediaStoreScannerTest {
    private lateinit var originalParserFactory: () -> XmlPullParser

    @Before
    fun setUp() {
        originalParserFactory = TtmlParser.parserFactory
        TtmlParser.parserFactory = { KXmlParser() }
    }

    @After
    fun tearDown() {
        TtmlParser.parserFactory = originalParserFactory
    }

    @Test
    fun keepsPlainTrackNumbersWithoutDisc() {
        assertEquals(3 to null, parseMediaStoreTrackAndDisc(rawTrack = 3, rawDisc = null))
    }

    @Test
    fun splitsDiscAndTrackFromEncodedTrackColumn() {
        assertEquals(3 to 1, parseMediaStoreTrackAndDisc(rawTrack = 1003, rawDisc = null))
        assertEquals(1 to 2, parseMediaStoreTrackAndDisc(rawTrack = 2001, rawDisc = null))
    }

    @Test
    fun prefersExplicitDiscNumberColumn() {
        assertEquals(1 to 3, parseMediaStoreTrackAndDisc(rawTrack = 2001, rawDisc = 3))
    }

    @Test
    fun returnsNullTrackWhenEncodedTrackHasNoRemainder() {
        assertEquals(null to 1, parseMediaStoreTrackAndDisc(rawTrack = 1000, rawDisc = null))
    }

    @Test
    fun ignoresNonPositiveColumns() {
        assertEquals(null to null, parseMediaStoreTrackAndDisc(rawTrack = 0, rawDisc = 0))
        assertEquals(null to 2, parseMediaStoreTrackAndDisc(rawTrack = null, rawDisc = 2))
        assertEquals(null to null, parseMediaStoreTrackAndDisc(rawTrack = null, rawDisc = null))
    }

    @Test
    fun keepsFusePendingLrcRowsWithoutDateExpires() {
        assertEquals(false, shouldSkipPendingLrc(isPending = true, dateExpiresSec = null))
    }

    @Test
    fun skipsMediaStoreApiPendingLrcRowsWithDateExpires() {
        assertEquals(true, shouldSkipPendingLrc(isPending = true, dateExpiresSec = 1_700_000_000L))
    }

    @Test
    fun keepsPublishedLrcRowsEvenWithDateExpires() {
        assertEquals(false, shouldSkipPendingLrc(isPending = false, dateExpiresSec = null))
        assertEquals(false, shouldSkipPendingLrc(isPending = false, dateExpiresSec = 1L))
    }

    @Test
    fun classifiesSafLyricsUrisBySchemeAndTreeSegment() {
        val safUri =
            "content://com.android.externalstorage.documents/tree/primary%3AMusic/document/a.lrc"
        val safUpperUri = "CONTENT://com.example.docs/TREE/root/document/b.ttml"
        val mediaStoreUri = "content://media/external/file/42"

        assertTrue(isSafLyricsUri(safUri))
        assertTrue(isSafLyricsUri(safUpperUri))
        assertFalse(isSafLyricsUri(mediaStoreUri))
        assertFalse(isSafLyricsUri("https://example.com/tree/a.lrc"))
        assertFalse(isSafLyricsUri("file:///storage/emulated/0/tree/a.lrc"))
    }

    @Test
    fun extractsSafTreePrefixAndRejectsInvalidUris() {
        val docUri =
            "content://com.android.externalstorage.documents/tree/primary%3AMusic/document/a.lrc"
        val mixedCaseUri =
            "CONTENT://Com.Example.Docs/TREE/Primary%3AMusic/document/b.ttml?mode=r#top"
        val rootTreeUri = "content://com.example.docs/tree/root%3Aaudio"
        val rootWithQuery = "content://com.example.docs/tree/root%3Aaudio?foo=1"
        val rootWithFragment = "content://com.example.docs/tree/root%3Aaudio#bar"

        assertEquals(
            "content://com.android.externalstorage.documents/tree/primary%3amusic",
            safTreePrefix(docUri)
        )
        assertEquals(
            "content://com.example.docs/tree/primary%3amusic",
            safTreePrefix(mixedCaseUri)
        )
        assertEquals(
            "content://com.example.docs/tree/root%3aaudio",
            safTreePrefix(rootTreeUri)
        )
        assertEquals(
            "content://com.example.docs/tree/root%3aaudio",
            safTreePrefix(rootWithQuery)
        )
        assertEquals(
            "content://com.example.docs/tree/root%3aaudio",
            safTreePrefix(rootWithFragment)
        )
        assertNull(safTreePrefix("content://com.example.docs/tree/"))
        assertNull(safTreePrefix("content://com.example.docs/tree//document/a.lrc"))
        assertNull(safTreePrefix("content://com.example.docs/tree/?foo=1"))
        assertNull(safTreePrefix("content://com.example.docs/tree/#bar"))
        assertNull(safTreePrefix("content:///tree/root"))
        assertNull(safTreePrefix("content://auth?x=/tree/root"))
        assertNull(safTreePrefix("content://media/external/file/42"))
        assertNull(safTreePrefix("https://example.com/tree/a.lrc"))
        assertNull(safTreePrefix("file:///storage/emulated/0/tree/a.lrc"))
    }

    @Test
    fun deduplicatesMultiLyricsPreferringSafOverMediaStoreWhenBothPublished() {
        val key = "music/|song"
        val media = RawExternalLyricsCandidate(
            trackKey = key,
            displayName = "song.lrc",
            displayNameLower = "song.lrc",
            uri = "content://media/external/file/10",
            format = LyricsFileFormat.LRC,
            sizeBytes = 100L,
            dateModifiedSec = 10L,
            isSaf = false,
            isPending = false
        )
        val saf = media.copy(
            uri = "content://com.android.externalstorage.documents/tree/primary%3AMusic/doc/1",
            isSaf = true
        )

        val result = deduplicateMultiLyricsCandidates(listOf(media, saf))
        assertEquals(listOf(saf.uri), result[key]?.map { it.uri })
    }

    @Test
    fun deduplicatesMultiLyricsPreferringPublishedOverPendingAndKeepsFirstOnTie() {
        val key = "music/|song"
        val pendingSaf = RawExternalLyricsCandidate(
            trackKey = key,
            displayName = "Song.LRC",
            displayNameLower = "song.lrc",
            uri = "content://com.android.externalstorage.documents/tree/primary%3AMusic/doc/p",
            format = LyricsFileFormat.LRC,
            sizeBytes = 100L,
            dateModifiedSec = 10L,
            isSaf = true,
            isPending = true
        )
        val publishedMediaFirst = pendingSaf.copy(
            displayName = "song.lrc",
            uri = "content://media/external/file/11",
            isSaf = false,
            isPending = false
        )
        val publishedMediaSecond = publishedMediaFirst.copy(
            uri = "content://media/external/file/12"
        )

        val result = deduplicateMultiLyricsCandidates(
            listOf(pendingSaf, publishedMediaFirst, publishedMediaSecond)
        )
        assertEquals(listOf(publishedMediaFirst.uri), result[key]?.map { it.uri })
    }

    @Test
    fun deduplicatesMultiLyricsPreservingDifferentFormatsAndTrackKeys() {
        val keyA = "music/|song"
        val keyB = "music/|other"
        val lrc = RawExternalLyricsCandidate(
            trackKey = keyA,
            displayName = "song.lrc",
            displayNameLower = "song.lrc",
            uri = "content://media/external/file/1",
            format = LyricsFileFormat.LRC,
            sizeBytes = 50L,
            dateModifiedSec = 1L,
            isSaf = false,
            isPending = false
        )
        val ttml = lrc.copy(
            displayName = "song.ttml",
            displayNameLower = "song.ttml",
            uri = "content://media/external/file/2",
            format = LyricsFileFormat.TTML
        )
        val txt = lrc.copy(
            displayName = "song.txt",
            displayNameLower = "song.txt",
            uri = "content://media/external/file/3",
            format = LyricsFileFormat.TXT
        )
        val otherTrack = lrc.copy(
            trackKey = keyB,
            displayName = "other.lrc",
            displayNameLower = "other.lrc",
            uri = "content://media/external/file/4"
        )

        val result = deduplicateMultiLyricsCandidates(listOf(lrc, ttml, txt, otherTrack))
        assertEquals(
            setOf("song.lrc", "song.ttml", "song.txt"),
            result[keyA]?.map { it.displayNameLower }?.toSet()
        )
        assertEquals(listOf("other.lrc"), result[keyB]?.map { it.displayNameLower })
    }

    @Test
    fun assembleDeduplicatesAcrossSourcesAndUsesPendingPriority() = runTest {
        val key = "music/|song"
        val media = RawExternalLyricsCandidate(
            trackKey = key,
            displayName = "song.lrc",
            displayNameLower = "song.lrc",
            uri = "content://media/external/file/10",
            format = LyricsFileFormat.LRC,
            sizeBytes = 20L,
            dateModifiedSec = 10L,
            isSaf = false,
            isPending = false
        )
        val saf = media.copy(
            uri = "content://com.android.externalstorage.documents/tree/primary%3AMusic/doc/1",
            isSaf = true
        )
        val pending = RawExternalLyricsCandidate(
            trackKey = key,
            displayName = "draft.lrc",
            displayNameLower = "draft.lrc",
            uri = "content://media/external/file/11",
            format = LyricsFileFormat.LRC,
            sizeBytes = 20L,
            dateModifiedSec = 11L,
            isSaf = false,
            isPending = true
        )
        val readUris = ArrayList<String>()
        val timedLrc = "[00:01.00]Hello\n".toByteArray(Charsets.UTF_8)

        val result = assembleExternalLyricsByTrackKey(
            rawCandidates = listOf(media, saf, pending),
            stamps = emptyMap(),
            bypassValidationCache = false,
            getCached = { _, _, _ -> null },
            putCached = { _, _, _, _, _ -> },
            readBytes = { uri ->
                readUris.add(uri)
                timedLrc
            }
        )

        val entries = result[key].orEmpty()
        assertEquals(listOf(saf.uri, pending.uri), readUris)
        assertEquals(listOf("song.lrc", "draft.lrc"), entries.map { it.displayNameLower })
        assertEquals(listOf(13, 12), entries.map { it.priority })
        assertTrue(entries[0].isSaf)
        assertTrue(entries[1].isPending)
    }

    @Test
    fun assembleFiltersUnreadableFilesAndCachesUnreadableResult() = runTest {
        val key = "music/|song"
        val missing = RawExternalLyricsCandidate(
            trackKey = key,
            displayName = "missing.lrc",
            displayNameLower = "missing.lrc",
            uri = "content://media/external/file/20",
            format = LyricsFileFormat.LRC,
            sizeBytes = 10L,
            dateModifiedSec = 1L,
            isSaf = false,
            isPending = false
        )
        val binary = missing.copy(
            displayName = "binary.txt",
            displayNameLower = "binary.txt",
            uri = "content://media/external/file/21",
            format = LyricsFileFormat.TXT
        )
        val stamps = mapOf(
            missing.uri to LyricsFileStamp(modified = 1L, size = 10L),
            binary.uri to LyricsFileStamp(modified = 2L, size = 4L)
        )
        val cached = HashMap<String, CachedLyricsInspection>()

        val result = assembleExternalLyricsByTrackKey(
            rawCandidates = listOf(missing, binary),
            stamps = stamps,
            bypassValidationCache = false,
            getCached = { uri, _, _ -> cached[uri] },
            putCached = { uri, stamp, format, readable, isTimed ->
                cached[uri] = CachedLyricsInspection(stamp, format, readable, isTimed)
            },
            readBytes = { uri ->
                if (uri == missing.uri) {
                    null
                } else {
                    byteArrayOf('H'.code.toByte(), 0, 'i'.code.toByte())
                }
            }
        )

        assertTrue(result.isEmpty())
        assertNull(cached[missing.uri])
        assertEquals(
            CachedLyricsInspection(
                stamp = LyricsFileStamp(modified = 2L, size = 4L),
                format = LyricsFileFormat.TXT,
                readable = false,
                isTimed = false
            ),
            cached[binary.uri]
        )
    }

    @Test
    fun assembleUsesCacheOnHitAndIgnoresCacheWhenBypassEnabled() = runTest {
        val key = "music/|song"
        val readableCandidate = RawExternalLyricsCandidate(
            trackKey = key,
            displayName = "song.lrc",
            displayNameLower = "song.lrc",
            uri = "content://media/external/file/30",
            format = LyricsFileFormat.LRC,
            sizeBytes = 64L,
            dateModifiedSec = 5L,
            isSaf = false,
            isPending = false
        )
        val unreadableCandidate = readableCandidate.copy(
            displayName = "bad.txt",
            displayNameLower = "bad.txt",
            uri = "content://media/external/file/31",
            format = LyricsFileFormat.TXT
        )
        val stampA = LyricsFileStamp(modified = 5L, size = 64L)
        val stampB = LyricsFileStamp(modified = 5L, size = 64L)
        val stamps = mapOf(
            readableCandidate.uri to stampA,
            unreadableCandidate.uri to stampB
        )
        val cache = mutableMapOf(
            readableCandidate.uri to CachedLyricsInspection(
                stamp = stampA,
                format = LyricsFileFormat.LRC,
                readable = true,
                isTimed = true
            ),
            unreadableCandidate.uri to CachedLyricsInspection(
                stamp = stampB,
                format = LyricsFileFormat.TXT,
                readable = false,
                isTimed = false
            )
        )
        val readsOnHit = ArrayList<String>()

        val hitResult = assembleExternalLyricsByTrackKey(
            rawCandidates = listOf(readableCandidate, unreadableCandidate),
            stamps = stamps,
            bypassValidationCache = false,
            getCached = { uri, currentStamp, format ->
                cache[uri]?.takeIf { it.stamp == currentStamp && it.format == format }
            },
            putCached = { _, _, _, _, _ -> },
            readBytes = { uri ->
                readsOnHit.add(uri)
                null
            }
        )

        assertTrue(readsOnHit.isEmpty())
        assertEquals(listOf("song.lrc"), hitResult[key]?.map { it.displayNameLower })
        assertTrue(hitResult[key]?.single()?.isTimed == true)

        val readsOnBypass = ArrayList<String>()
        val putsOnBypass = ArrayList<String>()
        val plainLrc = "Untimed lyric line\n".toByteArray(Charsets.UTF_8)
        val plainTxt = "Recovered text line\n".toByteArray(Charsets.UTF_8)

        val bypassResult = assembleExternalLyricsByTrackKey(
            rawCandidates = listOf(readableCandidate, unreadableCandidate),
            stamps = stamps,
            bypassValidationCache = true,
            getCached = { uri, currentStamp, format ->
                cache[uri]?.takeIf { it.stamp == currentStamp && it.format == format }
            },
            putCached = { uri, stamp, format, readable, isTimed ->
                putsOnBypass.add(uri)
                cache[uri] = CachedLyricsInspection(stamp, format, readable, isTimed)
            },
            readBytes = { uri ->
                readsOnBypass.add(uri)
                if (uri == readableCandidate.uri) plainLrc else plainTxt
            }
        )

        assertEquals(listOf(readableCandidate.uri, unreadableCandidate.uri), readsOnBypass)
        assertEquals(listOf(readableCandidate.uri, unreadableCandidate.uri), putsOnBypass)
        assertEquals(listOf("song.lrc", "bad.txt"), bypassResult[key]?.map { it.displayNameLower })
        assertFalse(bypassResult[key]?.first()?.isTimed == true)
        assertTrue(cache[unreadableCandidate.uri]?.readable == true)
    }

    @Test
    fun assembleSortsByPriorityDescendingTtmlTimedThenLrcTimedThenPlainTxt() = runTest {
        val key = "music/|song"
        val txt = RawExternalLyricsCandidate(
            trackKey = key,
            displayName = "song.txt",
            displayNameLower = "song.txt",
            uri = "content://media/external/file/40",
            format = LyricsFileFormat.TXT,
            sizeBytes = 10L,
            dateModifiedSec = 1L,
            isSaf = false,
            isPending = false
        )
        val lrc = txt.copy(
            displayName = "song.lrc",
            displayNameLower = "song.lrc",
            uri = "content://media/external/file/41",
            format = LyricsFileFormat.LRC
        )
        val ttml = txt.copy(
            displayName = "song.ttml",
            displayNameLower = "song.ttml",
            uri = "content://media/external/file/42",
            format = LyricsFileFormat.TTML
        )
        val ttmlBytes = (
            "<tt xmlns=\"http://www.w3.org/ns/ttml\">" +
                "<body><div><p begin=\"1.000\" end=\"2.500\">Timed</p></div></body></tt>"
            ).toByteArray(Charsets.UTF_8)
        val lrcBytes = "[00:01.00]Timed LRC\n".toByteArray(Charsets.UTF_8)
        val txtBytes = "Plain line one\nPlain line two".toByteArray(Charsets.UTF_8)

        val result = assembleExternalLyricsByTrackKey(
            rawCandidates = listOf(txt, lrc, ttml),
            stamps = emptyMap(),
            bypassValidationCache = false,
            getCached = { _, _, _ -> null },
            putCached = { _, _, _, _, _ -> },
            readBytes = { uri ->
                when (uri) {
                    ttml.uri -> ttmlBytes
                    lrc.uri -> lrcBytes
                    else -> txtBytes
                }
            }
        )

        val entries = result[key].orEmpty()
        assertEquals(listOf("song.ttml", "song.lrc", "song.txt"), entries.map { it.displayName })
        assertEquals(listOf(15, 13, 5), entries.map { it.priority })
    }

    @Test
    fun assembleFallsBackToReadByteSizeWhenCandidateSizeIsZero() = runTest {
        val key = "music/|song"
        val zeroSize = RawExternalLyricsCandidate(
            trackKey = key,
            displayName = "alpha.lrc",
            displayNameLower = "alpha.lrc",
            uri = "content://media/external/file/50",
            format = LyricsFileFormat.LRC,
            sizeBytes = 0L,
            dateModifiedSec = 1L,
            isSaf = false,
            isPending = false
        )
        val positiveSize = zeroSize.copy(
            displayName = "beta.lrc",
            displayNameLower = "beta.lrc",
            uri = "content://media/external/file/51",
            sizeBytes = 999L
        )
        val bytes = "[00:01.00]Size fallback\n".toByteArray(Charsets.UTF_8)

        val result = assembleExternalLyricsByTrackKey(
            rawCandidates = listOf(zeroSize, positiveSize),
            stamps = emptyMap(),
            bypassValidationCache = false,
            getCached = { _, _, _ -> null },
            putCached = { _, _, _, _, _ -> },
            readBytes = { bytes }
        )

        val entries = result[key].orEmpty()
        assertEquals(bytes.size.toLong(), entries[0].sizeBytes)
        assertEquals(999L, entries[1].sizeBytes)
    }

    @Test
    fun lyricsInspectionCacheRespectsPositiveAndNegativeTtl() {
        val cache = LyricsInspectionCache(
            maxEntries = 16,
            positiveTtlMs = 5L * 60_000L,
            negativeTtlMs = 15_000L
        )
        val stamp = LyricsFileStamp(modified = 100L, size = 256L)
        val startMs = 1_000_000L

        cache.put(
            uri = "content://media/external/file/ok",
            stamp = stamp,
            format = LyricsFileFormat.LRC,
            readable = true,
            isTimed = true,
            nowMs = startMs
        )
        assertNotNull(
            cache.get(
                uri = "content://media/external/file/ok",
                currentStamp = stamp,
                format = LyricsFileFormat.LRC,
                nowMs = startMs + 5L * 60_000L
            )
        )
        assertNull(
            cache.get(
                uri = "content://media/external/file/ok",
                currentStamp = stamp,
                format = LyricsFileFormat.LRC,
                nowMs = startMs + 5L * 60_000L + 1L
            )
        )

        cache.put(
            uri = "content://media/external/file/bad",
            stamp = stamp,
            format = LyricsFileFormat.LRC,
            readable = false,
            isTimed = false,
            nowMs = startMs
        )
        assertNotNull(
            cache.get(
                uri = "content://media/external/file/bad",
                currentStamp = stamp,
                format = LyricsFileFormat.LRC,
                nowMs = startMs + 15_000L
            )
        )
        assertNull(
            cache.get(
                uri = "content://media/external/file/bad",
                currentStamp = stamp,
                format = LyricsFileFormat.LRC,
                nowMs = startMs + 15_000L + 1L
            )
        )
    }

    @Test
    fun lyricsInspectionCacheMissesOnClockRollbackMismatchAndInvalidate() {
        val cache = LyricsInspectionCache(
            maxEntries = 16,
            positiveTtlMs = 5L * 60_000L,
            negativeTtlMs = 15_000L
        )
        val uri = "content://media/external/file/1"
        val stamp = LyricsFileStamp(modified = 10L, size = 50L)
        val startMs = 10_000L

        cache.put(
            uri = uri,
            stamp = stamp,
            format = LyricsFileFormat.LRC,
            readable = true,
            isTimed = true,
            nowMs = startMs
        )
        assertNull(cache.get(uri, stamp.copy(size = 51L), LyricsFileFormat.LRC, startMs + 1L))
        assertNull(cache.get(uri, stamp, LyricsFileFormat.TTML, startMs + 1L))
        assertNull(cache.get(uri, null, LyricsFileFormat.LRC, startMs + 1L))
        assertNull(cache.get(uri, stamp, LyricsFileFormat.LRC, startMs - 1L))

        // Clock rollback removes the entry so a subsequent read at startMs also misses.
        assertNull(cache.get(uri, stamp, LyricsFileFormat.LRC, startMs))

        cache.put(
            uri = uri,
            stamp = stamp,
            format = LyricsFileFormat.LRC,
            readable = true,
            isTimed = true,
            nowMs = startMs
        )
        assertNotNull(cache.get(uri, stamp, LyricsFileFormat.LRC, startMs))
        cache.invalidate(uri)
        assertNull(cache.get(uri, stamp, LyricsFileFormat.LRC, startMs))
    }
}
