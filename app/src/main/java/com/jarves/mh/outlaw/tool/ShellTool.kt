package com.jarves.mh.outlaw.tool

import kotlinx.coroutines.cancelAndJoin
import com.jarves.mh.tools.impl.ExecResult
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.async
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.fs.Args
import com.jarves.mh.outlaw.tool.fs.badArgs
import com.jarves.mh.outlaw.tool.fs.boolProp
import com.jarves.mh.outlaw.tool.fs.intProp
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.outlaw.tool.fs.toolError
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.LinuxExec
import kotlinx.coroutines.currentCoroutineContext

/**
 * A tool whose real effect depends on its arguments says so per call. The contract's gate reads ToolSpec.access
 * (the widest declared effect); a loop that knows this interface can ask with the call's own access instead
 * (`(tool as? CallAccess)?.accessFor(call) ?: tool.spec.access`), so a `curl` asks even in Auto before it runs.
 */
interface CallAccess {
    fun accessFor(call: ToolCall): ToolAccess
}

/**
 * The access to gate [call] with (RV-H3b MUST 1): the tool's own per-call access when it has one ([CallAccess], also
 * through [RuleGuardedTool], which forwards it), else the declared [ToolSpec.access]. H1's loop passes THIS to
 * [ToolGate.clear] (or calls [ToolGate.clearCall]), so `str_replace_editor` view is READ (no card, allowed in Plan)
 * while its create/str_replace/insert stay WRITE, and a shell `curl` is NETWORK.
 */
fun Tool.accessFor(call: ToolCall): ToolAccess = (this as? CallAccess)?.accessFor(call) ?: spec.access

/**
 * Marks the [Tool.run] of ONE call that was cleared by [ToolGate] with the call's OWN access ([accessFor] /
 * ToolGate.clearCall): H1's loop runs every registry call inside `withContext(ClearedPerCall(call))`. [EscalationGate]
 * stays silent only for that exact call (same id and arguments) because the NETWORK / DESTRUCTIVE question was already
 * asked for it; a nested call a tool makes inside its own run() (another id or other arguments) still gets the re-ask
 * (RV-H1b SHOULD 1), and so does any other caller.
 */
class ClearedPerCall(
    val callId: String,
    val argumentsJson: String,
    /** True only when the gate showed a card for THIS call and a person's own tap said yes (AllowSource.byPerson). */
    val personSaidYes: Boolean = false,
    /** That yes came from the notification, which shows only the start of a long request (Blender round-2 S1). */
    val viaNotification: Boolean = false,
) : kotlin.coroutines.CoroutineContext.Element {
    constructor(call: ToolCall, personSaidYes: Boolean = false, viaNotification: Boolean = false) :
        this(call.id, call.argumentsJson, personSaidYes, viaNotification)

    /** True when [call] is the very call the loop cleared. */
    fun covers(call: ToolCall): Boolean = call.id == callId && call.argumentsJson == argumentsJson

    companion object Key : kotlin.coroutines.CoroutineContext.Key<ClearedPerCall>

    override val key: kotlin.coroutines.CoroutineContext.Key<*> get() = Key
}

/**
 * Re-asks for a call whose own access is stricter than what the gate cleared it for (a shell `curl` in Auto, where the
 * EXEC call ran without a card): « Règle de deux » — nothing leaves the phone without a yes, in every mode. Skipped inside
 * [ClearedPerCall]: H1's loop already gated the call with [accessFor] (RV-H1c: no double card).
 * Goes through the same [ToolGate] and broker as every call; there is no allow here.
 */
