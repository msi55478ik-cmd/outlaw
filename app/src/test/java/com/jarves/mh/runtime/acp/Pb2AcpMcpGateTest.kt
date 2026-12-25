package com.jarves.mh.runtime.acp

import com.jarves.mh.hooks.ProjectApprovalMode
import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * PB2-1 (RV-S3 S2, safety): an ACP agent (Cursor, Copilot) decides by itself whether an MCP tool call asks. Until that
 * is proven per engine, a « Demander » / « Plan » session is opened with NO MCP servers; « Auto » keeps them. Drives the
 * real AcpTurnRunner against the scripted agent and reads the session/new request it really sent.
 */
class Pb2AcpMcpGateTest {
    private val tmp: File = Files.createTempDirectory("pb2-acp").toFile()
    private val approvals = File(tmp, "approvals").apply { File(this, "requests").mkdirs() }
    @After fun tearDown() { tmp.deleteRecursively() }

    private val servers = {
        JSONArray().put(JSONObject().put("name", "fs").put("command", "node").put("args", JSONArray()).put("env", JSONArray()))
    }

    private fun sessionNewServers(mode: ProjectApprovalMode): Int = runBlocking {
        withTimeout(30_000) {
            val pipe = QueuePipe().also { it.startAgent("stream") }
            val sent: MutableList<String> = Collections.synchronizedList(ArrayList())
            val transport = object : AcpTransport {
                override fun readLine(): String? = pipe.client.readLine()
                override fun writeLine(line: String) { sent += line; pipe.client.writeLine(line) }
                override fun close() = pipe.client.close()
            }
            val gate = AcpPermissionGate(approvals, "proj", "cursor", { mode }, waitMs = 2_000L, pollMs = 20L)
            val runner = AcpTurnRunner(AcpEngines.CURSOR, transport, gate, { mode }, { }, mcpServers = servers)
            withContext(Dispatchers.IO) { runner.run("/workspace/proj", "hello") }
            val req = synchronized(sent) { sent.toList() }.map { JSONObject(it) }.first { it.optString("method") == "session/new" }
            req.getJSONObject("params").getJSONArray("mcpServers").length()
        }
    }

    @Test fun demanderSessionStartsWithoutMcpServers() = assertEquals(0, sessionNewServers(ProjectApprovalMode.DEMANDER))
    @Test fun planSessionStartsWithoutMcpServers() = assertEquals(0, sessionNewServers(ProjectApprovalMode.PLAN))
    @Test fun autoSessionKeepsMcpServers() = assertEquals(1, sessionNewServers(ProjectApprovalMode.AUTO))
}
