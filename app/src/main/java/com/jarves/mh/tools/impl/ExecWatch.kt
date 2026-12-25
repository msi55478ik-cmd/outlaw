package com.jarves.mh.tools.impl

import com.jarves.mh.outlaw.tool.ProcessTree
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * C1: watches one command whose output goes to [log] (the PRoot spawn writes it there itself). Each [step] waits up to
 * [pollMs] for the process, then stops its whole tree when the run was cancelled, the [deadline] passed, or the log
 * grew past [cap] (« sortie trop longue »). [result] reads the log with [ExecOutput.read], never whole.
 */
class ExecWatch(
    private val process: Process,
    private val log: File,
    private val deadline: Long,
    private val pollMs: Long,
    private val cap: Long = ExecOutput.DISK_CAP_BYTES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    var timedOut: Boolean = false
        private set
    var tooLong: Boolean = false
        private set

    /** True when the watch is over (the process ended or was stopped). */
    fun step(cancelled: Boolean): Boolean {
        if (process.waitFor(pollMs, TimeUnit.MILLISECONDS)) return true
        when {
            ExecOutput.overCap(log, cap) -> tooLong = true
            clock() > deadline -> timedOut = true
            cancelled -> Unit
            else -> return false
        }
        // IDEAS-1d: the whole tree (PRoot's tracees, a `sh -c` child), not only the proot process.
        ProcessTree.kill(process)
        return true
    }

    fun result(): ExecResult {
        val read = ExecOutput.read(log)
        val code = when {
            timedOut -> 124
            else -> runCatching { process.exitValue() }.getOrDefault(1).let { if (tooLong && it == 0) 1 else it }
        }
        return ExecResult(code, read.text, timedOut, truncated = tooLong || read.clipped, outputTooLong = tooLong)
    }
}
