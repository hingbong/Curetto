package app.curetto.player.feature.library

import org.junit.Assert.assertEquals
import org.junit.Test

class LibrarySetupStepTest {
    @Test
    fun asksForFoldersBeforeScanningOrRequestingAccess() {
        assertEquals(LibrarySetupStep.FOLDERS, librarySetupStep(false, true, false))
        assertEquals(LibrarySetupStep.FOLDERS, librarySetupStep(false, false, true))
    }

    @Test
    fun offersRecoveryOnlyWhileDenied() {
        assertEquals(LibrarySetupStep.REQUEST, librarySetupStep(true, false, false))
        assertEquals(LibrarySetupStep.RECOVER, librarySetupStep(true, false, true))
        assertEquals(LibrarySetupStep.SCAN, librarySetupStep(true, true, true))
        assertEquals(LibrarySetupStep.SCAN, librarySetupStep(true, true, false))
    }
}
