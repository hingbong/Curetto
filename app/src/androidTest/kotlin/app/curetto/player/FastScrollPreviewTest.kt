package app.curetto.player

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.curetto.player.feature.library.FastScrollPreview
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FastScrollPreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun adjustsTheListFromTheScrollbarSemantics() {
        composeRule.setContent { FastScrollPreview() }
        val thumb = composeRule.onNodeWithTag("fast_scroll_thumb")
        thumb.performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        composeRule.onNodeWithTag("preview_row_499").assertIsDisplayed()
        thumb.performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        composeRule.onNodeWithTag("preview_row_0").assertIsDisplayed()
    }
}
