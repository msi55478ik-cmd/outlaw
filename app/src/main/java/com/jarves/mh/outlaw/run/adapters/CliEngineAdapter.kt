package com.jarves.mh.outlaw.run.adapters

import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import com.jarves.mh.outlaw.run.EngineAdapter
import com.jarves.mh.outlaw.run.EngineId
import com.jarves.mh.outlaw.run.RunSpec
import com.jarves.mh.runtime.RuntimeBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * How a CLI turn is launched on its bridge (the app supplies the project slug/kind, the chat history and the provider
 * profile, exactly as ChatSession does). [resume] = a NEW turn in the same chat, carrying the chat's saved history and
 * [CliEngineAdapter.RESUME_PROMPT], never the original prompt again. RV-H6a SHOULD 3: no bridge resumes the engine's own
 * session today (no Claude `--resume`, dsh session, agy conversation id or ACP `session/load` is passed); the
 * [resume]/engineSessionId parameters are the R2 seam for that.
 */
fun interface CliLauncher {
    suspend fun start(bridge: RuntimeBridge, spec: RunSpec, prompt: String, resume: Boolean, engineSessionId: String?): String
}

/**
 * agy, Claude Code, dsh and ACP (Cursor, Copilot) behind the host's [EngineAdapter] seam (NATIVE_HARNESS §11). A CLI
 * bridge runs one session at a time, so every bridge event between start and its terminal event belongs to the run
 * that started it and is forwarded to that run's emit (the host sequences and journals it).
 *
 * F5 S7: registered in production by VmRunHost.registerCliEngines for host-submitted CLI runs (an agent routine on its
 * own engine). Chat turns on the CLI engines still run through ChatSession and are tracked by the host
 * (RunHostImpl.track); the host keeps a submitted run queued while its engine runs anything else.
 */
class CliEngineAdapter(
    override val id: EngineId,
    private val bridge: RuntimeBridge,
    private val scope: CoroutineScope,
    private val launcher: CliLauncher,
) : EngineAdapter {

    private class Active(val runId: String, val emit: suspend (RuntimeEvent) -> Unit) {
        var sessionId: String? = null
        var job: Job? = null
    }

    @Volatile private var active: Active? = null
    @Volatile private var releasedAt: Long = 0L

    /**
     * F5 S7: a host-submitted run (a routine) holds this bridge, or held it within [OWN_TAIL_MS] (its last events may
     * still be on their way). The chats' collector does not hand those events to the open chat.
     */
    fun ownsBridge(now: Long = System.currentTimeMillis()): Boolean = active != null || now - releasedAt < OWN_TAIL_MS

    /** CRITIC_F5_R3 NIT-R3-1: a host-submitted run holds this bridge right now (no tail). */
    fun holdsRun(): Boolean = active != null

    override suspend fun start(spec: RunSpec, emit: suspend (RuntimeEvent) -> Unit): String =
        launch(spec, spec.prompt, resume = false, engineSessionId = null, emit = emit)

    override suspend fun resume(runId: String, engineSessionId: String, emit: suspend (RuntimeEvent) -> Unit): Boolean {
        val spec = specFor?.invoke(runId) ?: return false
        return runCatching { launch(spec, RESUME_PROMPT, resume = true, engineSessionId = engineSessionId, emit = emit) }.isSuccess
    }

    /** F5 S7: told when a run lets the bridge go (production: the chats' queue drains once the tail is over). */
    @Volatile var onReleased: (() -> Unit)? = null

    private fun released() { runCatching { onReleased?.invoke() } }

    /** The host's spec lookup (set by the host owner; a resume needs the run's project and chat). */
    @Volatile var specFor: ((String) -> RunSpec?)? = null

    private suspend fun launch(spec: RunSpec, prompt: String, resume: Boolean, engineSessionId: String?, emit: suspend (RuntimeEvent) -> Unit): String {
        active?.let { prev -> if (prev.runId != spec.runId) error("${id.stableId} runs one session at a time") }
        val a = Active(spec.runId, emit)
        active = a
        a.job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            bridge.events.collect { e ->
                if (active !== a) return@collect
                if (e is RuntimeEvent.SessionCompleted || e is RuntimeEvent.SessionFailed) {
                    // F5 R3 N-M1: the bridge is free BEFORE the host hears the end — the host's end() starts the next
                    // queued routine on this same bridge straight away.
                    releasedAt = System.currentTimeMillis()
                    active = null
                    a.emit(e)
                    released()
                    a.job?.cancel()
                } else {
                    a.emit(e)
                }
            }
        }
        return try {
            launcher.start(bridge, spec, prompt, resume, engineSessionId).also { a.sessionId = it }
        } catch (t: Throwable) {
            if (active === a) { releasedAt = System.currentTimeMillis(); active = null; released() }
            a.job?.cancel()
            emit(RuntimeEvent.SessionFailed(spec.runId, t.message ?: "start failed", StopReason.NOT_INSTALLED))
            throw t
        }
    }

    /** F5 R3 S-R2-1: the host ended this run (stop, time cap, a CLI that hangs) — the bridge is no longer held by it. */
    override fun onRunEnded(runId: String) {
        val a = active?.takeIf { it.runId == runId } ?: return
        releasedAt = System.currentTimeMillis()
        active = null
        released()
        a.job?.cancel()
    }

    override suspend fun stop(runId: String) {
        val a = active?.takeIf { it.runId == runId } ?: return
        a.sessionId?.let { bridge.stopSession(it) } ?: bridge.stopActiveSession()
    }

    companion object {
        /** F5 S7: how long after a routine's end its bridge's late events still belong to it, not to the open chat. */
        const val OWN_TAIL_MS = 5_000L

        /** Sent instead of the original prompt when a session is resumed after Outlaw restarted (never re-sends it). */
        const val RESUME_PROMPT = "Outlaw a redémarré pendant ta tâche. Reprends exactement où tu t'étais arrêté. " +
            "Si une autorisation était en attente, elle n'a PAS été donnée : redemande-la."
    }
}
