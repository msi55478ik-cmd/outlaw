package com.jarves.mh.ui.myagents

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentOutfit
import com.jarves.mh.outlaw.agents.OutfitAccessory
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.agents.AgentColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.0 M1 « Personnaliser »: ten AA colours, 48 dp swatches, one « Enregistrer » that saves colour, accessory and name. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Customise020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Test fun tenColoursEachReadableWithItsTextColour() {
        assertEquals(10, AgentHue.entries.size)
        AgentHue.entries.forEach { h ->
            val fill = AgentColors.hue(h)
            assertTrue("$h", AgentColors.contrast(fill, AgentColors.onColor(fill)) >= 4.5f)
        }
        // The random picks (new agents, faces) keep their eight classic colours: nothing already seeded changes.
        assertEquals(8, AgentHue.CLASSIC.size)
    }

    @Test fun saveKeepsColourAccessoryAndName() {
        var saved: PersonalAgent? = null
        val agent = PersonalAgent(id = "a1", name = "Todd", role = "Tri", mascot = "ASTRA", outfit = AgentOutfit(accessory = OutfitAccessory.BOWTIE).encode())
        compose.setContent { ScreenshotFrame(false) { AgentSettingsScreen(agent, AgentSettingsActions(onSave = { saved = it })) } }
        compose.onNode(androidx.compose.ui.test.SemanticsMatcher("opens the editor") { n ->
            n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsActions.OnClick) { null }?.label == "Changer l’avatar"
        }).performClick()
        compose.onNodeWithTag(CUSTOMISE_PREVIEW_TAG).assertHeightIsAtLeast(200.dp)
        val violet = compose.onAllNodesWithContentDescription("Violet")
        violet[0].assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        violet[0].performClick()
        compose.onNodeWithTag(CUSTOMISE_NAME_TAG).performTextReplacement("Toddy")
        compose.onNodeWithTag(com.jarves.mh.ui.myagents.AVATAR_EDITOR_DONE_TAG).performClick()
        compose.waitForIdle()
        val s = saved!!
        assertEquals("Toddy", s.name)
        assertTrue(s.tint == "VIOLET" || s.hue == "VIOLET" || s.face?.contains("VIOLET") == true)
        assertEquals(OutfitAccessory.BOWTIE, AgentOutfit.decode(s.outfit).accessory)
    }
}
