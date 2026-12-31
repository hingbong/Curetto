package app.curetto.player

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.curetto.player.feature.player.SleepTimerPreview
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SleepTimerPreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun waitsForAValidDurationBeforeReplacingTheTimer() {
        var selected = 0
        composeRule.setContent { SleepTimerPreview { selected = it } }
        composeRule.onNodeWithTag("sleep_custom").performScrollTo().performClick()
        composeRule.onNodeWithTag("sleep_minutes").performTextInput("0")
        composeRule.onNodeWithTag("sleep_start").assertIsNotEnabled()
        composeRule.onNodeWithTag("sleep_minutes").performTextReplacement("97")
        composeRule.runOnIdle { assertEquals(0, selected) }
        composeRule.onNodeWithTag("sleep_start").performClick()
        composeRule.runOnIdle { assertEquals(97, selected) }
    }
}
