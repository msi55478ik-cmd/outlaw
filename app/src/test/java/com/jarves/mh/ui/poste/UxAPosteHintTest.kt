package com.jarves.mh.ui.poste

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** DRFIX6 (DR-DRFIX N3): the real Poste composer, in French, 360 dp wide, text at 150 %: the hint is whole. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "fr-rFR-w360dp")
class UxAPosteHintTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun hintIsWhole(project: String?) {
        val hint = compose.activity.getString(posteHintRes(project))
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, 1.5f)) {
                PocketTheme { Box(Modifier.width(360.dp)) { PosteComposer(projectName = project, onSend = { false }) } }
            }
        }
        compose.waitForIdle()
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(hint, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        assertEquals(1, layout.lineCount)
        assertFalse("« $hint » is cut", layout.isLineEllipsized(0))
        // Every character is on the visible line (an ellipsis or a cut would end it early). The placeholder's own box is
        // measured by the text field, so its overflow flags are not the hint's: the golden renders show it whole.
        assertEquals("« $hint » is whole", hint.length, layout.getLineEnd(0, visibleEnd = true))
    }

    @Test fun withAProject() = hintIsWhole("boutique-en-ligne")
    @Test fun withNoProject() = hintIsWhole(null)
    // DR_UXB1 NIT3 (UXB8): one placeholder, with or without a project — still no name in it.
    // Guest 2026-10-24: the home uses the chat's own composer, so its hint is the chat's « Demande à Outlaw ».
    @Test fun theHintNamesNoProject() = assertEquals(R.string.d7_composer_hint, posteHintRes("boutique-en-ligne"))
}
