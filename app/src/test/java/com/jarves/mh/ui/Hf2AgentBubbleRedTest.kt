package com.jarves.mh.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.data.AppPreferences
import com.jarves.mh.outlaw.agents.AgentBrief
import com.jarves.mh.outlaw.agents.AgentDelegation
import com.jarves.mh.outlaw.agents.AgentGlyph
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.delegatedTask
import com.jarves.mh.ui.myagents.agentStore
import com.jarves.mh.ui.myagents.dispatchDelegation
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * hf2 — Guest 15:41Z: he typed « salut » to his agent « Jules » and his own bubble showed the whole hidden brief
 * (connectors, persona, block docs, « Tâche : salut »). The person's bubble is what they typed; the brief is the
 * engine's. Red on 2.0.0-beta2 (470b64d5). Real MainViewModel, like KeyMaskAllPathsTest.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class Hf2AgentBubbleRedTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun userTexts(vm: MainViewModel): List<String> {
        val end = System.currentTimeMillis() + 5_000
        var texts = emptyList<String>()
        while (System.currentTimeMillis() < end) {
            idle()
            // The bubble once the turn started, or the queued card (« En file ») while it waits: both show the person's words.
            texts = vm.activeSession?.state?.value?.messages?.filter { it.fromUser }?.map { it.text }.orEmpty() +
                vm.sessions.queued.value.map { it.prompt }
            if (texts.isNotEmpty()) return texts
            Thread.sleep(50)
        }
        return texts
    }

    private fun assertNoBrief(where: String, all: List<String>) {
        assertTrue("$where: the person's bubble is there: $all", all.isNotEmpty())
        assertFalse("$where: the hidden brief reached the bubble: $all", all.any { it.contains("Tu es l’agent") || it.contains("Tâche :") || it.contains("outlaw-action") })
    }

    @Test fun groupMessage_bubbleIsTheMessageOnly() {
        val vm = MainViewModel(app); idle()
        vm.reachability.noteTraffic() // online: the message becomes a chat turn
        val store = agentStore(File(app.filesDir, "hf2-group-${System.nanoTime()}"))
        val ana = store.create("Ana", "Écrit les mails", AgentGlyph.BOT, AgentHue.INDIGO)
        // 0.1.1 groups: the group path is sendToGroup (one conversation, the person's words as the bubble).
        val groups = com.jarves.mh.outlaw.agents.AgentGroupStore(File(app.filesDir, "hf2-groups-${System.nanoTime()}"))
        val g = groups.create("Équipe", listOf(ana.id), "Équipe")!!
        assertEquals(1, com.jarves.mh.ui.myagents.sendToGroup(vm, store, groups, g, "Prépare le résumé de la semaine")); idle()
        val texts = userTexts(vm)
        assertNoBrief("group", texts)
        assertEquals(listOf("Prépare le résumé de la semaine"), texts)
        assertTrue("the free chat is named after the message, not the brief: ${vm.state.value.activeProject?.name}", vm.state.value.activeProject?.name?.contains("Tu es") == false)
        assertTrue("chat titles: ${vm.state.value.projectChats.map { it.title }}", vm.state.value.projectChats.none { it.title.contains("Tu es l’agent") })
    }

    @Test fun delegation_bubbleIsTheDelegatedMessageOnly() {
        val vm = MainViewModel(app); idle()
        vm.reachability.noteTraffic()
        val store = agentStore(File(app.filesDir, "hf2-deleg-${System.nanoTime()}"))
        store.create("Ana", "Écrit les mails", AgentGlyph.BOT, AgentHue.INDIGO)
        assertEquals(1, dispatchDelegation(vm, store, null, AgentDelegation(listOf("Ana"), "Relis le devis Wave"))); idle()
        val texts = userTexts(vm)
        assertNoBrief("delegation", texts)
        assertEquals(listOf("Relis le devis Wave"), texts)
    }

    private fun writeChat(projectId: String, chatId: String, messages: JSONArray) {
        val dir = File(File(app.filesDir, "chats"), projectId).apply { mkdirs() }
        File(dir, "$chatId.json").writeText(messages.toString())
    }

    private fun oldMessage(id: String, fromUser: Boolean, text: String) =
        JSONObject().put("id", id).put("fromUser", fromUser).put("text", text).put("createdAt", "2026-10-25T15:34:00Z").put("workedMillis", 0)

    @Test fun oldChatWithoutTheNewField_loadsAsBefore() {
        writeChat("hf2p", "old", JSONArray().put(oldMessage("u1", true, "Ajoute le panier")).put(oldMessage("a1", false, "C’est fait.")))
        val loaded = AppPreferences(app).loadMessages("hf2p", "old")
        assertEquals(listOf("Ajoute le panier", "C’est fait."), loaded.map { it.text })
        assertEquals(listOf(true, false), loaded.map { it.fromUser })
    }

    @Test fun anAgentBubbleSavedByBeta2_showsOnlyWhatWasTyped() {
        val store = agentStore(File(app.filesDir, "hf2-legacy-${System.nanoTime()}"))
        val jules = store.create("Jules", "Relecteur", AgentGlyph.BOT, AgentHue.INDIGO)
        val composed = "Connecteurs d’Outlaw : aucun\n" + AgentBrief.compose(jules, "", "salut")
        val delegated = AgentBrief.compose(jules, "", delegatedTask("Max", "Relis le devis"))
        writeChat("hf2p", "legacy", JSONArray().put(oldMessage("u1", true, composed)).put(oldMessage("a1", false, "Salut !")).put(oldMessage("u2", true, delegated)))
        val loaded = AppPreferences(app).loadMessages("hf2p", "legacy")
        assertEquals(listOf("salut", "Salut !", "Relis le devis"), loaded.map { it.text })
    }
}
