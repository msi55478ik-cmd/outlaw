package com.jarves.mh.outlaw.tool.mcp

import com.jarves.mh.outlaw.tool.ProcessLauncher
import com.jarves.mh.outlaw.tool.ProcessTree
import com.jarves.mh.tools.impl.ExecDir
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** One MCP connection's wire: JSON-RPC messages out and in, whatever carries them (stdio, streamable HTTP). */
interface McpChannel {
    /** Messages from the server, in arrival order; closed when the server goes away. */
    val incoming: ReceiveChannel<JSONObject>
    suspend fun send(message: JSONObject)
    fun close()

    /** The client gave up on request [id] (timeout, stop): a transport that streams answers drops that exchange. */
    fun abandon(id: Any) {}
}

/**
 * MCP over stdio (spec 2025-06-18 « stdio »): newline-delimited JSON-RPC on the server's stdin/stdout. Lines that are
 * not a JSON object are logs (PRoot merges stderr into the same output) and are kept in [log], never parsed as protocol.
 */
class StdioChannel(
    private val input: InputStream,
    private val output: OutputStream,
    private val onClose: () -> Unit = {},
    private val logLimit: Int = 200,
) : McpChannel {
    private val inbox = Channel<JSONObject>(Channel.UNLIMITED)
    override val incoming: ReceiveChannel<JSONObject> get() = inbox
    private val logLines = ArrayDeque<String>()
    @Volatile private var closed = false

    /** The server's last non-protocol lines (stderr, banners), for the « Serveurs MCP » error text. */
    val log: List<String> get() = synchronized(logLines) { logLines.toList() }

    private val reader = Thread({
        try {
            input.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (closed) break
                    val t = line.trim()
                    if (t.startsWith("{")) {
                        val o = runCatching { JSONObject(t) }.getOrNull()
                        if (o != null && o.optString("jsonrpc") == "2.0") { inbox.trySend(o); continue }
                    }
                    if (t.isNotEmpty()) synchronized(logLines) { logLines.addLast(t.take(500)); while (logLines.size > logLimit) logLines.removeFirst() }
                }
            }
        } catch (_: Exception) {
        } finally {
            inbox.close()
        }
    }, "mcp-stdio-reader").apply { isDaemon = true; start() }

    override suspend fun send(message: JSONObject) {
        val line = message.toString().replace("\n", "\\n") + "\n"
        withContext(Dispatchers.IO) {
            synchronized(output) {
                output.write(line.toByteArray())
                output.flush()
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { output.close() }
        onClose()
        runCatching { input.close() }
        reader.interrupt()
    }

    companion object {
        /**
         * Starts [argv] through [launcher] (PRoot on the phone: its output goes to a log file, which is tailed as the
         * server's stdout) and wires a channel to it. Closing the channel stops the server's whole process tree.
         */
        fun launch(launcher: ProcessLauncher, argv: List<String>, cwd: ExecDir, env: Map<String, String>, log: File): StdioChannel {
            log.delete()
            val process = launcher.launch(argv, cwd, env, log)
            val tail = TailInputStream(log) { process.isAlive }
            return StdioChannel(tail, process.outputStream, onClose = { tail.stop(); ProcessTree.kill(process, 1_000); log.delete() })
        }
    }
}

/**
 * Reads a file that another process is still appending to (PRoot writes the guest's stdout to a log file): blocks for
 * new bytes while [alive] says the writer runs, ends at EOF once it has stopped.
 */
class TailInputStream(private val file: File, private val pollMs: Long = 20, private val alive: () -> Boolean) : InputStream() {
    private var raf: java.io.RandomAccessFile? = null
    @Volatile private var stopped = false

    fun stop() { stopped = true }

    override fun read(): Int {
        val b = ByteArray(1)
        val n = read(b, 0, 1)
        return if (n <= 0) -1 else b[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        while (!stopped) {
            val r = raf ?: (if (file.isFile) java.io.RandomAccessFile(file, "r").also { raf = it } else null)
            if (r != null) {
                val n = r.read(b, off, len)
                if (n > 0) return n
            }
            if (!alive()) {
                // Writer gone: drain what is left, then EOF.
                val n = r?.read(b, off, len) ?: -1
                return if (n > 0) n else -1
            }
            try { Thread.sleep(pollMs) } catch (_: InterruptedException) { return -1 }
        }
        return -1
    }

    override fun close() {
        stopped = true
        runCatching { raf?.close() }
    }
}
