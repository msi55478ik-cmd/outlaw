package com.jarves.mh.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import java.time.Instant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 0.2.7 polish (Guest, Nov 9 11:34 AM: « trop générique, fait par IA, pas pro ; tu montres des mécanismes que les pros ne
 * montrent pas »). On the agent side the work reads like the Claude / ChatGPT apps: ONE quiet shimmering line while it
 * works, folded by default; a tap shows short human sentences. No step cards, no command, no duration, no counter, no tool name.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V027QuietWorkTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private fun nodes(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "Développeur", mascot = AgentMascot.JULES.name)
    private val t0 = Instant.now().minusSeconds(120)

    private fun step(tool: String, detail: String, done: Boolean = true) =
        ActivityItem(title = tool, detail = detail, kind = ActivityKind.TOOL, tool = tool, isComplete = done,
            startedAtMillis = System.currentTimeMillis() - 4_000, durationMillis = if (done) 1_400L else null)

    private val live = listOf(
        step("read_file", "app/build.gradle.kts"), step("grep", "TODO"), step("bash", "./gradlew test"),
        step("edit_file", "app/src/main/java/shop/Panier.kt"), step("bash", "./gradlew test", done = false),
    )

    private fun chat(messages: List<ChatMessage>, running: Boolean = false, items: List<ActivityItem> = emptyList(), agent: Boolean = true) {
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalChatAgent provides (if (agent) jules else null)) {
                    ChatTab(
                        state = ChatTabState(
                            messages = messages, isRunning = running, liveProcess = items,
                            taskStartedAtMillis = if (running) System.currentTimeMillis() - 9_000 else null,
                            agentKind = AgentKind.OUTLAW, projectName = "boutique", chatId = "q1", harness = HarnessState(chatId = "q1"),
                        ),
                        actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                        listState = rememberChatEndListState(messages.size),
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun has(s: String) = compose.onAllNodes(hasText(s, substring = true, ignoreCase = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private val machinery = listOf("read_file", "edit_file", "grep", "bash", "./gradlew", "gradlew", "1,4 s", "9 s", "étapes", "fichiers inspectés")

    private fun assertNoMachinery(where: String) {
        machinery.forEach { assertFalse("$where: « $it » is machinery the pros do not show", has(it)) }
        val durations = Regex("\\d+(,\\d+)?\\s?s\\b")
        compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("any text") { true }, useUnmergedTree = true).fetchSemanticsNodes().forEach { n ->
            val t = n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
            assertFalse("$where: no duration (« $t »)", durations.containsMatchIn(t))
        }
        assertTrue("$where: no step card", nodes(com.jarves.mh.ui.v022.V022_STEP_ROW_TAG).isEmpty())
    }

    private fun user() = ChatMessage(id = "u1", fromUser = true, text = "Lance les tests et corrige ce qui casse", createdAt = t0)

    // Design loop r15 — GUEST DECISION (Nov 11, « 1 »): an agent's status is in its header only; the one quiet line while it
    // works is the main chat's (0.2.7).
    @Test fun whileWorking_anAgentsThreadHasNoWorkLine() {
        chat(listOf(user()), running = true, items = live)
        assertTrue("no work line in an agent's thread", nodes(V027_QUIET_LINE_TAG).isEmpty())
    }

    @Test fun whileWorking_oneQuietLine_folded() {
        chat(listOf(user()), running = true, items = live, agent = false)
        assertTrue("one quiet line while it works", nodes(V027_QUIET_LINE_TAG).size == 1)
        assertTrue("the live list is NOT open by default", nodes(V027_LIVE_STEPS_TAG).isEmpty())
        assertNoMachinery("live, folded")
    }

    @Test fun whileWorking_tapShowsHumanSentences() {
        chat(listOf(user()), running = true, items = live, agent = false)
        compose.onAllNodes(hasTestTag(V027_QUIET_LINE_TAG), useUnmergedTree = true)[0].performClick()
        compose.waitForIdle()
        assertTrue("a tap opens the list", nodes(V027_LIVE_STEPS_TAG).isNotEmpty())
        assertTrue("« A lancé les tests »", has("A lancé les tests"))
        assertTrue("« A modifié Panier.kt »", has("A modifié Panier.kt"))
        assertNoMachinery("live, open")
    }

    @Test fun afterWork_foldedQuietLine_thenSentences() {
        chat(listOf(user(), ChatMessage(id = "a1", fromUser = false, text = "Les 12 tests passent, j’ai corrigé le calcul du total.", createdAt = t0.plusSeconds(40),
            workedMillis = 28_000L, workItems = live.map { it.copy(isComplete = true) })))
        assertTrue("one folded line after the work", nodes(V027_DONE_LINE_TAG).size == 1)
        assertTrue("folded by default", nodes(V027_LIVE_STEPS_TAG).isEmpty())
        assertNoMachinery("done, folded")
        compose.onAllNodes(hasTestTag(V027_DONE_LINE_TAG), useUnmergedTree = true)[0].performClick()
        compose.waitForIdle()
        assertTrue("« A modifié Panier.kt »", has("A modifié Panier.kt"))
        assertNoMachinery("done, open")
    }

    /** Outlaw's own loop names its tools with underscores: the quiet line still says the step in words. */
    @Test fun nativeToolIds_haveTheirPhrase() {
        val s = com.jarves.mh.ui.v022.LiveStatus
        org.junit.Assert.assertEquals(com.jarves.mh.ui.v022.LiveStatus.Step.READS, s.stepOf(step("read_file", "Promo.kt", done = false)))
        org.junit.Assert.assertEquals(com.jarves.mh.ui.v022.LiveStatus.Step.EDITS, s.stepOf(step("edit_file", "Promo.kt", done = false)))
        org.junit.Assert.assertEquals(com.jarves.mh.ui.v022.LiveStatus.Step.SEARCHES, s.stepOf(step("web_fetch", "https://example.com", done = false)))
    }

    /** A sentence is said once, at its last place. */
    @Test fun aRepeatedSentence_readsOnce() {
        val rows = com.jarves.mh.ui.v027.QuietWork.rows(live.map { it.copy(isComplete = true) })
        org.junit.Assert.assertEquals(1, rows.count { it.kind == com.jarves.mh.ui.v022.StepSummary.Kind.RAN_TESTS })
        org.junit.Assert.assertEquals(com.jarves.mh.ui.v022.StepSummary.Kind.RAN_TESTS, rows.last().kind)
    }
}
