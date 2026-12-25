package com.jarves.mh.outlaw.godot

import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * 2.2 « Godot dans Outlaw » (Guest 2026-10-26 11:55Z « on va les mettre dans Outlaw directement, connecté à tout »):
 * the client for `outlaw_godot_bridge.gd`, a headless Godot (CLI, no editor UI) that Outlaw runs in its own Linux.
 * Same wire as the Blender bridge: one JSON object per line on 127.0.0.1, every request carries the token Outlaw gave the
 * bridge at start. No HTTP (Android's cleartext policy does not apply); nothing leaves the phone.
 *
 * The token is a secret: never in [toString], a log, a tool output or an exception message.
 */
class GodotBridgeClient(
    val port: Int,
    private val token: () -> String?,
    private val connectTimeoutMs: Int = 2_000,
) {
    private val ids = AtomicInteger(0)

    override fun toString(): String = "GodotBridgeClient(127.0.0.1:$port)"

    suspend fun callIo(cmd: String, params: JSONObject = JSONObject(), timeoutMs: Int = DEFAULT_TIMEOUT_MS): GodotReply =
        withContext(Dispatchers.IO) { call(cmd, params, timeoutMs) }

    /** One request, one reply line. Never throws for a network failure: it is a [GodotReply]. */
    fun call(cmd: String, params: JSONObject = JSONObject(), timeoutMs: Int = DEFAULT_TIMEOUT_MS): GodotReply =
        send(cmd, params, timeoutMs, withToken = true)

    private fun send(cmd: String, params: JSONObject, timeoutMs: Int, withToken: Boolean): GodotReply {
        val tok = token()?.takeIf { it.isNotBlank() } ?: return GodotReply.NoToken
        val id = ids.incrementAndGet()
        val req = JSONObject().put("id", id).put("cmd", cmd).put("params", params)
        if (withToken) req.put("token", tok)
        val line = req.toString() + "\n"
        return try {
            Socket().use { s ->
                try {
                    s.connect(InetSocketAddress(LOOPBACK, port), connectTimeoutMs)
                } catch (_: ConnectException) {
                    return GodotReply.NotFound
                } catch (_: SocketTimeoutException) {
                    return GodotReply.NotFound
                }
                s.soTimeout = timeoutMs.coerceAtLeast(1_000)
                s.tcpNoDelay = true
                s.getOutputStream().apply { write(line.toByteArray(Charsets.UTF_8)); flush() }
                val reply = try {
                    readLine(s.getInputStream(), MAX_REPLY_BYTES)
                } catch (_: SocketTimeoutException) {
                    return GodotReply.NoAnswer
                } ?: return GodotReply.Dropped
                parse(reply)
            }
        } catch (_: IOException) {
            GodotReply.Dropped
        }
    }

    /**
     * True only when the process on [port] proves it holds the token, BEFORE the token is sent (round-3 S1): a token-less
     * `hello` with a fresh nonce, answered with HMAC-SHA256(token, "outlaw-hello:" + port + ":" + nonce). A squatter on
     * the port never receives the token from this check, and a relay to a bridge on another port answers for that other
     * port. The engine calls it on every start and every reuse before any token-bearing request.
     */
    fun verifiedPing(timeoutMs: Int = 5_000): Boolean {
        val tok = token()?.takeIf { it.isNotBlank() } ?: return false
        val nonce = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val r = send("hello", JSONObject().put("nonce", nonce), timeoutMs, withToken = false) as? GodotReply.Ok ?: return false
        val proof = r.result.optString("proof")
        return proof.length == 64 && java.security.MessageDigest.isEqual(
            proof.lowercase().toByteArray(Charsets.US_ASCII), helloProof(tok, port, nonce).toByteArray(Charsets.US_ASCII),
        )
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 30_000

        /** HMAC-SHA256(token, "outlaw-hello:" + port + ":" + nonce), lowercase hex — the bridge's answer to hello. */
        fun helloProof(token: String, port: Int, nonce: String): String {
            val m = javax.crypto.Mac.getInstance("HmacSHA256")
            m.init(javax.crypto.spec.SecretKeySpec(token.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            return m.doFinal(("outlaw-hello:$port:$nonce").toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        }

        /** A screenshot is at most 3 MB of PNG = 4 MB of base64, plus the JSON around it. */
        const val MAX_REPLY_BYTES = 6 * 1024 * 1024

        /** Loopback only, by address (no DNS, no « localhost » lookup a hosts file could bend). */
        val LOOPBACK: InetAddress = InetAddress.getByAddress("localhost", byteArrayOf(127, 0, 0, 1))

        /** Reads up to the first `\n`; null when the stream ends before it (the bridge closed or crashed). */
        internal fun readLine(input: InputStream, cap: Int): String? {
            val buf = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(chunk)
                if (n < 0) return null
                val nl = (0 until n).firstOrNull { chunk[it] == '\n'.code.toByte() }
                if (nl != null) {
                    buf.write(chunk, 0, nl)
                    return buf.toString(Charsets.UTF_8.name())
                }
                buf.write(chunk, 0, n)
                if (buf.size() > cap) throw IOException("reply too large")
            }
        }

        fun parse(line: String): GodotReply {
            val o = try { JSONObject(line) } catch (_: JSONException) { return GodotReply.Failed("bad_reply", "not JSON", JSONObject()) }
            if (o.optBoolean("ok", false)) return GodotReply.Ok(o.optJSONObject("result") ?: JSONObject())
            val err = o.optString("error", "error")
            val msg = o.optString("message", "")
            return when (err) {
                "bad_token" -> GodotReply.BadToken
                "busy" -> GodotReply.Busy
                "needs_approval" -> GodotReply.NeedsApproval(
                    (o.optJSONArray("kinds") ?: JSONArray()).let { a -> (0 until a.length()).map { a.optString(it) } },
                    msg,
                    o.optJSONArray("matches")?.toString().orEmpty(),
                )
                else -> GodotReply.Failed(err, msg, o)
            }
        }
    }
}

/** What one bridge call gave. */
sealed interface GodotReply {
    data class Ok(val result: JSONObject) : GodotReply
    /** The bridge refused until the person says yes ([kinds]: process, network, files, native, dynamic, editor, outside_project, project_settings). */
    data class NeedsApproval(val kinds: List<String>, val message: String, val matches: String) : GodotReply
    data class Failed(val error: String, val message: String, val raw: JSONObject) : GodotReply
    /** Nothing listens on the port (Godot not started, or it stopped). */
    data object NotFound : GodotReply
    data object BadToken : GodotReply
    data object NoToken : GodotReply
    /** Connected but no reply in time (a long export, or Android paused Outlaw's Linux). */
    data object NoAnswer : GodotReply
    /** The connection closed mid-request: Godot most likely crashed or was stopped. */
    data object Dropped : GodotReply
    data object Busy : GodotReply
}
