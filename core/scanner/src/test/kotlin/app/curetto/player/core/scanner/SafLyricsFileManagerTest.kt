package app.curetto.player.core.scanner

import app.curetto.player.core.model.LyricsDeleteResult
import app.curetto.player.core.model.LyricsDirectoryWriteAccess
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.LyricsSaveResult
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafLyricsFileManagerTest {
    @Test
    fun resolvesExactAndLongestMatchingSafTreePrefix() {
        val trees = mapOf(
            "Music/" to "content://provider/tree/primary%3AMusic",
            "Music/sync/" to "content://provider/tree/primary%3AMusic%2Fsync",
            "Music/sync/FLAC/" to "content://provider/tree/primary%3AMusic%2Fsync%2FFLAC",
            "Downloads/" to "content://provider/tree/primary%3ADownloads"
        )

        assertEquals(
            "Music/sync/" to "content://provider/tree/primary%3AMusic%2Fsync",
            resolveBestSafTree("Music/sync/", trees)
        )
        assertEquals(
            "Music/sync/FLAC/" to "content://provider/tree/primary%3AMusic%2Fsync%2FFLAC",
            resolveBestSafTree("music/sync/flac/Album/", trees)
        )
        assertEquals(
            "Music/" to "content://provider/tree/primary%3AMusic",
            resolveBestSafTree("Music/Other/", trees)
        )
    }

    @Test
    fun returnsNullWhenNoSafTreeMatchesOrPathIsInvalid() {
        val trees = mapOf(
            "Music/sync/" to "content://provider/tree/primary%3AMusic%2Fsync",
            "Empty/" to "   ",
            "../Bad/" to "content://provider/tree/bad"
        )

        assertNull(resolveBestSafTree("Podcasts/Show/", trees))
        assertNull(resolveBestSafTree("Empty/Sub/", trees))
        assertNull(resolveBestSafTree("/", trees))
        assertNull(resolveBestSafTree("   ", trees))
    }

    @Test
    fun resolvesBestSafTreeWithAccessPreferringWritableParentOverReadOnlyOrRevokedChild() {
        val trees = mapOf(
            "Music/" to "content://provider/tree/primary%3AMusic",
            "Music/sync/" to "content://provider/tree/primary%3AMusic%2Fsync",
            "Music/sync/Album/" to "content://provider/tree/primary%3AMusic%2Fsync%2FAlbum"
        )
        val accessMap = mapOf(
            "content://provider/tree/primary%3AMusic" to LyricsDirectoryWriteAccess.WRITABLE,
            "content://provider/tree/primary%3AMusic%2Fsync" to
                LyricsDirectoryWriteAccess.READ_ONLY,
            "content://provider/tree/primary%3AMusic%2Fsync%2FAlbum" to
                LyricsDirectoryWriteAccess.NO_SAF_GRANT
        )

        val resolved = resolveBestSafTreeWithAccess(
            relativePath = "Music/sync/Album/",
            safTreeUris = trees,
            accessForTree = { uri -> accessMap[uri] ?: LyricsDirectoryWriteAccess.NO_SAF_GRANT }
        )

        assertEquals(
            ResolvedSafTreeAccess(
                rootPrefix = "Music/",
                treeUri = "content://provider/tree/primary%3AMusic",
                access = LyricsDirectoryWriteAccess.WRITABLE
            ),
            resolved
        )

        val bothWritable = resolveBestSafTreeWithAccess(
            relativePath = "Music/sync/Album/",
            safTreeUris = trees,
            accessForTree = { uri ->
                if (uri.endsWith("Album")) {
                    LyricsDirectoryWriteAccess.READ_ONLY
                } else {
                    LyricsDirectoryWriteAccess.WRITABLE
                }
            }
        )

        assertEquals(
            ResolvedSafTreeAccess(
                rootPrefix = "Music/sync/",
                treeUri = "content://provider/tree/primary%3AMusic%2Fsync",
                access = LyricsDirectoryWriteAccess.WRITABLE
            ),
            bothWritable
        )
    }

    @Test
    fun computesRelativeSubdirectorySegments() {
        assertEquals(
            emptyList<String>(),
            relativeSubdirectorySegments("Music/sync/", "Music/sync")
        )
        assertEquals(
            listOf("Artist", "Album"),
            relativeSubdirectorySegments("Music/sync/", "Music/sync/Artist/Album/")
        )
        assertEquals(
            listOf("Sub"),
            relativeSubdirectorySegments("music/sync", "Music/Sync/Sub/")
        )
    }

    @Test
    fun returnsNullSubdirectorySegmentsWhenOutsideRootOrInvalid() {
        assertNull(relativeSubdirectorySegments("Music/sync/", "Music/other/Album/"))
        assertNull(relativeSubdirectorySegments("Music/sync/", "Music/"))
        assertNull(relativeSubdirectorySegments("/", "Music/sync/"))
        assertNull(relativeSubdirectorySegments("Music/sync/", "Music/sync/../escape/"))
    }

    @Test
    fun selectsMimeTypesToAvoidAppendingTxtExtensionForLrcAndTtml() {
        assertEquals("text/plain", mimeTypeForLyricsCreate(LyricsFileFormat.TXT))
        assertEquals("application/octet-stream", mimeTypeForLyricsCreate(LyricsFileFormat.LRC))
        assertEquals("application/octet-stream", mimeTypeForLyricsCreate(LyricsFileFormat.TTML))
    }

    @Test
    fun overwriteDocumentWithBackup_populatesRollbackThatRestoresOriginalBytes() = runTest {
        val original = "original lyrics".toByteArray(Charsets.UTF_8)
        val updated = "updated lyrics".toByteArray(Charsets.UTF_8)
        var diskBytes = original

        val outcome = overwriteDocumentWithBackup(
            displayName = "song.lrc",
            uriString = "content://provider/tree/music/document/song.lrc",
            relativePath = "Music/",
            payloadSizeBytes = updated.size.toLong(),
            readBackup = { diskBytes.copyOf() },
            writePayload = { onOutputOpened ->
                onOutputOpened()
                diskBytes = updated
            },
            restoreBackup = { bytes ->
                diskBytes = bytes
                true
            },
            queryMetadata = { updated.size.toLong() to 123L },
            nowSeconds = { 99L },
            buildRestoreAction = { bytes ->
                {
                    diskBytes = bytes
                    true
                }
            }
        )

        assertEquals(
            LyricsSaveResult.Saved(
                fileName = "song.lrc",
                uri = "content://provider/tree/music/document/song.lrc"
            ),
            outcome.result
        )
        assertEquals(updated.size.toLong(), outcome.sizeBytes)
        assertEquals(123L, outcome.dateModifiedSec)
        assertArrayEquals(updated, diskBytes)
        assertNotNull(outcome.rollbackAction)

        assertEquals(true, outcome.rollbackAction?.invoke())
        assertArrayEquals(original, diskBytes)
    }

    @Test
    fun overwriteDocumentWithBackup_restoresBackupOnIoAndRuntimeExceptionsAfterOpen() {
        val original = "before".toByteArray(Charsets.UTF_8)
        for (failure in listOf(IOException("io fail"), IllegalStateException("boom"))) {
            var diskBytes = original
            var restoreCount = 0

            val outcome = overwriteDocumentWithBackup(
                displayName = "song.lrc",
                uriString = "content://provider/tree/music/document/song.lrc",
                relativePath = "Music/",
                payloadSizeBytes = 10L,
                readBackup = { diskBytes.copyOf() },
                writePayload = { onOutputOpened ->
                    onOutputOpened()
                    diskBytes = "corrupted".toByteArray(Charsets.UTF_8)
                    throw failure
                },
                restoreBackup = { bytes ->
                    restoreCount++
                    diskBytes = bytes
                    true
                },
                queryMetadata = { null },
                nowSeconds = { 99L },
                buildRestoreAction = { { true } }
            )

            assertEquals(LyricsSaveResult.Error(failure.message.orEmpty()), outcome.result)
            assertEquals(1, restoreCount)
            assertArrayEquals(original, diskBytes)
        }
    }

    @Test
    fun overwriteDocumentWithBackup_appendsWarningWhenRestoreFailsAfterOpen() {
        val original = "before".toByteArray(Charsets.UTF_8)
        val expectedMessage =
            "io fail (original file could not be restored; please verify or rescan)"

        val outcome = overwriteDocumentWithBackup(
            displayName = "song.lrc",
            uriString = "content://provider/tree/music/document/song.lrc",
            relativePath = "Music/",
            payloadSizeBytes = 10L,
            readBackup = { original.copyOf() },
            writePayload = { onOutputOpened ->
                onOutputOpened()
                throw IOException("io fail")
            },
            restoreBackup = { false },
            queryMetadata = { null },
            nowSeconds = { 99L },
            buildRestoreAction = { { false } }
        )

        assertEquals(LyricsSaveResult.Error(expectedMessage), outcome.result)
    }

    @Test
    fun overwriteDocumentWithBackup_securityExceptionBeforeOpenDoesNotRestore() {
        val original = "before".toByteArray(Charsets.UTF_8)
        var restoreCalled = false

        val outcome = overwriteDocumentWithBackup(
            displayName = "song.lrc",
            uriString = "content://provider/tree/music/document/song.lrc",
            relativePath = "Music/",
            payloadSizeBytes = 10L,
            readBackup = { original.copyOf() },
            writePayload = { throw SecurityException("read only") },
            restoreBackup = {
                restoreCalled = true
                true
            },
            queryMetadata = { null },
            nowSeconds = { 99L },
            buildRestoreAction = { { true } }
        )

        assertEquals(
            LyricsSaveResult.WritePermissionRequired(
                access = LyricsDirectoryWriteAccess.READ_ONLY,
                relativePath = "Music/"
            ),
            outcome.result
        )
        assertFalse(restoreCalled)
    }

    @Test
    fun overwriteDocumentWithBackup_allowsOverwriteWithoutBackup() {
        var diskBytes = "large".toByteArray(Charsets.UTF_8)
        val updated = "small".toByteArray(Charsets.UTF_8)

        val outcome = overwriteDocumentWithBackup(
            displayName = "song.lrc",
            uriString = "content://provider/tree/music/document/song.lrc",
            relativePath = "Music/",
            payloadSizeBytes = updated.size.toLong(),
            readBackup = { null },
            writePayload = { onOutputOpened ->
                onOutputOpened()
                diskBytes = updated
            },
            restoreBackup = { true },
            queryMetadata = { null },
            nowSeconds = { 99L },
            buildRestoreAction = { { true } }
        )

        assertTrue(outcome.result is LyricsSaveResult.Saved)
        assertNull(outcome.rollbackAction)
        assertEquals(99L, outcome.dateModifiedSec)
        assertArrayEquals(updated, diskBytes)
    }

    @Test
    fun deleteDocumentWithBackup_populatesRestoreActionAndAllowsDeleteWithoutBackup() = runTest {
        val original = "deleted lyrics".toByteArray(Charsets.UTF_8)
        var diskBytes: ByteArray? = original

        val withBackup = deleteDocumentWithBackup(
            displayName = "song.lrc",
            relativePath = "Music/",
            readBackup = { diskBytes?.copyOf() },
            deleteDocument = {
                diskBytes = null
                true
            },
            buildRestoreAction = { bytes ->
                {
                    diskBytes = bytes
                    true
                }
            }
        )

        assertEquals(LyricsDeleteResult.Deleted, withBackup.result)
        assertNull(diskBytes)
        assertNotNull(withBackup.rollbackAction)

        assertEquals(true, withBackup.rollbackAction?.invoke())
        assertArrayEquals(original, diskBytes)

        val withoutBackup = deleteDocumentWithBackup(
            displayName = "large.txt",
            relativePath = "Music/",
            readBackup = { null },
            deleteDocument = {
                diskBytes = null
                true
            },
            buildRestoreAction = { { true } }
        )

        assertEquals(LyricsDeleteResult.Deleted, withoutBackup.result)
        assertNull(withoutBackup.rollbackAction)
        assertNull(diskBytes)
    }

    @Test
    fun isCreatedDocumentNameAcceptable_acceptsExactCaseInsensitiveAndNullOnly() {
        assertTrue(isCreatedDocumentNameAcceptable("song.lrc", "song.lrc"))
        assertTrue(isCreatedDocumentNameAcceptable("song.lrc", "SONG.LRC"))
        assertTrue(isCreatedDocumentNameAcceptable("song.lrc", null))
        assertFalse(isCreatedDocumentNameAcceptable("song.lrc", "song (1).lrc"))
        assertFalse(isCreatedDocumentNameAcceptable("song.lrc", "song.lrc.txt"))
    }

    @Test
    fun isDeletedDocumentRestoreComplete_requiresSavedWithMatchingOriginalUri() {
        val originalUri = "content://provider/tree/music/document/song.lrc"
        val differentUri = "content://provider/tree/music/document/random-id"

        assertTrue(
            isDeletedDocumentRestoreComplete(
                LyricsSaveResult.Saved(fileName = "song.lrc", uri = originalUri),
                originalUri
            )
        )
        assertFalse(
            isDeletedDocumentRestoreComplete(
                LyricsSaveResult.Saved(fileName = "song.lrc", uri = differentUri),
                originalUri
            )
        )
        assertFalse(
            isDeletedDocumentRestoreComplete(
                LyricsSaveResult.Error("restore failed"),
                originalUri
            )
        )
    }

    @Test
    fun overwriteDocumentWithBackup_securityExceptionAfterOpenAndRestoreFailsReturnsError() {
        val original = "before".toByteArray(Charsets.UTF_8)
        var restoreCalled = false

        val outcome = overwriteDocumentWithBackup(
            displayName = "song.lrc",
            uriString = "content://provider/tree/music/document/song.lrc",
            relativePath = "Music/",
            payloadSizeBytes = 10L,
            readBackup = { original.copyOf() },
            writePayload = { onOutputOpened ->
                onOutputOpened()
                throw SecurityException("permission revoked")
            },
            restoreBackup = {
                restoreCalled = true
                false
            },
            queryMetadata = { null },
            nowSeconds = { 99L },
            buildRestoreAction = { { false } }
        )

        assertTrue(restoreCalled)
        assertEquals(
            LyricsSaveResult.Error(
                "permission revoked (original file could not be restored; please verify or rescan)"
            ),
            outcome.result
        )
    }

    @Test
    fun overwriteDocumentWithBackup_securityExceptionAfterOpenAndRestoreSucceedsReturnsReadOnly() {
        val original = "before".toByteArray(Charsets.UTF_8)
        var diskBytes = original

        val outcome = overwriteDocumentWithBackup(
            displayName = "song.lrc",
            uriString = "content://provider/tree/music/document/song.lrc",
            relativePath = "Music/",
            payloadSizeBytes = 10L,
            readBackup = { original.copyOf() },
            writePayload = { onOutputOpened ->
                onOutputOpened()
                diskBytes = "partial".toByteArray(Charsets.UTF_8)
                throw SecurityException("permission revoked")
            },
            restoreBackup = { bytes ->
                diskBytes = bytes
                true
            },
            queryMetadata = { null },
            nowSeconds = { 99L },
            buildRestoreAction = { { true } }
        )

        assertArrayEquals(original, diskBytes)
        assertEquals(
            LyricsSaveResult.WritePermissionRequired(
                access = LyricsDirectoryWriteAccess.READ_ONLY,
                relativePath = "Music/"
            ),
            outcome.result
        )
    }
}
