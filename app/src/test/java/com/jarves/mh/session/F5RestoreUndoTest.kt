package com.jarves.mh.session

import com.jarves.mh.R
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.Project
import com.jarves.mh.runtime.CheckpointStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * AUDIT A P0 #2: « Restaurer ici » promised « Tu pourras aussi annuler cette restauration », but nothing exposed the
 * « Before restore » snapshot — only a toast. Red on beta 3: RestoreResult had no safety id and the chat no undo.
 */
class F5RestoreUndoTest {
    @get:Rule val tmp = TemporaryFolder()
    private val project = Project(id = "p1", name = "boutique", description = "", language = "ts")

    private fun waitUntil(what: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!what() && System.currentTimeMillis() < until) Thread.sleep(10)
        assertTrue("timed out", what())
    }

    @Test fun restoreResultNamesTheSnapshotThatUndoesIt() {
        val ws = tmp.newFolder("w")
        val store = CheckpointStore(tmp.newFolder("c"))
        File(ws, "a.txt").writeText("v1")
        val first = store.snapshot(ws, "v1")
        File(ws, "a.txt").writeText("v2")
        File(ws, "b.txt").writeText("new")
        val r = store.restore(first.id, ws)
        assertNotNull(r.safetyId)
        assertEquals("v1", File(ws, "a.txt").readText())
        assertFalse(File(ws, "b.txt").exists())
        store.restore(r.safetyId!!, ws)
        assertEquals("v2", File(ws, "a.txt").readText())
        assertEquals("new", File(ws, "b.txt").readText())
    }

    private fun session(host: FakeSessionHost, messages: List<ChatMessage>): ChatSession {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val manager = ChatSessionManager(host, host, scope) { p, chatId, m -> ChatSession(p, chatId, m, host, scope, elapsed = { System.nanoTime() / 1_000_000 }) }
        host.manager = manager
        return manager.open(project, "c1", messages)
    }

    @Test fun theChatOffersUndoAndUndoPutsTheFilesBack() {
        val host = FakeSessionHost(tmp.root)
        val ws = host.workspaceRoot(project)
        File(ws, "a.txt").writeText("v1")
        val cp = host.checkpointStore(project).snapshot(ws, "Before turn")
        File(ws, "a.txt").writeText("v2 by the agent")
        val user = ChatMessage(fromUser = true, text = "Ajoute le panier", checkpointId = cp.id)
        val chat = session(host, listOf(user, ChatMessage(fromUser = false, text = "Fait.")))

        chat.restoreCheckpoint(user.id)
        waitUntil { chat.state.value.restoreUndo != null }
        assertEquals("v1", File(ws, "a.txt").readText())
        assertEquals(1, chat.state.value.restoreUndo!!.count)

        chat.undoRestore()
        assertNull("the offer goes once used", chat.state.value.restoreUndo)
        waitUntil { File(ws, "a.txt").readText() == "v2 by the agent" }
        waitUntil { host.toasts.any { it.startsWith("str:${R.string.f5_restore_undone}") } }
    }

    @Test fun aNewMessageEndsTheOffer() {
        val host = FakeSessionHost(tmp.root)
        val ws = host.workspaceRoot(project)
        File(ws, "a.txt").writeText("v1")
        val cp = host.checkpointStore(project).snapshot(ws, "Before turn")
        File(ws, "a.txt").writeText("v2")
        val user = ChatMessage(fromUser = true, text = "Ajoute le panier", checkpointId = cp.id)
        val chat = session(host, listOf(user, ChatMessage(fromUser = false, text = "Fait.")))
        chat.restoreCheckpoint(user.id)
        waitUntil { chat.state.value.restoreUndo != null }
        chat.startPrompt("Continue", emptyList())
        assertNull(chat.state.value.restoreUndo)
    }

    @Test fun dismissKeepsTheRestore() {
        val host = FakeSessionHost(tmp.root)
        val ws = host.workspaceRoot(project)
        File(ws, "a.txt").writeText("v1")
        val cp = host.checkpointStore(project).snapshot(ws, "Before turn")
        File(ws, "a.txt").writeText("v2")
        val user = ChatMessage(fromUser = true, text = "x", checkpointId = cp.id)
        val chat = session(host, listOf(user))
        chat.restoreCheckpoint(user.id)
        waitUntil { chat.state.value.restoreUndo != null }
        chat.dismissRestoreUndo()
        assertNull(chat.state.value.restoreUndo)
        assertEquals("v1", File(ws, "a.txt").readText())
    }
}
