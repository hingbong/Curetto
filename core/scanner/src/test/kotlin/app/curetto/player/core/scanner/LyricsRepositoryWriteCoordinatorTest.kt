package app.curetto.player.core.scanner

import app.curetto.player.core.model.LyricsDeleteResult
import app.curetto.player.core.model.LyricsSaveResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsRepositoryWriteCoordinatorTest {
    @Test
    fun saveSuccessCommitsDbInvalidatesCacheBumpsRevisionAndSkipsRollback() = runTest {
        val invalidated = ArrayList<String>()
        var revisionBumps = 0
        var rollbackCalled = false
        var dbCommitCount = 0
        var upsertedUri: String? = null
        val savedUri = "content://com.example.docs/tree/music/document/song.lrc"

        val coordinator = ExternalLyricsWriteCoordinator(
            commitMutation = { _, writeBlock ->
                dbCommitCount++
                writeBlock()
            },
            invalidateCache = { invalidated.add(it) },
            bumpScanRevision = { revisionBumps++ }
        )

        val result = coordinator.save(
            fileId = 1L,
            saveFile = {
                SafLyricsFileManager.SafSaveOutcome(
                    result = LyricsSaveResult.Saved(fileName = "song.lrc", uri = savedUri),
                    sizeBytes = 42L,
                    dateModifiedSec = 100L,
                    rollbackAction = {
                        rollbackCalled = true
                        true
                    }
                )
            },
            upsertInDb = { saved, _ -> upsertedUri = saved.uri }
        )

        assertEquals(LyricsSaveResult.Saved(fileName = "song.lrc", uri = savedUri), result)
        assertEquals(1, dbCommitCount)
        assertEquals(savedUri, upsertedUri)
        assertEquals(listOf(savedUri), invalidated)
        assertEquals(1, revisionBumps)
        assertFalse(rollbackCalled)
    }

    @Test
    fun saveDbFailureInvokesRollbackInvalidatesCacheBumpsRevisionAndReturnsError() = runTest {
        val invalidated = ArrayList<String>()
        var revisionBumps = 0
        var deletedCreatedFile = false
        var restoredOriginalBytes = false
        val createdUri = "content://com.example.docs/tree/music/document/new.lrc"
        val overwriteUri = "content://com.example.docs/tree/music/document/existing.lrc"

        val coordinator = ExternalLyricsWriteCoordinator(
            commitMutation = { _, _ -> throw IllegalStateException("Disk full") },
            invalidateCache = { invalidated.add(it) },
            bumpScanRevision = { revisionBumps++ }
        )

        val createResult = coordinator.save(
            fileId = 2L,
            saveFile = {
                SafLyricsFileManager.SafSaveOutcome(
                    result = LyricsSaveResult.Saved(fileName = "new.lrc", uri = createdUri),
                    rollbackAction = {
                        deletedCreatedFile = true
                        true
                    }
                )
            },
            upsertInDb = { _, _ -> }
        )
        val overwriteResult = coordinator.save(
            fileId = 3L,
            saveFile = {
                SafLyricsFileManager.SafSaveOutcome(
                    result = LyricsSaveResult.Saved(
                        fileName = "existing.lrc",
                        uri = overwriteUri
                    ),
                    rollbackAction = {
                        restoredOriginalBytes = true
                        true
                    }
                )
            },
            upsertInDb = { _, _ -> }
        )

        assertEquals(LyricsSaveResult.Error("Disk full"), createResult)
        assertEquals(LyricsSaveResult.Error("Disk full"), overwriteResult)
        assertTrue(deletedCreatedFile)
        assertTrue(restoredOriginalBytes)
        assertEquals(listOf(createdUri, overwriteUri), invalidated)
        assertEquals(2, revisionBumps)
    }

    @Test
    fun deleteDbFailureInvokesRollbackInvalidatesCacheBumpsRevisionAndReturnsError() = runTest {
        val invalidated = ArrayList<String>()
        var revisionBumps = 0
        var restoredDeletedFile = false
        val deletedUri = "content://com.example.docs/tree/music/document/song.lrc"

        val coordinator = ExternalLyricsWriteCoordinator(
            commitMutation = { _, _ -> throw IllegalStateException("DB write failed") },
            invalidateCache = { invalidated.add(it) },
            bumpScanRevision = { revisionBumps++ }
        )

        val result = coordinator.delete(
            fileId = 4L,
            deletedUri = deletedUri,
            deleteFile = {
                SafLyricsFileManager.SafDeleteOutcome(
                    result = LyricsDeleteResult.Deleted,
                    rollbackAction = {
                        restoredDeletedFile = true
                        true
                    }
                )
            },
            deleteInDb = {}
        )

        assertEquals(LyricsDeleteResult.Error("DB write failed"), result)
        assertTrue(restoredDeletedFile)
        assertEquals(listOf(deletedUri), invalidated)
        assertEquals(1, revisionBumps)
    }

    @Test
    fun writeOffsetCommitsInSingleTransactionAndRollsBackOriginalContentOnFailure() = runTest {
        val originalContent = "[00:01.00]Hello\n"
        var fileContent = originalContent
        var transactionCount = 0
        var storedOffsetMs = 500L
        var lyricsUpdated = false
        val invalidated = ArrayList<String>()
        var revisionBumps = 0
        val uri = "content://com.example.docs/tree/music/document/song.lrc"

        val failingCoordinator = ExternalLyricsWriteCoordinator(
            commitMutation = { _, writeBlock ->
                transactionCount++
                writeBlock()
                throw IllegalStateException("Offset reset commit failed")
            },
            invalidateCache = { invalidated.add(it) },
            bumpScanRevision = { revisionBumps++ }
        )

        val updatedContent = LrcParser.updateOrInsertOffsetTag(originalContent, storedOffsetMs)
        val result = failingCoordinator.save(
            fileId = 5L,
            saveFile = {
                val backup = fileContent
                fileContent = updatedContent
                SafLyricsFileManager.SafSaveOutcome(
                    result = LyricsSaveResult.Saved(fileName = "song.lrc", uri = uri),
                    rollbackAction = {
                        fileContent = backup
                        true
                    }
                )
            },
            upsertInDb = { _, _ ->
                lyricsUpdated = true
                storedOffsetMs = 0L
            }
        )

        assertEquals(1, transactionCount)
        assertTrue(lyricsUpdated)
        assertEquals(0L, storedOffsetMs)
        assertEquals(originalContent, fileContent)
        assertEquals(LyricsSaveResult.Error("Offset reset commit failed"), result)
        assertEquals(listOf(uri), invalidated)
        assertEquals(1, revisionBumps)
    }

    @Test
    fun cancellationDuringSaveCompletesAtomicallyUnderNonCancellable() = runTest {
        val saveStarted = CompletableDeferred<Unit>()
        val allowSaveFinish = CompletableDeferred<Unit>()
        val invalidated = ArrayList<String>()
        var dbCommitted = false
        var revisionBumps = 0
        var rollbackCalled = false
        val uri = "content://com.example.docs/tree/music/document/song.lrc"

        val coordinator = ExternalLyricsWriteCoordinator(
            commitMutation = { _, writeBlock -> writeBlock() },
            invalidateCache = { invalidated.add(it) },
            bumpScanRevision = { revisionBumps++ }
        )

        val job = launch {
            coordinator.save(
                fileId = 6L,
                saveFile = {
                    saveStarted.complete(Unit)
                    allowSaveFinish.await()
                    SafLyricsFileManager.SafSaveOutcome(
                        result = LyricsSaveResult.Saved(fileName = "song.lrc", uri = uri),
                        rollbackAction = {
                            rollbackCalled = true
                            true
                        }
                    )
                },
                upsertInDb = { _, _ -> dbCommitted = true }
            )
        }

        saveStarted.await()
        job.cancel()
        testScheduler.runCurrent()
        allowSaveFinish.complete(Unit)
        job.join()

        assertTrue(dbCommitted)
        assertEquals(listOf(uri), invalidated)
        assertEquals(1, revisionBumps)
        assertFalse(rollbackCalled)
    }

    @Test
    fun concurrentMutationsForSameFileIdAreSerializedEndToEnd() = runTest {
        val events = ArrayList<String>()
        var fileContent = "initial"
        var dbContent = "initial"
        val firstSaveStarted = CompletableDeferred<Unit>()
        val allowFirstSaveFinish = CompletableDeferred<Unit>()
        val otherFileStarted = CompletableDeferred<Unit>()
        val uriA = "content://com.example.docs/tree/music/document/a.lrc"
        val uriB = "content://com.example.docs/tree/music/document/b.lrc"

        val coordinator = ExternalLyricsWriteCoordinator(
            commitMutation = { _, writeBlock -> writeBlock() },
            invalidateCache = {},
            bumpScanRevision = {}
        )

        val firstJob = launch {
            coordinator.save(
                fileId = 10L,
                saveFile = {
                    events.add("A1:file-start")
                    firstSaveStarted.complete(Unit)
                    allowFirstSaveFinish.await()
                    fileContent = "first"
                    events.add("A1:file-end")
                    SafLyricsFileManager.SafSaveOutcome(
                        result = LyricsSaveResult.Saved(fileName = "a.lrc", uri = uriA)
                    )
                },
                upsertInDb = { _, _ ->
                    dbContent = "first"
                    events.add("A1:db-end")
                }
            )
        }

        firstSaveStarted.await()

        val secondJob = launch {
            coordinator.save(
                fileId = 10L,
                saveFile = {
                    events.add("A2:file-start")
                    fileContent = "second"
                    events.add("A2:file-end")
                    SafLyricsFileManager.SafSaveOutcome(
                        result = LyricsSaveResult.Saved(fileName = "a.lrc", uri = uriA)
                    )
                },
                upsertInDb = { _, _ ->
                    dbContent = "second"
                    events.add("A2:db-end")
                }
            )
        }

        val otherFileJob = launch {
            coordinator.save(
                fileId = 20L,
                saveFile = {
                    events.add("B:file-start")
                    otherFileStarted.complete(Unit)
                    SafLyricsFileManager.SafSaveOutcome(
                        result = LyricsSaveResult.Saved(fileName = "b.lrc", uri = uriB)
                    )
                },
                upsertInDb = { _, _ -> events.add("B:db-end") }
            )
        }

        otherFileStarted.await()
        testScheduler.runCurrent()
        assertFalse("A2 must wait for A1 DB commit", "A2:file-start" in events)

        allowFirstSaveFinish.complete(Unit)
        firstJob.join()
        secondJob.join()
        otherFileJob.join()

        val aEvents = events.filter { it.startsWith("A") }
        assertEquals(
            listOf(
                "A1:file-start",
                "A1:file-end",
                "A1:db-end",
                "A2:file-start",
                "A2:file-end",
                "A2:db-end"
            ),
            aEvents
        )
        assertEquals("second", fileContent)
        assertEquals("second", dbContent)
    }

    @Test
    fun rollbackReturningFalseOrNullAppendsDiskNotRevertedWarning() = runTest {
        val warning = " (disk change could not be reverted; please rescan library)"
        val uri = "content://com.example.docs/tree/music/document/song.lrc"
        val coordinator = ExternalLyricsWriteCoordinator(
            commitMutation = { _, _ -> throw IllegalStateException("DB failed") },
            invalidateCache = {},
            bumpScanRevision = {}
        )

        val saveRollbackFalse = coordinator.save(
            fileId = 30L,
            saveFile = {
                SafLyricsFileManager.SafSaveOutcome(
                    result = LyricsSaveResult.Saved(fileName = "song.lrc", uri = uri),
                    rollbackAction = { false }
                )
            },
            upsertInDb = { _, _ -> }
        )
        val saveNoRollback = coordinator.save(
            fileId = 31L,
            saveFile = {
                SafLyricsFileManager.SafSaveOutcome(
                    result = LyricsSaveResult.Saved(fileName = "song.lrc", uri = uri),
                    rollbackAction = null
                )
            },
            upsertInDb = { _, _ -> }
        )
        val deleteRollbackFalse = coordinator.delete(
            fileId = 32L,
            deletedUri = uri,
            deleteFile = {
                SafLyricsFileManager.SafDeleteOutcome(
                    result = LyricsDeleteResult.Deleted,
                    rollbackAction = { false }
                )
            },
            deleteInDb = {}
        )
        val deleteNoRollback = coordinator.delete(
            fileId = 33L,
            deletedUri = uri,
            deleteFile = {
                SafLyricsFileManager.SafDeleteOutcome(
                    result = LyricsDeleteResult.Deleted,
                    rollbackAction = null
                )
            },
            deleteInDb = {}
        )

        assertEquals(LyricsSaveResult.Error("DB failed$warning"), saveRollbackFalse)
        assertEquals(LyricsSaveResult.Error("DB failed$warning"), saveNoRollback)
        assertEquals(LyricsDeleteResult.Error("DB failed$warning"), deleteRollbackFalse)
        assertEquals(LyricsDeleteResult.Error("DB failed$warning"), deleteNoRollback)
    }

    @Test
    fun runWithFileLockSerializesReadModifyWriteAgainstConcurrentSave() = runTest {
        val events = ArrayList<String>()
        val readStarted = CompletableDeferred<Unit>()
        val allowWrite = CompletableDeferred<Unit>()
        val uri = "content://com.example.docs/tree/music/document/song.lrc"

        val coordinator = ExternalLyricsWriteCoordinator(
            commitMutation = { _, writeBlock -> writeBlock() },
            invalidateCache = {},
            bumpScanRevision = {}
        )

        val rmwJob = launch {
            coordinator.runWithFileLock(fileId = 40L) {
                events.add("rmw:read")
                readStarted.complete(Unit)
                allowWrite.await()
                coordinator.saveAlreadyLocked(
                    fileId = 40L,
                    saveFile = {
                        events.add("rmw:write")
                        SafLyricsFileManager.SafSaveOutcome(
                            result = LyricsSaveResult.Saved(fileName = "song.lrc", uri = uri)
                        )
                    },
                    upsertInDb = { _, _ -> events.add("rmw:db") }
                )
            }
        }

        readStarted.await()

        val concurrentSaveJob = launch {
            coordinator.save(
                fileId = 40L,
                saveFile = {
                    events.add("save:write")
                    SafLyricsFileManager.SafSaveOutcome(
                        result = LyricsSaveResult.Saved(fileName = "song.lrc", uri = uri)
                    )
                },
                upsertInDb = { _, _ -> events.add("save:db") }
            )
        }

        testScheduler.runCurrent()
        assertFalse("Concurrent save must wait for runWithFileLock", "save:write" in events)

        allowWrite.complete(Unit)
        rmwJob.join()
        concurrentSaveJob.join()

        assertEquals(
            listOf("rmw:read", "rmw:write", "rmw:db", "save:write", "save:db"),
            events
        )
    }

    @Test
    fun saveAbortsAndRollsBackWhenTrackDisappearsBeforeDbUpsert() = runTest {
        var rollbackCalled = false
        var insertedRow = false
        val uri = "content://com.example.docs/tree/music/document/song.lrc"

        val coordinator = ExternalLyricsWriteCoordinator(
            commitMutation = { _, writeBlock -> writeBlock() },
            invalidateCache = {},
            bumpScanRevision = {}
        )

        val result = coordinator.save(
            fileId = 50L,
            saveFile = {
                SafLyricsFileManager.SafSaveOutcome(
                    result = LyricsSaveResult.Saved(fileName = "song.lrc", uri = uri),
                    rollbackAction = {
                        rollbackCalled = true
                        true
                    }
                )
            },
            upsertInDb = { _, _ ->
                val trackStillExists = false
                if (!trackStillExists) {
                    throw IllegalStateException("Track was removed from library")
                }
                insertedRow = true
            }
        )

        assertFalse(insertedRow)
        assertTrue(rollbackCalled)
        assertEquals(LyricsSaveResult.Error("Track was removed from library"), result)
    }

    @Test
    fun runWithFileLockSerializesDeleteLookupAgainstConcurrentSave() = runTest {
        val events = ArrayList<String>()
        val saveStarted = CompletableDeferred<Unit>()
        val allowSaveFinish = CompletableDeferred<Unit>()
        val invalidated = ArrayList<String>()
        var savedUri: String? = null
        val uri = "content://com.example.docs/tree/music/document/song.lrc"

        val coordinator = ExternalLyricsWriteCoordinator(
            commitMutation = { _, writeBlock -> writeBlock() },
            invalidateCache = { invalidated.add(it) },
            bumpScanRevision = {}
        )

        val saveJob = launch {
            coordinator.save(
                fileId = 60L,
                saveFile = {
                    events.add("save:file")
                    saveStarted.complete(Unit)
                    allowSaveFinish.await()
                    SafLyricsFileManager.SafSaveOutcome(
                        result = LyricsSaveResult.Saved(fileName = "song.lrc", uri = uri)
                    )
                },
                upsertInDb = { saved, _ ->
                    savedUri = saved.uri
                    events.add("save:db")
                }
            )
        }

        saveStarted.await()

        val deleteJob = launch {
            coordinator.runWithFileLock(fileId = 60L) {
                val uriToInvalidate = savedUri
                events.add("delete:lookup:${uriToInvalidate != null}")
                coordinator.deleteAlreadyLocked(
                    fileId = 60L,
                    deletedUri = uriToInvalidate,
                    deleteFile = {
                        events.add("delete:file")
                        SafLyricsFileManager.SafDeleteOutcome(result = LyricsDeleteResult.Deleted)
                    },
                    deleteInDb = {
                        savedUri = null
                        events.add("delete:db")
                    }
                )
            }
        }

        testScheduler.runCurrent()
        assertFalse("Delete must wait for save lock", "delete:lookup:false" in events)

        allowSaveFinish.complete(Unit)
        saveJob.join()
        deleteJob.join()

        assertEquals(
            listOf("save:file", "save:db", "delete:lookup:true", "delete:file", "delete:db"),
            events
        )
        assertEquals(listOf(uri, uri), invalidated)
    }
}
