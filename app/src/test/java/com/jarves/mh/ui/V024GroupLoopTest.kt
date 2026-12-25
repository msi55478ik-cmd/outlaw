package com.jarves.mh.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.PromptWrap
import com.jarves.mh.outlaw.agents.AgentGlyph
import com.jarves.mh.outlaw.agents.AgentGroupStore
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.BuzzRoom
import com.jarves.mh.outlaw.agents.GroupRooms
import com.jarves.mh.ui.myagents.agentStore
import com.jarves.mh.ui.myagents.onGroupTurnEnded
import com.jarves.mh.ui.myagents.sendToGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * 0.2.4 (Guest 5 nov. 14:12, « les agents s'arrêtent après chaque tour… la conversation n'est pas continue »): in the app,
 * a group's message starts ONE member's turn carrying the Buzz room; when that turn ends, the next member's turn starts by
 * itself with what was just said, so the members answer each other. RED before: every member was queued at once with the
 * same message and nothing followed the last one.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class V024GroupLoopTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun prompts(vm: MainViewModel, atLeast: Int): List<Pair<String, PromptWrap?>> {
        val end = System.currentTimeMillis() + 5_000
        var out = emptyList<Pair<String, PromptWrap?>>()
        while (System.currentTimeMillis() < end) {
            idle()
            out = vm.activeSession?.state?.value?.messages?.filter { it.fromUser }?.map { it.text to it.brief }.orEmpty() +
                vm.sessions.queued.value.filter { it.chatId == vm.state.value.activeChatId }.map { it.prompt to it.wrap }
            if (out.size >= atLeast) return out
            Thread.sleep(50)
        }
        return out
    }

    @Test fun oneTurnThenTheNextMemberAnswersByItself() {
        val vm = MainViewModel(app); idle()
        vm.reachability.noteTraffic()
        val dir = File(app.filesDir, "v024-loop-${System.nanoTime()}")
        val store = agentStore(dir)
        val fizz = store.create("Fizz", "Idées", AgentGlyph.BOT, AgentHue.INDIGO)
        val honey = store.create("Honey", "Écriture", AgentGlyph.BOT, AgentHue.INDIGO)
        val groups = AgentGroupStore(dir)
        val g = groups.create("Ruche", listOf(fizz.id, honey.id), "x")!!
        val rooms = GroupRooms()

        assertEquals("one member's turn, not all at once", 1, sendToGroup(vm, store, groups, g, "On fait quoi samedi ?", rooms))
        val first = prompts(vm, 1)
        assertEquals(1, first.size)
        assertEquals("On fait quoi samedi ?", first.single().first)
        val w1 = first.single().second!!
        assertTrue("the room reaches the engine", w1.before.contains(BuzzRoom.MARK) && w1.before.contains("discussion de groupe"))

        // the first member's answer lands, its turn ends: the other member's turn starts by itself, with that answer.
        val thread = groups.all().single { it.id == g.id }.thread!!
        vm.activeSession!!.update { it.copy(messages = it.messages + ChatMessage(fromUser = false, text = "Pique-nique au parc ? 🧺")) }
        assertEquals(1, onGroupTurnEnded(vm, store, groups, thread.projectId, thread.chatId, completed = true, rooms = rooms))
        val all = prompts(vm, 2)
        assertEquals(2, all.size)
        val w2 = all[1].second!!
        assertTrue("silent: no second bubble for the person", w2.silent)
        assertNotEquals(w1.speaker, w2.speaker)
        assertTrue("it sees what was just said", w2.before.contains("Pique-nique au parc ?"))
    }
}
