package com.jarves.mh.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.myagents.AGENT_PAGE_TAB_TAG
import com.jarves.mh.ui.myagents.AgentPageTab
import com.jarves.mh.ui.myagents.AgentPageTabs
import com.jarves.mh.ui.myagents.LocalChatAgent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config
import java.io.File

/**
 * OUTLAW 0.2.2 builder #6 (root, Nov 4, after Guest's « pas au niveau des meilleurs »): the layout pass.
 *  1. the person's bubble is emerald in every chat — an agent's colour is an accent only (avatar, small touches);
 *  3. an empty agent chat is the agent's avatar and one short sentence, centred (Claude / Gemini), nothing else;
 *  4. grouped Réglages: small grey capitals over inset groups, Lucide icons, an Apparence page, Tâches planifiées segmented;
 *  5. the agent page's tabs are a row of round icon tabs (Hark video 2);
 *  6. Material 3 motion, cut under reduce-motion.
 */
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V022fDesignTest : ScreenshotBase() {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private fun code(p: String) = File(main, "java/com/jarves/mh/$p").readText()
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "Relecteur", mascot = AgentMascot.JULES.name)

    @Test fun personBubble_wearsTheAgentsColourInAnAgentsChat_sendStaysEmerald() {
        // Guest, Nov 4 10:27 AM (Dots, x-refs/a-agents/dots-*): in an agent's chat the bubble is the agent's colour.
        val chat = code("ui/ChatScreen.kt")
        val user = chat.substringAfter("private fun UserMessage(").substringBefore("\nprivate fun ")
        assertTrue("the bubble reads the chat's agent colour", user.contains("personBubbleInk(chatAgent"))
        val send = chat.substringAfter("private fun SendStopButton(").substringBefore("\nprivate fun ")
        assertFalse("the send button is the emerald action, never the agent's colour", send.contains("agentUserBubbleFill"))
    }

    @Test fun emptyAgentChat_isDotsOpening_identityThenTheAgentSpeaksFirst() {
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(LocalChatAgent provides jules) {
                    Box(Modifier.fillMaxSize()) {
                        ChatTab(
                            state = ChatTabState(
                                messages = emptyList<ChatMessage>(), isRunning = false,
                                agentKind = com.jarves.mh.model.AgentKind.ANTIGRAVITY, projectName = "photos",
                                chatId = "v022f", harness = HarnessState(chatId = "v022f"),
                            ),
                            actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                            listState = rememberChatEndListState(0),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        // Guest 5:28 AM: agent screens copy the agent apps (x-refs/a-agents/dots-open-01.jpg), not Claude/Gemini.
        assertEquals("the agent speaks first under its identity", 1, compose.onAllNodes(hasTestTag(AGENT_HELLO_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        val empty = compose.onNodeWithTag("v022f-agent-empty", useUnmergedTree = true).assertExists().getUnclippedBoundsInRoot()
        val mid = (empty.left + empty.right) / 2
        assertTrue("centred: $mid", kotlin.math.abs(mid.value - 180f) < 4f)
    }

    @Test fun agentPageTabs_areOneSegmentedTrack_48dpAtLeast() {
        // Guest 5:28 AM: the agent page copies the agent apps (x-refs/a-agents/sesame-profile-01.jpg), not Hark's discs.
        compose.setContent { ScreenshotFrame(false) { AgentPageTabs(AgentPageTab.ACTIVITY, onSelect = {}) } }
        val track = compose.onNodeWithTag(com.jarves.mh.ui.myagents.AGENT_PAGE_TABS_TAG, useUnmergedTree = true).getUnclippedBoundsInRoot()
        for (tab in AgentPageTab.entries.filter { it != AgentPageTab.GOALS }) {
            val b = compose.onNodeWithTag(com.jarves.mh.ui.myagents.AGENT_PAGE_TAB_TAG + tab.name.lowercase(), useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue("$tab ≥ 48 dp tall", b.bottom - b.top >= 48.dp)
            assertTrue("$tab sits inside the one track", b.top >= track.top && b.bottom <= track.bottom)
        }
    }

    @Test fun reglages_lucideIcons_apparencePreview_segmentedSchedules() {
        // Section headers stay small, grey and in sentence case: Guest chose it on 2026-10-25 (FinesseV21Test pins it).
        val settings = code("ui/SettingsScreen.kt")
        val root = settings.substringAfter("item(key = \"v2h-top\")").substringBefore("\nprivate fun SettingsSubPage(")
        assertFalse("one icon family on the root list (Lucide)", root.contains("icon = Icons.Outlined."))
        assertTrue("Apparence: the thread's preview above the colours and the text size", settings.contains("AppearanceBubblesPreview(grouped = false)"))
        assertTrue("Tâches planifiées: Actives / En pause / Terminées", code("ui/myagents/AgentRoutines.kt").contains("SegmentedButton("))
    }

    @Test fun motion_isMaterial3_andCutUnderReducedMotion() {
        val m = code("ui/motion/M3Motion.kt")
        assertTrue(m.contains("EmphasizedDecelerate") && m.contains("Standard"))
        assertTrue("list items fade in, not under reduced motion", m.contains("fun Modifier.fadeInItem("))
    }
}