class EscalationGate(private val gate: ToolGate, private val modes: ApprovalModeSource) {
    /** Null when the call may run; else the refusal outcome to return to the model. */
    suspend fun check(tool: Tool, call: ToolCall, context: ToolContext, callAccess: ToolAccess): ToolOutcome? {
        if (callAccess == tool.spec.access || callAccess == ToolAccess.READ) return null
        // The loop already asked with this call's own access (NETWORK / DESTRUCTIVE ask in every mode): one card per call.
        if (currentCoroutineContext()[ClearedPerCall]?.covers(call) == true) return null
        val mode = modes.modeFor(context.projectId)
        // Demander already showed this exact command on a card (the person read it); Plan never reaches run().
        if (mode != ProjectApprovalMode.AUTO) return null
        val result = gate.clear(mode, callAccess, buildAsk = {
            ApprovalAsk(context.runId, context.projectSlug, call, tool.preview(call, context).copy(canAlwaysAllow = false))
        })
        return when (result) {
            is GateResult.Cleared -> null
            is GateResult.Blocked -> ToolOutcome(
                content = "refused: ${result.reason}${if (result.detail.isNotBlank()) " (${result.detail})" else ""}; the action did not happen",
                summary = "refusé : ${result.reason.name.lowercase()}",
                isError = true,
            )
        }
    }
}

/**
 * shell: `sh -c` in the project folder inside the Linux env (PRoot) through [LinuxExec] — timeout, live output to
 * [progress], output clipped head+tail with the exit code, keys and proxies unset (the « Règle de deux »: keys only ever
 * reach the provider client). `background: true` starts a dev server or watcher through [ProcessLedger] (HARNESS_ALL 57).
 * Declared EXEC (never READ). [accessFor] raises a call that leaves the phone to NETWORK and a history/disk wipe to
 * DESTRUCTIVE; [escalation] re-asks for those in Auto.
 */
