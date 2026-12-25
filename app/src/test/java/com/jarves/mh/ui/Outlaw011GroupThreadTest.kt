package com.jarves.mh.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.AutoKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.PromptWrap
import com.jarves.mh.outlaw.agents.AgentGlyph
import com.jarves.mh.outlaw.agents.AgentGroupStore
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.GroupThread
import com.jarves.mh.ui.myagents.agentStore
import com.jarves.mh.ui.myagents.sendToGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * Outlaw 0.1.1 groups (Guest 31 Oct, screen recording: group « Jules, Mariner et Opal », « salut » → a 1:1 chat with Astra,
 * not even a member, the message « En file d'attente » behind itself, only Astra answered; « il n'y a pas de canal de
 * groupe »). A group is ONE conversation: one bubble for the person, every member answers in turn there, signed; no
 * non-member, no member's 1:1 chat touched, no second conversation. Real MainViewModel (like Hf2AgentBubbleRedTest).
 * RED on 8d521352 (sendToGroup did not exist; the group fanned out into one new chat per member).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class Outlaw011GroupThreadTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Every prompt of the open chat, started (its message) or waiting (the queue), with its wrap. */
    private fun prompts(vm: MainViewModel): List<Pair<String, PromptWrap?>> {
        val end = System.currentTimeMillis() + 5_000
        var out = emptyList<Pair<String, PromptWrap?>>()
        while (System.currentTimeMillis() < end) {
            idle()
            out = vm.activeSession?.state?.value?.messages?.filter { it.fromUser }?.map { it.text to it.brief }.orEmpty() +
                vm.sessions.queued.value.filter { it.chatId == vm.state.value.activeChatId }.map { it.prompt to it.wrap }
            if (out.size >= 3) return out
            Thread.sleep(50)
        }
        return out
    }

    @Test fun oneMessage_oneThread_everyMemberAnswers_noNonMember_noOneToOneTouched() {
        val vm = MainViewModel(app); idle()
        vm.reachability.noteTraffic()
        val dir = File(app.filesDir, "o11-group-${System.nanoTime()}")
        val store = agentStore(dir)
        val jules = store.create("Jules", "Code", AgentGlyph.BOT, AgentHue.INDIGO)
        val mariner = store.create("Mariner", "Tests", AgentGlyph.BOT, AgentHue.INDIGO)
        val opal = store.create("Opal", "Design", AgentGlyph.BOT, AgentHue.INDIGO)
        val astra = store.create("Astra", "Hors groupe", AgentGlyph.BOT, AgentHue.INDIGO)
        val groups = AgentGroupStore(dir)
        val g = groups.create("Jules, Mariner et Opal", listOf(jules.id, mariner.id, opal.id), "x")!!

        // 0.2.4 (Guest 5 nov. 14:12, Buzz room loop): one member's turn now; the next ones start as each turn ends
        // (V024GroupLoopTest), so the members answer each other instead of all taking the same message at once.
        assertEquals("the first member's turn left", 1, sendToGroup(vm, store, groups, g, "salut")); idle()
        val all = prompts(vm)
        val visible = all.filter { it.second?.silent != true }
        assertEquals("one bubble for the person: $all", listOf("salut"), visible.map { it.first })
        assertEquals("a member of the group opens", listOf(jules.id), all.map { it.second?.speaker })
        assertFalse("never a non-member", all.any { it.second?.speaker == astra.id })
        assertTrue("the group framing reaches each member's engine", all.all { it.second?.before?.contains("discussion de groupe") == true })

        val thread = groups.all().single { it.id == g.id }.thread
        assertNotNull("the group's conversation is recorded", thread)
        assertEquals(vm.state.value.activeProject?.id, thread!!.projectId)
        assertEquals(vm.state.value.activeChatId, thread.chatId)
        assertTrue("members' own chats untouched", store.all().all { it.tasks.isEmpty() })
        assertTrue("no silent copy shows as « En attente »", GroupThread.visibleQueue(vm.sessions.queued.value) { it.wrap }.isEmpty())

        // A second message goes to the SAME conversation: no new chat.
        val chatsBefore = vm.state.value.projectChats.size
        assertEquals("taken in while the room talks", 1, sendToGroup(vm, store, groups, groups.all().single { it.id == g.id }, "et maintenant ?")); idle()
        assertEquals("same conversation", thread.chatId, vm.state.value.activeChatId)
        assertEquals("no new conversation", chatsBefore, vm.state.value.projectChats.size)
        assertTrue("members' own chats still untouched", store.all().all { it.tasks.isEmpty() })
    }

    @Test fun typedInTheGroupThread_theComposerReachesEveryMember() {
        val vm = MainViewModel(app); idle()
        vm.reachability.noteTraffic()
        val dir = File(app.filesDir, "o11-group-router-${System.nanoTime()}")
        val store = agentStore(dir)
        val a = store.create("Jules", "Code", AgentGlyph.BOT, AgentHue.INDIGO)
        val b = store.create("Opal", "Design", AgentGlyph.BOT, AgentHue.INDIGO)
        val groups = AgentGroupStore(dir)
        val g = groups.create("Duo", listOf(a.id, b.id), "x")!!
        assertEquals(1, sendToGroup(vm, store, groups, g, "salut")); idle()
        var routed = 0
        vm.groupRouter = { p, c, prompt -> groups.groupOfChat(p, c)?.let { gg -> routed++; sendToGroup(vm, store, groups, gg, prompt) > 0 } ?: false }
        vm.sendPrompt("deuxième"); idle()
        assertEquals("the composer's message went to the group", 1, routed)
    }

    @Test fun answersAreSignedByTheMemberWhoseTurnRan() {
        val w = { id: String, silent: Boolean -> PromptWrap("brief ", speaker = id, silent = silent) }
        val msgs = listOf(
            ChatMessage(id = "u1", fromUser = true, text = "salut", brief = w("A", false)),
            ChatMessage(id = "r1", fromUser = false, text = "Salut, c'est Jules"),
            ChatMessage(id = "u2", fromUser = true, text = "salut", brief = w("B", true), auto = true, autoKind = AutoKind.GROUP_TURN),
            ChatMessage(id = "r2", fromUser = false, text = "Mariner ici"),
            ChatMessage(id = "u3", fromUser = true, text = "salut", brief = w("C", true), auto = true, autoKind = AutoKind.GROUP_TURN),
            ChatMessage(id = "r3", fromUser = false, text = "Opal aussi"),
        )
        assertEquals(mapOf("r1" to "A", "r2" to "B", "r3" to "C"), GroupThread.speakers(msgs))
        val names = mapOf("A" to "Jules", "B" to "Mariner")
        val soFar = GroupThread.soFar(msgs.take(4), names::get)!!
        assertTrue(soFar, soFar.contains("Jules : Salut, c'est Jules") && soFar.contains("Mariner : Mariner ici"))
    }

    @Test fun theSpeakerAndTheSilenceSurviveThePhoneKillingOutlaw() {
        val wrap = PromptWrap("b", "a", speaker = "agent-1", silent = true)
        assertEquals(wrap, PromptWrap.fromJson(wrap.toJson()))
        assertEquals(PromptWrap("b"), PromptWrap.fromJson(PromptWrap("b").toJson()))
    }

    @Test fun theGroupRemembersItsOneConversation() {
        val dir = File(app.filesDir, "o11-group-store-${System.nanoTime()}")
        val groups = AgentGroupStore(dir)
        val g = groups.create("Trio", listOf("a", "b", "c"), "x")!!
        groups.recordThread(g.id, "p1", "c1")
        assertEquals("Trio", AgentGroupStore(dir).groupOfChat("p1", "c1")?.name)
        assertEquals(null, AgentGroupStore(dir).groupOfChat("p1", "c2"))
        groups.update(g.id, "Trio 2", listOf("a", "b"))
        assertEquals("an edit keeps the conversation", "c1", groups.all().single().thread?.chatId)
    }
}
