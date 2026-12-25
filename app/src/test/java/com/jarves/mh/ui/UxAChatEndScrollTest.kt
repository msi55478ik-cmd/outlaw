package com.jarves.mh.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** DRFIX2 (DR-UXA MUST 3): the real scroll helper the chat uses, on a real LazyColumn with a last card taller than the view. */
@RunWith(AndroidJUnit4::class)
class UxAChatEndScrollTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun aTallLastCardEndsFullyVisible() {
        lateinit var state: LazyListState
        lateinit var scope: CoroutineScope
        compose.setContent {
            state = rememberLazyListState()
            scope = rememberCoroutineScope()
            Box(Modifier.height(300.dp)) {
                LazyColumn(state = state) {
                    items(4) { Box(Modifier.fillMaxWidth().height(120.dp)) }
                    item { Box(Modifier.fillMaxWidth().height(500.dp)) }
                }
            }
        }
        compose.runOnIdle { scope.launch { state.scrollToChatEnd(4) } }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(4, state.firstVisibleItemIndex)
            assertFalse("the end of the last card is on screen", state.canScrollForward)
            assertTrue("and the list did scroll past its top", state.firstVisibleItemScrollOffset > 0)
        }
    }

    @Test fun anOffsetPastAnyItem() = assertTrue(CHAT_END_OFFSET > 1_000_000)
}
