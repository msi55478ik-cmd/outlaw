package com.jarves.mh.tools.impl

import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** [LinuxExec] for unit tests: real processes on the build box (sh, git, python3), HOME = [home]. */
class HostLinuxExec(
    private val home: File,
    private val tools: File = File(home, "tools").apply { mkdirs() },
    var installed: Boolean = true,
) : LinuxExec {
    val calls = mutableListOf<List<String>>()

    override fun available(): Boolean = installed
    override fun guestHome(): File? = if (installed) home else null
    override fun toolsDir(): ExecDir = ExecDir(tools, tools.absolutePath)

    override suspend fun run(
        argv: List<String>,
        cwd: ExecDir,
        env: Map<String, String>,
        stdin: String?,
        timeoutMs: Long,
        onOutput: ((String) -> Unit)?,
    ): ExecResult = withContext(Dispatchers.IO) {
        calls += argv
        val pb = ProcessBuilder(argv).directory(cwd.host).redirectErrorStream(true)
        pb.environment().putAll(mapOf("HOME" to home.absolutePath, "GIT_CONFIG_NOSYSTEM" to "1") + env)
        val p = try { pb.start() } catch (e: Exception) { return@withContext ExecResult(127, "${argv.first()}: not found") }
        coroutineContext[ExecProcessSink]?.onStart?.invoke(p)
        runCatching { p.outputStream.use { s -> if (stdin != null) s.write(stdin.toByteArray()) } }
        val out = StringBuilder()
        val reader = Thread {
            val buf = CharArray(4096)
            val r = p.inputStream.reader()
            while (true) {
                val n = r.read(buf)
                if (n < 0) break
                val chunk = String(buf, 0, n)
                synchronized(out) { out.append(chunk) }
                onOutput?.invoke(chunk)
            }
        }.apply { start() }
        val done = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!done) { p.destroyForcibly(); p.waitFor() }
        reader.join(5_000)
        ExecResult(if (done) p.exitValue() else 124, synchronized(out) { out.toString() }, timedOut = !done)
    }
}
