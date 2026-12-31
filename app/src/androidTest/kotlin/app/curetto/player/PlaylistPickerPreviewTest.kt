package app.curetto.player

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.curetto.player.feature.library.PlaylistPickerPreview
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaylistPickerPreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun searchesByKanaAndAddsById() {
        var selected = -1L
        composeRule.setContent { PlaylistPickerPreview { selected = it } }
        composeRule.onNodeWithTag("playlist_choices").performScrollToIndex(80)
        composeRule.onNodeWithTag("playlist_search").assertIsDisplayed().performTextInput("そら")
        composeRule.onNodeWithTag("playlist_search").performImeAction()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("ソラ").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("ソラ").performClick()
        composeRule.runOnIdle { assertEquals(99L, selected) }
    }
}
