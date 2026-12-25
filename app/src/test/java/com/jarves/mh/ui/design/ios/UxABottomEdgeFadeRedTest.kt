package com.jarves.mh.ui.design.ios

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onRoot

/**
 * UXA DS-E #2 (DESIGN_AUDIT #2, Guest capture 3: « Stockage » readable under the tab bar): the scaffold has a top scroll-edge
 * fade but none at the bottom, so the page reads through the floating bar. Renders the real [LargeTitleScaffold] with a
 * bar and looks for the bottom edge fade (tag literal, so this compiles on the old code). RED on 3f049946.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class UxABottomEdgeFadeRedTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private fun render(withBar: Boolean) {
        val bar: (@Composable () -> Unit)? = if (withBar) { { Box(Modifier.fillMaxWidth().height(62.dp)) } } else null
        compose.setContent { frame(bar) }
    }

    @Composable
    private fun frame(bar: (@Composable () -> Unit)?) {
        ScreenshotFrame(false) {
            LargeTitleScaffold(
                "Projets",
                bottomBar = bar,
            ) { items(40) { i -> Text("Ligne $i", Modifier.fillMaxWidth().height(48.dp)) } }
        }
    }

    @Test
    fun barGetsABottomEdgeFadeDownToTheScreenEdge() {
        render(withBar = true)
        val fades = compose.onAllNodesWithTag("ds-bottom-edge-fade").fetchSemanticsNodes()
        assertTrue("one bottom edge fade expected, found ${fades.size}", fades.size == 1)
        val root = compose.onRoot().fetchSemanticsNode().size
        val b = fades[0].boundsInRoot
        assertTrue("fade must reach the screen bottom (${b.bottom} of ${root.height})", b.bottom >= root.height - 1)
        assertTrue("fade must span the bar plus 56 dp (${b.height} px)", b.height >= (62 + 56) * 2)
    }

    @Test
    fun noBarNoFade() {
        render(withBar = false)
        assertTrue(compose.onAllNodesWithTag("ds-bottom-edge-fade").fetchSemanticsNodes().isEmpty())
    }
}
