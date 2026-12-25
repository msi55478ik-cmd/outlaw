package com.jarves.mh.ui.f5

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentGlyph
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.PersonalAgentStore
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.myagents.AGENTS_ARCHIVED_ROW_TAG
import com.jarves.mh.ui.myagents.AGENTS_RESTORE_TAG_PREFIX
import com.jarves.mh.ui.myagents.MyAgentsActions
import com.jarves.mh.ui.myagents.MyAgentsScreen
import com.jarves.mh.ui.myagents.MyAgentsUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * AUDIT A P1 #27: « Supprimer l’agent » said its memory and chats stay in Agents › Archivés, but Archivés listed only chats
 * (an agent with none vanished), never the agent, and nothing brought it back. Red on beta 3: no restore existed.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class F5AgentArchiveTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    @Test fun anArchivedAgentComesBackWithItsMemory() {
        val root = tmp.newFolder()
        val store = PersonalAgentStore(root)
        val a = store.create("Rex", "Relit les PR.", AgentGlyph.BOT, AgentHue.INDIGO, null)
        store.appendMemory(a.id, "Préfère les PR courtes.", "2026-10-27")
        store.archive(a.id)
        assertTrue(store.all().none { it.id == a.id })
        store.restore(a.id)
        assertEquals(listOf(a.id), store.all().map { it.id })
        assertTrue(store.memory(a.id).contains("Préfère les PR courtes."))
    }

    @Test fun archivesListTheAgentEvenWithNoChatAndRestoreIsOneTap() {
        val store = PersonalAgentStore(tmp.newFolder())
        val a = store.create("Lina", "Traduit l’app.", AgentGlyph.BOT, AgentHue.TEAL, null)
        store.archive(a.id)
        var restored: String? = null
        compose.setContent {
            ScreenshotFrame(false) {
                MyAgentsScreen(MyAgentsUi(archivedAgents = store.archived()), MyAgentsActions(onRestoreAgent = { restored = it }))
            }
        }
        compose.onNodeWithTag(AGENTS_ARCHIVED_ROW_TAG, useUnmergedTree = true).performClick()
        compose.onNodeWithText("Lina").assertExists()
        compose.onNodeWithTag(AGENTS_RESTORE_TAG_PREFIX + a.id, useUnmergedTree = true).performClick()
        assertEquals(a.id, restored)
    }
}