class ShellTool(
    private val exec: LinuxExec,
    private val ledger: ProcessLedger? = null,
    private val escalation: EscalationGate? = null,
    private val progress: ((callId: String, chunk: String) -> Unit)? = null,
    private val defaultTimeoutMs: Long = 120_000,
    private val maxOutputChars: Int = OutputClip.DEFAULT_MAX_CHARS,
) : Tool, CallAccess {
    override val spec = ToolSpec(
        name = NAME,
        description = "Run a shell command (sh -c) in the project folder on the phone's Linux. Returns exit code and output " +
            "(long output is cut in the middle). timeout_ms up to 600000. background=true for servers/watchers (see process_list).",
        parametersSchema = objectSchema(
            listOf(
                "command" to stringProp("The command line"),
                "timeout_ms" to intProp("Timeout in milliseconds (default 120000)"),
                "background" to boolProp("Start in the background and return at once"),
                "description" to stringProp("What the command does, in a few words, for the person"),
            ),
            listOf("command"),
        ),
        access = ToolAccess.EXEC,
    )

    override fun accessFor(call: ToolCall): ToolAccess = accessFor(Args.parse(call.argumentsJson)?.str("command").orEmpty())

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val args = Args.parse(call.argumentsJson)
        val command = args?.str("command").orEmpty()
        val access = accessFor(command)
        val simple = ShellSplit.segments(command).size <= 1 && listOf("<", ">", "`", "$(").none { it in command }
        return ApprovalPreview(
            kind = if (access == ToolAccess.NETWORK) ApprovalKind.NETWORK else ApprovalKind.COMMAND,
            summary = args?.str("description")?.takeIf { it.isNotBlank() } ?: (if (args?.bool("background") == true) "Lancer en arrière-plan" else "Exécuter une commande"),
            commandOrPath = command,
            canAlwaysAllow = simple && access == ToolAccess.EXEC,
        )
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val args = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", EXPECTED)
        val command = args.str("command")?.takeIf { it.isNotBlank() } ?: return badArgs(NAME, "command is missing", EXPECTED)
        escalation?.check(this, call, context, accessFor(command))?.let { return it }
        if (!exec.available()) return toolError(NAME, "the Linux environment is not installed (Réglages › Linux)")
        val dir = ExecDir(context.hostWorkspace, context.guestWorkspace)
        if (args.bool("background") == true) {
            val l = ledger ?: return toolError(NAME, "background processes are not available here")
            val entry = l.start(context.runId, scrubbed(command), dir, RUN_ENV).getOrElse { return toolError(NAME, it.message ?: "could not start") }
            return ToolOutcome(
                content = "started background process #${entry.id}: $command\nRead its output with process_output {\"id\": ${entry.id}}; stop it with process_stop.",
                summary = "arrière-plan #${entry.id} : ${OutputClip.oneLine(command, 80)}",
            )
        }
        val timeout = (args.long("timeout_ms") ?: defaultTimeoutMs).coerceIn(1_000, MAX_TIMEOUT_MS)
        val l = ledger
        val result = if (l == null) {
            exec.run(listOf("sh", "-c", scrubbed(command)), dir, RUN_ENV, timeoutMs = timeout, onOutput = progress?.let { p -> { chunk: String -> p(call.id, chunk) } })
        } else {
            when (val r = runDetachable(l, call, context, command, dir, timeout)) {
                is Detachable.Done -> r.result
                is Detachable.Moved -> return ToolOutcome(
                    content = "the person moved this command to the background as process #${r.entry.id}; it keeps running.\n" +
                        "Read its output with process_output {\"id\": ${r.entry.id}}; stop it with process_stop.",
                    summary = "Passé en arrière-plan #${r.entry.id} : ${OutputClip.oneLine(command, 80)}",
                )
            }
        }
        val body = OutputClip.clip(result.output.trimEnd(), maxOutputChars)
        val status = when {
            result.outputTooLong -> com.jarves.mh.tools.impl.ExecOutput.tooLongStatus()
            result.timedOut -> "timed out after ${timeout / 1000}s (process stopped)"
            else -> "exit code ${result.exitCode}"
        }
        val verdict = when {
            // C1: translated for display by the chat (« sortie trop longue »), see ToolSummaryText.
            result.outputTooLong -> com.jarves.mh.tools.impl.ExecOutput.TOO_LONG_SUMMARY
            result.timedOut -> "timeout"
            else -> result.exitCode.toString()
        }
        return ToolOutcome(
            content = (if (body.isEmpty()) "(no output)" else body) + "\n[$status]",
            summary = "$ ${OutputClip.oneLine(command, 80)} → $verdict",
            isError = result.exitCode != 0 || result.timedOut || result.outputTooLong,
        )
    }

    private sealed interface Detachable {
        class Done(val result: ExecResult) : Detachable
        class Moved(val entry: ProcessLedger.Entry) : Detachable
    }

    /**
     * IDEAS-1b (2): runs the command so the person can move it to the background ([ShellDetach]). The foreground
     * [timeoutMs] is enforced here (the exec gets [ShellDetach.BACKGROUND_MAX_MS], so a moved command is not killed at
     * the foreground timeout); every output chunk also goes to a ledger log, ready for process_output after a move.
     */
    private suspend fun runDetachable(l: ProcessLedger, call: ToolCall, context: ToolContext, command: String, dir: ExecDir, timeoutMs: Long): Detachable {
        val log = l.newLog()
        val done = java.util.concurrent.atomic.AtomicReference<ExecResult?>(null)
        val p = progress
        // IDEAS-1d (RV MUST-2): the OS process, so a stop kills its whole tree; (RV SHOULD-3) no card progress once moved.
        val started = java.util.concurrent.atomic.AtomicReference<Process?>(null)
        val moved = java.util.concurrent.atomic.AtomicBoolean(false)
        val job = ShellDetach.scope.async(com.jarves.mh.tools.impl.ExecProcessSink { started.set(it) }) {
            exec.run(listOf("sh", "-c", scrubbed(command)), dir, RUN_ENV, timeoutMs = ShellDetach.BACKGROUND_MAX_MS, onOutput = { chunk: String ->
                // C1: the ledger copy is capped on disk like the exec log (the exec stops the command at the cap).
                runCatching { com.jarves.mh.tools.impl.ExecOutput.appendCapped(log, chunk) }
                if (!moved.get()) p?.invoke(call.id, chunk)
            }).also { done.set(it) }
        }
        val signal = ShellDetach.register(call.id)
        val timer = ShellDetach.scope.async { kotlinx.coroutines.delay(timeoutMs) }
        try {
            val outcome = select<Int> {
                job.onAwait { 0 }
                signal.onAwait { 1 }
                timer.onAwait { 2 }
            }
            return when (outcome) {
                0 -> Detachable.Done(job.await())
                1 -> {
                    moved.set(true)
                    Detachable.Moved(l.adopt(context.runId, command, log, DetachedCommandProcess(job, { done.get() }, { started.get() })))
                }
                else -> {
                    // IDEAS-1d (RV SHOULD-2): the tree is killed and the job joined before the log is read and deleted.
                    started.get()?.let { runCatching { ProcessTree.kill(it) } }
                    kotlinx.coroutines.withTimeoutOrNull(5_000) { job.cancelAndJoin() }
                    // C1: never read whole (a timed-out `yes` left a log as big as the cap).
                    val read = runCatching { com.jarves.mh.tools.impl.ExecOutput.read(log) }.getOrNull()
                    runCatching { log.delete() }
                    Detachable.Done(ExecResult(-1, read?.text.orEmpty(), timedOut = true, truncated = read?.clipped == true))
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (!moved.get()) started.get()?.let { runCatching { ProcessTree.kill(it) } }
            job.cancel()
            throw e
        } finally {
            timer.cancel()
            ShellDetach.unregister(call.id)
            if (!job.isActive && done.get() != null && l.list().none { it.log == log }) runCatching { log.delete() }
        }
    }

    companion object {
        const val NAME = "shell"
        const val MAX_TIMEOUT_MS = 600_000L
        private const val EXPECTED = """{"command": "./gradlew test", "timeout_ms": 300000}"""

        /** Proxy and key variables cleared for every command (set empty AND unset in the shell). */
        val SCRUBBED_VARS = listOf(
            "http_proxy", "https_proxy", "HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "all_proxy", "NO_PROXY",
            "OPENAI_API_KEY", "ANTHROPIC_API_KEY", "GEMINI_API_KEY", "GOOGLE_API_KEY", "DEEPSEEK_API_KEY", "OPENROUTER_API_KEY",
            "GH_TOKEN", "GITHUB_TOKEN", "CURSOR_API_KEY",
        )
        val SCRUB_ENV: Map<String, String> = SCRUBBED_VARS.associateWith { "" }

        /** 0.2.2 A3-12: the scrubbed secrets plus the non-interactive defaults ([NonInteractiveEnv]). */
        val RUN_ENV: Map<String, String> = SCRUB_ENV + NonInteractiveEnv.VARS

        fun scrubbed(command: String): String = "unset ${SCRUBBED_VARS.joinToString(" ")} 2>/dev/null; $command"

        private val NETWORK = Regex(
            """(^|[\s;&|(`])(curl|wget|nc|ncat|netcat|telnet|ssh|scp|sftp|rsync|ftp|aria2c|httpie|http)\s|""" +
                """(^|[\s;&|(`])git\s+(push|fetch|pull|clone|ls-remote|remote\s+update)\b|""" +
                """(^|[\s;&|(`])(npm|pnpm|yarn)\s+publish\b|(^|[\s;&|(`])(twine|gh)\s+(upload|release|repo|pr|api)\b""",
        )
        private val DESTRUCTIVE = Regex(
            """(^|[\s;&|(`])(rm\s+-[a-zA-Z]*[rRf]|rm\s+--(recursive|force)|git\s+push\b.*(\s-f\b|--force)|""" +
                """git\s+(reset\s+--hard|clean\s+-[a-zA-Z]*[fdx]|rebase\b|filter-branch|checkout\s+--\s|restore\s+--source)|mkfs|dd\s+|shred\s)""",
        )

        /** The call's real effect: DESTRUCTIVE > NETWORK > EXEC (a shell is never READ). */
        fun accessFor(command: String): ToolAccess = when {
            DESTRUCTIVE.containsMatchIn(command) -> ToolAccess.DESTRUCTIVE
            NETWORK.containsMatchIn(command) -> ToolAccess.NETWORK
            else -> ToolAccess.EXEC
        }

        /**
         * « Commande directe » (HARNESS_ALL 40): a chat message starting with `!` is a shell command typed by the person.
         * Returns the command, or null when the text is not one. It still runs through the gate like any shell call.
         */
        fun bangCommand(text: String): String? {
            val t = text.trimStart()
            if (!t.startsWith("!") || t.startsWith("!!")) return null
            return t.substring(1).trim().takeIf { it.isNotEmpty() }
        }
    }
}

/** process_list / process_output / process_stop over [ProcessLedger] (HARNESS_ALL 57). */
class ProcessListTool(private val ledger: ProcessLedger) : Tool {
    override val spec = ToolSpec(NAME, "List the background processes started in this run (id, state, command).", objectSchema(emptyList()), ToolAccess.READ)
    override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, NAME, NAME)
    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val list = ledger.list(context.runId)
        return ToolOutcome(if (list.isEmpty()) "no background process" else list.joinToString("\n") { ledger.describe(it) }, "processus : ${list.count { it.alive }} actifs")
    }
    companion object { const val NAME = "process_list" }
}

