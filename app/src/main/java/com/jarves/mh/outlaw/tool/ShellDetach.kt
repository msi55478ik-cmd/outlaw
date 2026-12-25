package com.jarves.mh.outlaw.tool

import com.jarves.mh.tools.impl.ExecResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * IDEAS-1b (2) « Passer en arrière-plan » (Grok Build idea, own implementation — no code ported): a foreground shell
 * command that runs long can be moved to the background from its card in the chat. [ShellTool] registers each
 * foreground command here by its tool call id; the card's button completes the signal; the tool then adopts the
 * still-running command into [ProcessLedger] and returns at once, so the agent and the chat go on. The command's output
 * keeps going to the ledger's log (process_output), and process_stop / the emergency stop cancel it.
 */
object ShellDetach {
    /** The button appears on a running shell card after this long. */
    const val OFFER_AFTER_MS = 10_000L
    /** A command moved to the background is stopped after this long at most (the foreground timeout no longer applies). */
    const val BACKGROUND_MAX_MS = 6 * 60 * 60_000L

    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val signals = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val _active = MutableStateFlow<Set<String>>(emptySet())
    /** Tool call ids of the foreground shell commands that can be moved to the background now. */
    val active: StateFlow<Set<String>> = _active.asStateFlow()

    fun register(callId: String): CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { signals[callId] = it; publish() }

    fun unregister(callId: String) {
        signals.remove(callId)
        publish()
    }

    /** The card id is the tool call id; for an engine whose card ids differ, the only running command when there is one. */
    /** The card id is the tool call id (IDEAS-1d, RV SHOULD-1: no « the only running command » fallback — a stale card never moves another command). */
    fun canDetach(cardId: String): Boolean = signals.containsKey(cardId)

    fun request(cardId: String): Boolean = signals[cardId]?.complete(Unit) ?: false

    private fun publish() {
        _active.value = signals.keys.toSet()
    }
}

/**
 * A [Process] view of a command adopted by [ProcessLedger]: alive while the job runs. [destroy] kills the real OS
 * process AND its descendants ([ProcessTree.kill], IDEAS-1d RV MUST-2), cancels the job and waits (bounded) for it to
 * end, so [isAlive] reports the real state afterwards.
 */
class DetachedCommandProcess(
    private val job: Deferred<ExecResult>,
    private val result: () -> ExecResult?,
    private val process: () -> Process? = { null },
) : Process() {
    @Volatile private var cancelled = false

    override fun getOutputStream(): OutputStream = object : OutputStream() {
        override fun write(b: Int) {}
    }
    override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
    override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))

    override fun waitFor(): Int {
        runBlocking { job.join() }
        return exitValue()
    }

    override fun exitValue(): Int {
        if (isAlive) throw IllegalThreadStateException("running")
        if (cancelled) return EXIT_STOPPED
        val r = result() ?: return EXIT_STOPPED
        return if (r.timedOut) EXIT_STOPPED else r.exitCode
    }

    override fun destroy() {
        cancelled = true
        process()?.let { runCatching { ProcessTree.kill(it) } }
        job.cancel()
        runBlocking { withTimeoutOrNull(5_000) { job.join() } }
    }

    override fun isAlive(): Boolean = !job.isCompleted

    companion object {
        const val EXIT_STOPPED = 137
    }
}
