package com.jarves.mh.outlaw.tool.builtin

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ClearedPerCall
import com.jarves.mh.outlaw.tool.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Round-1 critic S1 + S8: the bridge hears `approved` only after a card for THIS call and the person's own yes. */
class BlenderApprovedFlagTest {
    private val servers = mutableListOf<ServerSocket>()
    private val seen = CopyOnWriteArrayList<JSONObject>()

    @After fun close() { servers.forEach { runCatching { it.close() } } }

    private fun bridge(): Int {
        val ss = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).also { servers += it }
        thread(isDaemon = true) {
            while (!ss.isClosed) {
                val s = runCatching { ss.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    s.use {
                        val line = it.getInputStream().bufferedReader().readLine() ?: return@thread
                        val req = JSONObject(line)
                        seen += req
                        val reply = JSONObject().put("id", req.opt("id")).put("ok", true)
                            .put("result", JSONObject().put("ok", true).put("seconds", 0.1))
                        it.getOutputStream().write((reply.toString() + "\n").toByteArray()); it.getOutputStream().flush()
                    }
                }
            }
        }
        return ss.localPort
    }

    private fun tool(port: Int) = BlenderExecTool(object : BlenderTarget {
        override val engine = true
        override suspend fun connect(context: ToolContext) = BlenderConnect.Ready(BlenderPhoneClient(port, { "a1b2c3d4e5f6" }))
    })

    private val ctx = ToolContext("r", "p", "demo", Files.createTempDirectory("blap").toFile(), "/workspace/demo")
    private fun call(code: String, why: String? = null) =
        ToolCall("c9", BlenderPhone.EXEC, JSONObject().put("code", code).apply { if (why != null) put("needs_approval", why) }.toString())

    private fun lastApproved() = seen.last().getJSONObject("params").getBoolean("approved")

    @Test fun autoRunOfPlainWorkIsNeverApproved() = runBlocking {
        val t = tool(bridge())
        val c = call("bpy.ops.mesh.primitive_cube_add()")
        assertFalse(withContext(ClearedPerCall(c, personSaidYes = false)) { t.run(c, ctx) }.isError)
        assertFalse(lastApproved())
    }

    @Test fun riskyScriptClearedWithoutAPersonIsNotApproved() = runBlocking {
        // A « Libre » level, a list rule or any path where nobody tapped yes: the guard stays on.
        val t = tool(bridge())
        val c = call("import socket")
        withContext(ClearedPerCall(c, personSaidYes = false)) { t.run(c, ctx) }
        assertFalse(lastApproved())
        t.run(c, ctx)   // no gate context at all
        assertFalse(lastApproved())
    }

    @Test fun personsYesOnThisVeryCallApproves() = runBlocking {
        val t = tool(bridge())
        val c = call("import socket", why = "download a texture")
        withContext(ClearedPerCall(c, personSaidYes = true)) { t.run(c, ctx) }
        assertTrue(lastApproved())
    }

    @Test fun aYesForAnotherCallDoesNotCarryOver() = runBlocking {
        val t = tool(bridge())
        val asked = call("import socket")
        val other = ToolCall("c10", BlenderPhone.EXEC, asked.argumentsJson)
        withContext(ClearedPerCall(asked, personSaidYes = true)) { t.run(other, ctx) }
        assertFalse(lastApproved())
    }

    @Test fun aNotificationYesOnALongScriptNeverReachesBlender() = runBlocking {
        // Round-2 S1 / round-3 MUST 1: the notification shows the first 600 characters. A yes there does not run a longer
        // risky script at all (not even guarded: the guard does not cover reads); the person approves it on the full card.
        val t = tool(bridge())
        val long = call("import socket\n" + "x = 1\n".repeat(120) + "print(bpy.data.texts.load('/root/x').as_string())")
        val out = withContext(ClearedPerCall(long, personSaidYes = true, viaNotification = true)) { t.run(long, ctx) }
        assertTrue(out.isError)
        assertEquals(0, seen.size)
    }

    @Test fun aNotificationYesNeverRunsAScriptThatAsked() = runBlocking {
        // Round-4 MUST 2: the shade shows visible(code), where each invisible mark grows to a 6-character escape, and only a
        // few lines of it. So no length makes a notification yes safe: a script that asked runs only on the card's yes.
        val t = tool(bridge())
        val zw = "\u200B"
        val marked = call("import socket\n" + "x = 1$zw$zw$zw\n".repeat(50) + "print(bpy.data.texts.load('/root/x').as_string())")
        val raw = JSONObject(marked.argumentsJson).getString("code")
        assertTrue(raw.length < BlenderPhone.NOTIFICATION_PREVIEW_CHARS)
        assertTrue(BlenderScriptRisk.visible(raw).length > BlenderPhone.NOTIFICATION_PREVIEW_CHARS)   // the shade cuts the tail
        val out = withContext(ClearedPerCall(marked, personSaidYes = true, viaNotification = true)) { t.run(marked, ctx) }
        assertTrue(out.isError)
        assertEquals(BlenderTexts.current.seeCard, out.summary)
        assertEquals(0, seen.size)
        // Short, plain, or asked for with needs_approval: still never on a notification yes.
        val short = call("import socket\nx = 1")
        assertTrue(withContext(ClearedPerCall(short, personSaidYes = true, viaNotification = true)) { t.run(short, ctx) }.isError)
        val why = call("bpy.ops.mesh.primitive_cube_add()", why = "writes a file next to the project")
        assertTrue(withContext(ClearedPerCall(why, personSaidYes = true, viaNotification = true)) { t.run(why, ctx) }.isError)
        assertEquals(0, seen.size)
        // The card's yes on the same script runs it, approved.
        withContext(ClearedPerCall(marked, personSaidYes = true)) { t.run(marked, ctx) }
        assertEquals(1, seen.size)
        assertTrue(lastApproved())
    }

    @Test fun aNotificationYesStillRunsPlainWork() = runBlocking {
        // Plain EXEC work never needed a yes; a notification context does not block it, and it is never approved.
        val t = tool(bridge())
        val c = call("bpy.ops.mesh.primitive_cube_add()")
        assertFalse(withContext(ClearedPerCall(c, personSaidYes = true, viaNotification = true)) { t.run(c, ctx) }.isError)
        assertFalse(lastApproved())
    }

    @Test fun tooLongToReadIsRefusedBeforeBlender() = runBlocking {
        val t = tool(bridge())
        val c = call("import socket\n" + "x = 1\n".repeat(BlenderPhone.MAX_APPROVED_CHARS / 6 + 10))
        val out = withContext(ClearedPerCall(c, personSaidYes = true)) { t.run(c, ctx) }
        assertTrue(out.isError)
        assertEquals(0, seen.size)
    }
}
