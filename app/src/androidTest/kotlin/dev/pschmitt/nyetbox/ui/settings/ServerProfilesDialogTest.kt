package dev.pschmitt.nyetbox.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.pschmitt.nyetbox.data.repository.ServerProfile
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test

class ServerProfilesDialogTest {
    @get:Rule val composeRule = createComposeRule()

    /** NBC-517: the count is for the server being removed, and comes before the button works. */
    @Test
    fun removingAServerWarnsAboutItsUnsentChanges() {
        val counted = CompletableDeferred<Int>()
        composeRule.setContent {
            ServerProfilesDialog(
                profiles =
                    listOf("lab", "home").map {
                        ServerProfile(it, it, "https://$it.invalid", "token", "nyetbox-$it.db")
                    },
                activeServerId = "home",
                onSwitch = {},
                onAdd = { _, _, _ -> },
                onUpdate = { _, _, _, _ -> },
                onRemove = {},
                onDismiss = {},
                unsentChangeCount = { if (it == "lab") counted.await() else 0 },
            )
        }
        composeRule.onNodeWithContentDescription("Remove lab").performClick()
        composeRule.onNodeWithText("Remove and delete cache").assertIsNotEnabled()

        counted.complete(2)
        composeRule.waitForIdle()

        composeRule
            .onNodeWithText("2 changes have not been sent to NetBox yet and will be lost.")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Remove and delete cache").assertIsEnabled()
    }
}
