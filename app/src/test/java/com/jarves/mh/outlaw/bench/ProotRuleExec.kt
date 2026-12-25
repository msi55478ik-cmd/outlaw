package com.jarves.mh.outlaw.bench

import com.jarves.mh.runtime.GuestWorkspacePath
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.ExecResult
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File

/**
 * A [LinuxExec] test double that behaves like ProotLinuxExec on the phone where paths matter: a working folder whose
 * guest path RuntimeInstaller.process would refuse ([GuestWorkspacePath], the same rule object) gives exit 127
 * "Invalid project workspace path" without running anything; the working folder is bound as its guest path, and
 * `/root/...` resolves inside [rootfs] (what PRoot sees without a bind). Guest paths in argv and in env values are
 * translated to their host folders, then [inner] runs the command for real.
 */
class ProotRuleExec(val rootfs: File, private val toolsHost: File, private val inner: LinuxExec) : LinuxExec {
    /** Every refused working folder (guest path), in order. */
    val refused = mutableListOf<String>()

    override fun available(): Boolean = true
    override fun guestHome(): File = File(rootfs, "root")
    override fun toolsDir(): ExecDir = ExecDir(toolsHost.apply { mkdirs() }, "/workspace/outlaw-tools")

    /** The host file a guest path names, for a command whose working folder is [cwd]. */
    fun hostOf(guest: String, cwd: ExecDir? = null): String = when {
        cwd != null && (guest == cwd.guest || guest.startsWith(cwd.guest + "/")) -> cwd.host.absolutePath + guest.removePrefix(cwd.guest)
        guest == "/root" || guest.startsWith("/root/") -> File(rootfs, guest.removePrefix("/")).absolutePath
        else -> guest
    }

    override suspend fun run(
        argv: List<String>,
        cwd: ExecDir,
        env: Map<String, String>,
        stdin: String?,
        timeoutMs: Long,
        onOutput: ((String) -> Unit)?,
    ): ExecResult {
        if (!GuestWorkspacePath.isValid(cwd.guest)) {
            synchronized(refused) { refused += cwd.guest }
            return ExecResult(127, "Invalid project workspace path")
        }
        // Like RuntimeInstaller.process: the bind's mount point exists in the rootfs.
        File(rootfs, cwd.guest.removePrefix("/")).mkdirs()
        return inner.run(
            argv.map { hostOf(it, cwd) },
            ExecDir(cwd.host, cwd.host.absolutePath),
            env.mapValues { hostOf(it.value, cwd) },
            stdin,
            timeoutMs,
            onOutput,
        )
    }
}
