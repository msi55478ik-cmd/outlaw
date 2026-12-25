package com.jarves.mh.ui.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.A11yAudit
import com.jarves.mh.ui.ScreenshotBase
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * T3 (0.5 W1): the three component defects other lanes hit in T's components.
 *  1. OutlawChip(onClick) - the 48 dp box, not the 36 dp pill, is the clickable node.
 *  2. OutlawButton - at fontScale >= 1.3 a long label wraps past 2 lines instead of being cut.
 *  3. Disabled button labels - see ThemeContrastTest.disabledButtonLabelsReach3to1.
 */
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-notnight-xhdpi")
class OutlawComponentFixesTest : ScreenshotBase() {

    private fun clickableSizesDp(): List<Pair<Float, Float>> {
        val d = compose.density.density
        return compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
            .map { it.size.width / d to it.size.height / d }
    }

    @Test fun clickableChipIsA48dpTarget() {
        compose.setContent {
            ScreenshotFrame(dark = false) {
                Box(Modifier.padding(16.dp)) { OutlawChip("Oui", onClick = {}) }
            }
        }
        compose.waitForIdle()
        val sizes = clickableSizesDp()
        assertEquals("one clickable node: $sizes", 1, sizes.size)
        val (w, h) = sizes.single()
        assertTrue("chip click node ${w}x$h dp < 48", w >= A11yAudit.MIN_TARGET_DP - 0.5f && h >= A11yAudit.MIN_TARGET_DP - 0.5f)
        assertEquals(emptyList<String>(), A11yAudit.violations(compose, requireHeading = false))
    }

    @Test fun chipWithoutClickIsNotAClickTarget() {
        compose.setContent { ScreenshotFrame(dark = false) { OutlawChip("Hors ligne", enabled = false) } }
        compose.waitForIdle()
        assertEquals(emptyList<Pair<Float, Float>>(), clickableSizesDp())
    }

    @Test fun longButtonLabelWrapsAt150() {
        val label = "Toujours autoriser cette commande dans ce projet sans redemander"
        compose.setContent {
            ScreenshotFrame(dark = false) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, 1.5f)) {
                    Box(Modifier.padding(16.dp)) { OutlawButton(label, {}, Modifier.width(220.dp)) }
                }
            }
        }
        compose.waitForIdle()
        val node = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes().single()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        assertTrue("expected > 2 lines at 1.5x, got ${layout.lineCount}", layout.lineCount > 2)
        assertTrue("label is cut at 1.5x", !layout.hasVisualOverflow && !layout.isLineEllipsized(layout.lineCount - 1))
        val (_, h) = clickableSizesDp().single()
        assertTrue("button height $h dp < 48", h >= 48f - 0.5f)
        assertEquals(emptyList<String>(), A11yAudit.violations(compose, requireHeading = false))
    }

    @Test fun shortButtonKeeps48dpAt100() {
        compose.setContent { ScreenshotFrame(dark = false) { OutlawButton("Valider", {}) } }
        compose.waitForIdle()
        val (_, h) = clickableSizesDp().single()
        assertTrue("button height $h dp < 48", h >= 48f - 0.5f)
    }
}
