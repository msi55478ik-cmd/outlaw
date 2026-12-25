package com.jarves.mh.ui

import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onFirst
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.brain.VecuCase
import com.jarves.mh.ui.myagents.AGENT_DETAIL_TAG
import com.jarves.mh.ui.myagents.AgentBrainRows
import com.jarves.mh.ui.myagents.AgentBrainSection
import com.jarves.mh.ui.myagents.AgentDetailActions
import com.jarves.mh.ui.myagents.AgentDetailScreen
import com.jarves.mh.ui.myagents.AgentDetailUi
import com.jarves.mh.ui.myagents.BRAIN_PICKER_TAG
import com.jarves.mh.ui.myagents.BRAIN_PICK_ROW_TAG
import com.jarves.mh.ui.myagents.BRAIN_ROW_TAG
import com.jarves.mh.ui.myagents.BrainPickerContent
import com.jarves.mh.ui.myagents.VECU_DELETE_TAG
import com.jarves.mh.ui.myagents.VECU_ROW_TAG
import com.jarves.mh.ui.myagents.LearnedListContent
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** F7 « Cerveau »: the two agent-page rows, the pack picker and the Vécu list. <variant>_f7_[ar_]<screen>; goldens. */
abstract class F7BrainShots(private val variant: String, private val dark: Boolean, private val ar: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_f7_$ar$s"
    private val packs = listOf("analyste-donnees", "android-kotlin", "audit-securite", "chef-produit", "chercheur", "debogueur", "designer-ui", "developpeur-fullstack", "redacteur", "relecteur-code", "retro-ingenierie-autorisee")
    private val vecu = listOf(
        VecuCase("v1", "Le test de connexion accepte un mot de passe vide", "champ non vérifié", "Refus quand le mot de passe est vide", 1L, VecuCase.VERIFY_TESTS, "s1"),
        VecuCase("v2", "error: unresolved reference foo", "", "Modifié : Foo.kt", 2L, VecuCase.VERIFY_TESTS, "s2"),
        VecuCase("v3", "L’appli plante au démarrage", "", "Permission demandée avant la lecture du fichier", 3L, VecuCase.VERIFY_PERSON, "s3"),
    )

    @Test fun brainRows() = shot(n("brain_rows"), dark) {
        Column(Modifier.padding(vertical = 12.dp)) { AgentBrainSection(AgentBrainRows(packs, "debogueur", vecu)) }
    }

    // v25: the « Vécu » sheet became « Ce que j’ai appris » (same golden name): the agent's own verified fixes and the switch.
    @Test fun vecuList() = shot(n("vecu_list"), dark) { LearnedListContent(emptyList(), vecu, learning = true) }

    /** B4.3: the agent's toolbox under its Cerveau — installed (version), missing, running, failed; a cloned and a missing repo. */
    @Test fun toolbox() = shot(n("toolbox"), dark) {
        Column(Modifier.padding(vertical = 12.dp)) {
            AgentBrainSection(
                AgentBrainRows(
                    packs, "debogueur", vecu,
                    tools = listOf(
                        com.jarves.mh.ui.myagents.ToolboxRow("OLI-T01", "gdb", installed = true, version = "15.0.50"),
                        com.jarves.mh.ui.myagents.ToolboxRow("OLI-T02", "strace", installed = false),
                        com.jarves.mh.ui.myagents.ToolboxRow("OLI-T03", "py-spy", installed = false, busy = true),
                        com.jarves.mh.ui.myagents.ToolboxRow("OLI-T04", "hyperfine", installed = false, failed = 100),
                    ),
                    repos = listOf(
                        com.jarves.mh.ui.myagents.ToolboxRow("OLI-G01", "snakescott/awesome-tech-postmortems", installed = true, version = "0123456"),
                        com.jarves.mh.ui.myagents.ToolboxRow("OLI-G02", "danluu/post-mortems", installed = false),
                    ),
                ),
            )
        }
    }

    @Test fun theToolboxActionsAreButtonsThatReachTheirTool() {
        val hit = ArrayList<String>()
        compose.setContent {
            ScreenshotFrame(dark) {
                AgentBrainSection(
                    AgentBrainRows(
                        packs, "debogueur", vecu,
                        tools = listOf(com.jarves.mh.ui.myagents.ToolboxRow("T1", "gdb", installed = false), com.jarves.mh.ui.myagents.ToolboxRow("T2", "rg", installed = false, busy = true)),
                        repos = listOf(com.jarves.mh.ui.myagents.ToolboxRow("G1", "o/r", installed = false)),
                        onInstall = { hit += "i:$it" }, onClone = { hit += "c:$it" },
                    ),
                )
            }
        }
        // v25: one « Outils » row (the installed count) opens the sheet where they are managed.
        compose.onNodeWithTag(com.jarves.mh.ui.myagents.AGENT_TOOLS_TAG).assertExists().performClick()
        compose.onNodeWithTag(com.jarves.mh.ui.myagents.AGENT_REPOS_TAG).assertExists()
        val actions = compose.onAllNodesWithTag(com.jarves.mh.ui.myagents.AGENT_TOOLBOX_ACTION_TAG)
        assertEquals(3, actions.fetchSemanticsNodes().size)
        actions[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        actions[1].assertIsNotEnabled() // a running action waits
        actions[2].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertEquals(listOf("i:T1", "c:G1"), hit)
    }

    /** No Linux (no rows): no Outils / Repos sections at all, never a dead button. */
    @Test fun noLinuxMeansNoToolboxSections() {
        compose.setContent { ScreenshotFrame(dark) { AgentBrainSection(AgentBrainRows(packs, "debogueur", vecu)) } }
        compose.onNodeWithTag(com.jarves.mh.ui.myagents.AGENT_TOOLS_TAG).assertDoesNotExist()
        compose.onNodeWithTag(com.jarves.mh.ui.myagents.AGENT_REPOS_TAG).assertDoesNotExist()
    }

    @Test fun pickerPicksAPackOrNone() {
        var picked: String? = "unset"
        compose.setContent { ScreenshotFrame(dark) { BrainPickerContent(packs, "debogueur") { picked = it } } }
        compose.onNodeWithTag(BRAIN_PICKER_TAG).assertExists()
        val rows = compose.onAllNodesWithTag(BRAIN_PICK_ROW_TAG)
        assertEquals(packs.size + 1, rows.fetchSemanticsNodes().size)
        rows[6].assertIsSelected() // « Aucun » is first, so the 6th pack is index 6
        rows[2].performClick()
        assertEquals("android-kotlin", picked)
        rows[0].performClick()
        assertEquals(null, picked)
    }

    @Test fun theRowsOpenThePickerAndTheListAndACaseCanBeDeleted() {
        var deleted: String? = null
        compose.setContent { ScreenshotFrame(dark) { AgentBrainSection(AgentBrainRows(packs, null, vecu, onDelete = { deleted = it })) } }
        compose.onNodeWithTag(BRAIN_ROW_TAG).performClick()
        compose.onNodeWithTag(BRAIN_PICKER_TAG).assertExists()
        compose.onAllNodesWithTag(BRAIN_PICK_ROW_TAG)[0].assertIsSelected()
        compose.onAllNodesWithTag(BRAIN_PICK_ROW_TAG)[0].performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(VECU_ROW_TAG).performClick()
        compose.onAllNodesWithTag(VECU_DELETE_TAG)[0].performClick()
        compose.onNodeWithTag(com.jarves.mh.ui.myagents.FORGET_CONFIRM_TAG).performClick()
        assertEquals("v3", deleted) // newest first
    }

    @Test fun theAgentPageShowsBothRowsWithTheirLiveValues() {
        val agent = PersonalAgent("a1", "Olivia", "Débogueuse", brain = "debogueur")
        compose.setContent {
            ScreenshotFrame(dark) {
                AgentDetailScreen(AgentDetailUi(agent, "", emptyList(), false), AgentDetailActions(), brain = AgentBrainRows(packs, agent.brain, vecu), initialTab = com.jarves.mh.ui.myagents.AgentPageTab.MEMORY)
            }
        }
        compose.onNodeWithTag(AGENT_DETAIL_TAG).assertExists()
        // 0.2.5 agent page: the Cerveau rows sit under Identité's SOUL / SOUVENIR cards, below the fold — scroll to them.
        compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction()).onFirst().performScrollToNode(hasTestTag(BRAIN_ROW_TAG))
        compose.onNode(hasTestTag(BRAIN_ROW_TAG), useUnmergedTree = false).assertExists()
        compose.onNode(hasTestTag(VECU_ROW_TAG).and(hasText("3", substring = true)), useUnmergedTree = false).assertExists()
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class F7BrainShotsFrLight : F7BrainShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class F7BrainShotsFrDark : F7BrainShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class F7BrainShotsArDark : F7BrainShots("fr_dark", true, "ar_")
