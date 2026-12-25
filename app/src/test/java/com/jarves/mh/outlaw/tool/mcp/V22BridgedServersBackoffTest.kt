package com.jarves.mh.outlaw.tool.mcp

import com.jarves.mh.outlaw.tool.ProcessLauncher
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * v22-mcp R2 (critic 1-S2): through the real [BridgedServers], a server that cannot start is launched once, then only after
 * a wait that doubles (fake clock), not on every tools/list or tools/call; it still shows as failed meanwhile.
 */
class V22BridgedServersBackoffTest {
    @Test fun aDeadServerIsNotRelaunchedOnEveryCall() = runBlocking {
        val tmp = Files.createTempDirectory("v22bo").toFile()
        try {
            var now = 0L
            var launches = 0
            val launcher = ProcessLauncher { _, _, _, _ -> launches++; throw java.io.IOException("no such command") }
            val bridged = BridgedServers(launcher, tmp, vault = { null }, connectTimeoutMs = 1_000, clock = { now })
            val ctx = OutlawBridgeHub.contextFor("p", "demo", File(tmp, "ws").apply { mkdirs() })
            val dead = McpServer(id = "dead", name = "dead", transport = McpTransport.STDIO, command = "nope", scope = McpScope.USER)
            repeat(5) { bridged.tools(ctx, listOf(dead)) }
            assertEquals("one try, not one per call", 1, launches)
            assertEquals("dead", bridged.lastFailures.getValue("p").single().server.name)
            now += 4_999; bridged.tools(ctx, listOf(dead)); assertEquals(1, launches)
            now += 1; bridged.tools(ctx, listOf(dead)); assertEquals(2, launches)
            now += 9_999; bridged.tools(ctx, listOf(dead)); assertEquals(2, launches)
            now += 1; bridged.tools(ctx, listOf(dead)); assertEquals(3, launches)
            assertEquals("dead", bridged.lastFailures.getValue("p").single().server.name)
            // the person edits the server: it is tried at once
            bridged.tools(ctx, listOf(dead.copy(args = listOf("--fixed"))))
            assertEquals(4, launches)
            bridged.closeAll()
        } finally { tmp.deleteRecursively() }
    }
}
