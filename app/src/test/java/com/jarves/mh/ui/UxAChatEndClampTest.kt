package com.jarves.mh.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * DRFIX10 (RV-DRFIX8 SHOULD 4): the clamp in `scrollToChatEnd` tested directly. A laid-out list whose last item is far
 * taller than the view is asked to scroll to an index PAST its end (total + 2). With the clamp it lands on the very end of
 * the last item (nothing left to scroll forward). Without it the lazy list drops the offset and shows the TOP of the last
 * item — this test then fails. Also: a request on the last real index lands on the same end.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h640dp-xhdpi")
class UxAChatEndClampTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var state: LazyListState
    private lateinit var scope: CoroutineScope
    private val count = 4

    private fun showList() {
        compose.setContent {
            state = rememberLazyListState()
            scope = rememberCoroutineScope()
            Box(Modifier.height(400.dp)) {
                LazyColumn(state = state) {
                    items(count) { i ->
                        Box(Modifier.fillMaxWidth().height(if (i == count - 1) 1600.dp else 100.dp)) { Text("item $i") }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun scrollAndAssertEnd(target: Int) {
        compose.runOnIdle { scope.launch { state.scrollToChatEnd(target) } }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals("the last item is the one on screen", count - 1, state.firstVisibleItemIndex)
            assertFalse("the END of the last item is on screen (offset ${state.firstVisibleItemScrollOffset})", state.canScrollForward)
        }
    }

    @Test fun anIndexPastTheEndStillLandsOnTheVeryEnd() {
        showList()
        scrollAndAssertEnd(count + 2)
    }

    @Test fun theLastRealIndexLandsOnTheVeryEnd() {
        showList()
        scrollAndAssertEnd(count - 1)
    }
}
