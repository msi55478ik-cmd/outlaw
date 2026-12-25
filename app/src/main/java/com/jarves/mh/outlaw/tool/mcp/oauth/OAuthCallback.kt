package com.jarves.mh.outlaw.tool.mcp.oauth

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder

/** MCPX-B: the redirect's query, from `outlaw://oauth/callback?…` or the loopback listener. */
object OAuthCallback {
    const val SCHEME = "outlaw"
    const val HOST = "oauth"

    fun isCallback(uri: String?): Boolean = uri != null && runCatching { URI(uri).let { it.scheme == SCHEME && it.host == HOST } }.getOrDefault(false)

    fun query(uri: String): Map<String, String> = parseQuery(runCatching { URI(uri).rawQuery }.getOrNull())

    fun parseQuery(raw: String?): Map<String, String> = raw.orEmpty().split('&').filter { it.isNotBlank() }.associate { kv ->
        val k = kv.substringBefore('=')
        val v = kv.substringAfter('=', "")
        URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
    }
}

/**
 * RFC 8252 §7.3 loopback redirect: listens on 127.0.0.1 only, on an ephemeral [port], answers the browser's single
 * `GET /callback?…` with a short page and hands the query to [onResult]; closes after it or after [timeoutMs].
 * The query (code, state) is never logged.
 */
class LoopbackCallback(private val timeoutMs: Int = 5 * 60_000, private val onResult: (Map<String, String>) -> Unit) : Closeable {
    private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).apply { soTimeout = timeoutMs }
    val port: Int get() = server.localPort
    val redirect: String get() = McpOAuth.loopbackRedirect(port)

    private val thread = Thread({ serve() }, "outlaw-oauth-loopback").apply { isDaemon = true }

    fun start(): LoopbackCallback { thread.start(); return this }

    private fun serve() {
        try {
            while (!server.isClosed) {
                val s = try { server.accept() } catch (e: SocketTimeoutException) { break }
                s.use { sock ->
                    sock.soTimeout = 10_000
                    val line = sock.getInputStream().bufferedReader().readLine().orEmpty()
                    val target = line.split(' ').getOrNull(1).orEmpty()
                    val path = target.substringBefore('?')
                    val ok = line.startsWith("GET ") && path == "/callback"
                    val html = if (ok) PAGE else "Not found"
                    val body = html.toByteArray()
                    val head = "HTTP/1.1 ${if (ok) "200 OK" else "404 Not Found"}\r\nContent-Type: text/html; charset=utf-8\r\n" +
                        "Content-Length: ${body.size}\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n"
                    sock.getOutputStream().apply { write(head.toByteArray()); write(body); flush() }
                    if (ok) {
                        onResult(OAuthCallback.parseQuery(target.substringAfter('?', "")))
                        close()
                    }
                }
            }
        } catch (_: java.io.IOException) {
        } finally {
            close()
        }
    }

    override fun close() { runCatching { server.close() } }

    companion object {
        const val PAGE = "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'>" +
            "<p style='font:17px system-ui;margin:40px'>Connexion terminée. Tu peux revenir dans Outlaw.</p>"
    }
}
