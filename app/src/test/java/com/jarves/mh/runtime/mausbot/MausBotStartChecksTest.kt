package com.jarves.mh.runtime.mausbot

import java.security.SecureRandom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ENG-M3: the start self-checks (MUST-1, SHOULD-3) and the stop check (SHOULD-2) as pure decisions. */
class MausBotStartChecksTest {
    private val nonce = MausBotStartChecks.newNonce(SecureRandom())

    @Test fun onlyTheServerEchoingThisStartsNonceIsOurs() {
        assertTrue(nonce.matches(Regex("[0-9a-f]{32}")))
        val ours = """{"app":"openmausbot","outlawNonce":"$nonce","pid":4242,"static":true}"""
        assertTrue(MausBotStartChecks.isOurServer(ours, nonce))
        // An impostor on 8799 (or the unpatched upstream health) cannot know it.
        assertFalse(MausBotStartChecks.isOurServer("""{"app":"openmausbot","pid":4242}""", nonce))
        assertFalse(MausBotStartChecks.isOurServer("""{"app":"openmausbot","outlawNonce":"${MausBotStartChecks.newNonce()}"}""", nonce))
        assertFalse(MausBotStartChecks.isOurServer("""{"app":"other","outlawNonce":"$nonce"}""", nonce))
        assertFalse(MausBotStartChecks.isOurServer(null, nonce))
        assertFalse(MausBotStartChecks.isOurServer("""{"app":"openmausbot","outlawNonce":""}""", ""))
        assertEquals(4242, MausBotStartChecks.nodePid(ours))
        assertNull(MausBotStartChecks.nodePid("""{"app":"openmausbot"}"""))
    }

    @Test fun lockedDownOnlyWhenEverySessionlessProbeIsRefused() {
        assertEquals(5, MausBotStartChecks.SESSIONLESS_PROBES.size)
        assertTrue(MausBotStartChecks.SESSIONLESS_PROBES.contains("GET" to "/api/attachments/outlaw-probe.png"))
        assertTrue(MausBotStartChecks.SESSIONLESS_PROBES.contains("GET" to "/api/bots?messages=1"))
        assertTrue(MausBotStartChecks.SESSIONLESS_PROBES.any { it.first == "POST" && it.second.endsWith("/messages/guarded") })
        assertTrue(MausBotStartChecks.lockedDown(listOf(403, 403, 401, 403, 403)))
        // What the unpatched 0.1.115 answered on x64 (ENG-M3 NOTES): bots 200, threads 404, guarded 400, tasks 404, attachments 404.
        assertFalse(MausBotStartChecks.lockedDown(listOf(200, 404, 400, 404, 404)))
        // Only the attachments route left open is still NOT locked down.
        assertFalse(MausBotStartChecks.lockedDown(listOf(403, 403, 403, 403, 404)))
        assertFalse(MausBotStartChecks.lockedDown(listOf(403, 403, 403, 403, 500)))
        assertFalse(MausBotStartChecks.lockedDown(listOf(403, 403, 403, 403, -1)))
        assertFalse(MausBotStartChecks.lockedDown(listOf(403, 403, 403, 403)))
    }

    @Test fun aNodeThatOutlivesProotIsKilled_andTheStopIsCleanOnlyWhenThePortIsSilent() {
        var alive = true
        val kills = mutableListOf<Int>()
        val ok = MausBotStartChecks.ensureDead(
            nodePid = 77, isAlive = { alive }, kill = { kills += it; alive = false }, portAnswers = { alive }, sleep = {},
        )
        assertTrue(ok)
        assertEquals(listOf(77), kills)
    }

    @Test fun aPortThatStillAnswersAfterTheKillIsReportedNotClean() {
        val kills = mutableListOf<Int>()
        val ok = MausBotStartChecks.ensureDead(
            nodePid = 77, isAlive = { it !in kills }, kill = { kills += it }, portAnswers = { true }, sleep = {},
        )
        assertFalse(ok)
        assertEquals(listOf(77), kills)
    }

    @Test fun aCleanStopKillsNothing() {
        var portUp = 3
        val kills = mutableListOf<Int>()
        val ok = MausBotStartChecks.ensureDead(
            nodePid = 77, isAlive = { false }, kill = { kills += it }, portAnswers = { portUp-- > 0 }, sleep = {},
        )
        assertTrue(ok)
        assertTrue(kills.isEmpty())
    }
}
