package com.jarves.mh.ui

import android.content.Context
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.ux.Commands
import com.jarves.mh.outlaw.ux.Mentions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/**
 * H8c — RV-H8 MUST 2, 3, 4 through APIs that already existed on 6e20bc8 (so this file compiles there and FAILS there):
 * /compact and /undo act in the chat, @folder/ never reads a symlink leaving the project, /spec is a real built-in.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class H8cMustTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private var compacted = 0
    private val harness = object : ChatHarnessActions {
        override fun compact() { compacted++ }
        override fun cancelCompaction() {}
        override fun undoCompaction() {}
        override fun snoozeCompactHint() {}
        override fun review(messageId: String) {}
        override fun cancelReview() {}
        override fun fixFromReview(messageId: String) {}
        override fun setAutoReview(enabled: Boolean) {}
    }

    private fun str(id: Int) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun chat(messages: List<ChatMessage>, sent: MutableList<String>, restored: MutableList<String>) {
        compose.setContent {
            ScreenshotFrame(false) {
                ChatTab(
                    messages = messages, approval = null, liveProcess = emptyList(), isRunning = false,
                    onSend = { sent += it }, onStop = {}, onApproval = {}, listState = LazyListState(),
                    taskStartedAtMillis = null, taskFinishedAtMillis = null, thinkingActive = false,
                    agentKind = AgentKind.OUTLAW, pendingAttachments = emptyList(), onAttach = {},
                    onRemoveAttachment = {}, onOpenAttachment = {}, onRunInTerminal = {},
                    onRestoreCheckpoint = { restored += it }, harnessActions = harness,
                )
            }
        }
    }

    @Test fun typedCompactRunsTheChatsCompactionAndSendsNothing() {
        val sent = mutableListOf<String>()
        chat(emptyList(), sent, mutableListOf())
        compose.onNode(hasSetTextAction()).performTextInput("/compact")
        compose.waitForIdle()
        compose.onNodeWithContentDescription(str(R.string.chat_send)).performClick()
        compose.waitForIdle()
        assertEquals(1, compacted)
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun pickingCompactInThePaletteRunsIt() {
        val sent = mutableListOf<String>()
        chat(emptyList(), sent, mutableListOf())
        compose.onNode(hasSetTextAction()).performTextInput("/comp")
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag("outlaw_palette_cmd_compact")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("outlaw_palette_cmd_compact").performClick()
        compose.waitForIdle()
        assertEquals(1, compacted)
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun typedUndoConfirmsThenRestoresTheNewestCheckpoint() {
        val sent = mutableListOf<String>()
        val restored = mutableListOf<String>()
        val messages = listOf(
            ChatMessage(id = "u1", fromUser = true, text = "ajoute un test", checkpointId = "cp1"),
            ChatMessage(id = "a1", fromUser = false, text = "fait"),
            ChatMessage(id = "u2", fromUser = true, text = "renomme la classe", checkpointId = "cp2"),
            ChatMessage(id = "a2", fromUser = false, text = "renommée"),
        )
        chat(messages, sent, restored)
        compose.onNode(hasSetTextAction()).performTextInput("/undo")
        compose.waitForIdle()
        compose.onNodeWithContentDescription(str(R.string.chat_send)).performClick()
        compose.waitForIdle()
        assertEquals(emptyList<String>(), restored) // nothing restored before the person confirms
        compose.onNodeWithTag("outlaw_undo_confirm").performClick()
        compose.waitForIdle()
        assertEquals(listOf("u2"), restored)
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun folderMentionNeverReadsASymlinkLeavingTheProject() {
        val root = tmp.newFolder("proj")
        val outside = tmp.newFolder("private")
        File(outside, "secret.txt").writeText("TOKEN-SECRET-42")
        File(outside, "deep").mkdirs()
        File(outside, "deep/key.txt").writeText("DEEP-SECRET-43")
        File(root, "docs").mkdirs()
        File(root, "docs/readme.md").writeText("bonjour")
        Files.createSymbolicLink(File(root, "docs/leak").toPath(), File(outside, "secret.txt").toPath())
        Files.createSymbolicLink(File(root, "docs/linked").toPath(), File(outside, "deep").toPath())
        val e = Mentions.expand("lis @docs/", root)
        assertTrue("bonjour" in e.prompt)
        assertFalse("TOKEN-SECRET-42" in e.prompt)
        assertFalse("DEEP-SECRET-43" in e.prompt)
        assertFalse("docs/leak" in e.prompt)
        assertFalse("docs/linked" in e.prompt)
    }

    @Test fun specIsABuiltInThatWritesACahier() {
        val root = tmp.newFolder("spec")
        val all = Commands.list(root)
        assertTrue(all.any { it.name == "spec" && it.source == Commands.Source.BUILTIN })
        val r = Commands.resolve("/spec login", all) as Commands.Resolved.Prompt
        assertTrue(r.text, ".outlaw/specs/login/" in r.text)
        assertTrue("requirements.md" in r.text && "design.md" in r.text && "tasks.md" in r.text)
    }
}
