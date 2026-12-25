package com.jarves.mh.ui

import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onFirst
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Lane L chunk 3 (M4): the answer being written comes from [LiveStream], outside the message
 * list, without text selection or actions, and hands over to the list without showing twice.
 */
abstract class ChatL3Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private val fr = prefix.startsWith("fr") || prefix.startsWith("ar")

    @Composable
    private fun Chat(messages: List<ChatMessage>, live: StateFlow<LiveStream>, isRunning: Boolean = true) {
        ChatTab(
            messages = messages,
            approval = null,
            liveProcess = emptyList(),
            isRunning = isRunning,
            onSend = {},
            onStop = {},
            onApproval = {},
            listState = rememberLazyListState(),
            taskStartedAtMillis = if (isRunning) System.currentTimeMillis() - 12_000 else null,
            taskFinishedAtMillis = null,
            thinkingActive = false,
            agentKind = AgentKind.ANTIGRAVITY,
            pendingAttachments = emptyList(),
            onAttach = {},
            onRemoveAttachment = {},
            onOpenAttachment = {},
            onRunInTerminal = {},
            projectName = "outlaw-site",
            composerModel = ComposerModel(label = "Claude Sonnet 5.5", effortLabel = agyEffortLabelRes(composerEffortFor("claude-sonnet-5-5", "high"))?.let { androidx.compose.ui.res.stringResource(it) }, mode = com.jarves.mh.harness.AgyMode.AUTO),
            onRetry = {},
            onEditLast = {},
            chatId = "chat-1",
            liveStream = live,
        )
    }

    private val ask = ChatMessage(fromUser = true, text = if (fr) "Explique le bug du lecteur." else "Explain the player bug.")
    private val partial = if (fr) {
        "Le bug vient du minuteur : il n'est jamais annulé quand l'écran se ferme.\n\n" +
            "1. `onDispose` ne libère pas le `Job`.\n2. Le flux continue à émettre.\n\n```kotlin\nDisposableEffect(player) {\n    val job = scope.launch { tick() }\n"
    } else {
        "The bug is the timer: it is never cancelled when the screen closes.\n\n" +
            "1. `onDispose` does not release the `Job`.\n2. The flow keeps emitting.\n\n```kotlin\nDisposableEffect(player) {\n    val job = scope.launch { tick() }\n"
    }

    @Test fun streaming() = shot("${prefix}_l3_streaming", dark) {
        val live = MutableStateFlow(LiveStream(ChatMessage(id = "live-1", fromUser = false, text = partial)))
        Chat(listOf(ask), live)
    }

    @Test fun streamingThinking() = shot("${prefix}_l3_streaming_thinking", dark) {
        val live = MutableStateFlow(LiveStream(thinking = if (fr) "Je relis PlayerScreen.kt et le cycle de vie du minuteur…" else "Reading PlayerScreen.kt and the timer lifecycle…"))
        ChatTab(
            messages = listOf(ask), approval = null, liveProcess = emptyList(), isRunning = true,
            onSend = {}, onStop = {}, onApproval = {}, listState = rememberLazyListState(),
            taskStartedAtMillis = System.currentTimeMillis() - 5_000, taskFinishedAtMillis = null,
            thinkingActive = true, agentKind = AgentKind.ANTIGRAVITY, pendingAttachments = emptyList(),
            onAttach = {}, onRemoveAttachment = {}, onOpenAttachment = {}, onRunInTerminal = {},
            projectName = "outlaw-site", liveStream = live, chatId = "chat-1",
            // FD2: the composer shows its model pill in every state, thinking included (the app always passes it).
            composerModel = ComposerModel(label = "Claude Sonnet 5.5", effortLabel = agyEffortLabelRes(composerEffortFor("claude-sonnet-5-5", "high"))?.let { androidx.compose.ui.res.stringResource(it) }, mode = com.jarves.mh.harness.AgyMode.AUTO),
        )
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ChatL3ShotsFrLight : ChatL3Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class ChatL3ShotsFrDark : ChatL3Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class ChatL3ShotsEnLight : ChatL3Shots("en_light", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class ChatL3ShotsArDark : ChatL3Shots("ar_dark", true)

/** Behaviour: tokens update the live item; the flush hands it to the list with no duplicate frame. */
@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class ChatL3StreamingBehaviourTest : ScreenshotBase() {
    @Test fun liveTextUpdatesAndHandsOverOnce() {
        val live = MutableStateFlow(LiveStream(ChatMessage(id = "m1", fromUser = false, text = "Alpha")))
        val messages = MutableStateFlow(listOf(ChatMessage(fromUser = true, text = "Go")))
        val running = MutableStateFlow(true)
        compose.setContent {
            val list by messages.collectAsState()
            val isRunning by running.collectAsState()
            ScreenshotFrame(dark = false, online = true) {
                ChatTab(
                    messages = list, approval = null, liveProcess = emptyList(), isRunning = isRunning,
                    onSend = {}, onStop = {}, onApproval = {}, listState = rememberLazyListState(),
                    taskStartedAtMillis = null, taskFinishedAtMillis = null, thinkingActive = false,
                    agentKind = AgentKind.ANTIGRAVITY, pendingAttachments = emptyList(), onAttach = {},
                    onRemoveAttachment = {}, onOpenAttachment = {}, onRunInTerminal = {}, chatId = "c",
                    onRetry = {}, liveStream = live,
                )
            }
        }
        compose.waitForIdle()
        compose.onAllNodesWithText("Alpha", substring = true).assertCountEquals(1)
        // While streaming there is no Copy under the answer (the user bubble may carry its own).
        val copiesWhileStreaming = compose.onAllNodesWithContentDescription("Copy").fetchSemanticsNodes().size
        val words = StringBuilder("Alpha")
        repeat(30) { i ->
            words.append(" w$i")
            live.value = LiveStream(ChatMessage(id = "m1", fromUser = false, text = words.toString()))
        }
        compose.waitForIdle()
        compose.onAllNodesWithText("Alpha w0", substring = true).assertCountEquals(1)
        compose.onAllNodesWithText("w29", substring = true).assertCountEquals(1)
        // Flush: the list gets the finished message (same id) while the live value still holds it.
        messages.value = messages.value + ChatMessage(id = "m1", fromUser = false, text = words.toString())
        compose.waitForIdle()
        compose.onAllNodesWithText("w29", substring = true).assertCountEquals(1)
        live.value = LiveStream.EMPTY
        running.value = false
        compose.waitForIdle()
        compose.onAllNodesWithText("w29", substring = true).assertCountEquals(1)
        // Outlaw 0.1.1 final, item 4: no icons under a finished answer — « Copy » is in its long-press menu.
        compose.onAllNodesWithContentDescription("Copy").assertCountEquals(copiesWhileStreaming)
        compose.onAllNodesWithText("w29", substring = true).onFirst().performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onAllNodesWithText("Copy").assertCountEquals(1)
    }
}
