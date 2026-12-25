package com.jarves.mh.runtime.acp

import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The client side and the agent side of an in-process stdio pair (one line per element, null = EOF). */
class QueuePipe {
    private val toAgent = LinkedBlockingQueue<Any>()
    private val toClient = LinkedBlockingQueue<Any>()
    @Volatile private var clientClosed = false
    private object Eof

    val client = object : AcpTransport {
        override fun readLine(): String? {
            while (!clientClosed) {
                val v = toClient.poll(20, TimeUnit.MILLISECONDS) ?: continue
                return if (v === Eof) { toClient.put(Eof); null } else v as String
            }
            return null
        }
        override fun writeLine(line: String) { toAgent.put(line) }
        override fun close() { clientClosed = true; toAgent.put(Eof) }
    }

    val agent = object : FakeAcpAgent.Peer {
        override fun read(): String? {
            val v = toAgent.take()
            return if (v === Eof) { toAgent.put(Eof); null } else v as String
        }
        override fun write(line: String) { toClient.put(line) }
        override fun crash() { toClient.put(Eof) }
    }

    /** Starts [scenario] on a daemon thread; the agent's stream ends when it returns. */
    fun startAgent(scenario: String): Thread = Thread {
        runCatching { FakeAcpAgent(scenario, agent).run() }
        toClient.put(Eof)
    }.apply { isDaemon = true; start() }
}

/** The fake agent as a real child process (its stdin/stdout are the ACP pipe). */
class FakeAgentProcess(scenario: String) : AcpTransport {
    val process: Process = ProcessBuilder(
        File(System.getProperty("java.home"), "bin/java").path,
        "-cp",
        System.getProperty("java.class.path"),
        FakeAcpAgent::class.java.name,
        scenario,
    ).redirectErrorStream(true).start()
    private val reader = BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8))
    private val writer = process.outputStream

    override fun readLine(): String? = runCatching { reader.readLine() }.getOrNull()
    override fun writeLine(line: String) {
        writer.write((line + "\n").toByteArray(Charsets.UTF_8))
        writer.flush()
    }
    override fun close() {
        runCatching { writer.close() }
        process.destroy()
        if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
    }
}
