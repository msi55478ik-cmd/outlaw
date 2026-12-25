package com.jarves.mh.runtime

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.runtime.acp.AcpClient
import com.jarves.mh.runtime.acp.AcpEngines
import com.jarves.mh.runtime.acp.AcpPermissionGate
import com.jarves.mh.runtime.acp.AcpTransport
import com.jarves.mh.runtime.acp.AcpTurnRunner
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * RV-127 SHOULD-F: « Arrêter » on an ACP engine whose agent stopped reading its stdin. The real bridge's stop
 * (requestStop, the same code the notification and StoppableStart call) holds a real runner and client whose transport
 * write blocks. The caller must get its thread back at once, and session/cancel must still be written. On b71660fc the
 * write ran on the caller's thread (Main → ANR), so the caller stays blocked: red.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ArchHAcpStopOffCallerTest {
    @Test
    fun aStopReturnsAtOnceWhileTheAgentPipeIsFull() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val writeEntered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val lines = java.util.Collections.synchronizedList(mutableListOf<String>())
        val wedged = object : AcpTransport {
            override fun readLine(): String? { release.await(10, TimeUnit.SECONDS); return null }
            override fun writeLine(line: String) { lines += line; writeEntered.countDown(); release.await(10, TimeUnit.SECONDS) }
            override fun close() { release.countDown() }
        }
        val approvals = Files.createTempDirectory("acp-stop").toFile()
        val gate = AcpPermissionGate(approvals, "p", "cursor", { ProjectApprovalMode.DEMANDER })
        val runner = AcpTurnRunner(AcpEngines.CURSOR, wedged, gate, { ProjectApprovalMode.DEMANDER }, { })
        val client = AcpClient(wedged, CoroutineScope(Job()), gate, onUpdate = { })
        AcpTurnRunner::class.java.getDeclaredField("client").apply { isAccessible = true }.set(runner, client)
        AcpTurnRunner::class.java.getDeclaredField("sessionId").apply { isAccessible = true }.set(runner, "s-1")

        val bridge = AcpRuntimeBridge(context, AcpEngines.CURSOR, tokenFor = { null })
        AcpRuntimeBridge::class.java.getDeclaredField("activeRunner").apply { isAccessible = true }.set(bridge, runner)
        val stop = AcpRuntimeBridge::class.java.getDeclaredMethod("requestStop").apply { isAccessible = true }
        try {
            val caller = Thread { stop.invoke(bridge) }.apply { isDaemon = true; start() }
            caller.join(1_500)
            assertFalse("« Arrêter » returned to its caller while the agent's stdin is blocked", caller.isAlive)
            assertTrue("session/cancel is still written", writeEntered.await(5, TimeUnit.SECONDS))
            // org.json writes "/" as "\\/": read the line back as JSON.
            assertTrue("$lines", lines.any { line ->
                val o = runCatching { org.json.JSONObject(line) }.getOrNull()
                o?.optString("method") == "session/cancel" && o.optJSONObject("params")?.optString("sessionId") == "s-1"
            })
            val stopped = AcpRuntimeBridge::class.java.getDeclaredField("userStopRequested").apply { isAccessible = true }.get(bridge)
            assertTrue(stopped as Boolean)
        } finally {
            release.countDown()
            approvals.deleteRecursively()
        }
    }
}
