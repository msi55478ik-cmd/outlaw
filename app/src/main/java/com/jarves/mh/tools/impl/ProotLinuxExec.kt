package com.jarves.mh.tools.impl

import android.content.Context
import com.jarves.mh.runtime.RuntimeInstaller
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** [LinuxExec] on the phone: [RuntimeInstaller.process] (PRoot), output tailed from its log file (capped, C1: [ExecWatch]). */
class ProotLinuxExec(
    private val context: Context,
    private val installer: RuntimeInstaller,
) : LinuxExec {
    override fun available(): Boolean = runCatching { installer.isInstalled() }.getOrDefault(false)

    override fun guestHome(): File? = if (available()) File(installer.installedRuntime().rootfs, "root") else null

    override fun toolsDir(): ExecDir = ExecDir(File(context.filesDir, "workspaces/outlaw-tools").apply { mkdirs() }, "/workspace/outlaw-tools")

    override suspend fun run(
        argv: List<String>,
        cwd: ExecDir,
        env: Map<String, String>,
        stdin: String?,
        timeoutMs: Long,
        onOutput: ((String) -> Unit)?,
    ): ExecResult = withContext(Dispatchers.IO) {
        if (!available()) return@withContext ExecResult(127, "Linux environment not installed")
        val out = File(context.cacheDir, "tools-exec-${System.nanoTime()}.log")
        val process = try {
            val rt = installer.installedRuntime()
            installer.process(rt.proot, rt.rootfs, cwd.host, env, argv, guestWorkspacePath = cwd.guest, outputFile = out)
        } catch (e: Exception) {
            out.delete()
            return@withContext ExecResult(127, e.message.orEmpty())
        }
        currentCoroutineContext()[ExecProcessSink]?.onStart?.invoke(process)
        try {
            runCatching {
                process.outputStream.use { s -> if (stdin != null) s.write(stdin.toByteArray()) }
            }
            val deadline = System.currentTimeMillis() + timeoutMs
            val tail = onOutput?.let { ExecOutput.LiveTail(out, it) }
            val watch = ExecWatch(process, out, deadline, POLL_MS)
            while (true) {
                tail?.pump()
                if (watch.step(cancelled = !currentCoroutineContext().isActive)) break
                delay(1)
            }
            tail?.pump()
            watch.result()
        } finally {
            // IDEAS-1d: a cancellation thrown at delay() must not leave the command (and its children) running.
            if (process.isAlive) runCatching { com.jarves.mh.outlaw.tool.ProcessTree.kill(process) }
            out.delete()
        }
    }

    companion object { private const val POLL_MS = 150L }
}
