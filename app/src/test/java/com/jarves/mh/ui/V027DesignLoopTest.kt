package com.jarves.mh.ui

import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Design loop round 1 (Guest, Nov 9 1:47 PM « fais le meilleur design possible… un juge très critique »; judge r0:
 * « A travaillé 8 s · 2 étapes », « En cours · 1 étape » in the MAIN chat = machinery). The main chat now reads like the
 * agent side and the Claude / ChatGPT apps: one quiet line while it works, « Ce que j’ai fait › » once done, no duration,
 * no counter, no tool name, and one live indicator only.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V027DesignLoopTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private fun nodes(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private fun step(tool: String, detail: String, done: Boolean = true) =
        ActivityItem(title = tool, detail = detail, kind = ActivityKind.TOOL, tool = tool, isComplete = done,
            startedAtMillis = System.currentTimeMillis() - 4_000, durationMillis = if (done) 1_400L else null)

    private fun chat(messages: List<ChatMessage>, running: Boolean = false, items: List<ActivityItem> = emptyList()) {
        compose.setContent {
            ScreenshotFrame(false) {
                ChatTab(
                    state = ChatTabState(
                        messages = messages, isRunning = running, liveProcess = items,
                        taskStartedAtMillis = if (running) System.currentTimeMillis() - 9_000 else null,
                        agentKind = AgentKind.CLAUDE_CODE, projectName = "boutique", chatId = "d1", harness = HarnessState(chatId = "d1"),
                    ),
                    actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                    listState = rememberChatEndListState(messages.size),
                )
            }
        }
        compose.waitForIdle()
    }

    private fun has(s: String) = compose.onAllNodes(hasText(s, substring = true, ignoreCase = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun assertNoMachinery(where: String) {
        listOf("A travaillé", "étape", "En cours", "Edit", "edit_file", "page.tsx").forEach { assertFalse("$where: « $it » is machinery", has(it)) }
        val durations = Regex("\\d+(,\\d+)?\\s?s\\b")
        compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("any text") { true }, useUnmergedTree = true).fetchSemanticsNodes().forEach { n ->
            val t = n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
            assertFalse("$where: no duration (« $t »)", durations.containsMatchIn(t))
        }
    }

    private val ask = ChatMessage(id = "u1", fromUser = true, text = "Ajoute le bouton « Payer avec Wave » sous le total du panier.")
    private val work = listOf(step("Edit", "app/panier/page.tsx"), step("Bash", "npm test"))

    @Test fun mainChatFinishedTurnIsOneQuietLine() {
        chat(listOf(ask, ChatMessage(id = "a1", fromUser = false, text = "C’est fait : le bouton est sous le total.", workedMillis = 8_000L, workItems = work)))
        assertEquals("one « Ce que j’ai fait » line", 1, nodes(V027_DONE_LINE_TAG).size)
        assertNoMachinery("finished")
    }

    @Test fun mainChatLiveIsOneQuietLine() {
        chat(listOf(ask), running = true, items = listOf(step("Edit", "app/panier/page.tsx", done = false)))
        assertEquals("one quiet line while it works", 1, nodes(V027_QUIET_LINE_TAG).size)
        assertNoMachinery("live")
    }

    @Test fun mainChatEarlierStretchOfARunningTurnHasNoCounter() {
        chat(listOf(ask, ChatMessage(id = "a1", fromUser = false, text = "", workItems = work)), running = true)
        assertNoMachinery("running stretch")
    }

    /** Design loop r1 (judge r0, drawer 6/10; ChatGPT): the chat on screen is the one highlighted row of the drawer. */
    @Test fun drawerHighlightsTheChatOnScreenOnly() {
        fun row(id: String, title: String) = com.jarves.mh.ui.poste.PosteRow(
            missionId = id, projectId = "p1", title = title, status = com.jarves.mh.ui.poste.RowStatus.Done(null, ""),
            tone = com.jarves.mh.ui.poste.RowTone.Neutral, age = com.jarves.mh.ui.ChatAge.TODAY, projectName = "outlaw-web",
        )
        compose.setContent {
            ScreenshotFrame(false) {
                com.jarves.mh.ui.obsidian.ObsidianDrawerContent(
                    com.jarves.mh.ui.obsidian.DrawerUi(
                        currentChatId = "m2",
                        groups = listOf(com.jarves.mh.ui.poste.RecentGroup(com.jarves.mh.ui.ChatAge.TODAY, listOf(row("m1", "Image d’accueil"), row("m2", "Vidéo de démo")))),
                    ),
                    com.jarves.mh.ui.obsidian.DrawerActions(),
                )
            }
        }
        compose.waitForIdle()
        val current = nodes(com.jarves.mh.ui.obsidian.DRAWER_CURRENT_ROW_TAG)
        assertEquals("one highlighted row", 1, current.size)
        assertTrue(compose.onAllNodes(hasTestTag(com.jarves.mh.ui.obsidian.DRAWER_CURRENT_ROW_TAG) and androidx.compose.ui.test.hasAnyDescendant(hasText("Vidéo de démo")), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }
}
