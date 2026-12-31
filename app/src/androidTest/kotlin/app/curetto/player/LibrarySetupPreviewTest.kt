package app.curetto.player

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.curetto.player.feature.library.LibrarySetupPreview
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibrarySetupPreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun offersAppSettingsAfterDenial() {
        var opened = false
        composeRule.setContent { LibrarySetupPreview { opened = true } }
        composeRule.onNodeWithTag("setup_app_settings").performScrollTo().performClick()
        composeRule.runOnIdle { assertTrue(opened) }
    }

    @Test
    fun startsWithFoldersWhenNoneAreSelected() {
        composeRule.setContent { LibrarySetupPreview(hasFolders = false) }
        composeRule.onNodeWithTag("setup_folders").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("setup_app_settings").assertDoesNotExist()
    }

    @Test
    fun offersPlaylistsWithoutMusicFolders() {
        var opened = false
        composeRule.setContent {
            LibrarySetupPreview(hasFolders = false, onOpenPlaylists = { opened = true })
        }
        composeRule.onNodeWithTag("setup_playlists").performScrollTo().performClick()
        composeRule.runOnIdle { assertTrue(opened) }
    }
}
