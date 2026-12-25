package com.jarves.mh.ui.design

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.engines.BACK_LINK_TAG
import com.jarves.mh.ui.engines.IosBackLink
import com.jarves.mh.ui.theme.PocketTheme
import com.jarves.mh.ui.tools.ToolsTopBar
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * DRFIX8 (DR-DRFIX6 M2): the real pushed-page bar — one shared back link, title centred on the bar, not glued to « Retour ».
 * DRFIX9: on the app's 360 dp phone width (Robolectric's default window is 320 dp, which capped the 360 dp box and put the
 * bar's true centre at 160 — the bar was centred, the test measured the wrong window).
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h806dp-xhdpi")
class UxAOneBackControlTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun theToolPageTitleIsCentredAndTheBackLinkNamesTheParent() {
        var back = 0
        compose.setContent {
            PocketTheme {
                androidx.compose.foundation.layout.Box(Modifier.width(360.dp)) {
                    ToolsTopBar("Serveurs MCP", onBack = { back++ }, backLabel = "Réglages")
                }
            }
        }
        compose.waitForIdle()
        val title = compose.onNodeWithTag(CENTERED_TITLE_TAG).getUnclippedBoundsInRoot()
        val link = compose.onNodeWithTag(BACK_LINK_TAG).getUnclippedBoundsInRoot()
        val centre = (title.left + title.right).value / 2f
        assertTrue("title centre $centre", abs(centre - 180f) <= 1f)
        assertTrue("title starts after the back link", title.left >= link.right)
        compose.onNodeWithText("Réglages").performClick()
        compose.runOnIdle { assertEquals(1, back) }
    }

    @Test fun theDescriptionKeepsTheOldTalkBackWords() {
        var back = 0
        compose.setContent { PocketTheme { IosBackLink("Fichiers", description = "Fermer le fichier") { back++ } } }
        compose.waitForIdle()
        compose.onNodeWithTag(BACK_LINK_TAG).assertExists()
        // bd7bf024: the spoken name is « visible label, old description » — the old TalkBack words stay, after the visible word.
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Fichiers, Fermer le fichier")).assertExists()
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Fermer le fichier", substring = true)).performClick()
        compose.runOnIdle { assertEquals(1, back) }
    }
}
