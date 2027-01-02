package app.curetto.player.core.scanner

import app.curetto.player.core.model.LyricsFileFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaStoreScannerTest {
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
}
