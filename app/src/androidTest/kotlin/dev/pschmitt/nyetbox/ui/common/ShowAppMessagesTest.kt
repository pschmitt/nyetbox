package dev.pschmitt.nyetbox.ui.common

import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.After
import org.junit.Rule
import org.junit.Test

class ShowAppMessagesTest {
    @get:Rule val composeRule = createComposeRule()

    @After
    fun tearDown() {
        AppMessages.take()
    }

    @Test
    fun aMessageOfThePreviousScreenStaysLongEnoughToRead() {
        AppMessages.post("Stocktake finished")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            val host = remember { SnackbarHostState() }
            ShowAppMessages(host)
            SnackbarHost(host)
        }
        composeRule.mainClock.advanceTimeBy(2_000)
        composeRule.onNodeWithText("Stocktake finished").assertIsDisplayed()
    }

    /** The list pages: "Deleted" after leaving a detail page used to vanish at once. */
    @Test
    fun aListPageShowsThatAnObjectWasDeleted() {
        AppMessages.post("Deleted")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { NetBoxResponsiveScaffold {} }
        composeRule.mainClock.advanceTimeBy(2_000)
        composeRule.onNodeWithText("Deleted").assertIsDisplayed()
    }
}
