package com.jarves.mh.ui.myagents

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentCards
import com.jarves.mh.outlaw.agents.AgentLookChange
import com.jarves.mh.outlaw.agents.AgentTalk
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.agents.duplicateOf
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** OUTLAW 0.2.0 lot Y: the agent's menu, its proposed new look (after Oui only), « Les agents peuvent s’écrire entre eux ». */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Team020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private val jules = PersonalAgent("j1", "Jules", "Trie mes mails", mascot = "JULES", createdAt = 1, pinned = true, never = listOf("Payer"))

    @Test fun duplicateKeepsTheLookAndRoleButNotTheWork() {
        val copy = duplicateOf(jules.copy(tasks = listOf(com.jarves.mh.outlaw.agents.AgentTask("p", "c", "t", 1))), PersonalAgent("n2", "Jules (copie)", "", createdAt = 9))
        assertEquals("n2", copy.id); assertEquals("Jules (copie)", copy.name)
        assertEquals("Trie mes mails", copy.role); assertEquals("JULES", copy.mascot); assertEquals(listOf("Payer"), copy.never)
        assertTrue(copy.tasks.isEmpty()); assertFalse(copy.pinned)
    }

    @Test fun theMenuHasItsFiveEntriesAndDeleteAsksFirst() {
        var deleted = ""; var dup = ""; var renamed = ""; var sections = ""
        compose.setContent {
            ScreenshotFrame(false) {
                AgentRowMenu(true, jules, canPin = true, onDismiss = {}, more = AgentMenuActions(onDuplicate = { dup = it }, onSections = { sections = it }, onRename = { renamed = it }, onDelete = { deleted = it })) {}
            }
        }
        listOf("Désépingler", "Dupliquer", "Sections", "Renommer", "Supprimer").forEach { compose.onNodeWithText(it).assertExists() }
        compose.onNodeWithText("Supprimer").performClick()
        assertEquals("", deleted)
        compose.onNodeWithText("Supprimer Jules\u202f?").assertExists()
    }

    @Test fun aLookChangeParsesOnlyKnownMascotsAndColours() {
        assertNull(AgentLookChange.parse(org.json.JSONObject("""{"mascot":"DRAGON"}""")))
        val ch = AgentCards.parse("outlaw-look", """{"name":"Jade","mascot":"astra","hue":"violet","why":"Plus doux"}""") as AgentLookChange
        assertEquals("ASTRA", ch.mascot); assertEquals("VIOLET", ch.hue)
        val after = ch.applyTo(jules.copy(face = "x"))
        assertEquals("Jade", after.name); assertEquals("ASTRA", after.mascot); assertNull(after.face)
        assertTrue(AgentCards.briefHints(emptyList()).contains("outlaw-look"))
    }

    @Test fun theNewLookIsAppliedOnlyAfterOui() {
        val applied = mutableListOf<String>()
        val ch = AgentLookChange("Jade", "ASTRA", "VIOLET", "Plus doux")
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(LocalChatAgent provides jules, LocalAgentLookApply provides { id: String, _: AgentLookChange -> applied += id }) { AgentLookCard(ch) }
            }
        }
        compose.onNodeWithText("Jules voudrait changer d’allure").assertExists()
        assertTrue(applied.isEmpty())
        compose.onNodeWithTag(AGENT_LOOK_YES_TAG).performClick()
        assertEquals(listOf("j1"), applied)
        compose.onNodeWithText("Changé").assertExists()
    }

    @Test fun agentsTalkByDefaultAndOffRelaysNothing() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertTrue(AgentTalk.enabled(ctx))
        AgentTalk.set(ctx, false)
        assertFalse(AgentTalk.enabled(ctx))
        val bridge = File(main, "java/com/jarves/mh/ui/myagents/AgentCardsBridge.kt").readText()
        val head = bridge.substringAfter("fun dispatchDelegation(").substringBefore("for (name in d.to)")
        // 0.2.5 ROOT STEER 2: the toggle is read through relayAllowed (agent → agent only; a system nudge always goes).
        assertTrue(head.contains("AgentTalk.relayAllowed(") && head.contains("return 0"))
        compose.setContent { ScreenshotFrame(false) { AgentDelegationCard(com.jarves.mh.outlaw.agents.AgentDelegation(listOf("Todd"), "Fais le point")) } }
        compose.onNodeWithTag(AGENT_TEAM_OFF_TAG).assertExists()
        AgentTalk.set(ctx, true)
    }
}
