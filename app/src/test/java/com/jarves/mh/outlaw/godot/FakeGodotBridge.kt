package com.jarves.mh.outlaw.godot

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import org.json.JSONObject

/**
 * A fake outlaw_godot_bridge.gd: the same wire (one JSON line in, one out, 127.0.0.1), a fixed token, replies from
 * [handler] (null = close without answering, like a crash). Records every request.
 */
class FakeGodotBridge(
    val token: String = "tok-0123456789abcdef",
    var handler: (JSONObject) -> String? = { ok(JSONObject()) },
    /** Answer ping with the real bridge's proof, HMAC-SHA256(token, "outlaw-ping:" + nonce). False = a port squatter. */
    val proofs: Boolean = true,
    /** The port the hello proof is computed for (null = this server's own port; another value = a relay). */
    val provePort: Int? = null,
) : AutoCloseable {
    private val server = ServerSocket(0, 8, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
    val port: Int get() = server.localPort
    val requests = CopyOnWriteArrayList<JSONObject>()

    init {
        thread(isDaemon = true, name = "fake-godot") {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    s.use { sock ->
                        val line = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8)).readLine() ?: return@use
                        val req = JSONObject(line)
                        requests += req
                        val reply = when {
                            // Round-3 S1: the token-less hello, answered before any token check (as the real bridge does).
                            req.optString("cmd") == "hello" && !req.has("token") ->
                                if (!proofs) ok(JSONObject().put("pong", true))
                                else ok(JSONObject().put("proof", hmac(token, "outlaw-hello:" + (provePort ?: port) + ":" + req.optJSONObject("params")?.optString("nonce").orEmpty())))
                            req.optString("token") != token -> """{"ok":false,"error":"bad_token","message":"bad token"}"""
                            proofs && req.optString("cmd") == "ping" && req.optJSONObject("params")?.has("nonce") == true ->
                                ok(JSONObject().put("pong", true).put("proof", hmac(token, "outlaw-ping:" + req.getJSONObject("params").getString("nonce"))))
                            else -> handler(req)
                        }
                        if (reply != null) {
                            sock.getOutputStream().write((reply + "\n").toByteArray(Charsets.UTF_8))
                            sock.getOutputStream().flush()
                        }
                    }
                }
            }
        }
    }

    fun client(tok: String? = token, connectMs: Int = 2_000) = GodotBridgeClient(port, { tok }, connectMs)

    override fun close() = server.close()

    companion object {
        fun hmac(key: String, msg: String): String {
            val m = javax.crypto.Mac.getInstance("HmacSHA256")
            m.init(javax.crypto.spec.SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            return m.doFinal(msg.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        }
        fun ok(result: JSONObject): String = JSONObject().put("id", 1).put("ok", true).put("result", result).toString()
        fun err(code: String, msg: String = code, extra: JSONObject = JSONObject()): String =
            extra.put("id", 1).put("ok", false).put("error", code).put("message", msg).toString()
    }
}
