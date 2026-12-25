package com.jarves.mh.ui

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** OUTLAW 0.2.0 F6: a named agent's chat opens with the agent speaking first — two plain bubbles, nothing to tap. */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class AgentSpeaksFirst020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Test fun twoBubblesNameThenRoleAndNothingClickable() {
        val jules = PersonalAgent(id = "a1", name = "Jules", role = "r", mascot = AgentMascot.JULES.name)
        compose.setContent { ScreenshotFrame(false) { AgentHello(jules) } }
        compose.onNodeWithText("Salut, c’est Jules.").assertExists()
        compose.onNodeWithText("Je relis ce que tu fais et je te signale ce qui cloche.").assertExists()
        val clickable = compose.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(AGENT_HELLO_TAG))).fetchSemanticsNodes()
        assertEquals("no chip, no tap target", 0, clickable.size)
    }

    @Test fun everyRoleHasItsLineAndAPersonsOwnAgentTheGenericOne() {
        val roles = AgentMascot.entries.map { helloLineRes(PersonalAgent(id = it.name, name = it.displayName, role = "r", mascot = it.name)) }
        assertEquals("one line per default agent", AgentMascot.entries.size, roles.toSet().size)
        assertEquals(R.string.v020_hello_other, helloLineRes(PersonalAgent(id = "x", name = "Todd", role = "r")))
    }

    @Test fun onlyInANamedAgentsChatAtTheTopOfItsHistory() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val src = File(main, "java/com/jarves/mh/ui/ChatScreen.kt").readText()
        assertTrue("not in groups, not above unloaded history", src.contains("if (helloAgent != null && chatGroup == null && state.olderMessages <= 0)"))
        val hello = src.substringAfter("internal fun AgentHello(").substringBefore("\n}\n")
        listOf("clickable", "onClick", "Chip", "SuggestionPill").forEach { assertTrue("AgentHello has no $it", !hello.contains(it)) }
    }
}
