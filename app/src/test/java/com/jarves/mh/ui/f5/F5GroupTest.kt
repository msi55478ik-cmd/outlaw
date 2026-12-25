package com.jarves.mh.ui.f5

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentGlyph
import com.jarves.mh.outlaw.agents.AgentGroup
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.PersonalAgentStore
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.myagents.AGENT_TASK_FIELD_TAG
import com.jarves.mh.ui.myagents.AgentGroupActions
import com.jarves.mh.ui.myagents.AgentGroupScreen
import com.jarves.mh.ui.myagents.GROUP_DELETE_TAG
import com.jarves.mh.ui.myagents.GROUP_PARTIAL_TAG
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * AUDIT A P1 #21 / #36. Red on beta 3: a group message that reached only some agents was cleared and the group closed
 * as if all got it; « Supprimer le groupe » deleted at once, with no confirmation.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class F5GroupTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun agents() = PersonalAgentStore(tmp.newFolder()).let { s ->
        listOf("Jules", "Astra", "Opal").map { s.create(it, "Aide.", AgentGlyph.BOT, AgentHue.INDIGO) }
    }

    @Test fun aPartialSendKeepsTheMessageAndGoesToTheOthersNext() {
        val all = agents()
        val group = AgentGroup("g1", "Équipe", all.map { it.id })
        val calls = mutableListOf<List<String>>()
        val answers = ArrayDeque(listOf(1, 2))
        compose.setContent {
            ScreenshotFrame(false) {
                AgentGroupScreen(group, all, AgentGroupActions(onSendTo = { ids, _ -> calls += ids; answers.removeFirst() }))
            }
        }
        compose.onNodeWithTag(AGENT_TASK_FIELD_TAG).performTextInput("Faites le point")
        compose.onNodeWithContentDescription(ctx.getString(R.string.v2_agent_send)).performClick()
        compose.onNodeWithTag(GROUP_PARTIAL_TAG).assertExists()
        compose.onNodeWithText("1 sur\u00a03 envoyés", substring = true).assertExists()
        compose.onNodeWithText("Faites le point").assertExists()
        compose.onNodeWithContentDescription(ctx.getString(R.string.v2_agent_send)).performClick()
        assertEquals(listOf(all.map { it.id }, all.drop(1).map { it.id }), calls)
        compose.onNodeWithTag(GROUP_PARTIAL_TAG).assertDoesNotExist()
        compose.onNodeWithText("Faites le point").assertDoesNotExist()
    }

    @Test fun deletingAGroupAsksFirst() {
        val all = agents()
        var deleted = 0
        compose.setContent {
            ScreenshotFrame(false) {
                AgentGroupScreen(AgentGroup("g1", "Équipe", all.map { it.id }), all, AgentGroupActions(onDelete = { deleted++ }))
            }
        }
        compose.onNodeWithTag(GROUP_DELETE_TAG).performScrollTo().performClick()
        assertEquals(0, deleted)
        compose.onNodeWithText("Supprimer le groupe\u00a0Équipe\u00a0?").assertExists()
        compose.onNodeWithText("Annuler").performClick()
        assertEquals(0, deleted)
        compose.onNodeWithTag(GROUP_DELETE_TAG).performScrollTo().performClick()
        compose.onNode(hasText(ctx.getString(R.string.ab2_g_delete)) and hasAnyAncestor(isDialog())).performClick()
        assertEquals(1, deleted)
    }

    /** AUDIT A P2 #68: « Ajouter ou créer un agent » dropped the group being edited. Red on beta 3: nothing was kept. */
    @Test fun addOrCreateKeepsTheGroupAsItStands() {
        val all = agents()
        var kept: Pair<String, List<String>>? = null
        compose.setContent {
            ScreenshotFrame(false) {
                AgentGroupScreen(AgentGroup("g1", "Équipe", all.take(2).map { it.id }), all, AgentGroupActions(onCreateAgentKeeping = { n, m, _ -> kept = n to m }))
            }
        }
        compose.onNodeWithText(ctx.getString(R.string.ab2_g_add_or_create)).performScrollTo().performClick()
        assertEquals("Équipe" to all.take(2).map { it.id }, kept)
    }

    /** CRITIC_F5 S9: after a rotation the « n sur N envoyés » line is still there (it was plain remember). Red on 3bc1252e. */
    @Test fun thePartialLineSurvivesARotation() {
        val all = agents()
        val group = AgentGroup("g1", "Équipe", all.map { it.id })
        val restore = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        restore.setContent {
            ScreenshotFrame(false) {
                AgentGroupScreen(group, all, AgentGroupActions(onSendTo = { _, _ -> 1 }))
            }
        }
        compose.onNodeWithTag(AGENT_TASK_FIELD_TAG).performTextInput("Faites le point")
        compose.onNodeWithContentDescription(ctx.getString(R.string.v2_agent_send)).performClick()
        compose.onNodeWithTag(GROUP_PARTIAL_TAG).assertExists()
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag(GROUP_PARTIAL_TAG).assertExists()
        compose.onNodeWithText("1 sur\u00a03 envoyés", substring = true).assertExists()
    }
}
