package com.jarves.mh.ui.engines

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.keepTogether
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** DRFIX6 (DR-UXA MUST 8): the real list row at 150 %, narrow: « Claude Code » on one line, its status under it. */
@RunWith(AndroidJUnit4::class)
class UxAEngineNameWholeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun row(scale: Float, width: Int = 300) {
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                PocketTheme {
                    Box(Modifier.width(width.dp)) {
                        InsetGroupedRow(
                            title = keepTogether("Claude Code"),
                            value = "Connecté",
                            leading = { Box(Modifier.width(29.dp)) },
                            trailing = { Text("Mise à jour") },
                            chevron = true,
                            stackTrailingAtLargeText = true,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun titleLayout(): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(keepTogether("Claude Code")).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.single()
    }

    @Test fun atLargeTextTheNameIsWholeAndTheStatusGoesUnder() {
        row(1.5f)
        assertEquals("« Claude Code » on one line", 1, titleLayout().lineCount)
        assertFalse(titleLayout().isLineEllipsized(0))
        val title = compose.onNodeWithText(keepTogether("Claude Code")).getUnclippedBoundsInRoot()
        val status = compose.onNodeWithText("Mise à jour").getUnclippedBoundsInRoot()
        assertTrue("status under the title", status.top >= title.bottom)
    }

    @Test fun atNormalTextTheStatusStaysTrailing() {
        row(1f)
        val title = compose.onNodeWithText(keepTogether("Claude Code")).getUnclippedBoundsInRoot()
        val status = compose.onNodeWithText("Mise à jour").getUnclippedBoundsInRoot()
        assertTrue("status on the title's row, after it", status.left >= title.right && status.top < title.bottom)
    }

    @Test fun aNameNeverBreaksBetweenItsWords() {
        assertEquals("Claude\u00A0Code", keepTogether("Claude Code"))
        assertEquals("Outlaw", keepTogether("Outlaw"))
    }
}
