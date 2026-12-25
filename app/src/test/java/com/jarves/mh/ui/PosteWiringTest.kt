package com.jarves.mh.ui

import android.app.Application
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.data.AppPreferences
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectChat
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * N3: Poste's wiring into the view model (RV-N MUST 1, 2, 4) — the paths a pure PosteModel test cannot reach.
 * A run is made busy in project A the way a real turn starts (ChatSessionManager.onTurnStarted).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class PosteWiringTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val a = Project(id = "p-a", name = "Boutique", description = "", language = "Kotlin", slug = "boutique")
    private val b = Project(id = "p-b", name = "Site", description = "", language = "Kotlin", slug = "site")
    private val a1 = ProjectChat(id = "a1", title = "Panier")
    private val b1 = ProjectChat(id = "b1", title = "Accueil", updatedAtMillis = 2_000)
    private val b2 = ProjectChat(id = "b2", title = "Paiement", updatedAtMillis = 1_000)
    private lateinit var vm: MainViewModel
    /** Own store and factory: AppViewModels' factory is process-static and would pin this test's Application. */
    private val store = androidx.lifecycle.ViewModelStore()
    private var agentBefore: String = ""

    @Before fun setUp() {
        agentBefore = AppPreferences(app).agentKind
        AppPreferences(app).apply {
            agentKind = AgentKind.CLAUDE_CODE.stableId
            saveProjects(listOf(a, b))
            saveProjectChats(a.id, listOf(a1))
            saveProjectChats(b.id, listOf(b1, b2))
            saveMessages(b.id, b2.id, listOf(
                ChatMessage(id = "u1", fromUser = true, text = "Installe stripe dans le panier"),
                ChatMessage(id = "r1", fromUser = false, text = "C'est fait."),
            ))
        }
        vm = androidx.lifecycle.ViewModelProvider(store, androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory(app))[MainViewModel::class.java]
        idle()
        // Poste is on screen before any of its actions can run: its index has loaded.
        assertTrue("index loaded", settle { vm.poste.index.missions.value.size >= 3 })
    }

    /** Leaves nothing live behind for the next class (a fake turn, its queue, the global transcript hook). */
    @After fun tearDown() {
        vm.sessions.running.value?.let { vm.sessions.onTurnEnded(it) }
        vm.sessions.queued.value.forEach { vm.sessions.remove(it.id) }
        idle()
        com.jarves.mh.mission.TranscriptEvents.listener = null
        com.jarves.mh.mission.MissionProgress.clear()
        store.clear()
        com.jarves.mh.runtime.ChatRunNotice.clearChat()
        com.jarves.mh.runtime.ChatRunNotice.appPostsResults = false
        idle()
        AppPreferences(app).apply {
            agentKind = agentBefore
            queuedSends = ""
        }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Real time only (like RunOutlivesActivityTest): the looper clock is never advanced by this class. */
    private fun settle(until: () -> Boolean): Boolean {
        // Up to 30 s: the first Robolectric view model of a cold JVM on a loaded box is slow.
        repeat(1_200) {
            idle()
            if (until()) return true
            Thread.sleep(25)
        }
        return until()
    }

    /** Opens A and starts a turn in its chat, as the composer would. */
    private fun busyInA() {
        vm.openProject(a)
        idle()
        val s = vm.sessions.active.value!!
        s.update { it.copy(isRunning = true) }
        vm.sessions.onTurnStarted(s)
        idle()
        assertTrue(vm.state.value.agentBusy)
    }

    @Test fun aBriefForAnotherProjectWhileARunIsBusy_isRefusedOutLoud_andNothingIsCreated() {
        busyInA()
        vm.consumeToast()
        assertFalse("the composer keeps the brief", vm.startMission(b.id, "Refais la page d'accueil"))
        assertEquals(app.getString(R.string.n_brief_kept_busy, a.name), vm.state.value.toastMessage)
        assertEquals(listOf(b1.id, b2.id), AppPreferences(app).loadProjectChats(b.id).map { it.id })
        assertTrue(vm.sessions.queued.value.none { it.projectId == b.id || it.prompt == "Refais la page d'accueil" })
        assertEquals(a.id, vm.state.value.activeProject?.id)
    }

    @Test fun aBriefForTheBusyProject_isQueuedInANewMission() {
        busyInA()
        assertTrue(vm.startMission(a.id, "Ajoute des tests"))
        val q = vm.sessions.queued.value.single { it.prompt == "Ajoute des tests" }
        assertEquals(a.id, q.projectId)
        assertEquals("Ajoute des tests", q.prompt)
        assertTrue(q.chatId != a1.id)
    }

    @Test fun aRowTapOfAnotherProjectWhileBusy_showsTheTappedMission() {
        busyInA()
        vm.openChatFromNotification(b.id, b2.id)
        idle()
        assertEquals(b.id, vm.state.value.readOnlyProject?.id)
        assertEquals(b2.id, vm.state.value.readOnlyChatId)
    }

    @Test fun purgingAQueuedMission_dropsItsQueuedRun() {
        busyInA()
        assertTrue(vm.startMission(a.id, "Mission à supprimer"))
        val ghost = vm.sessions.queued.value.single { it.prompt == "Mission à supprimer" }.chatId!!
        // Back to A's first chat, then delete the queued one (Poste's menu → Undo window over).
        vm.purgeMission(a.id, ghost)
        idle()
        assertTrue(vm.sessions.queued.value.none { it.chatId == ghost })
        assertNull(vm.poste.index.get(ghost))
        assertFalse(AppPreferences(app).loadProjectChats(a.id).any { it.id == ghost })
    }

    @Test fun searchFindsAWordOnlyInAnOlderMessage() {
        val job = vm.viewModelScope.launch { vm.poste.state.collect {} }
        vm.poste.setSearch("stripe")
        assertTrue(settle { vm.poste.state.value.search?.results?.isNotEmpty() == true })
        val hit = vm.poste.state.value.search!!.results.single()
        assertEquals(b2.id, hit.missionId)
        assertTrue(hit.preview, hit.preview.contains("stripe"))
        job.cancel()
    }

    // ---- N4 (RV-N2) ----

    /** MUST 1: busy in A, a brief queued in a new mission, « Supprimer » on it, the run ends inside the Undo window. */
    @Test fun aDeletedQueuedMission_neverRunsInsideTheUndoWindow() {
        busyInA()
        val running = vm.sessions.running.value!!
        assertTrue(vm.startMission(a.id, "x"))
        val ghost = vm.sessions.queued.value.single { it.prompt == "x" }.chatId!!
        vm.deleteMission(a.id, ghost)
        assertTrue("its run left the queue at once", vm.sessions.queued.value.none { it.chatId == ghost })
        assertTrue(vm.isMissionDeleted(ghost))
        // The run ends inside the window and the queue drains, as onTurnEnded does after its 150 ms.
        vm.sessions.onTurnEnded(running)
        vm.sessions.drain(preferred = vm.sessions.session(ghost), anyChat = true)
        idle()
        assertNull("nothing runs", vm.sessions.running.value)
        val s = vm.sessions.session(ghost)
        assertTrue(s == null || (!s.state.value.isRunning && s.state.value.messages.none { it.fromUser && it.text == "x" }))
        // Belt: even an item put back by another path never starts while the tombstone stands.
        s?.let { vm.sessions.enqueue(it, "y", emptyList(), null) }
        vm.sessions.drain(preferred = s, anyChat = true)
        idle()
        assertNull(vm.sessions.running.value)
    }

    /** MUST 1, Undo: the run goes back in line for that mission (and leaves when nothing else runs, see ChatSessionManagerTest). */
    @Test fun undoOfADeletedQueuedMission_putsItsRunBackInLine() {
        busyInA()
        assertTrue(vm.startMission(a.id, "x"))
        val ghost = vm.sessions.queued.value.single { it.prompt == "x" }.chatId!!
        vm.deleteMission(a.id, ghost)
        assertTrue(vm.sessions.queued.value.none { it.chatId == ghost })
        vm.undoDeleteMission(a.id, ghost)
        idle()
        assertFalse(vm.isMissionDeleted(ghost))
        assertNull("the purge timer is gone", vm.purgeJobFor(ghost))
        assertEquals(ghost, vm.sessions.queued.value.single { it.prompt == "x" }.chatId)
    }

    /** SHOULD 1: delete → Undo → delete keeps ONE purge timer (the first one is cancelled). */
    @Test fun deleteUndoDelete_keepsOnePurgeTimer() {
        vm.deleteMission(b.id, b2.id)
        val first = vm.purgeJobFor(b2.id)!!
        vm.undoDeleteMission(b.id, b2.id)
        assertTrue(first.isCancelled)
        vm.deleteMission(b.id, b2.id)
        val second = vm.purgeJobFor(b2.id)!!
        assertTrue(first.isCancelled)
        assertTrue(second !== first && second.isActive)
        vm.undoDeleteMission(b.id, b2.id)
        idle()
    }

    /** SHOULD 2: a brief in the open project while its terminal command runs is refused before any chat exists. */
    @Test fun aBriefWhileTheProjectTerminalRuns_leavesNoEmptyMission() {
        vm.openProject(a)
        idle()
        val before = AppPreferences(app).loadProjectChats(a.id).map { it.id }
        vm._state.value = vm._state.value.copy(projectTerminalRunning = true)
        vm.consumeToast()
        // IH13b-3: the refusal is the ONLINE rule (offline the brief queues instead, RV-N3 SHOULD 4). Make that
        // precondition explicit rather than depending on the shared ReachabilityMonitor's live 204 probe / test order.
        vm.reachability.noteTraffic()
        assertTrue("precondition: online", vm.reachability.online.value)
        assertFalse(vm.startMission(a.id, "Lance les tests"))
        assertEquals(app.getString(R.string.an_wait_terminal_then_send), vm.state.value.toastMessage)
        assertEquals(before, AppPreferences(app).loadProjectChats(a.id).map { it.id })
        assertEquals(before.size, vm.state.value.projectChats.size)
        vm._state.value = vm._state.value.copy(projectTerminalRunning = false)
    }
}
