package app.curetto.player.core.scanner

import app.curetto.player.core.model.LyricsFileFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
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
    fun ranksExternalLyricsPriorityTiers() {
        assertEquals(3, externalLyricsPriority(isTtml = true, isPending = false))
        assertEquals(2, externalLyricsPriority(isTtml = false, isPending = false))
        assertEquals(1, externalLyricsPriority(isTtml = true, isPending = true))
        assertEquals(0, externalLyricsPriority(isTtml = false, isPending = true))
    }

    @Test
    fun ordersPublishedTtmlAbovePublishedLrcAbovePendingTtmlAbovePendingLrc() {
        val publishedTtml = externalLyricsPriority(isTtml = true, isPending = false)
        val publishedLrc = externalLyricsPriority(isTtml = false, isPending = false)
        val pendingTtml = externalLyricsPriority(isTtml = true, isPending = true)
        val pendingLrc = externalLyricsPriority(isTtml = false, isPending = true)

        assertTrue(publishedTtml > publishedLrc)
        assertTrue(publishedLrc > pendingTtml)
        assertTrue(pendingTtml > pendingLrc)
        assertEquals(
            listOf(3, 2, 1, 0),
            listOf(publishedTtml, publishedLrc, pendingTtml, pendingLrc)
        )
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
    fun resolvesPerTreeSafCompletenessAndAllIncompleteFlag() {
        val key = "music/|song"
        val treeAPrefix = "content://com.android.externalstorage.documents/tree/primary%3aa"
        val treeBPrefix = "content://com.android.externalstorage.documents/tree/primary%3ab"
        val treeAUri = "$treeAPrefix/document/a.lrc"
        val treeBUri = "$treeBPrefix/document/b.lrc"
        val mediaUri = "content://media/external/file/10"

        val onlyTreeBIncomplete = ExternalLyricsScanResult(
            files = emptyMap(),
            mediaStoreComplete = true,
            safAllIncomplete = false,
            incompleteSafTreePrefixes = setOf(treeBPrefix)
        )
        assertNull(onlyTreeBIncomplete.resolveUri(key, treeAUri))
        assertEquals(treeBUri, onlyTreeBIncomplete.resolveUri(key, treeBUri))
        assertNull(onlyTreeBIncomplete.resolveUri(key, mediaUri))

        val allSafIncomplete = ExternalLyricsScanResult(
            files = emptyMap(),
            mediaStoreComplete = true,
            safAllIncomplete = true
        )
        assertEquals(treeAUri, allSafIncomplete.resolveUri(key, treeAUri))
        assertEquals(treeBUri, allSafIncomplete.resolveUri(key, treeBUri))
        assertNull(allSafIncomplete.resolveUri(key, mediaUri))
    }

    @Test
    fun preservesHigherPriorityLyricsWhenExistingSourceIsIncomplete() {
        val key = "music/|song"
        val treeBPrefix = "content://com.android.externalstorage.documents/tree/primary%3ab"
        val oldTtmlUri = "$treeBPrefix/document/song.ttml"
        val oldLrcUri = "$treeBPrefix/document/song.lrc"
        val freshLrcUri = "content://media/external/file/20.lrc"
        val freshTtmlUri = "content://media/external/file/21.ttml"

        val incompleteWithFreshLrc = ExternalLyricsScanResult(
            files = mapOf(key to freshLrcUri),
            mediaStoreComplete = true,
            incompleteSafTreePrefixes = setOf(treeBPrefix),
            priorities = mapOf(key to externalLyricsPriority(isTtml = false, isPending = false))
        )
        assertEquals(oldTtmlUri, incompleteWithFreshLrc.resolveUri(key, oldTtmlUri))

        val incompleteWithFreshTtml = ExternalLyricsScanResult(
            files = mapOf(key to freshTtmlUri),
            mediaStoreComplete = true,
            incompleteSafTreePrefixes = setOf(treeBPrefix),
            priorities = mapOf(key to externalLyricsPriority(isTtml = true, isPending = false))
        )
        assertEquals(freshTtmlUri, incompleteWithFreshTtml.resolveUri(key, oldLrcUri))

        val completeWithFreshLrc = ExternalLyricsScanResult(
            files = mapOf(key to freshLrcUri),
            mediaStoreComplete = true,
            safAllIncomplete = false,
            priorities = mapOf(key to externalLyricsPriority(isTtml = false, isPending = false))
        )
        assertEquals(freshLrcUri, completeWithFreshLrc.resolveUri(key, oldTtmlUri))
    }

    @Test
    fun resolveUriPreservesExistingUriOnlyForIncompleteSourceAndPrefersFreshMatch() {
        val key = "music/|song"
        val oldSafUri = "content://com.android.externalstorage.documents/tree/p/document/old.lrc"
        val oldMediaUri = "content://media/external/file/10"
        val freshUri = "content://media/external/file/99"

        val complete = ExternalLyricsScanResult(
            files = emptyMap(),
            mediaStoreComplete = true,
            safAllIncomplete = false
        )
        assertNull(complete.resolveUri(key, oldSafUri))
        assertNull(complete.resolveUri(key, oldMediaUri))
        assertNull(complete.resolveUri(key, null))

        val safIncomplete = ExternalLyricsScanResult(
            files = emptyMap(),
            mediaStoreComplete = true,
            safAllIncomplete = true
        )
        assertEquals(oldSafUri, safIncomplete.resolveUri(key, oldSafUri))
        assertNull(safIncomplete.resolveUri(key, oldMediaUri))
        assertNull(safIncomplete.resolveUri(key, null))

        val mediaIncomplete = ExternalLyricsScanResult(
            files = emptyMap(),
            mediaStoreComplete = false,
            safAllIncomplete = false
        )
        assertNull(mediaIncomplete.resolveUri(key, oldSafUri))
        assertEquals(oldMediaUri, mediaIncomplete.resolveUri(key, oldMediaUri))
        assertNull(mediaIncomplete.resolveUri(key, null))

        val bothIncompleteWithFresh = ExternalLyricsScanResult(
            files = mapOf(key to freshUri),
            mediaStoreComplete = false,
            safAllIncomplete = true
        )
        assertEquals(freshUri, bothIncompleteWithFresh.resolveUri(key, oldSafUri))
        assertEquals(freshUri, bothIncompleteWithFresh.resolveUri(key, oldMediaUri))
    }

    @Test
    fun parsesMediaStoreFileIdsAndRejectsInvalidUris() {
        assertEquals(42L, parseMediaStoreFileId("content://media/external/file/42"))
        assertEquals(7L, parseMediaStoreFileId("content://media/external_primary/file/7"))
        assertEquals(99L, parseMediaStoreFileId("content://media/external/file/99?foo=1#bar"))
        assertEquals(12L, parseMediaStoreFileId("CONTENT://MEDIA/EXTERNAL/FILE/12"))

        assertNull(parseMediaStoreFileId("content://media/external/file/0"))
        assertNull(parseMediaStoreFileId("content://media/external/file/-5"))
        assertNull(parseMediaStoreFileId("content://media/external/file/abc"))
        assertNull(parseMediaStoreFileId("content://media//file/42"))
        assertNull(parseMediaStoreFileId("content://media/external/audio/42"))
        assertNull(parseMediaStoreFileId("content://media/external/file/42/extra"))
        assertNull(parseMediaStoreFileId("content://media/external/file"))
        assertNull(
            parseMediaStoreFileId(
                "content://com.android.externalstorage.documents/tree/p/document/42"
            )
        )
        assertNull(parseMediaStoreFileId("https://media/external/file/42"))
        assertNull(parseMediaStoreFileId("file:///storage/emulated/0/Music/song.lrc"))
    }

    @Test
    fun resolvesExtensionlessMediaStorePriorityFromPrefetchedMap() {
        val key = "music/|song"
        val oldMediaUri = "content://media/external/file/42"
        val safTree = "content://com.android.externalstorage.documents/tree/primary%3AMusic"
        val freshSafLrc = "$safTree/document/song.lrc"
        val freshSafTtml = "$safTree/document/song.ttml"

        val preservesTtml = ExternalLyricsScanResult(
            files = mapOf(key to freshSafLrc),
            mediaStoreComplete = false,
            priorities = mapOf(key to externalLyricsPriority(isTtml = false, isPending = false)),
            existingMediaStorePriorities = mapOf(
                42L to externalLyricsPriority(isTtml = true, isPending = false)
            )
        )
        assertEquals(oldMediaUri, preservesTtml.resolveUri(key, oldMediaUri))

        val acceptsWhenExistingIsLrc = ExternalLyricsScanResult(
            files = mapOf(key to freshSafLrc),
            mediaStoreComplete = false,
            priorities = mapOf(key to externalLyricsPriority(isTtml = false, isPending = false)),
            existingMediaStorePriorities = mapOf(
                42L to externalLyricsPriority(isTtml = false, isPending = false)
            )
        )
        assertEquals(freshSafLrc, acceptsWhenExistingIsLrc.resolveUri(key, oldMediaUri))

        val acceptsWhenMissing = ExternalLyricsScanResult(
            files = mapOf(key to freshSafLrc),
            mediaStoreComplete = false,
            priorities = mapOf(key to externalLyricsPriority(isTtml = false, isPending = false)),
            existingMediaStorePriorities = emptyMap()
        )
        assertEquals(freshSafLrc, acceptsWhenMissing.resolveUri(key, oldMediaUri))

        val preservesWhenUnresolved = ExternalLyricsScanResult(
            files = mapOf(key to freshSafLrc),
            mediaStoreComplete = false,
            priorities = mapOf(key to externalLyricsPriority(isTtml = false, isPending = false)),
            existingMediaStorePriorities = emptyMap(),
            unresolvedMediaStoreFileIds = setOf(42L)
        )
        assertEquals(oldMediaUri, preservesWhenUnresolved.resolveUri(key, oldMediaUri))

        val freshTtmlResult = ExternalLyricsScanResult(
            files = mapOf(key to freshSafTtml),
            mediaStoreComplete = false,
            priorities = mapOf(key to externalLyricsPriority(isTtml = true, isPending = false)),
            existingMediaStorePriorities = mapOf(
                42L to externalLyricsPriority(isTtml = true, isPending = false)
            )
        )
        assertEquals(freshSafTtml, freshTtmlResult.resolveUri(key, oldMediaUri))

        val completeMediaStoreResult = ExternalLyricsScanResult(
            files = mapOf(key to freshSafLrc),
            mediaStoreComplete = true,
            priorities = mapOf(key to externalLyricsPriority(isTtml = false, isPending = false)),
            existingMediaStorePriorities = mapOf(
                42L to externalLyricsPriority(isTtml = true, isPending = false)
            )
        )
        assertEquals(freshSafLrc, completeMediaStoreResult.resolveUri(key, oldMediaUri))
    }

    @Test
    fun filtersMediaStoreFileIdsNeedingPriorityLookup() {
        val key = "music/|song"
        val oldMediaUri = "content://media/external/file/42"
        val oldExtensionedUri = "content://media/external/file/42.lrc"
        val safTree = "content://com.android.externalstorage.documents/tree/primary%3AMusic"
        val oldSafUri = "$safTree/document/old.lrc"
        val invalidUri = "file:///storage/emulated/0/Music/song.lrc"
        val freshLrcUri = "$safTree/document/song.lrc"
        val freshTtmlUri = "$safTree/document/song.ttml"

        val incompleteWithFreshLrc = ExternalLyricsScanResult(
            files = mapOf(key to freshLrcUri),
            mediaStoreComplete = false,
            priorities = mapOf(key to externalLyricsPriority(isTtml = false, isPending = false))
        )
        assertEquals(
            42L,
            incompleteWithFreshLrc.mediaStoreFileIdNeedingPriorityLookup(key, oldMediaUri)
        )
        assertNull(incompleteWithFreshLrc.mediaStoreFileIdNeedingPriorityLookup(key, null))
        assertNull(
            incompleteWithFreshLrc.mediaStoreFileIdNeedingPriorityLookup(key, oldSafUri)
        )
        assertNull(
            incompleteWithFreshLrc.mediaStoreFileIdNeedingPriorityLookup(key, oldExtensionedUri)
        )
        assertNull(
            incompleteWithFreshLrc.mediaStoreFileIdNeedingPriorityLookup(key, invalidUri)
        )
        assertNull(
            incompleteWithFreshLrc.mediaStoreFileIdNeedingPriorityLookup(
                "music/|missing",
                oldMediaUri
            )
        )

        val incompleteWithFreshTtml = ExternalLyricsScanResult(
            files = mapOf(key to freshTtmlUri),
            mediaStoreComplete = false,
            priorities = mapOf(key to externalLyricsPriority(isTtml = true, isPending = false))
        )
        assertNull(
            incompleteWithFreshTtml.mediaStoreFileIdNeedingPriorityLookup(key, oldMediaUri)
        )

        val completeWithFreshLrc = ExternalLyricsScanResult(
            files = mapOf(key to freshLrcUri),
            mediaStoreComplete = true,
            priorities = mapOf(key to externalLyricsPriority(isTtml = false, isPending = false))
        )
        assertNull(
            completeWithFreshLrc.mediaStoreFileIdNeedingPriorityLookup(key, oldMediaUri)
        )
    }

    @Test
    fun batchesAndDeduplicatesPriorityLookups() = runTest {
        val queried = ArrayList<List<Long>>()
        val result = lookupMediaStoreLyricsPrioritiesBatched(
            fileIds = listOf(1L, 2L, 2L, 3L, 4L, 1L, 5L),
            batchSize = 2
        ) { chunk ->
            queried.add(chunk)
            chunk.associateWith { if (it % 2L == 0L) 3 else 2 }
        }

        assertEquals(listOf(listOf(1L, 2L), listOf(3L, 4L), listOf(5L)), queried)
        assertEquals(
            mapOf(1L to 2, 2L to 3, 3L to 2, 4L to 3, 5L to 2),
            result.priorities
        )
        assertTrue(result.unresolvedFileIds.isEmpty())
    }

    @Test
    fun failsFastOnNullBatchResultAndKeepsEarlierResults() = runTest {
        val queried = ArrayList<List<Long>>()
        val result = lookupMediaStoreLyricsPrioritiesBatched(
            fileIds = listOf(1L, 2L, 3L, 4L, 5L),
            batchSize = 2
        ) { chunk ->
            queried.add(chunk)
            when (chunk.first()) {
                1L -> mapOf(1L to 3, 2L to 2)
                else -> null
            }
        }

        assertEquals(listOf(listOf(1L, 2L), listOf(3L, 4L)), queried)
        assertEquals(mapOf(1L to 3, 2L to 2), result.priorities)
        assertEquals(setOf(3L, 4L, 5L), result.unresolvedFileIds)
    }

    @Test
    fun failsFastOnRuntimeExceptionAndKeepsEarlierResults() = runTest {
        val queried = ArrayList<List<Long>>()
        val result = lookupMediaStoreLyricsPrioritiesBatched(
            fileIds = listOf(1L, 2L, 3L, 4L, 5L),
            batchSize = 2
        ) { chunk ->
            queried.add(chunk)
            if (chunk.first() == 3L) {
                throw IllegalStateException("provider failed")
            }
            chunk.associateWith { 3 }
        }

        assertEquals(listOf(listOf(1L, 2L), listOf(3L, 4L)), queried)
        assertEquals(mapOf(1L to 3, 2L to 3), result.priorities)
        assertEquals(setOf(3L, 4L, 5L), result.unresolvedFileIds)
    }

    @Test
    fun stopsOnTimeoutAndPreservesEarlierBatchResults() = runTest {
        val queried = ArrayList<List<Long>>()
        val result = lookupMediaStoreLyricsPrioritiesBatched(
            fileIds = listOf(1L, 2L, 3L, 4L, 5L),
            batchSize = 2,
            timeoutMs = 100L
        ) { chunk ->
            queried.add(chunk)
            when (chunk.first()) {
                1L -> {
                    delay(40L)
                    mapOf(1L to 3, 2L to 2)
                }
                else -> {
                    delay(80L)
                    chunk.associateWith { 3 }
                }
            }
        }

        assertEquals(listOf(listOf(1L, 2L), listOf(3L, 4L)), queried)
        assertEquals(mapOf(1L to 3, 2L to 2), result.priorities)
        assertEquals(setOf(3L, 4L, 5L), result.unresolvedFileIds)
    }

    @Test
    fun propagatesCancellationExceptionWithoutQueryingRemainingChunks() = runTest {
        val queried = ArrayList<List<Long>>()
        var cancelled = false
        try {
            lookupMediaStoreLyricsPrioritiesBatched(
                fileIds = listOf(1L, 2L, 3L, 4L),
                batchSize = 2
            ) { chunk ->
                queried.add(chunk)
                if (chunk.first() == 1L) {
                    throw CancellationException("cancelled")
                }
                chunk.associateWith { 3 }
            }
        } catch (_: CancellationException) {
            cancelled = true
        }

        assertTrue(cancelled)
        assertEquals(listOf(listOf(1L, 2L)), queried)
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
