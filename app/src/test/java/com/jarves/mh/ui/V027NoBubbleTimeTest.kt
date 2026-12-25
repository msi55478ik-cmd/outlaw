package com.jarves.mh.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 0.2.7, Guest's steer (Nov 9, 10:46 AM PT): « pourquoi dans la partie agent tu mets "a travaillé 28 s" ou les heures à côté
 * de chaque bulle ». On the agent side (an agent's chat, a room) no bubble carries its hour and no folded work line says how
 * long it took; the hour shows on long-press and as one soft separator after a pause of more than an hour (WhatsApp).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V027NoBubbleTimeTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private fun nodes(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "Relecteur", mascot = AgentMascot.JULES.name)
    private val ROOM = com.jarves.mh.ui.myagents.ChatGroupUi(com.jarves.mh.outlaw.agents.AgentGroup("g1", "Équipe boutique", listOf("a1")), listOf(jules))
    private val t0 = Instant.parse("2026-11-09T18:00:00Z")

    private fun chat(messages: List<ChatMessage>, running: Boolean = false, live: List<ActivityItem> = emptyList(), agent: PersonalAgent? = jules, room: Boolean = false) {
        compose.setContent {
            ScreenshotFrame(true) {
                CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalChatAgent provides agent, com.jarves.mh.ui.myagents.LocalChatGroup provides (if (room) ROOM else null)) {
                    ChatTab(
                        state = ChatTabState(
                            messages = messages,
                            isRunning = running,
                            liveProcess = live,
                            taskStartedAtMillis = if (running) System.currentTimeMillis() - 6_000 else null,
                            agentKind = AgentKind.ANTIGRAVITY,
                            projectName = "boutique",
                            composerModel = ComposerModel(
                                label = "Gemini 3.8 Flash",
                                effortLabel = androidx.compose.ui.res.stringResource(R.string.chat_effort_high),
                                mode = AgyMode.AUTO,
                            ),
                            chatId = "r3",
                            harness = HarnessState(chatId = "r3"),
                        ),
                        actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                        listState = rememberChatEndListState(messages.size),
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun convo(): List<ChatMessage> {
        val step = ActivityItem(title = "Bash", detail = "./gradlew test", kind = ActivityKind.TOOL, tool = "Bash", isComplete = true)
        return listOf(
            ChatMessage(id = "u1", fromUser = true, text = "Lance les tests.", createdAt = t0),
            ChatMessage(id = "a1", fromUser = false, text = "Les 12 tests passent.", createdAt = t0.plusSeconds(30), workedMillis = 28_000L, workItems = listOf(step, step.copy(detail = "git status"))),
            ChatMessage(id = "u2", fromUser = true, text = "Merci", createdAt = t0.plusSeconds(60)),
        )
    }

    @Test fun anAgentsChat_noHourInAnyBubble() {
        chat(convo())
        assertTrue("no hour in an agent's chat bubbles", nodes(BUBBLE_TIME_TAG).isEmpty())
    }

    @Test fun anAgentsChat_noWorkedFor28s() {
        chat(convo())
        val worked = compose.onAllNodes(hasText("A travaillé", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue("no « A travaillé … » line in an agent's chat", worked.isEmpty())
        assertFalse("no « 28 s » on the folded line", compose.onAllNodes(hasText("28 s", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        // 0.2.7 polish (Guest « pas pro »): no counter either — one quiet folded line, « Ce que j’ai fait ».
        assertTrue("the folded line: « Ce que j’ai fait »", compose.onAllNodes(hasText("Ce que j’ai fait", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue("no « 2 étapes » counter", compose.onAllNodes(hasText("étapes", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun aRoom_noHourInAnyBubble() {
        chat(convo(), agent = null, room = true)
        assertTrue("no hour in a room's bubbles", nodes(BUBBLE_TIME_TAG).isEmpty())
        assertTrue("no « A travaillé » in a room", compose.onAllNodes(hasText("A travaillé", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun theMainChat_keepsItsHour() {
        chat(convo(), agent = null)
        assertTrue("the main chat keeps its hour", nodes(BUBBLE_TIME_TAG).isNotEmpty())
    }

    @Test fun longPress_showsTheHour() {
        chat(convo())
        compose.onAllNodes(hasText("Merci"), useUnmergedTree = true)[0].performTouchInput { longClick() }
        compose.waitForIdle()
        assertTrue("the long-press menu shows the day and hour", nodes(MENU_TIME_TAG).isNotEmpty())
    }

    @Test fun oneSeparatorOnlyAfterAPauseOverAnHour() {
        val ms = listOf(
            ChatMessage(id = "m1", fromUser = true, text = "a", createdAt = t0),
            ChatMessage(id = "m2", fromUser = false, text = "b", createdAt = t0.plusSeconds(50 * 60)),
            ChatMessage(id = "m3", fromUser = true, text = "c", createdAt = t0.plusSeconds(50 * 60 + 61 * 60)),
            ChatMessage(id = "m4", fromUser = false, text = "d", createdAt = t0.plusSeconds(50 * 60 + 62 * 60)),
        )
        assertEquals(setOf("m1", "m3"), ChatTimeline.separatorStarts(ms, zone = java.time.ZoneOffset.UTC))
        assertFalse(ChatTimeline.bubbleShowsHour(agentSide = true))
        assertTrue(ChatTimeline.bubbleShowsHour(agentSide = false))
    }
}
