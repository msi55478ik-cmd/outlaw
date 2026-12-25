package com.jarves.mh.outlaw.godot

import java.net.InetAddress
import java.net.ServerSocket
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.2 « Godot dans Outlaw »: the loopback JSON-line client against a fake bridge (real sockets). */
class GodotBridgeClientTest {
    @Test fun okReplyCarriesTheResultAndTheTokenGoesOnTheWire() = FakeGodotBridge(handler = { FakeGodotBridge.ok(JSONObject().put("pong", true)) }).use { b ->
        val r = b.client().call("ping", JSONObject().put("x", 1))
        assertTrue(r is GodotReply.Ok && r.result.optBoolean("pong"))
        val req = b.requests.single()
        assertEquals("ping", req.getString("cmd"))
        assertEquals(b.token, req.getString("token"))
        assertEquals(1, req.getJSONObject("params").getInt("x"))
    }

    @Test fun theTokenNeverShowsInToString() = FakeGodotBridge().use { b ->
        val c = b.client()
        assertFalse(c.toString().contains(b.token))
        assertTrue(c.toString().contains("127.0.0.1"))
    }

    @Test fun aWrongTokenIsBadToken() = FakeGodotBridge().use { b ->
        assertEquals(GodotReply.BadToken, b.client("wrong-token-000").call("ping"))
    }

    @Test fun noTokenIsNoTokenAndNothingIsSent() = FakeGodotBridge().use { b ->
        assertEquals(GodotReply.NoToken, b.client(null).call("ping"))
        assertEquals(GodotReply.NoToken, b.client("  ").call("ping"))
        Thread.sleep(100)
        assertTrue(b.requests.isEmpty())
    }

    @Test fun needsApprovalIsParsedWithItsKinds() = FakeGodotBridge(handler = {
        FakeGodotBridge.err("needs_approval", "this script reaches outside", JSONObject().put("kinds", JSONArray(listOf("process", "network"))).put("matches", JSONArray(listOf("OS.execute"))))
    }).use { b ->
        val r = b.client().call("write_file")
        assertTrue(r is GodotReply.NeedsApproval)
        r as GodotReply.NeedsApproval
        assertEquals(listOf("process", "network"), r.kinds)
        assertTrue(r.matches.contains("OS.execute"))
    }

    @Test fun otherErrorsAreFailedAndBusyIsBusy() = FakeGodotBridge(handler = { FakeGodotBridge.err("bad_path", "res:// only") }).use { b ->
        val r = b.client().call("read_file")
        assertTrue(r is GodotReply.Failed && r.error == "bad_path" && r.message == "res:// only")
        b.handler = { FakeGodotBridge.err("busy") }
        assertEquals(GodotReply.Busy, b.client().call("ping"))
    }

    @Test fun nothingListeningIsNotFound() {
        val free = ServerSocket(0, 1, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))).use { it.localPort }
        assertEquals(GodotReply.NotFound, GodotBridgeClient(free, { "tok-0123456789" }).call("ping"))
    }

    @Test fun aBridgeThatClosesIsDroppedAndOneThatHangsIsNoAnswer() = FakeGodotBridge(handler = { null }).use { b ->
        assertEquals(GodotReply.Dropped, b.client().call("ping"))
        b.handler = { Thread.sleep(3_000); FakeGodotBridge.ok(JSONObject()) }
        val t0 = System.currentTimeMillis()
        assertEquals(GodotReply.NoAnswer, b.client().call("ping", timeoutMs = 1_000))
        assertTrue(System.currentTimeMillis() - t0 < 2_800)
    }

    @Test fun notJsonIsAFailedBadReply() {
        val r = GodotBridgeClient.parse("<html>")
        assertTrue(r is GodotReply.Failed && r.error == "bad_reply")
    }

    @Test fun aHugeLineIsCappedNotBuffered() {
        val big = ByteArray(GodotBridgeClient.MAX_REPLY_BYTES + 100_000) { 'a'.code.toByte() }
        val r = runCatching { GodotBridgeClient.readLine(big.inputStream(), GodotBridgeClient.MAX_REPLY_BYTES) }
        assertTrue(r.isFailure)
    }
}
