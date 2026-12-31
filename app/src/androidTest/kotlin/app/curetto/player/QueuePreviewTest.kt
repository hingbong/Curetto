package app.curetto.player

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.curetto.player.feature.player.QueuePreview
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QueuePreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun returnsToTheSameOccurrenceAfterScrolling() {
        composeRule.setContent { QueuePreview() }
        composeRule.onNodeWithTag("queue_list").performScrollToIndex(0)
        composeRule.onNodeWithTag("queue_row_0").assertIsDisplayed()
        composeRule.onNodeWithTag("queue_locate").performClick()
        composeRule.onNodeWithTag("queue_row_42").assertIsDisplayed()
    }

    @Test
    fun startsAtTheCurrentEntryWhenAnEmptyQueueFills() {
        val queueSize = mutableIntStateOf(0)
        composeRule.setContent { QueuePreview(queueSize = queueSize.intValue) }
        composeRule.onNodeWithTag("queue_list").assertDoesNotExist()
        composeRule.runOnIdle { queueSize.intValue = 60 }
        composeRule.onNodeWithTag("queue_row_42").assertIsDisplayed()
    }

    @Test
    fun hidesLocateWhenTheCurrentEntryIsMissing() {
        val index = mutableIntStateOf(-1)
        composeRule.setContent { QueuePreview(queueSize = 4, currentIndex = index.intValue) }
        composeRule.onNodeWithTag("queue_locate").assertDoesNotExist()
        composeRule.runOnIdle { index.intValue = 4 }
        composeRule.onNodeWithTag("queue_locate").assertDoesNotExist()
        composeRule.runOnIdle { index.intValue = 0 }
        composeRule.onNodeWithTag("queue_locate").assertIsDisplayed()
    }

    @Test
    fun clearsOnlyAfterConfirmation() {
        var clears = 0
        composeRule.setContent { QueuePreview(onClear = { clears++ }) }
        composeRule.onNodeWithTag("queue_clear").performClick()
        composeRule.onNodeWithTag("queue_clear_cancel").performClick()
        composeRule.runOnIdle { assertEquals(0, clears) }
        composeRule.onNodeWithTag("queue_clear").performClick()
        composeRule.onNodeWithTag("queue_clear_confirm").performClick()
        composeRule.runOnIdle { assertEquals(1, clears) }
    }

    @Test
    fun dismissesConfirmationWhenTheQueueChanges() {
        val queueSize = mutableIntStateOf(60)
        var clears = 0
        composeRule.setContent {
            QueuePreview(queueSize = queueSize.intValue, onClear = { clears++ })
        }
        composeRule.onNodeWithTag("queue_clear").performClick()
        composeRule.onNodeWithTag("queue_clear_confirm").assertIsDisplayed()
        composeRule.runOnIdle { queueSize.intValue = 61 }
        composeRule.onNodeWithTag("queue_clear_confirm").assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(0, clears) }
    }
}
