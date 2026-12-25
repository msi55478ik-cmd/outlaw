package com.jarves.mh.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * DRFIX6 (DR-DRFIX N1): the real [rememberChatEndListState] on a real LazyColumn whose last message is taller than the
 * view (the review card with its « Corriger » row), plus the way it used to be opened, which showed the card's top.
 */
@RunWith(AndroidJUnit4::class)
class UxAChatEndIndexTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun open(state: @androidx.compose.runtime.Composable () -> LazyListState): LazyListState {
        lateinit var s: LazyListState
        compose.setContent {
            s = state()
            Box(Modifier.height(300.dp)) {
                LazyColumn(state = s) {
                    items(4) { Box(Modifier.fillMaxWidth().height(120.dp)) }
                    item { Box(Modifier.fillMaxWidth().height(500.dp)) }
                }
            }
        }
        compose.waitForIdle()
        return s
    }

    @Test fun aTallLastMessageOpensWithItsEndOnScreen() {
        val s = open { rememberChatEndListState(messageCount = 5) }
        compose.runOnIdle {
            assertEquals(4, s.firstVisibleItemIndex)
            assertFalse("the action row at the end of the last card is on screen", s.canScrollForward)
            assertTrue(s.firstVisibleItemScrollOffset > 0)
        }
    }

    @Test fun anIndexPastTheEndShowedTheTopOfTheLastCard() {
        val s = open { rememberLazyListState(initialFirstVisibleItemIndex = 5 + 2, initialFirstVisibleItemScrollOffset = CHAT_END_OFFSET) }
        compose.runOnIdle { assertTrue("the old harness left the end of the card below the view", s.canScrollForward) }
    }

    @Test fun theIndexIsNeverPastTheLastMessage() {
        assertEquals(0, chatEndIndex(0))
        assertEquals(0, chatEndIndex(1))
        assertEquals(7, chatEndIndex(8))
    }
}
