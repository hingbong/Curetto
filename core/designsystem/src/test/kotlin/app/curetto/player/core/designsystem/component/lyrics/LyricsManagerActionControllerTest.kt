package app.curetto.player.core.designsystem.component.lyrics

import app.curetto.player.core.designsystem.R
import app.curetto.player.core.designsystem.text.UiText
import app.curetto.player.core.model.LyricsDeleteResult
import app.curetto.player.core.model.LyricsDirectoryWriteAccess
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.LyricsSaveResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LyricsManagerActionControllerTest {
    @Test
    fun importConflictReplace_clearsConflictImmediatelyWhileSaving() = runTest {
        val overwriteGate = CompletableDeferred<LyricsSaveResult>()
        val controller = LyricsManagerActionController(
            scope = this,
            saveInRepository = { _, _, _, overwrite ->
                if (!overwrite) {
                    LyricsSaveResult.Conflict("song.lrc", "content://song.lrc")
                } else {
                    overwriteGate.await()
                }
            },
            deleteInRepository = { _, _ -> LyricsDeleteResult.Deleted },
            writeOffsetInRepository = { _, _, _ -> LyricsSaveResult.Saved("song.lrc", "u") },
            onImportSaved = { _, _ -> },
            onMessage = {}
        )

        controller.resetForFile(1L)
        controller.openImportDialog(1L, LyricsFileFormat.LRC)
        controller.saveImportedLyrics(1L, "lyrics", LyricsFileFormat.LRC, overwrite = false)
        advanceUntilIdle()

        assertEquals("song.lrc", controller.dialogState.value.importDialog?.pendingConflictFile)

        controller.saveImportedLyrics(1L, "lyrics", LyricsFileFormat.LRC, overwrite = true)

        val inFlight = controller.dialogState.value.importDialog
        assertTrue(inFlight?.isSaving == true)
        assertNull(inFlight?.pendingConflictFile)
        assertNull(inFlight?.pendingPermissionPath)
        assertNull(inFlight?.errorMessage)

        overwriteGate.complete(LyricsSaveResult.Saved("song.lrc", "content://song.lrc"))
        advanceUntilIdle()
    }

    @Test
    fun importConflictReplaceError_keepsConflictClearedAndSetsUiTextError() = runTest {
        val controller = LyricsManagerActionController(
            scope = this,
            saveInRepository = { _, _, _, overwrite ->
                if (!overwrite) {
                    LyricsSaveResult.Conflict("song.lrc", "content://song.lrc")
                } else {
                    LyricsSaveResult.Error("disk full")
                }
            },
            deleteInRepository = { _, _ -> LyricsDeleteResult.Deleted },
            writeOffsetInRepository = { _, _, _ -> LyricsSaveResult.Saved("song.lrc", "u") },
            onImportSaved = { _, _ -> },
            onMessage = {}
        )

        controller.resetForFile(1L)
        controller.openImportDialog(1L, LyricsFileFormat.LRC)
        controller.saveImportedLyrics(1L, "lyrics", LyricsFileFormat.LRC, overwrite = false)
        advanceUntilIdle()

        controller.saveImportedLyrics(1L, "lyrics", LyricsFileFormat.LRC, overwrite = true)
        advanceUntilIdle()

        val state = controller.dialogState.value.importDialog
        assertFalse(state?.isSaving == true)
        assertNull(state?.pendingConflictFile)
        assertNull(state?.pendingPermissionPath)
        assertEquals(
            UiText.StringResource(R.string.lyrics_manager_save_failed, "disk full"),
            state?.errorMessage
        )
    }

    @Test
    fun importConflictReplacePermissionRequired_keepsConflictClearedAndSetsPath() = runTest {
        val controller = LyricsManagerActionController(
            scope = this,
            saveInRepository = { _, _, _, overwrite ->
                if (!overwrite) {
                    LyricsSaveResult.Conflict("song.lrc", "content://song.lrc")
                } else {
                    LyricsSaveResult.WritePermissionRequired(
                        LyricsDirectoryWriteAccess.NO_SAF_GRANT,
                        "Music/Album"
                    )
                }
            },
            deleteInRepository = { _, _ -> LyricsDeleteResult.Deleted },
            writeOffsetInRepository = { _, _, _ -> LyricsSaveResult.Saved("song.lrc", "u") },
            onImportSaved = { _, _ -> },
            onMessage = {}
        )

        controller.resetForFile(1L)
        controller.openImportDialog(1L, LyricsFileFormat.LRC)
        controller.saveImportedLyrics(1L, "lyrics", LyricsFileFormat.LRC, overwrite = false)
        advanceUntilIdle()

        controller.saveImportedLyrics(1L, "lyrics", LyricsFileFormat.LRC, overwrite = true)
        advanceUntilIdle()

        val state = controller.dialogState.value.importDialog
        assertFalse(state?.isSaving == true)
        assertNull(state?.pendingConflictFile)
        assertEquals("Music/Album", state?.pendingPermissionPath)
        assertNull(state?.errorMessage)
    }

    @Test
    fun importConflictReplaceSaved_clearsDialogAndInvokesCallbacks() = runTest {
        val committed = mutableListOf<Long>()
        val imported = mutableListOf<Pair<Long, String>>()
        val controller = LyricsManagerActionController(
            scope = this,
            saveInRepository = { _, _, _, overwrite ->
                if (!overwrite) {
                    LyricsSaveResult.Conflict("song.lrc", "content://song.lrc")
                } else {
                    LyricsSaveResult.Saved("song.lrc", "content://song.lrc")
                }
            },
            deleteInRepository = { _, _ -> LyricsDeleteResult.Deleted },
            writeOffsetInRepository = { _, _, _ -> LyricsSaveResult.Saved("song.lrc", "u") },
            onImportSaved = { fileId, name -> imported.add(fileId to name) },
            onMutationCommitted = { committed.add(it) },
            onMessage = {}
        )

        controller.resetForFile(42L)
        controller.openImportDialog(42L, LyricsFileFormat.LRC)
        controller.saveImportedLyrics(42L, "lyrics", LyricsFileFormat.LRC, overwrite = false)
        advanceUntilIdle()

        controller.saveImportedLyrics(42L, "lyrics", LyricsFileFormat.LRC, overwrite = true)
        advanceUntilIdle()

        assertNull(controller.dialogState.value.importDialog)
        assertEquals(listOf(42L), committed)
        assertEquals(listOf(42L to "song.lrc"), imported)
    }

    @Test
    fun saveLyrics_blocksDuplicateAndImportSaveForSameFileOnly() = runTest {
        val saveGate = CompletableDeferred<LyricsSaveResult>()
        val otherGate = CompletableDeferred<LyricsSaveResult>()
        val started = mutableListOf<Pair<Long, String>>()
        val messages = mutableListOf<UiText>()
        val controller = LyricsManagerActionController(
            scope = this,
            saveInRepository = { fileId, content, _, _ ->
                started.add(fileId to content)
                if (fileId == 7L) saveGate.await() else otherGate.await()
            },
            deleteInRepository = { _, _ -> LyricsDeleteResult.Deleted },
            writeOffsetInRepository = { _, _, _ -> LyricsSaveResult.Saved("song.lrc", "u") },
            onImportSaved = { _, _ -> },
            onMessage = { messages.add(it) }
        )

        controller.resetForFile(7L)
        controller.updateDialogState {
            it.copy(editor = LyricsEditorDraft("editor", LyricsFileFormat.LRC))
        }
        controller.openImportDialog(7L, LyricsFileFormat.TTML)

        controller.saveLyrics(7L, "song.flac", "editor", LyricsFileFormat.LRC, overwrite = false)
        controller.saveLyrics(7L, "song.flac", "editor-2", LyricsFileFormat.LRC, overwrite = false)
        controller.saveImportedLyrics(7L, "import", LyricsFileFormat.TTML, overwrite = false)
        controller.saveLyrics(8L, "other.flac", "other", LyricsFileFormat.LRC, overwrite = false)
        testScheduler.runCurrent()

        assertTrue(controller.dialogState.value.isBusy)
        assertFalse(controller.dialogState.value.importDialog?.isSaving == true)
        assertEquals(listOf(7L to "editor", 8L to "other"), started)

        saveGate.complete(LyricsSaveResult.Saved("song.lrc", "content://song.lrc"))
        otherGate.complete(LyricsSaveResult.Saved("other.lrc", "content://other.lrc"))
        advanceUntilIdle()

        assertFalse(controller.dialogState.value.isBusy)
        assertNull(controller.dialogState.value.editor)
        assertEquals(
            listOf(
                UiText.StringResource(R.string.lyrics_manager_saved, "song.lrc"),
                UiText.StringResource(R.string.lyrics_manager_saved, "other.lrc")
            ),
            messages
        )
    }

    @Test
    fun saveImportedLyrics_blocksSheetActionsForSameFileWhileInFlight() = runTest {
        val importGate = CompletableDeferred<LyricsSaveResult>()
        val started = mutableListOf<String>()
        val imported = mutableListOf<Pair<Long, String>>()
        val controller = LyricsManagerActionController(
            scope = this,
            saveInRepository = { _, content, _, _ ->
                started.add("save:$content")
                importGate.await()
            },
            deleteInRepository = { _, displayName ->
                started.add("delete:$displayName")
                LyricsDeleteResult.Deleted
            },
            writeOffsetInRepository = { _, displayName, _ ->
                started.add("offset:$displayName")
                LyricsSaveResult.Saved(displayName, "u")
            },
            onImportSaved = { fileId, name -> imported.add(fileId to name) },
            onMessage = {}
        )

        controller.resetForFile(7L)
        controller.openImportDialog(7L, LyricsFileFormat.TTML)

        controller.saveImportedLyrics(7L, "import", LyricsFileFormat.TTML, overwrite = false)
        controller.saveImportedLyrics(7L, "import-2", LyricsFileFormat.TTML, overwrite = false)
        controller.saveLyrics(7L, "song.flac", "editor", LyricsFileFormat.LRC, overwrite = false)
        controller.deleteExternalLyrics(7L, "song.lrc")
        controller.writeOffsetToExternalLrc(
            fileId = 7L,
            displayName = "song.lrc",
            offsetMs = 200L,
            writeAccess = LyricsDirectoryWriteAccess.WRITABLE,
            targetDirectory = "Music/Dir"
        )
        testScheduler.runCurrent()

        assertTrue(controller.dialogState.value.isBusy)
        assertTrue(controller.dialogState.value.importDialog?.isSaving == true)
        assertEquals(listOf("save:import"), started)

        importGate.complete(LyricsSaveResult.Saved("song.ttml", "content://song.ttml"))
        advanceUntilIdle()

        assertFalse(controller.dialogState.value.isBusy)
        assertNull(controller.dialogState.value.importDialog)
        assertEquals(listOf(7L to "song.ttml"), imported)
    }

    @Test
    fun writeOffsetToExternalLrc_checksWriteAccessBeforeDispatching() = runTest {
        var repoCalls = 0
        val committed = mutableListOf<Long>()
        val messages = mutableListOf<UiText>()
        val controller = LyricsManagerActionController(
            scope = this,
            saveInRepository = { _, _, _, _ -> LyricsSaveResult.Saved("song.lrc", "u") },
            deleteInRepository = { _, _ -> LyricsDeleteResult.Deleted },
            writeOffsetInRepository = { _, _, _ ->
                repoCalls++
                LyricsSaveResult.Saved("song.lrc", "content://song.lrc")
            },
            onImportSaved = { _, _ -> },
            onMutationCommitted = { committed.add(it) },
            onMessage = { messages.add(it) }
        )

        controller.resetForFile(3L)
        controller.writeOffsetToExternalLrc(
            fileId = 3L,
            displayName = "song.lrc",
            offsetMs = 500L,
            writeAccess = LyricsDirectoryWriteAccess.NO_SAF_GRANT,
            targetDirectory = "Music/Dir"
        )
        advanceUntilIdle()

        assertEquals(0, repoCalls)
        assertEquals(
            LyricsPendingPermission.WriteOffset("Music/Dir"),
            controller.dialogState.value.pendingPermission
        )

        controller.writeOffsetToExternalLrc(
            fileId = 3L,
            displayName = "song.lrc",
            offsetMs = 500L,
            writeAccess = LyricsDirectoryWriteAccess.WRITABLE,
            targetDirectory = "Music/Dir"
        )
        advanceUntilIdle()

        assertEquals(1, repoCalls)
        assertNull(controller.dialogState.value.pendingPermission)
        assertEquals(listOf(3L), committed)
        assertEquals(
            listOf(UiText.StringResource(R.string.lyrics_offset_written, "song.lrc")),
            messages
        )
    }

    @Test
    fun resetForFile_whileOldSaveInFlight_doesNotOverwriteNewFileDialogState() = runTest {
        val gate = CompletableDeferred<LyricsSaveResult>()
        val committed = mutableListOf<Long>()
        val controller = LyricsManagerActionController(
            scope = this,
            saveInRepository = { _, _, _, _ -> gate.await() },
            deleteInRepository = { _, _ -> LyricsDeleteResult.Deleted },
            writeOffsetInRepository = { _, _, _ -> LyricsSaveResult.Saved("song.lrc", "u") },
            onImportSaved = { _, _ -> },
            onMutationCommitted = { committed.add(it) },
            onMessage = {}
        )

        controller.resetForFile(1L)
        controller.saveLyrics(1L, "one.flac", "old", LyricsFileFormat.LRC, overwrite = false)
        testScheduler.runCurrent()

        val newEditor = LyricsEditorDraft("new track draft", LyricsFileFormat.TTML)
        controller.resetForFile(2L)
        assertFalse(controller.dialogState.value.isBusy)
        controller.updateDialogState { it.copy(editor = newEditor) }

        gate.complete(LyricsSaveResult.Saved("one.lrc", "content://one.lrc"))
        advanceUntilIdle()

        assertEquals(2L, controller.dialogState.value.fileId)
        assertFalse(controller.dialogState.value.isBusy)
        assertEquals(newEditor, controller.dialogState.value.editor)
        assertEquals(listOf(1L), committed)

        controller.resetForFile(1L)
        assertFalse(controller.dialogState.value.isBusy)
    }
}
