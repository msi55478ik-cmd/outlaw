package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * IH27 (RV-IH26 N-1): a restart crash end is recognised by the stable end code stored with the run, not by UI text; a
 * run saved by 1.2.1 (straight ' text) or by 1.2.2 (’ text), which has no code, is still recognised.
 */
class Ih27RestartEndCodeTest {
    /** The French texts as the 1.2.2+ resources give them (typographic ’). */
    private val fr = RunTexts(
        interruptedByRestart = "Interrompue par un redémarrage",
        resumeImpossible = "Reprise impossible après le redémarrage d’Outlaw",
    )
    private val en = RunTexts(
        interruptedByRestart = "Interrupted by a restart",
        resumeImpossible = "Could not resume after Outlaw restarted",
    )

    private fun st(detail: String, code: String? = null) = RunStatus(
        RunSpec("sched-x", EngineId.OUTLAW, "p", "c", "x", ProjectApprovalMode.AUTO, emptySet()),
        RunState.FAILED, detail = detail, stopReason = StopReason.CRASH, endCode = code,
    )

    @Test fun aStatusSavedBy121WithAStraightApostropheIsStillARestartEnd() {
        assertTrue(ScheduleWiring.isRestartEnd(st("Reprise impossible après le redémarrage d'Outlaw"), fr))
        assertTrue(ScheduleWiring.isRestartEnd(st("Interrompue par un redémarrage"), fr))
    }

    @Test fun aStatusSavedBy122WithTheTypographicApostropheIsStillARestartEnd() {
        assertTrue(ScheduleWiring.isRestartEnd(st("Reprise impossible après le redémarrage d’Outlaw"), fr))
    }

    @Test fun a123StatusIsKeyedOnItsEndCodeWhateverTheWords() {
        // Another locale, and an undelivered-messages suffix on the detail: the code still decides.
        assertTrue(ScheduleWiring.isRestartEnd(st("Could not resume after Outlaw restarted · 2 message(s) not delivered", RunEndCode.RESTART_RESUME_IMPOSSIBLE), fr))
        assertTrue(ScheduleWiring.isRestartEnd(st("Interrompue par un redémarrage", RunEndCode.RESTART_INTERRUPTED), en))
    }

    @Test fun anEngineErrorIsNeverARestartEnd() {
        assertFalse(ScheduleWiring.isRestartEnd(st("clé refusée"), fr))
        assertFalse(ScheduleWiring.isRestartEnd(st(""), RunTexts(interruptedByRestart = "", resumeImpossible = "")))
        // A code that is not a restart code wins over words that look like one.
        assertFalse(ScheduleWiring.isRestartEnd(st(fr.resumeImpossible, "engine_error"), fr))
    }

    @Test fun theEndCodeSurvivesTheJournalAndAnOldJournalHasNone() {
        val coded = st(fr.interruptedByRestart, RunEndCode.RESTART_INTERRUPTED)
        assertEquals(RunEndCode.RESTART_INTERRUPTED, RunCodec.decodeStatus(JSONObject(RunCodec.encodeStatus(coded).toString())).endCode)
        val legacy = RunCodec.encodeStatus(st("Reprise impossible après le redémarrage d'Outlaw")).apply { remove("code") }
        val back = RunCodec.decodeStatus(JSONObject(legacy.toString()))
        assertNull(back.endCode)
        assertTrue(ScheduleWiring.isRestartEnd(back, fr))
    }

    /** The host stamps the code on both restart ends (source convention, as Ih26QuickProjectCleanupTest). */
    /**
     * IH28 (RV-IH27 NIT-4): behavioural, through RunHostImpl's two restart ends (it used to grep the source): a second host
     * on the same journal is the next process. The stored code is asserted live and after a reload of status.json, and
     * ScheduleWiring recognises it with blank texts (so by the code, not by the words).
     */
    @Test fun theHostStampsTheRestartCodes() = runBlocking {
        val blank = RunTexts(interruptedByRestart = "", resumeImpossible = "")

        // 1. RUNNING at process death, the engine cannot resume it -> RESTART_RESUME_IMPOSSIBLE.
        val a = tmp.newFolder("a")
        val s1 = scope(); val h1 = RunHostImpl(FileRunJournal(a), s1); val e1 = Engine(); h1.register(e1)
        h1.submit(spec("r1"))
        waitUntil { e1.starts.size == 1 && h1.status("r1")?.state == RunState.RUNNING }
        e1.emit("r1", RuntimeEvent.SessionStarted("s"))
        s1.cancel()
        val h2 = RunHostImpl(FileRunJournal(a), scope()); val e2 = Engine(resumes = false); h2.register(e2)
        h2.applyRecovery(h2.loadOnStart())
        waitUntil { h2.status("r1")?.state == RunState.FAILED }
        assertEquals(1, e2.resumeCalls.size)
        assertEquals(RunEndCode.RESTART_RESUME_IMPOSSIBLE, h2.status("r1")!!.endCode)
        assertTrue(ScheduleWiring.isRestartEnd(h2.status("r1")!!, blank))
        waitUntil { FileRunJournal(a).loadNow().single { it.spec.runId == "r1" }.endCode == RunEndCode.RESTART_RESUME_IMPOSSIBLE }

        // 2. Recovered, nobody claims it within the window -> abandoned FAILED with RESTART_INTERRUPTED.
        val b = tmp.newFolder("b")
        val s3 = scope(); val h3 = RunHostImpl(FileRunJournal(b), s3); val e3 = Engine(); h3.register(e3)
        h3.submit(spec("r2"))
        waitUntil { e3.starts.size == 1 && h3.status("r2")?.state == RunState.RUNNING }
        e3.emit("r2", RuntimeEvent.SessionStarted("s"))
        s3.cancel()
        val h4 = RunHostImpl(FileRunJournal(b), scope(), recoveryClaimMs = 300)
        assertFalse("no chat turn to hand over", h4.recover())
        waitUntil { h4.status("r2")?.state == RunState.FAILED }
        assertEquals(RunEndCode.RESTART_INTERRUPTED, h4.status("r2")!!.endCode)
        assertTrue(ScheduleWiring.isRestartEnd(h4.status("r2")!!, blank))
        waitUntil { FileRunJournal(b).loadNow().single { it.spec.runId == "r2" }.endCode == RunEndCode.RESTART_INTERRUPTED }
    }

    @get:Rule val tmp = TemporaryFolder()
    private val scopes = mutableListOf<CoroutineScope>()

    @After fun tearDown() { scopes.forEach { it.cancel() } }

    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }

    private fun spec(id: String) = RunSpec(id, EngineId.OUTLAW, "p", "c-$id", "Ajoute un test", ProjectApprovalMode.DEMANDER)

    private fun waitUntil(what: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!what() && System.currentTimeMillis() < until) Thread.sleep(5)
        assertTrue("timed out", what())
    }

    /** A scripted engine (as RunHostImplTest's): starts give a session id; resume answers [resumes]. */
    private class Engine(private val resumes: Boolean = true) : EngineAdapter {
        override val id: EngineId = EngineId.OUTLAW
        val starts = CopyOnWriteArrayList<String>()
        val resumeCalls = CopyOnWriteArrayList<String>()
        private val emits = ConcurrentHashMap<String, suspend (RuntimeEvent) -> Unit>()
        override suspend fun start(spec: RunSpec, emit: suspend (RuntimeEvent) -> Unit): String {
            starts += spec.runId; emits[spec.runId] = emit; return "sess-" + spec.runId
        }
        override suspend fun resume(runId: String, engineSessionId: String, emit: suspend (RuntimeEvent) -> Unit): Boolean {
            resumeCalls += runId; emits[runId] = emit; return resumes
        }
        override suspend fun stop(runId: String) = Unit
        suspend fun emit(runId: String, e: RuntimeEvent) = emits.getValue(runId).invoke(e)
    }
}
