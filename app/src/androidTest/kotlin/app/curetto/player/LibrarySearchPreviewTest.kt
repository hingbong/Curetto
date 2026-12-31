package app.curetto.player

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.curetto.player.feature.library.LibrarySearchPreview
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibrarySearchPreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun backClearsTheFieldAndLeavesSearchAvailable() {
        lateinit var dispatcher: OnBackPressedDispatcher
        var fallbackCalls = 0
        composeRule.setContent {
            dispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current)
                .onBackPressedDispatcher
            BackHandler { fallbackCalls++ }
            LibrarySearchPreview()
        }
        composeRule.onNodeWithTag("library_search_clear_button").assertIsDisplayed()
        composeRule.runOnIdle { dispatcher.onBackPressed() }
        composeRule.onNodeWithTag("library_search_clear_button").assertDoesNotExist()
        composeRule.onNodeWithTag("library_search_input").assertIsDisplayed()
        composeRule.runOnIdle {
            assertEquals(0, fallbackCalls)
            dispatcher.onBackPressed()
            assertEquals(1, fallbackCalls)
        }
    }

    @Test
    fun backDoesNotClearSearchOutsideTheLibraryRoot() {
        lateinit var dispatcher: OnBackPressedDispatcher
        var fallbackCalls = 0
        composeRule.setContent {
            dispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current)
                .onBackPressedDispatcher
            BackHandler { fallbackCalls++ }
            LibrarySearchPreview(atLibraryRoot = false)
        }
        composeRule.runOnIdle {
            dispatcher.onBackPressed()
            assertEquals(1, fallbackCalls)
        }
        composeRule.onNodeWithTag("library_search_clear_button").assertIsDisplayed()
    }
}
