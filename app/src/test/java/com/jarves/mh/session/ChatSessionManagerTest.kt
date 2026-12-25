package com.jarves.mh.session

import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.Project
import com.jarves.mh.model.RuntimeEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 0.4 L5: [ChatSessionManager] — one run at a time app-wide, the shared queue, routing, m1. */
class ChatSessionManagerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val project = Project(id = "p1", name = "boutique", description = "", language = "ts")

    private fun manager(host: FakeSessionHost): ChatSessionManager {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        return ChatSessionManager(host, host, scope) { project, chatId, messages ->
            ChatSession(project, chatId, messages, host, scope, elapsed = { System.nanoTime() / 1_000_000 })
        }.also { host.manager = it }
    }

    private fun waitUntil(what: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!what() && System.currentTimeMillis() < until) Thread.sleep(10)
        assertTrue("timed out", what())
    }

    @Test fun oneRunAtATime_aQueuedMessageNeverStartsBesideTheRun() {
        val host = FakeSessionHost(tmp.root)
        val m = manager(host)
        val a = m.open(project, "c1", emptyList())
        a.startPrompt("Premier", emptyList())
        host.runtime.awaitPrompts(1)
        m.dispatch(RuntimeEvent.SessionStarted("s1"))
        val b = m.open(project, "c2", emptyList())
        assertTrue("waits behind another chat", m.enqueue(b, "Second", emptyList(), null))
        m.drain(preferred = b, anyChat = true)
        m.drain(anyChat = true)
        assertEquals(1, host.runtime.prompts.size)
        assertFalse(b.state.value.isRunning)
        assertSame(a, m.running.value)
        assertTrue(m.anyBusy)
    }

    @Test fun aMessageQueuedInTheRunningChat_isNotReportedAsWaitingBehindAnotherChat() {
        val host = FakeSessionHost(tmp.root)
        val m = manager(host)
        val a = m.open(project, "c1", emptyList())
        a.startPrompt("Premier", emptyList())
        host.runtime.awaitPrompts(1)
        assertFalse(m.enqueue(a, "Suite", emptyList(), null))
        assertNull(m.waitingBehind(a))
        m.dispatch(RuntimeEvent.SessionStarted("s1"))
        m.dispatch(RuntimeEvent.SessionCompleted("s1"))
        assertEquals(listOf("Premier", "Suite"), host.runtime.awaitPrompts(2))
        assertTrue(host.background.isEmpty())
    }

    @Test fun anAndroidBuildOrTerminal_holdsTheQueue_untilItEnds() {
        val host = FakeSessionHost(tmp.root)
        val m = manager(host)
        val a = m.open(project, "c1", emptyList())
        host.externalBusy = true
        m.enqueue(a, "Après le build", emptyList(), null)
        m.drain()
        assertTrue(host.runtime.prompts.isEmpty())
        host.externalBusy = false
        m.drain()
        assertEquals(listOf("Après le build"), host.runtime.awaitPrompts(1))
        assertTrue(host.background.isEmpty())
    }

    @Test fun theQueueSurvivesTheProcess_andDrainsIntoItsOwnChat_withoutNavigating() {
        val host = FakeSessionHost(tmp.root)
        host.online = false
        val first = manager(host)
        first.enqueue(first.open(project, "c2", emptyList()), "Hors ligne", emptyList(), null)
        assertTrue(host.queueJson!!.contains("Hors ligne"))
        // Process death: a new manager reads the saved queue; the person reopens chat 1.
        host.online = true
        val m = manager(host)
        m.open(project, "c1", emptyList())
        assertEquals(setOf("c2"), m.queuedChatIds("p1"))
        m.drain(anyChat = true)
        assertEquals(listOf("Hors ligne"), host.runtime.awaitPrompts(1))
        assertEquals("c1", m.active.value?.chatId)
        assertEquals("c2", m.running.value?.chatId)
        assertEquals(listOf("API Wave"), host.background)
        assertTrue(m.queuedChatIds("p1").isEmpty())
    }

    @Test fun drainWithoutAnyChat_leavesOtherChatsAlone() {
        val host = FakeSessionHost(tmp.root)
        val m = manager(host)
        m.enqueue(m.open(project, "c2", emptyList()), "Plus tard", emptyList(), null)
        m.open(project, "c1", emptyList())
        m.drain()
        assertTrue(host.runtime.prompts.isEmpty())
        assertEquals(setOf("c2"), m.queuedChatIds("p1"))
    }

    @Test fun aQueuedMessageOfADeletedChat_neverLeaves() {
        val host = FakeSessionHost(tmp.root)
        val m = manager(host)
        m.enqueue(m.open(project, "c9", emptyList()), "Orphelin", emptyList(), null)
        m.open(project, "c1", emptyList())
        m.forget("c9")
        m.drain(anyChat = true)
        assertTrue(host.runtime.prompts.isEmpty())
        assertTrue(host.background.isEmpty())
    }

    @Test fun sendNow_movesTheItemFirst() {
        val host = FakeSessionHost(tmp.root)
        host.online = false
        val m = manager(host)
        val a = m.open(project, "c1", emptyList())
        m.enqueue(a, "un", emptyList(), null)
        m.enqueue(a, "deux", emptyList(), null)
        val second = a.state.value.queuedFollowUps.last()
        assertEquals("deux", m.moveToFront(second.id)?.prompt)
        assertEquals(listOf("deux", "un"), a.state.value.queuedFollowUps.map { it.prompt })
        m.remove(second.id)
        assertEquals(listOf("un"), a.state.value.queuedFollowUps.map { it.prompt })
        assertNull(m.moveToFront("absent"))
    }

    @Test fun eventsWithoutATurn_goToTheChatOnScreen_andLateEventsToTheTurnOwner() {
        val host = FakeSessionHost(tmp.root)
        val m = manager(host)
        val a = m.open(project, "c1", emptyList())
        a.startPrompt("go", emptyList())
        host.runtime.awaitPrompts(1)
        m.dispatch(RuntimeEvent.SessionStarted("s1"))
        m.dispatch(RuntimeEvent.SessionCompleted("s1"))
        val b = m.open(project, "c2", emptyList())
        assertSame(a, m.turnOwner)
        m.dispatch(RuntimeEvent.AssistantDelta("s1", "tardif"))
        assertTrue(b.state.value.messages.none { it.text.contains("tardif") })
    }

    @Test fun closeAll_dropsEverySession_andSavesTranscripts() {
        val host = FakeSessionHost(tmp.root)
        val m = manager(host)
        m.open(project, "c1", listOf(ChatMessage(fromUser = true, text = "bonjour")))
        m.open(project, "c2", emptyList())
        m.closeAll()
        assertTrue(m.all().isEmpty())
        assertNull(m.active.value)
        assertNull(m.running.value)
        assertTrue(host.saved.getValue("c1").any { it.text == "bonjour" })
    }

    @Test fun afterAKill_theReopenedChatResumesInItsOwnSession() {
        val host = FakeSessionHost(tmp.root)
        // The transcript saved before the kill ends on the person's request (no answer yet).
        host.saved["c1"] = listOf(ChatMessage(fromUser = true, text = "Ajoute le panier"))
        val m = manager(host)
        val chat = m.open(project, "c1")
        chat.resumeInterruptedTask("Reprends")
        assertEquals(listOf("Reprends"), host.runtime.awaitPrompts(1))
        assertSame(chat, m.running.value)
        assertTrue(chat.state.value.messages.any { it.auto && it.text == "Reprends" })
    }

    /** beta2: « Reprendre » on Antigravity restarts agy (fresh connection) BEFORE the resumed turn starts. */
    @Test fun antigravityResumeRestartsAgyBeforeTheRetry() {
        val host = FakeSessionHost(tmp.root)
        host.app = host.app.copy(agentKind = com.jarves.mh.model.AgentKind.ANTIGRAVITY)
        host.saved["c1"] = listOf(ChatMessage(fromUser = true, text = "Ajoute le panier"))
        val m = manager(host)
        val chat = m.open(project, "c1")
        chat.update { it.copy(agentKind = com.jarves.mh.model.AgentKind.ANTIGRAVITY) }
        chat.resumeInterruptedTask("Reprends")
        assertEquals(listOf("Reprends"), host.runtime.awaitPrompts(1))
        assertEquals(listOf("fresh:manual resume", "start"), host.runtime.order.toList())
    }

    @Test fun otherEnginesResumeWithoutARestart() {
        val host = FakeSessionHost(tmp.root)
        host.saved["c1"] = listOf(ChatMessage(fromUser = true, text = "Ajoute le panier"))
        val m = manager(host)
        m.open(project, "c1").resumeInterruptedTask("Reprends")
        host.runtime.awaitPrompts(1)
        assertEquals(listOf("start"), host.runtime.order.toList())
    }

    // ---- N3 (RV-N MUST 2): a deleted queued mission leaves no ghost and blocks nobody.

    @Test fun dropQueued_removesOnlyThatChatsItems() {
        val host = FakeSessionHost(tmp.root)
        host.online = false
        val m = manager(host)
        m.enqueue(m.open(project, "c9", emptyList()), "Fantôme", emptyList(), null)
        m.enqueue(m.open(project, "c2", emptyList()), "Garde-moi", emptyList(), null)
        m.dropQueued("p1", "c9")
        assertEquals(listOf("c2"), m.queued.value.map { it.chatId })
        assertFalse(host.queueJson!!.contains("Fantôme"))
        assertTrue(host.queueJson!!.contains("Garde-moi"))
    }

    @Test fun anOrphanAtTheHeadOfTheQueue_doesNotBlockTheNextChat() {
        val host = FakeSessionHost(tmp.root)
        host.online = false
        val m = manager(host)
        // c9 was deleted (no title any more) but its item is still first in line.
        m.enqueue(m.open(project, "c9", emptyList()), "Orphelin", emptyList(), null)
        m.enqueue(m.open(project, "c2", emptyList()), "Suivant", emptyList(), null)
        m.forget("c9")
        m.open(project, "c1", emptyList())
        host.online = true
        m.drain(anyChat = true)
        assertEquals(listOf("Suivant"), host.runtime.awaitPrompts(1))
        assertEquals(listOf("API Wave"), host.background)
        assertEquals(listOf("c9"), m.queued.value.map { it.chatId })
    }

    // RV-N2 MUST 1: a deleted mission's queued run never starts inside its Undo window.

    @Test fun takeQueued_removesThatChatsItemsAtOnce_andEnqueueBringsThemBackInOrder() {
        val host = FakeSessionHost(tmp.root)
        host.online = false
        val m = manager(host)
        val c2 = m.open(project, "c2", emptyList())
        m.enqueue(c2, "Un", emptyList(), null)
        m.enqueue(m.open(project, "c1", emptyList()), "Autre", emptyList(), null)
        m.enqueue(c2, "Deux", emptyList(), null)
        val taken = m.takeQueued(project.id, "c2")
        assertEquals(listOf("Un", "Deux"), taken.map { it.prompt })
        assertEquals(listOf("Autre"), m.queued.value.map { it.prompt })
        assertTrue(c2.state.value.queuedFollowUps.isEmpty())
        taken.forEach(m::enqueue)
        assertEquals(listOf("Autre", "Un", "Deux"), m.queued.value.map { it.prompt })
        assertEquals(listOf("Un", "Deux"), c2.state.value.queuedFollowUps.map { it.prompt })
    }

    @Test fun aDeletedChat_neverDrains_neitherAsPreferredNorAsAnotherChat_butItsItemIsKept() {
        val host = FakeSessionHost(tmp.root)
        host.online = false
        val m = manager(host)
        val deletedChat = m.open(project, "c2", emptyList())
        m.enqueue(deletedChat, "Mission supprimée", emptyList(), null)
        host.deleted += "c2"
        m.open(project, "c1", emptyList())
        host.online = true
        m.drain(preferred = deletedChat, anyChat = true)
        m.drain(anyChat = true)
        assertTrue(host.runtime.prompts.isEmpty())
        assertFalse(deletedChat.state.value.isRunning)
        assertEquals(listOf("Mission supprimée"), m.queued.value.map { it.prompt })
        // Undo: no longer deleted, the same item leaves on the next drain.
        host.deleted -= "c2"
        m.drain(preferred = deletedChat, anyChat = true)
        assertEquals(listOf("Mission supprimée"), host.runtime.awaitPrompts(1))
    }
}
