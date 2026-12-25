package com.jarves.mh.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.hooks.ApprovalChoice
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import java.time.Instant
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 0.2.7 polish, audit (root steer 19:36Z, Guest 11:34 AM « tu montres des mécanismes que les pros ne montrent pas »): an
 * agent's chat and a room show no approval-level chip (« Prudent »), no engine or model name, no engine mode pill, and opening
 * an agent never toasts an engine switch. The main chat keeps its shield, without the « Prudent » word.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V027NoMachineryTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "Développeur", mascot = AgentMascot.JULES.name)
    private val room = com.jarves.mh.ui.myagents.ChatGroupUi(com.jarves.mh.outlaw.agents.AgentGroup("g1", "Équipe boutique", listOf("a1")), listOf(jules))
    private fun has(s: String) = compose.onAllNodes(hasText(s, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun tag(t: String) = compose.onAllNodes(hasTestTag(t), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun chat(agent: PersonalAgent?, group: com.jarves.mh.ui.myagents.ChatGroupUi?) {
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(
                    com.jarves.mh.ui.myagents.LocalChatAgent provides agent,
                    com.jarves.mh.ui.myagents.LocalChatGroup provides group,
                    com.jarves.mh.ui.v021.LocalAutoMode provides com.jarves.mh.ui.v021.AutoModeState(ApprovalChoice.PRUDENT) {},
                ) {
                    ChatTab(
                        state = ChatTabState(
                            messages = listOf(ChatMessage(id = "u1", fromUser = true, text = "Ajoute le code promo NOEL10", createdAt = Instant.now().minusSeconds(30))),
                            agentKind = AgentKind.ANTIGRAVITY, projectName = "boutique",
                            composerModel = ComposerModel(label = "Gemini 3.8 Flash", effortLabel = "Élevé", mode = AgyMode.REVIEW),
                            chatId = "m1", harness = HarnessState(chatId = "m1"),
                        ),
                        actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                        listState = rememberChatEndListState(1),
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun assertQuiet(where: String) {
        assertTrue("$where: no « Prudent » chip", !has("Prudent") && !tag(com.jarves.mh.ui.v021.SHIELD_CHIP_TAG) && !tag(com.jarves.mh.ui.v021.AUTO_MODE_CHIP_TAG))
        assertTrue("$where: no engine or model name", !has("Gemini") && !has("Flash") && !has("Antigravity"))
        assertTrue("$where: no engine mode pill", !has("Revue") && !has("Review"))
    }

    @Test fun anAgentsChat_noMachinery() { chat(jules, null); assertQuiet("agent chat") }

    @Test fun aRoom_noMachinery() { chat(null, room); assertQuiet("room") }

    @Test fun theMainChat_shieldWithoutTheWord() {
        chat(null, null)
        assertTrue("the main chat keeps its shield", tag(com.jarves.mh.ui.v021.SHIELD_CHIP_TAG))
        assertTrue("without « Prudent » written above the composer", !has("Prudent"))
    }

    @Test fun openingAnAgent_noEngineToast() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        com.jarves.mh.ui.myagents.announceAgentEngine(
            com.jarves.mh.ui.myagents.AgentEngineBridge.Plan(AgentKind.OUTLAW, null,
                com.jarves.mh.ui.myagents.AgentEngineBridge.Notice(com.jarves.mh.outlaw.agents.Reason.NOT_INSTALLED, "Claude Code", "Outlaw")),
            jules, ctx,
        )
        assertNull("no technical toast", org.robolectric.shadows.ShadowToast.getLatestToast())
    }
}
