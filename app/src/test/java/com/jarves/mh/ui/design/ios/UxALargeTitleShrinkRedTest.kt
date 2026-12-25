package com.jarves.mh.ui.design.ios

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * UxA DS-E #31, red-first on 3f049946 with the old API only: in the real [LargeTitleScaffold] at 360 dp a long title
 * (« Outils de développement ») shrinks before it wraps — one line, or at least down to 28 sp (on 3f049946 it wrapped
 * at 34 sp). A short title keeps the full large-title size.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class UxALargeTitleShrinkRedTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private fun titleLayout(title: String): TextLayoutResult {
        compose.setContent {
            ScreenshotFrame(false) {
                LargeTitleScaffold(title, listState = LazyListState()) {
                    items(5) { i -> Text("Ligne $i", Modifier.fillMaxWidth().height(48.dp)) }
                }
            }
        }
        compose.waitForIdle()
        val node = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading), useUnmergedTree = true)
            .fetchSemanticsNodes().first()
        val out = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(out)
        return out.first()
    }

    @Test fun longTitleShrinksBeforeWrapping() {
        val r = titleLayout("Outils de développement")
        val sp = r.layoutInput.style.fontSize.value
        assertTrue("lines ${r.lineCount} at $sp sp: one line, or shrunk to 28 sp first", r.lineCount == 1 || sp <= 28f)
    }

    @Test fun shortTitleKeepsFullSize() {
        val r = titleLayout("Réglages")
        assertEquals(1, r.lineCount)
        assertEquals(IosType.largeTitle.fontSize.value, r.layoutInput.style.fontSize.value, 0.01f)
    }
}