class ProcessOutputTool(private val ledger: ProcessLedger) : Tool {
    override val spec = ToolSpec(
        NAME, "Read the latest output of a background process.",
        objectSchema(listOf("id" to intProp("Process id from process_list"), "lines" to intProp("How many last lines (default 80)")), listOf("id")),
        ToolAccess.READ,
    )
    override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, NAME, NAME)
    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val args = Args.parse(call.argumentsJson)
        val id = args?.int("id") ?: return badArgs(NAME, "id is missing", """{"id": 1}""")
        val e = ledger.get(id)?.takeIf { it.runId == context.runId } ?: return toolError(NAME, "no background process #$id in this run")
        val out = ledger.output(id, args.int("lines") ?: 80).orEmpty()
        return ToolOutcome(ledger.describe(e) + "\n" + out.ifEmpty { "(no output yet)" }, "sortie #$id")
    }
    companion object { const val NAME = "process_output" }
}

class ProcessStopTool(private val ledger: ProcessLedger) : Tool {
    override val spec = ToolSpec(
        NAME, "Stop a background process (id), or all of this run's (all=true).",
        objectSchema(listOf("id" to intProp("Process id"), "all" to boolProp("Stop every background process of this run"))),
        ToolAccess.EXEC,
    )
    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val args = Args.parse(call.argumentsJson)
        val what = if (args?.bool("all") == true) "tous les processus" else "le processus #${args?.int("id")}"
        return ApprovalPreview(ApprovalKind.COMMAND, "Arrêter $what", "process_stop ${call.argumentsJson}")
    }
    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val args = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", """{"id": 1}""")
        if (args.bool("all") == true) {
            val n = ledger.stopAll(context.runId)
            return ToolOutcome("stopped $n process(es)", "arrêtés : $n")
        }
        val id = args.int("id") ?: return badArgs(NAME, "id or all is required", """{"id": 1}""")
        if (ledger.get(id)?.runId != context.runId) return toolError(NAME, "no background process #$id in this run")
        return if (ledger.stop(id)) ToolOutcome("stopped #$id", "arrêté #$id") else toolError(NAME, "#$id did not stop")
    }
    companion object { const val NAME = "process_stop" }
}
