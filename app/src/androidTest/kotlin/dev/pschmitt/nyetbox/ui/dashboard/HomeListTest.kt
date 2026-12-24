package dev.pschmitt.nyetbox.ui.dashboard

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeListTest {
    @get:Rule val composeRule = createComposeRule()

    private var notice by mutableStateOf(false)
    private var homeOpen by mutableStateOf(true)
    private lateinit var listState: LazyListState

    /** Sections that are taller than any screen, so that the list can really scroll. */
    private fun showHome(firstVisibleItem: Int = 0) {
        composeRule.setContent {
            val pages = rememberSaveableStateHolder()
            if (homeOpen) {
                pages.SaveableStateProvider("home") {
                    listState = rememberLazyListState(firstVisibleItem)
                    HomeList(state = listState, notices = { if (notice) Text(NOTICE) }) {
                        items(List(20) { "section-$it" }, key = { it }) {
                            Text(it, Modifier.fillMaxWidth().height(400.dp))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun noticeShowsUpAtTheTopOfTheOpenPage() {
        showHome()

        notice = true

        composeRule.onNodeWithText(NOTICE).assertIsDisplayed()
    }

    @Test
    fun noticeIsStillThereWhenThePageIsOpenedAgain() {
        showHome()

        notice = true
        composeRule.waitForIdle()
        homeOpen = false
        composeRule.waitForIdle()
        homeOpen = true

        composeRule.onNodeWithText(NOTICE).assertIsDisplayed()
    }

    @Test
    fun noticeDoesNotMoveThePageWhileReadingFurtherDown() {
        showHome(firstVisibleItem = 5)

        notice = true
        composeRule.waitForIdle()

        composeRule.onNodeWithText("section-4").assertIsDisplayed()
        assertEquals(5, listState.firstVisibleItemIndex)
    }

    private companion object {
        const val NOTICE = "Showing cached data"
    }
}
