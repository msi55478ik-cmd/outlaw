package com.jarves.mh.tools.impl

import java.io.File

/** A project directory seen from both sides: the host path and the path inside the Linux env. */
data class ExecDir(val host: File, val guest: String)

/** One finished command. [output] is stdout and stderr merged, unless split by [LinuxExec.runSplit]. */
data class ExecResult(
    val exitCode: Int,
    val output: String,
    val timedOut: Boolean = false,
    val stderr: String = "",
    /**
     * C1 (whole-app audit): the command wrote more than [ExecOutput.DISK_CAP_BYTES] (it was stopped, « sortie trop
     * longue »), or its output was longer than [ExecOutput.MEMORY_CAP_BYTES] and only its head and tail are in [output].
     */
    val truncated: Boolean = false,
    /** C1: the command was stopped because its output passed [ExecOutput.DISK_CAP_BYTES]. */
    val outputTooLong: Boolean = false,
) {
    val ok: Boolean get() = exitCode == 0 && !timedOut && !outputTooLong
}

/**
 * Runs commands inside the app's Linux environment (PRoot on the phone; a plain host shell in
 * unit tests). Backends for MCP, hooks and git only talk to Linux through this, so their parsing
 * and protocols are tested against real `sh`/`git` on the build box.
 */
interface LinuxExec {
    /** False while the Linux environment is not installed: tool entries then stay hidden. */
    fun available(): Boolean

    /** Host directory that is the guest's HOME (`/root`), or null when not installed. */
    fun guestHome(): File?

    /** The directory commands run in when no project is involved (MCP tests, agy mcp …). */
    fun toolsDir(): ExecDir

    /**
     * Runs [argv] in [cwd]. [stdin] is written then closed. [onOutput] receives output chunks as
     * they arrive (git progress). Never throws for a failing command; a missing Linux env or a
     * spawn failure comes back as exit code 127 with the reason in [ExecResult.output].
     */
    suspend fun run(
        argv: List<String>,
        cwd: ExecDir,
        env: Map<String, String> = emptyMap(),
        stdin: String? = null,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        onOutput: ((String) -> Unit)? = null,
    ): ExecResult

    companion object {
        const val DEFAULT_TIMEOUT_MS = 60_000L
        /** Separates stdout from stderr in [runSplit]'s combined output (ASCII RS). */
        const val ERR_MARK = "\u001eOUTLAW-STDERR\u001e"
    }
}

/**
 * Runs [argv] with stdout and stderr kept apart (the PRoot spawn merges them): a small `sh` wrapper
 * writes each to a temp file in the guest and prints them around [LinuxExec.ERR_MARK]. stdout may
 * hold NULs (`git status -z`), so it is never put in a shell variable.
 */
suspend fun LinuxExec.runSplit(
    argv: List<String>,
    cwd: ExecDir,
    env: Map<String, String> = emptyMap(),
    timeoutMs: Long = LinuxExec.DEFAULT_TIMEOUT_MS,
): ExecResult {
    // C1: the two temp files are capped in the guest (ulimit -f, 512-byte blocks) on the `cat`s that write them, never on
    // the command itself: a `git checkout` of a 20 MB file must still write it whole (code critic r1 M1). Past the cap the
    // writer dies (SIGXFSZ), the command gets SIGPIPE, and the wrapper exits 153 (« output too long »).
    // stderr comes first and only its last 64 KiB, so the marker survives the head+tail read of a huge stdout (S1).
    // C6: the temp files go even when the command is stopped (a timeout's TERM runs the EXIT trap).
    // Known (code critic r2 N-S1, accepted): writing through pipes means a child the command backgrounds without
    // redirecting its output (a git hook's `cmd &`) holds the call until that child ends or the timeout. git's own
    // daemons (auto-gc, credential cache, ssh ControlPersist) close or redirect their stdio, so plain git is unaffected.
    // A temp-file writer that fails maps to 153 (« output too long ») while the wrapper can still note it. On a disk so full
    // that the wrapper's own one-line notes fail too, the call ends with exit 1 and an empty stderr: a failure with no
    // reason (code critic r3 N1: stated, not fixed in 2.1).
    val script = "o=\$(mktemp); e=\$(mktemp); s=\$(mktemp); t=\$(mktemp); trap 'rm -f \"\$o\" \"\$e\" \"\$s\" \"\$t\"' EXIT; trap 'exit 143' TERM INT HUP; { { \"\$@\" 2>&3 3>&-; echo \$? >\"\$s\"; } | (ulimit -f ${ExecOutput.SPLIT_FILE_CAP_BLOCKS} 2>/dev/null; cat >\"\$o\" || echo o >>\"\$t\") 3>&-; } 3>&1 | (ulimit -f ${ExecOutput.SPLIT_FILE_CAP_BLOCKS} 2>/dev/null; cat >\"\$e\" || echo e >>\"\$t\"); c=\$(cat \"\$s\"); tail -c 65536 \"\$e\"; printf '\\036OUTLAW-STDERR\\036'; cat \"\$o\"; if [ -s \"\$t\" ]; then exit 153; fi; exit \${c:-1}"
    val raw = run(listOf("sh", "-c", script, "sh") + argv, cwd, env, timeoutMs = timeoutMs)
    val capped = if (raw.exitCode == ExecOutput.EXIT_FILE_TOO_BIG) raw.copy(truncated = true, outputTooLong = true) else raw
    val at = capped.output.indexOf(LinuxExec.ERR_MARK)
    return if (at < 0) capped.copy(stderr = capped.output) else capped.copy(
        output = capped.output.substring(at + LinuxExec.ERR_MARK.length),
        stderr = capped.output.substring(0, at),
    )
}
