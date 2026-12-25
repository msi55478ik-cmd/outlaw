package com.jarves.mh.runtime.acp

import com.jarves.mh.hooks.ProjectApprovalMode
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** PB2-1: no ACP engine is marked as proven today; a proven one would keep its MCP servers in « Demander ». */
class Pb2AcpVerifiedProfileTest {
    private val one = { JSONArray().put(JSONObject().put("name", "fs")) }

    @Test fun noEngineIsMarkedProvenToday() {
        AcpEngines.all.forEach { assertFalse(it.engineId, it.mcpWriteAsksVerified) }
    }

    @Test fun provenEngineKeepsServersInDemander() {
        val proven = AcpEngines.CURSOR.copy(mcpWriteAsksVerified = true)
        assertEquals(1, AcpTurnRunner.sessionMcpServers(proven, ProjectApprovalMode.DEMANDER, one).length())
        assertEquals(0, AcpTurnRunner.sessionMcpServers(AcpEngines.CURSOR, ProjectApprovalMode.DEMANDER, one).length())
    }
}
