package com.jarves.mh.ui.design.ios

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.onRoot

/**
 * UXA DS-E #3 (DESIGN_AUDIT #3, Guest capture 3): once « Réglages » collapses, list text showed between the status bar and
 * the collapsed title because that zone only had translucent glass. Renders the real [LargeTitleScaffold] collapsed and
 * expanded and looks for the solid status-bar fill (tag literal, so this compiles on the old code). RED on 3f049946.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class UxAStatusBarFillRedTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private fun render(firstIndex: Int) {
        val state = LazyListState(firstVisibleItemIndex = firstIndex)
        compose.setContent {
            ScreenshotFrame(false) {
                LargeTitleScaffold("Réglages", listState = state) {
                    items(40) { i -> Text("Ligne $i", Modifier.fillMaxWidth().height(48.dp)) }
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun collapsedBarFillsTheStatusBarZone() {
        render(firstIndex = 5)
        val fills = compose.onAllNodesWithTag("ds-statusbar-fill", useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue("one status-bar fill expected when collapsed, found ${fills.size}", fills.size == 1)
        // Layout size, not boundsInRoot: Robolectric has no status bar (inset 0), and the bounds of a 0-high node are
        // reported as an empty rect; the fill's measured width and its position are what the phone draws.
        val width = compose.onRoot().fetchSemanticsNode().size.width
        assertTrue("fill must span the screen width (${'$'}{fills[0].size.width} of ${'$'}width)", fills[0].size.width >= width - 1)
        assertTrue("fill must start at the very top", fills[0].positionInRoot.y <= 0.5f)
    }

    @Test
    fun expandedTitleHasNoFill() {
        render(firstIndex = 0)
        assertTrue(compose.onAllNodesWithTag("ds-statusbar-fill", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }
}
