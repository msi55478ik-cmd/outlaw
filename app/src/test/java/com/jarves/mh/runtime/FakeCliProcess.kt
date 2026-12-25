package com.jarves.mh.runtime

import com.jarves.mh.runtime.acp.FakeAcpAgent
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * v21 (critic v2k R3 S4): a fake engine CLI for bridge-level tests, handed to a bridge through [CliBridgeTestSeam]. Like
 * the native spawn, its stdout goes to [outputFile] (the file the bridge tails) and its stdin is a pipe. [script] runs
 * on its own thread, reads stdin line by line ([read]: null at end-of-input or once the process is stopped) and writes
 * output lines ([write]); the process exits when the script returns ([exitWith] fixes the exit code first), or when it
 * is stopped (143, or 137 forcibly), as a real CLI killed by a signal. No thread ever outlives [destroy].
 */
internal class FakeCliProcess(
    override val outputFile: File,
    val command: List<String>,
    val environment: Map<String, String>,
    script: FakeCliProcess.() -> Unit,
) : Process(), FileOutputProcess {
    private val eof = Any()
    private val lines = LinkedBlockingQueue<Any>()
    private val exited = CountDownLatch(1)
    @Volatile private var code: Int? = null
    @Volatile private var plannedExit: Int? = null
    @Volatile var stdinClosed = false
        private set

    /**
     * Runs on the closing thread when stdin is closed, before the CLI sees end-of-input (a test holds the close there). It
     * runs holding this stdin's lock: whatever the hook waits for must never write to or close this process's stdin.
     */
    @Volatile var onStdinClose: (() -> Unit)? = null

    /** Every stdin line the CLI read, in order. */
    val received: MutableList<String> = Collections.synchronizedList(mutableListOf<String>())

    private val stdin = object : OutputStream() {
        private val pending = ByteArrayOutputStream()

        @Synchronized
        override fun write(b: Int) {
            if (stdinClosed) throw java.io.IOException("Stream closed")
            if (b == '\n'.code) {
                lines.put(pending.toString(Charsets.UTF_8.name()))
                pending.reset()
            } else {
                pending.write(b)
            }
        }

        @Synchronized
        override fun close() {
            if (stdinClosed) return
            stdinClosed = true
            onStdinClose?.invoke()
            if (pending.size() > 0) lines.put(pending.toString(Charsets.UTF_8.name()))
            pending.reset()
            lines.put(eof)
        }
    }

    init {
        outputFile.parentFile?.mkdirs()
        outputFile.writeText("")
        Thread({
            runCatching { script() }
            end(plannedExit ?: 0)
        }, "fake-cli").apply { isDaemon = true }.start()
    }

    /** The next stdin line; null at end-of-input or once the process was stopped. */
    fun read(): String? {
        if (code != null) return null
        val next = lines.take()
        if (next === eof || code != null) {
            lines.put(eof) // every later read sees the end too
            return null
        }
        return (next as String).also { received += it }
    }

    /** One output line (stdout and stderr are one stream, as with the native launcher). */
    @Synchronized
    fun write(line: String) {
        if (code != null) return
        FileOutputStream(outputFile, true).use { it.write((line + "\n").toByteArray(Charsets.UTF_8)) }
    }

    /** The code the process exits with when the script returns (a stop that lands after this does not change it). */
    fun exitWith(exitCode: Int) {
        plannedExit = exitCode
    }

    /** The scripted agent of the ACP tests ([FakeAcpAgent]) speaking through this process. */
    fun acpPeer(): FakeAcpAgent.Peer = object : FakeAcpAgent.Peer {
        override fun read(): String? = this@FakeCliProcess.read()
        override fun write(line: String) = this@FakeCliProcess.write(line)
        override fun crash() = end(3)
    }

    private fun end(exitCode: Int) {
        synchronized(this) { if (code == null) code = exitCode }
        lines.put(eof)
        exited.countDown()
    }

    override fun getOutputStream(): OutputStream = stdin
    override fun getInputStream(): InputStream = FileInputStream(outputFile)
    override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
    override fun waitFor(): Int {
        exited.await()
        return code ?: 0
    }

    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = exited.await(timeout, unit)
    override fun exitValue(): Int = code ?: throw IllegalThreadStateException("Process is still running")
    override fun isAlive(): Boolean = code == null
    override fun destroy() = end(plannedExit ?: 143)
    override fun destroyForcibly(): Process = apply { end(plannedExit ?: 137) }

    /**
     * What the bridges' seam spawns: every process started, in order, each by [scriptFor] (the n-th spawn, 0-based),
     * in output files under [dir].
     */
    class Spawner(private val dir: File, private val scriptFor: (Int) -> (FakeCliProcess.() -> Unit)) {
        val spawned: MutableList<FakeCliProcess> = Collections.synchronizedList(mutableListOf<FakeCliProcess>())

        fun seam(rootfs: File) = CliBridgeTestSeam(rootfs) { command, environment ->
            val n = spawned.size
            FakeCliProcess(File(dir, "cli-out-$n.log"), command, environment, scriptFor(n)).also { spawned += it }
        }
    }
}

/** Polls [condition] until it holds or [millis] pass; true when it held (presence checks never use a bare sleep). */
internal fun eventually(millis: Long = 10_000, condition: () -> Boolean): Boolean {
    val deadline = System.currentTimeMillis() + millis
    while (System.currentTimeMillis() < deadline) {
        if (condition()) return true
        Thread.sleep(20)
    }
    return condition()
}
