package com.jarves.mh.outlaw.tool

import com.jarves.mh.outlaw.core.ToolCall
import java.io.File
import java.nio.file.Files
import org.json.JSONObject

/** A temp project folder + ToolContext for H3 tests; nothing touches the network. */
class ToolTestKit {
    val tmp: File = Files.createTempDirectory("h3tools").toFile()
    val project: File = File(tmp, "proj").apply { mkdirs() }
    val context = ToolContext(runId = "run1", projectId = "p1", projectSlug = "proj", hostWorkspace = project, guestWorkspace = "/workspace/proj")
    private var n = 0

    fun file(rel: String, text: String): File = File(project, rel).apply { parentFile?.mkdirs(); writeText(text) }
    fun read(rel: String): String = File(project, rel).readText()
    fun call(name: String, vararg kv: Pair<String, Any?>): ToolCall {
        val o = JSONObject()
        kv.forEach { (k, v) -> o.put(k, v ?: JSONObject.NULL) }
        return ToolCall("c${++n}", name, o.toString())
    }
    fun raw(name: String, json: String) = ToolCall("c${++n}", name, json)
    fun close() { tmp.deleteRecursively() }
}

/** A tiny HTTP/1.1 server on 127.0.0.1 for tests (the unit-test classpath has no com.sun httpserver). */
class TinyHttp(private val handler: (Request) -> Response) : AutoCloseable {
    data class Request(val method: String, val path: String, val headers: Map<String, String>, val body: String)
    data class Response(val code: Int, val body: String = "", val headers: Map<String, String> = emptyMap())

    private val socket = java.net.ServerSocket(0, 16, java.net.InetAddress.getByName("127.0.0.1"))
    val port: Int get() = socket.localPort
    val base: String get() = "http://127.0.0.1:$port"

    private val acceptor = Thread {
        while (!socket.isClosed) {
            val c = runCatching { socket.accept() }.getOrNull() ?: break
            Thread { runCatching { c.use { serve(it) } } }.apply { isDaemon = true; start() }
        }
    }.apply { isDaemon = true; start() }

    private fun serve(c: java.net.Socket) {
        val input = java.io.BufferedInputStream(c.getInputStream())
        fun line(): String {
            val sb = StringBuilder()
            while (true) {
                val b = input.read()
                if (b < 0 || b == '\n'.code) break
                if (b != '\r'.code) sb.append(b.toChar())
            }
            return sb.toString()
        }
        val first = line().split(' ')
        val headers = LinkedHashMap<String, String>()
        while (true) {
            val h = line()
            if (h.isEmpty()) break
            headers[h.substringBefore(':').trim().lowercase()] = h.substringAfter(':').trim()
        }
        val len = headers["content-length"]?.toIntOrNull() ?: 0
        val body = ByteArray(len).also { var off = 0; while (off < len) { val n = input.read(it, off, len - off); if (n < 0) break; off += n } }
        val r = handler(Request(first.getOrElse(0) { "" }, first.getOrElse(1) { "" }, headers, String(body)))
        val bytes = r.body.toByteArray()
        val out = c.getOutputStream()
        val sb = StringBuilder("HTTP/1.1 ${r.code} X\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n")
        r.headers.forEach { (k, v) -> sb.append("$k: $v\r\n") }
        sb.append("\r\n")
        out.write(sb.toString().toByteArray()); out.write(bytes); out.flush()
    }

    override fun close() { socket.close(); acceptor.interrupt() }
}
