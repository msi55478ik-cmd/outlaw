package com.jarves.mh.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentDelegation
import com.jarves.mh.outlaw.agents.AgentGlyph
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.vault.VaultMask
import com.jarves.mh.ui.myagents.agentStore
import com.jarves.mh.ui.myagents.dispatchDelegation
import kotlinx.coroutines.flow.update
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
 * beta2 gauntlet code M3: a key pasted in ANY composer is masked before it reaches an engine — one test per path that
 * bypassed the chat composer's KeyPasteGuard in beta2 (home composer, Poste mission, groups, delegations,
 * edit-and-resend, queued follow-up). Real MainViewModel. Each path asserts the raw key is nowhere in the chat (messages,
 * queue, chat title, project name) and that the person is told where keys belong.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class KeyMaskAllPathsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private val key = "sk-ant-" + "api03-Zq7Lm2Np8Rt4Vx6Bc1Df3Gh5Jk9"
    private val withKey = "Voici ma clé $key, branche-la stp"

    private fun texts(vm: MainViewModel): List<String> {
        val s = vm.state.value
        return buildList {
            vm.activeSession?.state?.value?.messages?.forEach { add(it.text) }
            vm.sessions.queued.value.forEach { add(it.prompt) }
            s.projects.forEach { add(it.name) }
            s.projectChats.forEach { add(it.title) }
        }
    }

    /** Edit/resend and the chat's turn start run on the session's own scope: give them a few seconds to land. */
    private fun settle(vm: MainViewModel, until: (List<String>) -> Boolean) {
        val end = System.currentTimeMillis() + 8_000
        while (System.currentTimeMillis() < end) {
            idle()
            if (until(texts(vm))) return
            Thread.sleep(50)
        }
    }

    private fun assertMasked(vm: MainViewModel, where: String) {
        settle(vm) { all -> all.any { it.contains(VaultMask.MASK) } }
        val all = texts(vm)
        assertFalse("$where: the raw key reached the chat: $all", all.any { it.contains(key) })
        assertTrue("$where: the masked message is there: $all", all.any { it.contains(VaultMask.MASK) })
        assertEquals("$where: the person is told", app.getString(R.string.cb2_key_masked_toast), vm.state.value.toastMessage)
    }

    @Test fun homeComposerFreeChat() {
        val vm = MainViewModel(app); idle()
        assertTrue(vm.startFreeChat(withKey)); idle()
        assertMasked(vm, "home composer (free chat)")
    }

    @Test fun posteMissionInAProject() {
        val vm = MainViewModel(app); idle()
        assertTrue(vm.startFreeChat("Bonjour")); idle()
        val p = vm.state.value.activeProject?.id
        assertNotNull(p)
        vm.stopTask(); idle()
        // Code critic r9 S3: the stopped turn winds down first (as in editAndResend), else the new mission's send can be
        // queued behind it (« … travaille encore ») and the key-masked toast is replaced: a timing flake, not a leak.
        fun busy() = vm.sessions.anyBusy || vm.activeSession?.state?.value?.isRunning == true
        val end = System.currentTimeMillis() + 8_000
        while (busy() && System.currentTimeMillis() < end) { idle(); Thread.sleep(50) }
        assertFalse("the chat is idle before the mission (anyBusy=${vm.sessions.anyBusy})", busy())
        vm._state.update { it.copy(toastMessage = null) }
        assertTrue(vm.startMission(p!!, withKey)); idle()
        assertMasked(vm, "Poste mission")
    }

    @Test fun groupMessage() {
        val vm = MainViewModel(app); idle()
        val store = agentStore(File(app.filesDir, "km-group-${System.nanoTime()}"))
        val ana = store.create("Ana", "Écrit les mails", AgentGlyph.BOT, AgentHue.INDIGO)
        // 0.1.1 groups: the group path is sendToGroup (one conversation); the key is masked there too.
        val groups = com.jarves.mh.outlaw.agents.AgentGroupStore(File(app.filesDir, "km-groups-${System.nanoTime()}"))
        val g = groups.create("Équipe", listOf(ana.id), "Équipe")!!
        val started = com.jarves.mh.ui.myagents.sendToGroup(vm, store, groups, g, withKey); idle()
        assertEquals(1, started)
        assertMasked(vm, "group")
    }

    @Test fun delegation() {
        val vm = MainViewModel(app); idle()
        val store = agentStore(File(app.filesDir, "km-deleg-${System.nanoTime()}"))
        store.create("Ana", "Écrit les mails", AgentGlyph.BOT, AgentHue.INDIGO)
        val started = dispatchDelegation(vm, store, null, AgentDelegation(listOf("Ana"), withKey)); idle()
        assertEquals(1, started)
        assertMasked(vm, "delegation")
    }

    @Test fun editAndResend() {
        val vm = MainViewModel(app); idle()
        vm.reachability.noteTraffic() // online, so « Bonjour » becomes a chat turn there is something to edit
        assertTrue(vm.startFreeChat("Bonjour")); idle()
        vm.stopTask(); idle()
        // Edit is refused while the stopped turn winds down: wait until the chat is idle, as the person would.
        fun busy() = vm.sessions.anyBusy || vm.activeSession?.state?.value?.isRunning == true
        val end = System.currentTimeMillis() + 8_000
        while (busy() && System.currentTimeMillis() < end) { idle(); Thread.sleep(50) }
        assertFalse("the chat is idle before the edit (anyBusy=${vm.sessions.anyBusy}, state=${vm.state.value.agentKind})", busy())
        vm._state.update { it.copy(toastMessage = null) }
        val before = vm.activeSession?.state?.value?.messages?.map { Triple(it.fromUser, it.auto, it.checkpointId) }
        vm.editLastPrompt(withKey); idle()
        settle(vm) { all -> all.any { it.contains(VaultMask.MASK) } }
        assertTrue(
            "edit-and-resend went through (toast=${vm.state.value.toastMessage}, before=$before, kind=${vm.state.value.agentKind}, online=${vm.reachability.online.value})",
            texts(vm).any { it.contains(VaultMask.MASK) } || texts(vm).any { it.contains(key) },
        )
        assertMasked(vm, "edit-and-resend")
    }

    @Test fun queuedFollowUpWhileBusy() {
        val vm = MainViewModel(app); idle()
        assertTrue(vm.startFreeChat("Bonjour")); idle()
        vm._state.update { it.copy(androidBuildRunning = true, toastMessage = null) }
        vm.sendPrompt(withKey); idle()
        assertTrue("queued", vm.sessions.queued.value.isNotEmpty())
        // the toast after a queued send says it is queued; the masked text is what waits in the queue
        val all = texts(vm)
        assertFalse("queued follow-up: raw key in $all", all.any { it.contains(key) })
        assertTrue("queued follow-up: masked text queued", vm.sessions.queued.value.any { it.prompt.contains(VaultMask.MASK) })
    }

    /** Gauntlet round 2 (code M5): an agent task's title (the first line typed) is stored masked, whoever records it. */
    @Test fun agentTaskTitleIsStoredMasked() {
        val store = com.jarves.mh.outlaw.agents.PersonalAgentStore(java.io.File(app.filesDir, "r2-agents"))
        val a = store.create("Léa", "Assistante", com.jarves.mh.outlaw.agents.AgentGlyph.entries.first(), com.jarves.mh.outlaw.agents.AgentHue.entries.first())
        store.recordTask(a.id, com.jarves.mh.outlaw.agents.AgentTask("p", "c", withKey.take(80), 0L))
        val titles = store.all().single { it.id == a.id }.tasks.map { it.title }
        assertFalse("raw key in the stored task title: $titles", titles.any { it.contains(key.take(20)) })
        assertTrue(titles.single().contains(VaultMask.MASK))
    }
}
