package com.jarves.mh.ui.design.ios

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * UXA DS-E #1 (DESIGN_AUDIT #1, Guest capture 2): « Réglages » could rest with a 22–53 dp empty band under the collapsed
 * title, because a list at rest (or restored by rememberSaveable) part-way through the large-title item stayed there.
 * Renders the real [LargeTitleScaffold] with a list restored 40 dp into the title and checks it settles on an edge.
 * RED on 3f049946 (no snap: the list stays at 40 dp).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class UxALargeTitleSnapRedTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private fun settle(offsetDp: Int): Pair<Int, Int> {
        val px = offsetDp * 2 // xhdpi
        val state = LazyListState(firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = px)
        compose.setContent {
            ScreenshotFrame(false) {
                LargeTitleScaffold("Réglages", listState = state) {
                    items(40) { i -> Text("Ligne $i", Modifier.fillMaxWidth().height(48.dp)) }
                }
            }
        }
        compose.waitForIdle()
        return state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset
    }

    @Test
    fun restingInsideTheTitleSnapsCollapsed() {
        val (index, offset) = settle(40)
        assertEquals("rest at 40 dp must snap to the collapsed edge (item 1, offset 0), was ($index, $offset)", 1 to 0, index to offset)
    }

    @Test
    fun restingNearTheTopSnapsExpanded() {
        val (index, offset) = settle(8)
        assertEquals("rest at 8 dp must snap back to the expanded title (0, 0), was ($index, $offset)", 0 to 0, index to offset)
    }
}
