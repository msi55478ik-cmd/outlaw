package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ApprovalBroker
import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.mission.RunSlots
import com.jarves.mh.model.RuntimeEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The 0.5 safety rule on H6a's new paths (NeverAutoApproveInvariant extended to the RunHost): a parked run's 600 s rule
 * and a process restart's re-ask both reach the REAL approval broker only as deny replies. The host has no allow path.
 */
class RunHostNeverAllowsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun tearDown() { scope.cancel() }

    private fun waitUntil(what: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!what() && System.currentTimeMillis() < until) Thread.sleep(5)
        assertTrue("timed out", what())
    }

    private fun broker(): Pair<ApprovalBroker, File> {
        val dir = File(tmp.root, "approvals")
        File(dir, "requests").mkdirs()
        File(dir, "requests/demo__7.json").writeText("""{"toolCall":{"name":"run_command","args":{"CommandLine":"rm -rf build"}}}""")
        val b = ApprovalBroker(dir)
        b.pollOnce()
        assertEquals(listOf("demo__7"), b.pending.value.map { it.request.id })
        return b to dir
    }

    private fun reply(dir: File) = JSONObject(File(dir, "replies/demo__7.json").readText()).getString("decision")

    @Test fun theParkTimeoutIsTheHooksOwnWait() {
        assertEquals(ApprovalProtocol.WAIT_SECONDS * 1000L, RunHostImpl.PARK_TIMEOUT_MS)
        assertEquals(RunSlots.PARK_TIMEOUT_MS, RunHostImpl.PARK_TIMEOUT_MS)
    }

    @Test fun aParkedRunWithNoAnswer_isRefusedThroughTheBroker_asADeny() {
        val (b, dir) = broker()
        val h = RunHostImpl(FileRunJournal(File(tmp.root, "runs")), scope, parkTimeoutMs = 100,
            refuseApproval = { id -> b.answer(id, allow = false, reason = "Pas de réponse en 10 min : refusé.") })
        val id = h.track(RunSpec("", EngineId.ANTIGRAVITY, "p", "c", "go", ProjectApprovalMode.DEMANDER))
        h.record(id, RuntimeEvent.SessionStarted("s"))
        h.setParked(id, listOf("demo__7"))
        waitUntil { File(dir, "replies/demo__7.json").exists() }
        assertEquals("deny", reply(dir))
    }

    @Test fun aRestartReAsks_theOldAskIsDenied_neverAllowed() {
        val (b, dir) = broker()
        val h1 = RunHostImpl(FileRunJournal(File(tmp.root, "runs")), CoroutineScope(SupervisorJob() + Dispatchers.Default))
        val id = h1.track(RunSpec("", EngineId.ANTIGRAVITY, "p", "c", "go", ProjectApprovalMode.DEMANDER))
        h1.record(id, RuntimeEvent.SessionStarted("s"))
        h1.setParked(id, listOf("demo__7"))
        h1.close()
        val h2 = RunHostImpl(FileRunJournal(File(tmp.root, "runs")), scope,
            refuseApproval = { aid -> b.answer(aid, allow = false, reason = "Outlaw a redémarré") })
        val plan = h2.loadOnStart()
        assertEquals(RecoveryAction.REASK, plan.single().action)
        h2.applyRecovery(plan) { true }
        assertEquals("deny", reply(dir))
    }
}
