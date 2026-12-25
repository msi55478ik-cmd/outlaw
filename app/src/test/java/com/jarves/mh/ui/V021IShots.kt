package com.jarves.mh.ui

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.test.onRoot
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.ui.v021.AutoModeState
import com.jarves.mh.ui.v021.LocalAutoMode
import com.jarves.mh.ui.v021.turn.SubAgentHub
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * 0.2.1 integration goldens: a REAL Antigravity chat (ChatTab, the app's own wiring) — a finished turn folded into
 * « A travaillé » under its reply with the task list, the plan to review and the plugin the agent proposes; then a
 * running turn with its sub-agents (card + the drawer above the composer) and the Auto chip. fr light, fr dark, Arabic.
 */
internal val V021I_GOLDEN_SHOTS = setOf(
    "_v021i_chat_done", "_v021i_chat_running",
    "_v021i_ar_chat_done", "_v021i_ar_chat_running",
)

abstract class V021IShots(private val variant: String, private val dark: Boolean, private val tag: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_v021i_$tag$s"
    private fun golden(name: String, content: @Composable () -> Unit) {
        shot(name, dark, checkContrast = false, content = content)
        if (V021I_GOLDEN_SHOTS.any { s -> GOLDEN_PREFIXES.any { p -> name == p + s } }) compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    private fun tool(name: String, detail: String, command: Boolean = false) =
        ActivityItem(title = "", detail = detail, kind = ActivityKind.TOOL, tool = name, isCommand = command)

    private val fence = "```"

    @Composable
    private fun Chat(messages: List<ChatMessage>, running: Boolean, key: String) {
        CompositionLocalProvider(LocalAutoMode provides AutoModeState(com.jarves.mh.hooks.ApprovalChoice.AUTO) { _ -> }) {
            ChatTab(
                state = ChatTabState(
                    messages = messages, isRunning = running,
                    taskStartedAtMillis = if (running) System.currentTimeMillis() - 12_000 else null,
                    agentKind = AgentKind.ANTIGRAVITY, projectName = "boutique", projectKey = key,
                    chatId = key, harness = HarnessState(chatId = key),
                ),
                actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                listState = rememberLazyListState(),
            )
        }
    }

    @Test fun chatDone() {
        SubAgentHub.resetAll()
        val reply = "J’ai trouvé d’où vient la date : elle est lue deux fois.\n\n" +
            "${fence}outlaw-tasks\n{\"id\":\"t1\",\"items\":[\"Lire le code\",\"Écrire le plan\",\"Proposer Linear\"],\"done\":[0,1,2]}\n$fence\n\n" +
            "${fence}outlaw-plan\n# Corriger la date du panier\n\n1. Lire la date une seule fois dans `Cart.kt`.\n2. Ajouter un test.\n$fence\n\n" +
            "${fence}outlaw-plugin\n{\"id\":\"linear\",\"why\":\"Pour créer le ticket de ce correctif.\"}\n$fence"
        golden(n("chat_done")) {
            Chat(
                listOf(
                    ChatMessage(fromUser = true, text = "Pourquoi la date du panier est fausse ?"),
                    ChatMessage(fromUser = false, text = "", workItems = listOf(tool("view_file", "Cart.kt"), tool("grep_search", "LocalDate.now"), tool("view_file", "Order.kt")), workedMillis = 9_000),
                    ChatMessage(fromUser = false, text = "", workItems = listOf(tool("run_command", "./gradlew test", true)), workedMillis = 17_000),
                    ChatMessage(fromUser = false, text = reply, workedMillis = 26_000),
                ),
                running = false, key = "v021i-done",
            )
        }
    }

    @Test fun chatRunning() {
        SubAgentHub.resetAll()
        val key = "v021i-run"
        listOf(
            """{"event":"init","conversation_id":"main-1","init":{"cwd":"/p"}}""",
            """{"event":"step_update","step_update":{"conversation_id":"main-1","step_index":5,"state":"DONE","step_type":"tool","tool_name":"invoke_subagent","subagent_info":{"subagents":[{"type_name":"research","role":"Trouve où la date est lue","conversation_id":"sub-9","log_uri":"file:///x.jsonl","workspace_uris":["file:///p"]}]}}}""",
            """{"event":"step_update","step_update":{"conversation_id":"sub-9","step_index":2,"state":"ACTIVE","step_type":"tool","tool_name":"grep_search","tool_info":{"name":"grep_search","parameters":{"Query":"LocalDate.now"}}}}""",
        ).forEach { SubAgentHub.onAgyLine(key, it) }
        golden(n("chat_running")) {
            Chat(
                listOf(
                    ChatMessage(fromUser = true, text = "Corrige la date du panier et ajoute un test."),
                    ChatMessage(fromUser = false, text = "", workItems = listOf(tool("view_file", "Cart.kt")), workedMillis = 4_000),
                ),
                running = true, key = key,
            )
        }
        SubAgentHub.resetAll()
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V021IShotsFrLight : V021IShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V021IShotsFrDark : V021IShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V021IShotsArDark : V021IShots("fr_dark", true, "ar_")
