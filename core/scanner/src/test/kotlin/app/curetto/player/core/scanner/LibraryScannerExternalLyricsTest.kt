package app.curetto.player.core.scanner

import app.curetto.player.core.database.entity.TrackExternalLyricsEntity
import app.curetto.player.core.model.LyricsFileFormat
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryScannerExternalLyricsTest {
    private val treeAPrefix = "content://com.android.externalstorage.documents/tree/primary%3aa"
    private val treeBPrefix = "content://com.android.externalstorage.documents/tree/primary%3ab"
    private val mediaUri = "content://media/external/file/10"
    private val safAUri = "$treeAPrefix/document/song-a.lrc"
    private val safBUri = "$treeBPrefix/document/song-b.lrc"

    @Test
    fun freshEntryReplacesExistingWithSameDisplayName() {
        val existing = listOf(
            entity(
                fileId = 1L,
                displayName = "song.lrc",
                uri = "content://media/external/file/1",
                format = LyricsFileFormat.LRC,
                priority = 11,
                sizeBytes = 100L
            )
        )
        val fresh = listOf(
            discovered(
                displayName = "Song.LRC",
                uri = "$treeAPrefix/document/Song.LRC",
                format = LyricsFileFormat.LRC,
                priority = 13,
                sizeBytes = 250L,
                isSaf = true
            )
        )
        val scan = ExternalLyricsMultiScanResult(
            byTrackKey = emptyMap(),
            mediaStoreComplete = false,
            safAllIncomplete = true
        )

        val merged = mergeExternalLyricsForTrack(
            fileId = 1L,
            fresh = fresh,
            existing = existing,
            scan = scan
        )
        assertEquals(1, merged.size)
        assertEquals("$treeAPrefix/document/Song.LRC", merged.single().uri)
        assertEquals("Song.LRC", merged.single().displayName)
        assertEquals(250L, merged.single().sizeBytes)
        assertEquals(13, merged.single().priority)
    }

    @Test
    fun incompleteMediaStorePreservesMediaEntryWhileDroppingCompleteSafEntry() {
        val existing = listOf(
            entity(
                fileId = 2L,
                displayName = "media.lrc",
                uri = mediaUri,
                format = LyricsFileFormat.LRC,
                priority = 13
            ),
            entity(
                fileId = 2L,
                displayName = "saf.lrc",
                uri = safAUri,
                format = LyricsFileFormat.LRC,
                priority = 13
            )
        )
        val scan = ExternalLyricsMultiScanResult(
            byTrackKey = emptyMap(),
            mediaStoreComplete = false,
            safAllIncomplete = false,
            incompleteSafTreePrefixes = emptySet()
        )

        val merged = mergeExternalLyricsForTrack(
            fileId = 2L,
            fresh = emptyList(),
            existing = existing,
            scan = scan
        )
        assertEquals(listOf("media.lrc"), merged.map { it.displayNameLower })
    }

    @Test
    fun incompletePerTreeSafPreservesOnlyThatTreeEntry() {
        val existing = listOf(
            entity(
                fileId = 3L,
                displayName = "a.lrc",
                uri = safAUri,
                format = LyricsFileFormat.LRC,
                priority = 13
            ),
            entity(
                fileId = 3L,
                displayName = "b.lrc",
                uri = safBUri,
                format = LyricsFileFormat.LRC,
                priority = 13
            ),
            entity(
                fileId = 3L,
                displayName = "media.lrc",
                uri = mediaUri,
                format = LyricsFileFormat.LRC,
                priority = 13
            )
        )
        val scan = ExternalLyricsMultiScanResult(
            byTrackKey = emptyMap(),
            mediaStoreComplete = true,
            safAllIncomplete = false,
            incompleteSafTreePrefixes = setOf(treeBPrefix)
        )

        val merged = mergeExternalLyricsForTrack(
            fileId = 3L,
            fresh = emptyList(),
            existing = existing,
            scan = scan
        )
        assertEquals(listOf("b.lrc"), merged.map { it.displayNameLower })
    }

    @Test
    fun safAllIncompletePreservesAllSafEntriesAndDropsCompleteMediaEntry() {
        val existing = listOf(
            entity(
                fileId = 4L,
                displayName = "a.lrc",
                uri = safAUri,
                format = LyricsFileFormat.LRC,
                priority = 13
            ),
            entity(
                fileId = 4L,
                displayName = "b.lrc",
                uri = safBUri,
                format = LyricsFileFormat.LRC,
                priority = 13
            ),
            entity(
                fileId = 4L,
                displayName = "media.lrc",
                uri = mediaUri,
                format = LyricsFileFormat.LRC,
                priority = 13
            )
        )
        val scan = ExternalLyricsMultiScanResult(
            byTrackKey = emptyMap(),
            mediaStoreComplete = true,
            safAllIncomplete = true
        )

        val merged = mergeExternalLyricsForTrack(
            fileId = 4L,
            fresh = emptyList(),
            existing = existing,
            scan = scan
        )
        assertEquals(listOf("a.lrc", "b.lrc"), merged.map { it.displayNameLower })
    }

    @Test
    fun completeScanDropsRemovedFiles() {
        val existing = listOf(
            entity(
                fileId = 5L,
                displayName = "old-media.lrc",
                uri = mediaUri,
                format = LyricsFileFormat.LRC,
                priority = 13
            ),
            entity(
                fileId = 5L,
                displayName = "old-saf.lrc",
                uri = safAUri,
                format = LyricsFileFormat.LRC,
                priority = 13
            )
        )
        val scan = ExternalLyricsMultiScanResult(
            byTrackKey = emptyMap(),
            mediaStoreComplete = true,
            safAllIncomplete = false,
            incompleteSafTreePrefixes = emptySet()
        )

        val merged = mergeExternalLyricsForTrack(
            fileId = 5L,
            fresh = emptyList(),
            existing = existing,
            scan = scan
        )
        assertTrue(merged.isEmpty())
    }

    @Test
    fun mergedEntriesAreSortedByPriorityDescendingThenDisplayNameLowerAscending() {
        val fresh = listOf(
            discovered(
                displayName = "Zeta.lrc",
                uri = "content://media/external/file/1",
                format = LyricsFileFormat.LRC,
                priority = 13
            ),
            discovered(
                displayName = "Alpha.lrc",
                uri = "content://media/external/file/2",
                format = LyricsFileFormat.LRC,
                priority = 13
            ),
            discovered(
                displayName = "Track.ttml",
                uri = "content://media/external/file/3",
                format = LyricsFileFormat.TTML,
                priority = 15
            )
        )
        val existing = listOf(
            entity(
                fileId = 6L,
                displayName = "Beta.txt",
                uri = mediaUri,
                format = LyricsFileFormat.TXT,
                priority = 5
            )
        )
        val scan = ExternalLyricsMultiScanResult(
            byTrackKey = emptyMap(),
            mediaStoreComplete = false
        )

        val merged = mergeExternalLyricsForTrack(
            fileId = 6L,
            fresh = fresh,
            existing = existing,
            scan = scan
        )
        assertEquals(
            listOf("track.ttml", "alpha.lrc", "zeta.lrc", "beta.txt"),
            merged.map { it.displayNameLower }
        )
    }

    @Test
    fun trackerIgnoresMutationsBeforeScanStartAndReturnsLaterOnes() {
        val tracker = ExternalLyricsMutationTracker()
        tracker.markMutated(fileId = 10L)
        val scanStart = tracker.currentSeq()

        assertTrue(tracker.mutatedFileIdsSince(scanStart).isEmpty())

        tracker.markMutated(fileId = 20L)
        tracker.markMutated(fileId = 30L)
        tracker.markMutated(fileId = 20L)

        assertEquals(setOf(20L, 30L), tracker.mutatedFileIdsSince(scanStart))
        assertEquals(setOf(10L, 20L, 30L), tracker.mutatedFileIdsSince(0L))
    }

    @Test
    fun trackerPruneUpToRemovesOldEntriesAndKeepsNewerOnes() {
        val tracker = ExternalLyricsMutationTracker()
        val seq1 = tracker.markMutated(fileId = 1L)
        val seq2 = tracker.markMutated(fileId = 2L)
        tracker.markMutated(fileId = 1L)
        val seq4 = tracker.markMutated(fileId = 3L)

        tracker.pruneUpTo(seq2)

        assertEquals(setOf(1L, 3L), tracker.mutatedFileIdsSince(0L))
        assertTrue(seq1 < seq2 && seq2 < seq4)
        assertEquals(emptySet<Long>(), tracker.mutatedFileIdsSince(seq4))

        tracker.pruneUpTo(seq4)
        assertTrue(tracker.mutatedFileIdsSince(0L).isEmpty())
    }

    private fun entity(
        fileId: Long,
        displayName: String,
        uri: String,
        format: LyricsFileFormat,
        priority: Int,
        sizeBytes: Long = 128L,
        dateModifiedSec: Long = 10L,
        isTimed: Boolean = true
    ): TrackExternalLyricsEntity = TrackExternalLyricsEntity(
        fileId = fileId,
        displayNameLower = displayName.lowercase(Locale.ROOT),
        displayName = displayName,
        uri = uri,
        format = format.name,
        isTimed = isTimed,
        sizeBytes = sizeBytes,
        dateModifiedSec = dateModifiedSec,
        priority = priority
    )

    private fun discovered(
        displayName: String,
        uri: String,
        format: LyricsFileFormat,
        priority: Int,
        sizeBytes: Long = 128L,
        dateModifiedSec: Long = 10L,
        isTimed: Boolean = true,
        isSaf: Boolean = false,
        isPending: Boolean = false
    ): DiscoveredExternalLyrics = DiscoveredExternalLyrics(
        displayName = displayName,
        displayNameLower = displayName.lowercase(Locale.ROOT),
        uri = uri,
        format = format,
        isTimed = isTimed,
        sizeBytes = sizeBytes,
        dateModifiedSec = dateModifiedSec,
        priority = priority,
        isSaf = isSaf,
        isPending = isPending
    )
}
