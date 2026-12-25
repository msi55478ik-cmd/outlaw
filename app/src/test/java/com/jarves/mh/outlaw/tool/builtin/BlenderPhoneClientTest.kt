package com.jarves.mh.outlaw.tool.builtin

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ToolContext
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import kotlin.concurrent.thread

/**
 * 2.2 « Blender sur ce téléphone » / « Blender dans Outlaw »: the loopback client and the tools against a fake bridge
 * (a real ServerSocket on 127.0.0.1 speaking the add-on's JSON lines).
 */
class BlenderPhoneClientTest {
    private val servers = mutableListOf<ServerSocket>()

    @After fun close() { servers.forEach { runCatching { it.close() } } }

    /** A fake bridge: [answer] maps one request to one reply line (null = keep the connection open, no answer; "" = close). */
    private fun fake(answer: (JSONObject) -> String?): Int {
        val ss = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).also { servers += it }
        thread(isDaemon = true) {
            while (!ss.isClosed) {
                val s = runCatching { ss.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    s.use {
                        val line = it.getInputStream().bufferedReader().readLine() ?: return@thread
                        val reply = answer(JSONObject(line))
                        if (reply == null) { Thread.sleep(3_000); return@thread }
                        if (reply.isEmpty()) return@thread
                        it.getOutputStream().write((reply + "\n").toByteArray()); it.getOutputStream().flush()
                    }
                }
            }
        }
        return ss.localPort
    }

    private fun ok(result: JSONObject, req: JSONObject) = JSONObject().put("id", req.opt("id")).put("ok", true).put("result", result).toString()
    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    @Test fun okReplyWithTheRightCode() {
        var seen: String? = null
        val port = fake { req -> seen = req.optString("token"); ok(JSONObject().put("blender", "5.3.0 Alpha").put("addon", "1.0.0").put("protocol", 1), req) }
        val r = BlenderPhoneClient(port, { "123456" }).call("ping")
        assertTrue(r is BlenderReply.Ok)
        assertEquals("123456", seen)
        assertEquals(BlenderPhoneStatus.Connected("5.3.0 Alpha", "1.0.0"), BlenderPhoneClient(port, { "123456" }).test())
    }

    @Test fun badTokenIsBadCode() {
        val port = fake { req -> JSONObject().put("id", req.opt("id")).put("ok", false).put("error", "bad_token").put("message", "wrong pairing code").toString() }
        assertEquals(BlenderReply.BadCode, BlenderPhoneClient(port, { "000000" }).call("ping"))
        assertEquals(BlenderPhoneStatus.BadCode, BlenderPhoneClient(port, { "000000" }).test())
    }

    @Test fun closedPortIsNotFound() {
        assertEquals(BlenderReply.NotFound, BlenderPhoneClient(freePort(), { "123456" }).call("ping"))
        assertEquals(BlenderPhoneStatus.NotFound, BlenderPhoneClient(freePort(), { "123456" }).test())
    }

    @Test fun silentBridgeIsNoAnswerAndSaysPaused() {
        val port = fake { null }
        assertEquals(BlenderReply.NoAnswer, BlenderPhoneClient(port, { "123456" }).call("ping", timeoutMs = 300))
        assertEquals(BlenderPhoneStatus.Paused, BlenderPhoneClient(port, { "123456" }).test(timeoutMs = 300))
    }

    @Test fun closedMidRequestIsDropped() {
        val port = fake { "" }
        assertEquals(BlenderReply.Dropped, BlenderPhoneClient(port, { "123456" }).call("ping"))
    }

    @Test fun noCodeNeverConnects() {
        var calls = 0
        val port = fake { calls++; null }
        assertEquals(BlenderReply.NoCode, BlenderPhoneClient(port, { null }).call("ping"))
        assertEquals(BlenderReply.NoCode, BlenderPhoneClient(port, { "12 34" }).call("ping"))
        Thread.sleep(100)
        assertEquals(0, calls)
    }

    @Test fun codeAndTokenNeverInToString() {
        val c = BlenderPhoneClient(9876, { "654321" })
        assertFalse(c.toString().contains("654321"))
        assertTrue(BlenderPhone.validToken("a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6"))
        assertTrue(BlenderPhone.validToken("123456"))
        assertFalse(BlenderPhone.validToken("12345"))
        assertFalse(BlenderPhone.validToken("abc def1"))
        assertFalse(BlenderPhone.validCode("abcdef"))
        assertEquals("123456", BlenderPhone.cleanCode("\u200e123 456\u00a0"))
    }

    @Test fun riskScan() {
        assertEquals(setOf(BlenderScriptRisk.Kind.NETWORK), BlenderScriptRisk.scan("import socket\ns = socket.socket()"))
        assertTrue(BlenderScriptRisk.Kind.PROCESS in BlenderScriptRisk.scan("import subprocess\nsubprocess.run(['ls'])"))
        assertTrue(BlenderScriptRisk.Kind.NETWORK in BlenderScriptRisk.scan("import urllib.request"))
        assertTrue(BlenderScriptRisk.Kind.NETWORK in BlenderScriptRisk.scan("imp\u200eort soc\u200bket"))
        assertTrue(BlenderScriptRisk.scan("# import socket\nbpy.ops.mesh.primitive_cube_add()").isEmpty())
        assertTrue(BlenderScriptRisk.scan("bpy.ops.mesh.primitive_monkey_add(location=(0, 0, 1))").isEmpty())
    }

    @Test fun execAccessFollowsTheScript() {
        val t = BlenderExecTool(PhoneAppTarget { BlenderPhoneClient(1, { "123456" }) })
        fun call(json: String) = ToolCall("c1", BlenderPhone.EXEC, json)
        // The Blender app: vetted native operators and data work run; an unvetted operator asks (round-3 MUST 2).
        assertEquals(ToolAccess.EXEC, t.accessFor(call("""{"code":"m = bpy.data.meshes.new('m')"}""")))
        assertEquals(ToolAccess.EXEC, t.accessFor(call("""{"code":"bpy.ops.mesh.primitive_cube_add()"}""")))
        assertEquals(ToolAccess.NETWORK, t.accessFor(call("""{"code":"bpy.ops.object.some_addon_op()"}""")))
        assertEquals(ToolAccess.NETWORK, t.accessFor(call("""{"code":"import requests"}""")))
        assertEquals(ToolAccess.DESTRUCTIVE, t.accessFor(call("""{"code":"x=1","needs_approval":"delete old renders in Downloads"}""")))
        assertTrue(BlenderPhone.EXEC in BlenderPhone.AUTO_LINE_TOOLS)
    }

    @Test fun renderIsSavedInTheProjectAndShownInline() = runBlocking {
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0, 0)
        val port = fake { req ->
            assertEquals("render_preview", req.getString("cmd"))
            ok(JSONObject().put("png_base64", java.util.Base64.getEncoder().encodeToString(png)).put("width", 480).put("height", 270)
                .put("engine", "CYCLES").put("seconds", 2.1), req)
        }
        val ws = Files.createTempDirectory("blws").toFile()
        val ctx = ToolContext("r", "p", "demo", ws, "/workspace/demo")
        val out = BlenderRenderTool(PhoneAppTarget { BlenderPhoneClient(port, { "123456" }) }, clock = { 42L })
            .run(ToolCall("c", BlenderPhone.RENDER, "{}"), ctx)
        assertFalse(out.content, out.isError)
        assertEquals("blender/renders/render-42.png", out.summary)
        assertTrue(File(ws, "blender/renders/render-42.png").readBytes().contentEquals(png))
        assertEquals(listOf(File(ws, "blender/renders/render-42.png").absolutePath), out.imagePaths)
        assertEquals(out.summary, com.jarves.mh.ui.obsidian.ChatMediaB2.blenderRenderPath(BlenderPhone.RENDER, out.summary))
        assertNull(com.jarves.mh.ui.obsidian.ChatMediaB2.blenderRenderPath(BlenderPhone.RENDER, "blender/renders/../../x.png"))
        assertNull(com.jarves.mh.ui.obsidian.ChatMediaB2.blenderRenderPath("shell", out.summary))
    }

    @Test fun exportLandsInTheHandOffFolderWithAnEngine() = runBlocking {
        val port = fake { req -> ok(JSONObject().put("exported", "/workspace/demo/asset_handoff/" + req.getJSONObject("params").getString("filename")).put("bytes", 1234), req) }
        val target = object : BlenderTarget {
            override val engine = true
            override suspend fun connect(context: ToolContext) = BlenderConnect.Ready(BlenderPhoneClient(port, { "a1b2c3d4e5f6" }))
        }
        val ctx = ToolContext("r", "p", "demo", Files.createTempDirectory("blws").toFile(), "/workspace/demo")
        val t = BlenderExportTool(target)
        val out = t.run(ToolCall("c", BlenderPhone.EXPORT, """{"filename":"chair.glb"}"""), ctx)
        assertFalse(out.content, out.isError)
        assertEquals(listOf("asset_handoff/chair.glb"), out.changedPaths)
        assertTrue(t.run(ToolCall("c", BlenderPhone.EXPORT, """{"filename":"../x.glb"}"""), ctx).isError)
    }

    @Test fun notReadyTargetSpeaksItsOwnWords() = runBlocking {
        val target = object : BlenderTarget {
            override val engine = true
            override suspend fun connect(context: ToolContext) = BlenderConnect.Unavailable("error: Blender is not installed", "pas installé")
        }
        val ctx = ToolContext("r", "p", "demo", Files.createTempDirectory("blws").toFile(), "/workspace/demo")
        val out = BlenderSceneInfoTool(target).run(ToolCall("c", BlenderPhone.SCENE_INFO, "{}"), ctx)
        assertTrue(out.isError)
        assertEquals("pas installé", out.summary)
        assertNotNull(out.content)
    }

    @Test fun aTricklingAnswerStillMeetsTheDeadline() {
        // Round-1 critic S5: one byte every 300 ms never trips a per-read timeout; the whole answer has one deadline.
        val ss = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).also { servers += it }
        thread(isDaemon = true) {
            val s = runCatching { ss.accept() }.getOrNull() ?: return@thread
            s.use {
                it.getInputStream().bufferedReader().readLine()
                repeat(40) { _ -> runCatching { it.getOutputStream().write(' '.code); it.getOutputStream().flush() }; Thread.sleep(300) }
            }
        }
        val t0 = System.currentTimeMillis()
        val r = BlenderPhoneClient(ss.localPort, { "123456" }).call("ping", JSONObject(), 1_500)
        val took = System.currentTimeMillis() - t0
        assertEquals(BlenderReply.NoAnswer, r)
        assertTrue("took $took ms", took < 4_000)
    }
}
