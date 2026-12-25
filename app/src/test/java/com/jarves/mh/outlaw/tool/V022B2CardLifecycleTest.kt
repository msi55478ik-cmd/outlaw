package com.jarves.mh.outlaw.tool

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.tools.ApprovalKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OUTLAW 0.2.2 B2 item 3 (Top 20 n°8, Grok): a card waits 30 minutes, then expires (no answer = refused, never an allow);
 * after « Refuser » the agent does not retry the same action until the person's next message (= the next run's gate).
 */
class V022B2CardLifecycleTest {
    private class Port(var verdict: ApprovalVerdict) : ApprovalPort {
        var asks = 0
        override suspend fun ask(ask: ApprovalAsk): ApprovalVerdict { asks++; return verdict }
    }

    private fun ask(cmd: String) = ApprovalAsk(
        "run1", "proj", ToolCall("c-" + cmd.hashCode(), "shell", "{\"command\": \"$cmd\"}"),
        ApprovalPreview(ApprovalKind.COMMAND, cmd, cmd),
    )

    @Test fun aCardWaitsThirtyMinutes() {
        assertEquals(30 * 60, ApprovalProtocol.WAIT_SECONDS)
    }

    @Test fun afterRefuserTheSameActionIsNotAskedAgainInThisRun() = runBlocking {
        val port = Port(ApprovalVerdict.Refused(RefusalReason.DENIED))
        val gate = ToolGate(port)
        val first = gate.clear(ProjectApprovalMode.DEMANDER, ToolAccess.EXEC, { ask("npm publish") })
        assertTrue(first is GateResult.Blocked)
        port.verdict = ApprovalVerdict.Allowed(AllowSource.entries.first())
        val again = gate.clear(ProjectApprovalMode.DEMANDER, ToolAccess.EXEC, { ask("npm  publish") })
        assertTrue("no second card in the same run", again is GateResult.Blocked && again.reason == RefusalReason.DENIED)
        assertEquals(1, port.asks)
        // Another action still asks; and the next message (a new run, a new gate) asks again.
        gate.clear(ProjectApprovalMode.DEMANDER, ToolAccess.EXEC, { ask("npm test --watch") })
        assertEquals(2, port.asks)
        val next = ToolGate(port).clear(ProjectApprovalMode.DEMANDER, ToolAccess.EXEC, { ask("npm publish") })
        assertTrue(next is GateResult.Cleared)
        assertEquals(3, port.asks)
    }

    @Test fun aTimeoutIsNotRememberedAsARefusal() = runBlocking {
        val port = Port(ApprovalVerdict.Refused(RefusalReason.TIMEOUT))
        val gate = ToolGate(port)
        gate.clear(ProjectApprovalMode.DEMANDER, ToolAccess.EXEC, { ask("make deploy") })
        gate.clear(ProjectApprovalMode.DEMANDER, ToolAccess.EXEC, { ask("make deploy") })
        assertEquals(2, port.asks)
    }
}
