package com.jarves.mh.ui.design.ios

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * beta-4 F1 (r3a: the Agents page's two compose tests ran out of heap): a page only a little taller than the screen —
 * shorter than its large title — could never rest scrolled. Its last rows came back under the screen's edge after every
 * swipe (the snap returned the list to the top), and a scroll-to-node fought the snap forever. Swiped to its end, such a
 * list stays at its end and its last row is on screen. RED on e2de3109 (the list snaps back to (0, 0)).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class UxALargeTitleShortListRedTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    /** A list whose content is [overflowDp] taller than its viewport (less than the large title's height). */
    private fun shortList(overflowDp: Int): LazyListState {
        val state = LazyListState()
        var fillerPx by mutableIntStateOf(0)
        compose.setContent {
            ScreenshotFrame(false) {
                LargeTitleScaffold("Agents", listState = state, grouped = true) {
                    items(6) { i -> Text("Ligne $i", Modifier.fillMaxWidth().height(48.dp)) }
                    item { androidx.compose.foundation.layout.Spacer(Modifier.fillMaxWidth().height(with(compose.density) { fillerPx.toDp() })) }
                    item { Text("Dernière ligne", Modifier.fillMaxWidth().height(48.dp).testTag(LAST)) }
                }
            }
        }
        compose.waitForIdle()
        // Size the filler from the real layout: content = viewport + overflow.
        val info = state.layoutInfo
        val content = info.beforeContentPadding + info.visibleItemsInfo.sumOf { it.size } + info.afterContentPadding
        val overflowPx = with(compose.density) { overflowDp.dp.roundToPx() }
        fillerPx = info.viewportSize.height - content + overflowPx
        assertTrue("the filler must be positive (content $content, viewport ${info.viewportSize.height})", fillerPx > 0)
        compose.waitForIdle()
        return state
    }

    private fun swipeToEnd(overflowDp: Int): LazyListState {
        val state = shortList(overflowDp)
        compose.onNode(hasScrollAction()).performTouchInput { swipeUp() }
        compose.waitForIdle()
        return state
    }

    private fun assertRestsAtTheEnd(overflowDp: Int) {
        val state = swipeToEnd(overflowDp)
        assertFalse("swiped to its end, the list stays there (was ${state.firstVisibleItemIndex}, ${state.firstVisibleItemScrollOffset})", state.canScrollForward)
        assertTrue("the list is still scrolled (${state.firstVisibleItemScrollOffset})", state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 0)
        compose.onNodeWithTag(LAST).assertIsDisplayed()
    }

    /** Less than half the title: the old rule snapped it to the expanded edge. */
    @Test fun aSlightlyTallListKeepsItsLastRowReachable() = assertRestsAtTheEnd(16)

    /** More than half the title: the old rule aimed at the collapsed edge, stopped short and went back to the top. */
    @Test fun aListShorterThanTheTitleKeepsItsLastRowReachable() = assertRestsAtTheEnd(40)

    /**
     * r3i: a scroll sent through the list's semantics (TalkBack moving to a row, a scroll-to-node) rests where it was sent.
     * RED on ff313b2f: the snap took the 20 dp back to (0, 0), so the row it brought into view went back under the edge.
     */
    @Test fun aScrollSentThroughSemanticsRestsWhereItWasSent() {
        val state = shortList(60)
        val px = with(compose.density) { 20.dp.roundToPx() }
        compose.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, px.toFloat()) }
        compose.waitForIdle()
        assertEquals(0 to px, state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset)
    }

    /** The two Agents-page tests' step: scroll-to-node on the last row of a slightly tall list ends, with the row on screen. */
    @Test fun scrollToNodeReachesTheLastRow() {
        shortList(16)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(LAST))
        compose.onNodeWithTag(LAST).assertIsDisplayed()
    }

    private companion object { const val LAST = "short-list-last" }
}
