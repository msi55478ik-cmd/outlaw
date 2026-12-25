package com.jarves.mh.ui.settings

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentCards
import com.jarves.mh.outlaw.agents.AgentRule
import com.jarves.mh.outlaw.tool.HumanRules
import com.jarves.mh.outlaw.tool.HumanRules.Action
import com.jarves.mh.outlaw.tool.HumanRules.Computer
import com.jarves.mh.outlaw.tool.HumanRules.ComputerMode
import com.jarves.mh.outlaw.tool.HumanRules.Decision
import com.jarves.mh.outlaw.tool.PermissionRules
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.myagents.AGENT_RULE_YES_TAG
import com.jarves.mh.ui.myagents.AgentRuleCard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** OUTLAW 0.2.0 lot AA: « Règles » in plain words (ask / refuse, never allow), the agent's proposal card, per computer. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Rules020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Before fun setUp() {
        val p = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getSharedPreferences("rules-test", 0)
        p.edit().clear().commit()
        HumanRules.install(p)
    }

    @After fun tearDown() = HumanRules.reset()

    @Test fun thereIsNoAllowDecisionAtAll() {
        assertEquals(listOf("ASK", "REFUSE"), Decision.entries.map { it.name })
        assertEquals(listOf("ASK", "NEVER"), ComputerMode.entries.map { it.name })
        // An « allow » written in the file is never read back.
        val s = HumanRules.decode("{\"rules\":[{\"action\":\"WEB\",\"decision\":\"ALLOW\"}],\"computers\":{\"PHONE\":\"ALLOW\"}}")
        assertTrue(s.rules.isEmpty()); assertTrue(s.computers.isEmpty())
        assertNull(HumanRules.proposal("WEB", "allow"))
        assertNull(AgentCards.parse("outlaw-rule", "{\"action\":\"WEB\",\"decision\":\"always\"}"))
    }

    @Test fun refuseBecomesADenyRuleInEveryProjectAndAskDropsItsAllowEntries() {
        HumanRules.set(Action.WEB, Decision.REFUSE)
        HumanRules.set(Action.RUN_COMMANDS, Decision.ASK)
        val root = File.createTempFile("proj", "").apply { delete(); mkdirs() }
        File(root, ".outlaw").mkdirs()
        File(root, PermissionRules.FILE).writeText("{\"allow\":[\"shell(npm test*)\"],\"deny\":[]}")
        val r = PermissionRules.load(root)
        assertTrue(r.deny.any { it.tool == "web_fetch" && it.source == HumanRules.SOURCE })
        assertTrue(r.deny.any { it.tool == "browser" })
        assertTrue(r.allow.none { it.tool == "shell" })
        // No rule = the project's own rules untouched.
        HumanRules.remove(Action.WEB); HumanRules.remove(Action.RUN_COMMANDS)
        assertEquals(1, PermissionRules.load(root).allow.size)
    }

    @Test fun twentyRulesAtMostAndSavedAcrossRestarts() {
        assertTrue(HumanRules.set(Action.DELETE_FILES, Decision.REFUSE))
        HumanRules.setComputer(Computer.PHONE, ComputerMode.NEVER)
        val again = HumanRules.decode(HumanRules.encode(HumanRules.state.value))
        assertEquals(Decision.REFUSE, again.decisionOf(Action.DELETE_FILES))
        assertEquals(ComputerMode.NEVER, again.modeOf(Computer.PHONE))
        assertEquals(ComputerMode.ASK, again.modeOf(Computer.CLOUD))
        assertTrue(HumanRules.MAX_RULES == 20)
        assertTrue(HumanRules.denyRules().any { it.tool == "shell" && it.pattern == null })
    }

    @Test fun theRulesScreenAddsAndChangesARule() {
        compose.setContent {
            ScreenshotFrame(false) {
                val s by HumanRules.state.collectAsState()
                HumanRulesSections(s, onSet = { a, d -> HumanRules.set(a, d) }, onRemove = { HumanRules.remove(it) }, onComputer = { k, m -> HumanRules.setComputer(k, m) })
            }
        }
        compose.onNodeWithTag(RULES_ADD_TAG).performClick()
        compose.onNodeWithTag("v020-rule-new-WEB").performClick()
        compose.onNodeWithTag("v020-rule-WEB-REFUSE").performClick()
        assertEquals(Decision.REFUSE, HumanRules.state.value.decisionOf(Action.WEB))
        compose.onNodeWithText("Quand il veut aller sur Internet").assertExists()
        compose.onNodeWithText("Autoriser").assertDoesNotExist()
        compose.onNodeWithText("Ce téléphone").performClick()
        compose.onNodeWithTag("v020-computer-PHONE-NEVER").performClick()
        assertEquals(ComputerMode.NEVER, HumanRules.state.value.modeOf(Computer.PHONE))
    }

    @Test fun theAgentsProposalIsAppliedOnlyAfterYes() {
        val rule = AgentCards.parse("outlaw-rule", "{\"action\":\"MAIL_WRITE\",\"decision\":\"refuse\",\"why\":\"Tu m’as dit de ne jamais écrire à ta banque.\"}") as AgentRule
        val said = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(false) {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.jarves.mh.ui.myagents.LocalAgentCardHandler provides com.jarves.mh.ui.myagents.AgentCardHandler(onAnswer = { said += it; true }),
                ) { AgentRuleCard(rule) }
            }
        }
        compose.onNodeWithText("Aucune règle").assertExists()
        assertNull(HumanRules.state.value.decisionOf(Action.MAIL_WRITE))
        compose.onNodeWithTag(AGENT_RULE_YES_TAG).performClick()
        assertEquals(Decision.REFUSE, HumanRules.state.value.decisionOf(Action.MAIL_WRITE))
        assertTrue(said.single().startsWith("Oui, règle ajoutée"))
        assertTrue(AgentCards.briefHints(emptyList()).contains("outlaw-rule"))
        assertFalse(AgentCards.briefHints(emptyList()).contains("\"allow"))
    }

    // Gauntlet R2 (code MUST): a « Refuser » rule blocks the REAL tools — the connectors' and the phone's wire names.
    @Test fun aRefuseRuleBlocksTheRealConnectorTools() {
        val st = com.jarves.mh.outlaw.tool.HumanRules.State(rules = listOf(
            com.jarves.mh.outlaw.tool.HumanRules.Rule(com.jarves.mh.outlaw.tool.HumanRules.Action.MAIL_READ, com.jarves.mh.outlaw.tool.HumanRules.Decision.REFUSE),
            com.jarves.mh.outlaw.tool.HumanRules.Rule(com.jarves.mh.outlaw.tool.HumanRules.Action.CALENDAR, com.jarves.mh.outlaw.tool.HumanRules.Decision.REFUSE),
        ))
        val deny = com.jarves.mh.outlaw.tool.HumanRules.denyRules(st)
        fun blocked(tool: String) = deny.any { it.matches(tool, listOf("{}")) }
        listOf("mcp__connecteurs__mail_list", "mcp__connecteurs__mail_read", "mcp__connecteurs__calendar_events", "mcp__telephone__calendar_read").forEach { assertTrue(it, blocked(it)) }
        assertFalse(blocked("mcp__connecteurs__mail_draft"))
        // Every connector name a rule lists exists among the connector tools.
        val wire = com.jarves.mh.outlaw.tool.HumanRules.Action.entries.flatMap { it.tools }.filter { it.startsWith("mcp__connecteurs__") }
        val src = java.io.File(listOf(java.io.File("src/main/java"), java.io.File("app/src/main/java")).first { it.isDirectory }, "com/jarves/mh/outlaw/connect/ConnectorTools.kt").readText()
        wire.forEach { assertTrue(it, src.contains("ConnTool(env, \"" + it.removePrefix("mcp__connecteurs__") + "\"")) }
    }
}
