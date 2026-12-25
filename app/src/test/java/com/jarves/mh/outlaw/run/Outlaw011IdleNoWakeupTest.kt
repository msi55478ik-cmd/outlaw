package com.jarves.mh.outlaw.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Outlaw 0.1.1 final, item 19 (Guest 4:52 / 4:53 PM: « optimiser pour que ça décharge moins et chauffe moins » — invisible
 * efficiency only). AUDIT_PERF P2-15: the approval channel supervisor opened a TCP connection every 30 s for the whole life of the process, idle included. RED on 8d521352 (no gate: it probed while idle).
 */
class Outlaw011IdleNoWakeupTest {
    @Test fun theApprovalChannelSupervisorSleepsWhileIdle() {
        var probes = 0
        val gate = kotlinx.coroutines.flow.MutableStateFlow(false)
        val sup = com.jarves.mh.hooks.ApprovalChannelSupervisor(
            probeTcp = { probes++; true }, restartTcp = { 1 }, dirs = { emptyList() }, unixHealthy = { true }, reopenUnix = { true },
            periodMs = 10, gate = gate,
        )
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
        try {
            sup.start(scope)
            Thread.sleep(400)
            assertEquals("idle: zero probes (zero wake-ups)", 0, probes)
            gate.value = true
            Thread.sleep(400)
            org.junit.Assert.assertTrue("a run is live: it probes ($probes)", probes > 0)
            gate.value = false
            Thread.sleep(100)
            val before = probes
            Thread.sleep(400)
            assertEquals("idle again: no more probes", before, probes)
        } finally {
            sup.stop(); scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
    }

}
