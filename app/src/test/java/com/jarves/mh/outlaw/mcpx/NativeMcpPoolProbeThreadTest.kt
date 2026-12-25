package com.jarves.mh.outlaw.mcpx

import com.jarves.mh.outlaw.tool.mcp.McpDestination
import com.jarves.mh.outlaw.tool.mcp.NativeMcpPool
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTestResult
import com.jarves.mh.tools.McpTransport
import java.net.UnknownHostException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FINAL-c (real Galaxy S23, Android 13, 2026-10-19): « Tester » on a remote project MCP server failed on the phone with
 * « cannot resolve mcp.deepwiki.com » while the same URL answered through the plain path: the tap runs on the main
 * thread and the pinned path resolves the host in [McpDestination.pin] (NetworkOnMainThreadException on Android).
 * The probe must do its network work off the caller's thread, and say why it failed in the « Détails » fold.
 */
class NativeMcpPoolProbeThreadTest {
    @Test fun theProbeResolvesOffTheCallersThreadAndShowsWhy() = runBlocking {
        val caller = Thread.currentThread()
        val seen = AtomicReference<Thread?>()
        val old = McpDestination.resolver
        McpDestination.resolver = { h: String -> seen.set(Thread.currentThread()); throw UnknownHostException(h) }
        val dir = Files.createTempDirectory("probe-thread").toFile()
        try {
            val pool = NativeMcpPool({ _, _, _, _ -> throw AssertionError("no process for a remote server") }, guestHome = { null }, workDir = dir)
            val server = McpServer(id = "dw", name = "dw", transport = McpTransport.HTTP, url = "https://mcp.example.com/mcp", scope = McpScope.USER)
            val result = pool.probe(server, dir, "/")
            assertNotNull("the host was resolved", seen.get())
            assertNotSame("not on the thread that tapped « Tester »", caller, seen.get())
            assertTrue(result is McpTestResult.Failed)
            val error = (result as McpTestResult.Failed).error
            assertEquals("the reason reaches the Détails fold", error.message, error.detail)
            assertTrue(error.detail.orEmpty(), error.detail.orEmpty().contains("mcp.example.com"))
        } finally {
            McpDestination.resolver = old
            dir.deleteRecursively()
        }
        Unit
    }
}
