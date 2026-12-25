package com.jarves.mh.ui

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * DRFIX14 (RV-DRFIX12 MUST 1): the chat built « · » in Kotlin next to digits — the finished-turn headline
 * « عمل لمدة ٤٨ ث · ٣ خطوات » and the tool card « عرض الكل · 40 » (Western digits in every language). Renders the REAL
 * chat (ChatTab, the app's own composable) with a finished turn whose failed tool opens its card, and reads the texts.
 * RED on 3f049946 and 3fb96db1.
 */
@RunWith(AndroidJUnit4::class)
class UxAChatWorkRowArabicRedTest : ChatWorkRowFixture() {
    private val dotBesideDigit = Regex("""[0-9\u0660-\u0669]\s*\u00b7|\u00b7\s*[0-9\u0660-\u0669]""")

    @Config(sdk = [35], qualifiers = "ar-w360dp-h806dp-notnight-xhdpi")
    @Test fun arabicWorkRowAndShowAllHaveNoDotBesideADigit() {
        val all = chatTexts()
        assertEquals("no « · » beside a digit in the Arabic chat: $all", emptyList<String>(), all.filter { dotBesideDigit.containsMatchIn(it) })
        // Design loop r1 (Guest Nov 9 « pas de mécanismes »): the finished turn is ONE quiet « ما قمت به › » line — no
        // « عمل لمدة … — ٣ خطوات » headline and no tool card left to carry a separator.
        assertTrue("the quiet line is rendered: $all", all.any { it == "ما قمت به" })
        assertTrue("no duration headline: $all", all.none { it.startsWith("عمل لمدة") })
    }
}

/** The real-chat fixture shared by the Arabic red test and the French guard (UxAChatWorkRowFrenchTest). */
abstract class ChatWorkRowFixture {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val noActions = TurnChangeActions({ _, _ -> }, { _, _ -> }, { _, _ -> }, { _, _ -> emptyList() })
    private val noHarness = object : ChatHarnessActions {
        override fun compact() = Unit
        override fun cancelCompaction() = Unit
        override fun undoCompaction() = Unit
        override fun snoozeCompactHint() = Unit
        override fun review(messageId: String) = Unit
        override fun cancelReview() = Unit
        override fun fixFromReview(messageId: String) = Unit
        override fun setAutoReview(enabled: Boolean) = Unit
    }

    private fun texts(n: SemanticsNode): List<String> =
        n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + n.children.flatMap { texts(it) }

    private fun tool(name: String, detail: String, ms: Long, failed: Boolean = false, output: String? = null) = ActivityItem(
        "", detail, kind = ActivityKind.TOOL, tool = name, isCommand = name == "Bash", id = "$name-$detail",
        durationMillis = ms, failed = failed, output = output,
    )

    protected fun chatTexts(): List<String> {
        val log = (1..40).joinToString("\n") { "line $it" }
        val ask = ChatMessage(fromUser = true, text = "npm test", checkpointId = "cp1")
        val done = ChatMessage(
            fromUser = false,
            text = "",
            workedMillis = 48_000,
            workItems = listOf(
                tool("Write", "package.json", 1_200),
                tool("Write", "src/app.ts", 900),
                tool("Bash", "npm test", 41_300, failed = true, output = log),
            ),
        )
        compose.setContent {
            ScreenshotFrame(dark = false) {
                ChatTab(
                    state = ChatTabState(
                        messages = listOf(ask, done),
                        agentKind = AgentKind.ANTIGRAVITY,
                        projectName = "outlaw-site",
                        composerModel = ComposerModel(label = "Gemini 3.8 Flash", effortLabel = null, mode = AgyMode.AUTO),
                        chatId = "chat-1",
                        harness = HarnessState(chatId = "chat-1"),
                    ),
                    actions = ChatTabActions(
                        retry = {}, editLast = {}, restoreCheckpoint = {}, openModelSheet = {},
                        turnChangeActions = noActions, harnessActions = noHarness,
                    ),
                    listState = androidx.compose.foundation.lazy.rememberLazyListState(), // plain state: compiles on 3f049946 for the reduxa red run
                )
            }
        }
        compose.waitForIdle()
        return texts(compose.onRoot(useUnmergedTree = true).fetchSemanticsNode())
    }
}
