package com.jarves.mh.ui

import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.OutlawApplication
import com.jarves.mh.data.AppPreferences
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectChat
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.outlaw.run.EngineId
import com.jarves.mh.outlaw.run.EngineRecord
import com.jarves.mh.outlaw.run.FileRunJournal
import com.jarves.mh.outlaw.run.RunHostImpl
import com.jarves.mh.outlaw.run.RunService
import com.jarves.mh.outlaw.run.RunSpec
import com.jarves.mh.outlaw.run.RunState
import com.jarves.mh.outlaw.run.RunStatus
import com.jarves.mh.runtime.RuntimeExecutionService
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * H6a run ownership on the real view model and service: the Application owns the RunHost; a turn outlives its view
 * model (transcript and events), the foreground service is sticky while the host is live and keeps going when the
 * app is swiped away, and a chat turn that was live when the process died resumes in its own chat.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class H6aRunOwnershipTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val project = Project(id = "p-h6", name = "H6", description = "", language = "Kotlin", slug = "h6")
    private val chat = ProjectChat(id = "c-h6", title = "Tests")

    @After fun tearDown() {
        AppViewModels.resetForTest()
        RunService.resetForTest()
        // Nothing of one test's runs reaches the next: the host (and every chat scope under it) goes, and its journal.
        RunHostImpl.resetForTest()
        File(app.filesDir, "runs").deleteRecursively()
    }

    private fun settle(until: () -> Boolean): Boolean {
        repeat(240) {
            shadowOf(Looper.getMainLooper()).idle()
            if (until()) return true
            Thread.sleep(25)
        }
        return until()
    }

    /** Advances the main looper's clock (the scope's idle watcher uses delay on Main). */
    private fun settleTime(until: () -> Boolean): Boolean {
        repeat(60) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
            if (until()) return true
            Thread.sleep(10)
        }
        return until()
    }

    private fun savedAnswer(): String = AppPreferences(app).loadRecentMessages(project.id, chat.id).messages
        .filterNot { it.fromUser }.joinToString(" ") { it.text }

    @Test fun theApplicationOwnsTheRunHost() {
        assertTrue(app is OutlawApplication)
        val host = RunHostImpl.peek()!!
        assertTrue(host === RunHostImpl.get(app))
        assertTrue(host.scope.isActive)
    }

    @Test fun aViewModelClearedMidRun_theRunFinishes_andItsEventsReachTheNextViewModel() {
        AppViewModels.resetForTest()
        AppPreferences(app).apply { saveProjects(listOf(project)); saveProjectChats(project.id, listOf(chat)) }
        val vm = AppViewModels.main(app)
        shadowOf(Looper.getMainLooper()).idle()
        val session = vm.sessions.open(project, chat.id, emptyList())
        session.update { it.copy(isRunning = true) }
        vm.sessions.onTurnStarted(session)
        val runId = vm.sessions.runIdOf(chat.id)!!
        vm.sessions.dispatch(RuntimeEvent.SessionStarted("s1"))
        vm.sessions.dispatch(RuntimeEvent.AssistantDelta("s1", "Je lance npm test"))
        val host = vm.runHost.host
        assertEquals(RunState.RUNNING, host.status(runId)!!.state)

        // The view model is cleared while the turn runs (its store goes away).
        AppViewModels.resetForTest()
        assertFalse(vm.viewModelScope.isActive)
        assertTrue("the turn's scope is the RunHost's, it lives on", vm.runHost.chatScope.isActive)

        vm.sessions.dispatch(RuntimeEvent.AssistantDelta("s1", " … 42 tests OK."))
        vm.sessions.dispatch(RuntimeEvent.SessionCompleted("s1"))
        assertTrue("transcript written after the view model was cleared: " + savedAnswer(), settle { "42 tests OK" in savedAnswer() })
        assertTrue(settle { host.status(runId)!!.state == RunState.DONE })

        // The next view model reads the whole run from the RunHost, exactly once and in order.
        val next = AppViewModels.main(app)
        assertNotSame(vm, next)
        val events = runBlocking { withTimeout(5_000) { next.runHost.host.events(runId).toList() } }
        assertEquals((1L..events.size).toList(), events.map { it.seq })
        assertTrue(events.any { (it.event as? RuntimeEvent.AssistantDelta)?.text?.contains("42 tests OK") == true })
        assertTrue(events.last().event is RuntimeEvent.SessionCompleted)
        // Idle again: the cleared view model's scope is gone too.
        assertTrue(settleTime { !vm.runHost.chatScope.isActive })
    }

    @Test fun theServiceIsStickyWhileTheHostIsLive_keepsGoingWhenSwipedAway_andStopsWhenIdle() {
        val started = mutableListOf<Intent>()
        RunService.starter = { _, intent, _ -> started += intent }
        val host = RunHostImpl.get(app)
        RunService.bind(app, host)
        val id = host.track(RunSpec("", EngineId.CLAUDE_CODE, "p", "c", "go", ProjectApprovalMode.DEMANDER))
        assertTrue(RunService.hostLive)
        assertEquals(RunService.ACTION_HOST, started.last().action)

        val controller = Robolectric.buildService(RuntimeExecutionService::class.java, started.last()).create()
        val service = controller.get()
        assertEquals(android.app.Service.START_STICKY, service.onStartCommand(started.last(), 0, 1))
        assertTrue("foreground", shadowOf(service).isForegroundStopped.not() && shadowOf(service).lastForegroundNotification != null)
        service.onTaskRemoved(Intent())
        assertFalse("swiped away: keeps going", shadowOf(service).isStoppedBySelf)

        host.record(id, RuntimeEvent.SessionCompleted("s"))
        assertFalse(RunService.hostLive)
        assertEquals(RunService.ACTION_HOST_IDLE, started.last().action)
        assertEquals(android.app.Service.START_NOT_STICKY, service.onStartCommand(started.last(), 0, 2))
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test fun aStickyRestartWithNothingLive_stopsAtOnce() {
        RunService.resetForTest()
        val service = Robolectric.buildService(RuntimeExecutionService::class.java).create().get()
        assertEquals(android.app.Service.START_NOT_STICKY, service.onStartCommand(null, 0, 1))
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test fun processDeath_aLiveChatTurnResumesInItsOwnChat_withTheResumePrompt_neverTheOriginalOne() {
        AppViewModels.resetForTest()
        AppPreferences(app).apply { saveProjects(listOf(project)); saveProjectChats(project.id, listOf(chat)) }
        // What the previous process left: a Claude turn that the engine had acknowledged.
        val j = FileRunJournal(File(app.filesDir, "runs"))
        val spec = RunSpec("run-old", EngineId.CLAUDE_CODE, project.id, chat.id, "Ajoute la page panier", ProjectApprovalMode.DEMANDER)
        j.saveStatusNow(RunStatus(spec, RunState.RUNNING, step = 2, lastSeq = 5))
        j.saveEngine("run-old", EngineRecord("claude-conv", promptAcknowledged = true, chatTurn = true))

        // The next process: the Application recovers before any activity.
        val host = RunHostImpl.install(app)
        var broughtUp = false
        host.onChatRecoveries = { broughtUp = true }
        host.recoverOnProcessStart(app)
        assertTrue(broughtUp)
        assertEquals(RunState.QUEUED, host.status("run-old")!!.state)

        val vm = AppViewModels.mainInBackground(app)
        assertTrue(settle {
            vm.sessions.queued.value.any { it.chatId == chat.id } ||
                vm.sessions.session(chat.id)?.state?.value?.messages?.any { it.fromUser } == true
        })
        val prompts = vm.sessions.queued.value.filter { it.chatId == chat.id }.map { it.prompt } +
            vm.sessions.session(chat.id)?.state?.value?.messages.orEmpty().filter { it.fromUser }.map { it.text }
        assertTrue(prompts.toString(), app.getString(com.jarves.mh.R.string.run_resume_prompt) in prompts) // RV-H6a SHOULD 3: localized
        assertFalse("the acknowledged prompt is never sent again", "Ajoute la page panier" in prompts)
        // The resumed turn IS the old run: the chat tracks it, and no second run was made for this chat.
        assertEquals("run-old", host.trackedRun(chat.id))
        assertTrue(host.runs.value.none { it.spec.chatId == chat.id && it.spec.runId != "run-old" })
        assertFalse(AppViewModels.attached)
    }

    @Test fun rvN3Should1_aRunningMissionIsNotDeleted() {
        AppViewModels.resetForTest()
        AppPreferences(app).apply { saveProjects(listOf(project)); saveProjectChats(project.id, listOf(chat)) }
        val vm = AppViewModels.main(app)
        shadowOf(Looper.getMainLooper()).idle()
        val session = vm.sessions.open(project, chat.id, emptyList())
        session.update { it.copy(isRunning = true) }
        vm.sessions.onTurnStarted(session)
        assertFalse(vm.deleteMission(project.id, chat.id))
        vm.sessions.dispatch(RuntimeEvent.SessionStarted("s"))
        vm.sessions.dispatch(RuntimeEvent.SessionCompleted("s"))
        assertTrue(settle { vm.sessions.running.value == null })
        assertTrue("an idle mission is deleted as before", vm.deleteMission(project.id, chat.id))
        vm.undoDeleteMission(project.id, chat.id)
    }

    /** What the previous process left: a chat turn the engine had acknowledged, live when the process died. */
    private fun leftByTheDeadProcess(engine: EngineId, projectId: String = project.id) {
        val j = FileRunJournal(File(app.filesDir, "runs"))
        val spec = RunSpec("run-old", engine, projectId, chat.id, "Ajoute la page panier", ProjectApprovalMode.DEMANDER)
        j.saveStatusNow(RunStatus(spec, RunState.RUNNING, step = 2, lastSeq = 5))
        j.saveEngine("run-old", EngineRecord("run-old", promptAcknowledged = true, chatTurn = true))
    }

    @Test fun rvH6aMust1_aNativeOutlawChatTurn_resumesInItsOwnChat_likeEveryChatTurn() {
        AppViewModels.resetForTest()
        AppPreferences(app).apply { saveProjects(listOf(project)); saveProjectChats(project.id, listOf(chat)) }
        leftByTheDeadProcess(EngineId.OUTLAW) // h1b: AgentKind.OUTLAW -> EngineId.OUTLAW
        val host = RunHostImpl.install(app)
        var broughtUp = false
        host.onChatRecoveries = { broughtUp = true }
        host.recoverOnProcessStart(app)
        assertTrue("routed by origin (a chat turn), not by engine", broughtUp)

        val vm = AppViewModels.mainInBackground(app)
        assertTrue(settle {
            vm.sessions.queued.value.any { it.chatId == chat.id } ||
                vm.sessions.session(chat.id)?.state?.value?.messages?.any { it.fromUser } == true
        })
        assertEquals("run-old", host.trackedRun(chat.id))
    }

    @Test fun rvH6aMust1_aChatTurnWhoseProjectIsGone_endsFailed_theServiceStops_andItNeverComesBack() {
        AppViewModels.resetForTest()
        RunService.starter = { _, _, _ -> }
        AppPreferences(app).apply { saveProjects(listOf(project)); saveProjectChats(project.id, listOf(chat)) }
        leftByTheDeadProcess(EngineId.CLAUDE_CODE, projectId = "p-deleted")
        val host = RunHostImpl.install(app)
        RunService.bind(app, host)
        host.onChatRecoveries = { }
        host.recoverOnProcessStart(app)
        assertTrue(RunService.hostLive)

        AppViewModels.mainInBackground(app)
        assertTrue(settle { host.status("run-old")?.state == RunState.FAILED })
        assertEquals(host.texts.interruptedByRestart, host.status("run-old")!!.detail)
        assertFalse(host.hasLiveWork)
        assertFalse("the foreground service and its wake lock end", RunService.hostLive)
        assertTrue("persisted: the next process start recovers nothing",
            RunHostImpl(FileRunJournal(File(app.filesDir, "runs"))).loadOnStart().isEmpty())
    }

    @Test fun rvH6aMust1_noProjectsWithinTheWait_theRecoveryEndsFailed() {
        AppViewModels.resetForTest()
        RunService.starter = { _, _, _ -> }
        leftByTheDeadProcess(EngineId.CLAUDE_CODE)
        val host = RunHostImpl.install(app)
        RunService.bind(app, host)
        host.onChatRecoveries = { }
        host.recoverOnProcessStart(app)
        AppViewModels.mainInBackground(app) // no project was ever saved: the 30 s wait expires
        var ok = false
        repeat(80) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
            if (host.status("run-old")?.state == RunState.FAILED) { ok = true; return@repeat }
            Thread.sleep(5)
        }
        assertTrue(ok)
        assertFalse(host.hasLiveWork)
        assertFalse(RunService.hostLive)
    }

    @Test fun rvH6aShould5_aRefusedForegroundStart_doesNotLeaveTheHostMarkedLive() {
        RunService.resetForTest()
        var calls = 0
        RunService.starter = { _, _, _ -> calls++; if (calls == 1) throw IllegalStateException("ForegroundServiceStartNotAllowedException") }
        RunService.onLive(app, true)
        assertFalse("refused: not live, so the next change tries again", RunService.hostLive)
        RunService.onLive(app, true)
        assertEquals(2, calls)
        assertTrue(RunService.hostLive)
    }
}
