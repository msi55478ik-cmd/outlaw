package com.jarves.mh.outlaw.mcpx

import com.jarves.mh.outlaw.tool.ProcessLauncher
import com.jarves.mh.outlaw.tool.mcp.HttpChannel
import com.jarves.mh.outlaw.tool.mcp.McpServers
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import com.jarves.mh.tools.impl.ExecDir
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * NET11-c (RV-FINALB SHOULD-5): a failure whose message is blank keeps its exception class all the way to « Tester »
 * and the run, instead of an empty detail (or a bare « McpException »).
 */
class McpBlankDetailTest {
    private fun errorOf(resolverFailure: Exception): String = runBlocking {
        val channel = HttpChannel(
            "http://127.0.0.1:9/mcp",
            headers = mapOf("X-Key" to "vault:k"),
            headerResolver = { throw resolverFailure },
        )
        try {
            channel.send(JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "initialize"))
            val answer = withTimeout(10_000) { channel.incoming.receive() }
            answer.getJSONObject("error").getString("message")
        } finally {
            channel.close()
        }
    }

    @Test fun anHttpExchangeThatFailsWithABlankMessageAnswersWithTheExceptionClass() {
        assertEquals("IllegalStateException", errorOf(IllegalStateException("")))
        assertEquals("IllegalStateException", errorOf(IllegalStateException("   ")))
        assertEquals("IllegalStateException", errorOf(IllegalStateException()))
        // A real message is kept as it was.
        assertEquals("vault locked", errorOf(IllegalStateException("vault locked")))
    }

    @Test fun aServerThatFailsToStartWithABlankMessageIsReportedWithTheExceptionClass() = runBlocking {
        val tmp = Files.createTempDirectory("net11c").toFile()
        try {
            val launcher = ProcessLauncher { _, _, _, _ -> throw IOException("") }
            val servers = McpServers(launcher, File(tmp, "mcpwork"))
            val server = McpServer(id = "s", name = "s", transport = McpTransport.STDIO, command = "srv", scope = McpScope.USER)
            val (live, failed) = servers.connectAll(listOf(server), ExecDir(tmp, "/workspace/p"))
            assertEquals(0, live.size)
            assertEquals("IOException", failed.single().reason)
        } finally {
            tmp.deleteRecursively()
        }
    }
}
