package com.jarves.mh.runtime

import android.content.Context
import androidx.core.content.ContextCompat
import com.jarves.mh.R
import com.jarves.mh.ui.AppStrings
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.harness.AgyAccountErrors
import com.jarves.mh.model.StopReason
import com.jarves.mh.model.ChangeItem
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.v2arch.coordinator.TelemetryHub
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

enum class AntigravityAuthStatus { SIGNED_OUT, STARTING, AWAITING_CODE, COMPLETING, SIGNED_IN, ERROR }

data class AntigravityAuthState(
    val status: AntigravityAuthStatus = AntigravityAuthStatus.SIGNED_OUT,
    val authorizationUrl: String? = null,
    val message: String? = null,
    val accountEmail: String? = null,
)

internal sealed interface AntigravityParsedEvent {
    data class Initialized(val conversationId: String) : AntigravityParsedEvent
    data class Text(val value: String) : AntigravityParsedEvent
    data class Thinking(val value: String) : AntigravityParsedEvent
    data class ToolStarted(val name: String, val detail: String) : AntigravityParsedEvent
    data class ToolCompleted(val name: String, val detail: String, val failed: Boolean = false) : AntigravityParsedEvent
    data class Result(
        val conversationId: String?,
        val status: String,
        val response: String?,
        val error: String?,
        /**
         * Context size agy reports for this turn (usage input + cache-read tokens), when it reports
         * it; drives the "Résumer et continuer" suggestion. Null when absent or zero.
         */
        val contextTokens: Long? = null,
        /**
         * AGYCUT2 (1.4.2): agy's own `denied_actions` (`[{"action":"command","display_name":"RunCommand"}]`, real agy
         * 1.3.4 line): tools agy refused BY ITSELF because headless print mode cannot ask. Empty when none.
         */
        val deniedActions: List<String> = emptyList(),
        /** agy's `num_turns` when present: how many turns the result's usage covers. */
        val numTurns: Int? = null,
    ) : AntigravityParsedEvent
}

/**
 * The context size the chat pill may show from an agy result: its usage only when it covers one turn (or agy says
 * nothing about it). UNVERIFIED on a real multi-tool agy line whether usage is per call or summed over the run; a result
 * that says it spans several turns is never drawn as a context size.
 */
internal fun agyPillContextTokens(result: AntigravityParsedEvent.Result): Long? =
    result.contextTokens?.takeIf { result.numTurns == null || result.numTurns <= 1 }

internal object AntigravityEventParser {
    fun parse(line: String): AntigravityParsedEvent? {
        val root = runCatching { JSONObject(line) }.getOrNull() ?: return null
        return when (root.optString("event")) {
            "init" -> root.optString("conversation_id")
                .takeIf(String::isNotBlank)
                ?.let(AntigravityParsedEvent::Initialized)
            "step_update" -> {
                val step = root.optJSONObject("step_update") ?: return null
                val delta = step.optString("text_delta")
                if (delta.isNotEmpty()) return AntigravityParsedEvent.Text(delta)
                // agy's step protobuf has a thinking_delta field next to text_delta (seen in the
                // 1.3.4 binary). Show it when agy streams it; ignore if it never does.
                val thinking = step.optString("thinking_delta").ifEmpty { step.optString("thinkingDelta") }
                if (thinking.isNotEmpty()) return AntigravityParsedEvent.Thinking(thinking)
                val type = step.optString("step_type")
                if (type.contains("tool", true) || type.contains("command", true)) {
                    val rawName = step.optString("tool_name").ifBlank {
                        step.optJSONObject("tool_info")?.optString("name").orEmpty()
                    }.ifBlank { type.ifBlank { "Tool" } }
                    val name = antigravityToolDisplayName(rawName)
                    val detail = antigravityToolDetail(step, rawName).ifBlank { name }
                    if (step.optString("state") in setOf("DONE", "ERROR")) {
                        val output = step.optJSONObject("tool_info")
                            ?.optString("output")
                            ?.takeIf(String::isNotBlank)
                            ?.let(::antigravityToolOutput)
                        val error = step.optJSONObject("tool_info")
                            ?.optJSONObject("error")
                            ?.optString("message")
                            ?.takeIf(String::isNotBlank)
                            ?.let(::redactToolDetail)
                        AntigravityParsedEvent.ToolCompleted(name, output ?: error ?: detail, failed = step.optString("state") == "ERROR")
                    } else {
                        AntigravityParsedEvent.ToolStarted(name, detail)
                    }
                } else null
            }
            "result" -> {
                val result = root.optJSONObject("result") ?: root
                AntigravityParsedEvent.Result(
                    result.optString("conversation_id").takeIf(String::isNotBlank),
                    result.optString("status", "ERROR"),
                    result.optString("response").takeIf(String::isNotBlank),
                    result.optString("error").takeIf(String::isNotBlank),
                    result.optJSONObject("usage")?.let { usage ->
                        (usage.optLong("input_tokens") + usage.optLong("cache_read_tokens")).takeIf { it > 0 }
                    },
                    agyDeniedActions(result),
                    result.optInt("num_turns", -1).takeIf { it >= 0 },
                )
            }
            else -> null // Forward compatible with new agy event types.
        }
    }
}

/** AGYCUT2: one short line naming an agy event for the journal (kind, step type/state/tool, size). */
internal fun agyEventSummary(event: AntigravityParsedEvent, bytes: Int): String = when (event) {
    is AntigravityParsedEvent.Initialized -> "init"
    is AntigravityParsedEvent.Text -> "text_delta"
    is AntigravityParsedEvent.Thinking -> "thinking_delta"
    is AntigravityParsedEvent.ToolStarted -> "tool ${event.name} ACTIVE"
    is AntigravityParsedEvent.ToolCompleted -> "tool ${event.name} ${if (event.failed) "ERROR: " + event.detail.take(200) else "DONE"}"
    is AntigravityParsedEvent.Result -> "result ${event.status}" + (event.error?.let { ": " + it.take(200) } ?: "")
} + " (${bytes} B)"

/**
 * AGYCUT2: the journal line written when an agy turn ends — how, the exit code and signal (NativeSpawn reports a signal
 * as 128 + n), the last agy event and how long before the end it came, which watchdog acted, and what agy denied.
 */
/**
 * Outlaw 0.1.1 A: agy's process ended with no `result` line. A normal end when it exited 0 after its answer, with no step
 * still running and no Stop from the person; anything else (no answer, a non-zero exit or signal, a step cut in the middle)
 * stays a dropped turn.
 */
internal fun agyEndedNormally(exit: Int, userStop: Boolean, answered: Boolean, toolOpen: Boolean): Boolean =
    exit == 0 && !userStop && answered && !toolOpen

internal fun agyTurnEndLine(
    how: String,
    exit: Int?,
    lastEvent: String,
    sinceLastEventMs: Long,
    stdinClosedByWatchdog: Boolean,
    warm: Boolean,
    denied: List<String>,
): String = buildString {
    append("turn end: ").append(how)
    if (exit != null) {
        append(" · exit ").append(exit)
        if (exit in 129..192) append(" (signal ").append(exit - 128).append(signalName(exit - 128)?.let { " $it" } ?: "").append(')')
    }
    append(" · last event: ").append(lastEvent)
    if (sinceLastEventMs > 0) append(" (").append(sinceLastEventMs / 1000).append(" s before the end)")
    append(" · watchdog: ").append(if (stdinClosedByWatchdog) "fresh-stdin closed after no first event" else "none")
    append(" · ").append(if (warm) "warm agy" else "fresh agy")
    if (denied.isNotEmpty()) append(" · agy denied by itself: ").append(denied.joinToString())
}

private fun signalName(n: Int): String? = when (n) {
    1 -> "SIGHUP"; 2 -> "SIGINT"; 6 -> "SIGABRT"; 9 -> "SIGKILL"; 11 -> "SIGSEGV"; 13 -> "SIGPIPE"; 15 -> "SIGTERM"
    else -> null
}

/** `denied_actions` of an agy result, as "action (display_name)" or "action"; empty when absent. */
internal fun agyDeniedActions(result: JSONObject): List<String> {
    val arr = result.optJSONArray("denied_actions") ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull arr.optString(i).takeIf(String::isNotBlank)
        val action = o.optString("action").ifBlank { return@mapNotNull null }
        val display = o.optString("display_name")
        if (display.isBlank()) action else "$action ($display)"
    }
}

/**
 * AGYCUT2 (1.4.2): a turn agy closed after refusing a tool by itself (headless print mode cannot ask) and with no word
 * after it is a stop with that reason, never a silent « Réponse coupée » that a resume would only repeat. Null when the
 * result denied nothing, or when agy still answered.
 */
internal fun agyDenialFailure(result: AntigravityParsedEvent.Result, assistantTextSeen: Boolean, lastToolError: String?): AgyFailure? {
    if (result.deniedActions.isEmpty() || assistantTextSeen || !result.response.isNullOrBlank()) return null
    val raw = buildString {
        append("agy refused by itself (headless print mode cannot ask): denied_actions=")
        append(result.deniedActions.joinToString(", "))
        lastToolError?.takeIf(String::isNotBlank)?.let { append("\nlast tool error: ").append(it.take(600)) }
    }
    return AgyFailure(StopReason.PERMISSION_DENIED, "Antigravity refused the action by itself: ${result.deniedActions.joinToString(", ")}", raw)
}

private fun antigravityToolDisplayName(name: String): String = when (name.lowercase()) {
    "run_command" -> "Bash"
    // v22-chatfix: agy 1.3.4 also names them write_file / edit_file / read_file / list_directory (Guest's run 2026-10-26).
    "write_to_file", "replace_file_content", "multi_replace_file_content", "write_file" -> "Write"
    "edit_file" -> "Edit"
    "view_file", "read_file" -> "Read"
    "list_dir", "list_directory" -> "List files"
    "grep_search", "search_files" -> "Search"
    "schedule" -> "Wait"
    "manage_task" -> "Manage task"
    else -> name.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

private fun antigravityToolDetail(step: JSONObject, rawName: String): String {
    step.optString("description").takeIf(String::isNotBlank)?.let { return redactToolDetail(it) }
    val info = step.optJSONObject("tool_info")
    val parameters = info?.optJSONObject("parameters")
    val preferredKeys = when (rawName.lowercase()) {
        "run_command" -> listOf("CommandLine", "command", "cmd")
        "write_to_file", "replace_file_content", "multi_replace_file_content", "write_file", "edit_file" ->
            listOf("TargetFile", "AbsolutePath", "FilePath", "path", "file")
        "view_file", "read_file" -> listOf("AbsolutePath", "TargetFile", "FilePath", "path", "file")
        "list_dir", "list_directory" -> listOf("DirectoryPath", "AbsolutePath", "path")
        "grep_search", "search_files" -> listOf("Query", "Pattern", "query", "pattern")
        "schedule" -> listOf("Prompt", "DurationSeconds")
        "manage_task" -> listOf("Action", "TaskId")
        else -> emptyList()
    }
    preferredKeys.forEach { key ->
        parameters?.opt(key)?.toString()?.takeIf { it.isNotBlank() && it != "null" }?.let {
            val prefix = when {
                rawName.equals("schedule", true) && key == "DurationSeconds" -> "Wait "
                rawName.equals("manage_task", true) -> "$key: "
                else -> ""
            }
            val suffix = if (rawName.equals("schedule", true) && key == "DurationSeconds") "s" else ""
            return redactToolDetail(prefix + it + suffix)
        }
    }
    return parameters?.toString()?.takeUnless { it == "{}" }?.let(::redactToolDetail)
        ?: step.optJSONObject("tool")?.toString()?.let(::redactToolDetail)
        .orEmpty()
}

private fun redactToolDetail(value: String): String = value
    .replace(Regex("(?i)(api[_-]?key|token|secret|password)(\\s*[=:]\\s*)([^\\s'\"]+)"), "$1$2••••")
    .replace(Regex("(?i)(authorization:\\s*bearer\\s+)[^\\s'\"]+"), "$1••••")
    .replace(Regex("\\s+"), " ")
    .trim()
    .take(500)

private fun antigravityToolOutput(value: String): String {
    val redacted = value
        .replace(Regex("(?i)(api[_-]?key|token|secret|password)(\\s*[=:]\\s*)([^\\s'\"]+)"), "$1$2••••")
        .replace(Regex("(?i)(authorization:\\s*bearer\\s+)[^\\s'\"]+"), "$1••••")
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .trim()
    return if (redacted.length <= 6_000) redacted else "…\n" + redacted.takeLast(6_000)
}

/** Official Antigravity CLI bridge. OAuth and credentials remain owned by agy. */
private const val HELLO_TIMEOUT_MILLIS = 90_000L

/** How long a turn waits for a stopped /usage report to be gone (twice: destroy, then destroyForcibly). */
private const val REPORT_STOP_GRACE_MS = 1_500L

/** A summary or a review reads files in plan mode; on a slow phone that can take minutes. */
private const val SIDE_TIMEOUT_MILLIS = 5 * 60_000L

/**
 * Stream-json's result event is terminal, but agy may keep its input loop alive
 * after emitting it. Stop the entire spawned process group so task completion is
 * driven by the protocol rather than an implementation-specific process exit.
 */
private suspend fun stopAfterTerminalResult(process: Process) {
    if (!process.isAlive) return
    process.destroy()
    repeat(20) {
        if (!process.isAlive) return
        delay(50)
    }
    if (process.isAlive) process.destroyForcibly()
    repeat(20) {
        if (!process.isAlive) return
        delay(50)
    }
}

class AntigravityRuntimeBridge(
    private val context: Context,
    private val model: () -> String,
    private val effort: () -> String,
    private val conversationId: (String) -> String?,
    private val saveConversationId: (String, String) -> Unit,
    private val mode: () -> com.jarves.mh.harness.AgyMode = { com.jarves.mh.harness.AgyMode.AUTO },
    /** agy's reported context size after a turn (project id, tokens); see [AntigravityParsedEvent.Result]. */
    private val onUsage: (String, Long) -> Unit = { _, _ -> },
    /**
     * FL6: agy's extra environment for every launch (GEMINI_API_KEY in key mode, nothing otherwise).
     * Called right before each start, so it can also re-assert agy's settings.json switch.
     */
    private val agyEnvironment: () -> Map<String, String> = { emptyMap() },
    /** 0.2.2: the names (never the values) of the person's keys in agy's environment; agy's prompt says only that they exist. */
    private val agyKeyNames: () -> Collection<String> = { emptyList() },
) : RuntimeBridge {
    private val installer = RuntimeInstaller(context)
    private val checkpoints = WorkspaceCheckpoints(context.filesDir, context)
    private val eventBus = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 64)
    override val events: Flow<RuntimeEvent> = eventBus
    private val finished = ConcurrentHashMap.newKeySet<String>()
    /** B4H2: when this bridge last read a byte of agy's output (the drop context's « last agy byte »). */
    @Volatile private var lastAgyByteAtMillis: Long = 0L
    @Volatile private var activeProcess: Process? = null

    /** PERF127 #3: the agy process kept warm between messages of one chat (UNVERIFIED on a real phone). Internal for tests. */
    internal val warmPool = AgyWarmPool().also { pool ->
        // RV-127 S1: a silent warm agy is remembered per installed agy version, across app starts.
        pool.rememberVerdicts(
            PrefsAgyWarmVerdicts(context.getSharedPreferences(PrefsAgyWarmVerdicts.FILE, Context.MODE_PRIVATE)),
        ) { installer.agyVersion }
    }

    /** Ends the warm agy process, if any (engine switch, sign-out, memory trim). */
    fun shutdownWarmSession() = warmPool.shutdown()

    private val reaper by lazy { AgyProcessReaper() }
    /** v2j: the last network failure's socket, so a repeat after a restart is logged and its owner ended next time. */
    private val staleSocket = StaleSocketWatch()
    private val restarts by lazy {
        AgyRestart(reaper, log = { line -> AgentDiagnostics.log(context, "agy", line) }, beforeSnapshot = { refreshGuestDns() })
    }

    /**
     * beta2: ends the whole agy process tree (warm agy, leftover daemon / background processes) so the next turn dials a
     * fresh connection — never while a turn of this bridge runs. v2j: returns at once and does the work on its own thread
     * ([AgyRestart]): processes found by argv, by the env marker every agy launch carries and as their children (plus,
     * when the same socket outlived the previous restart, its exact owner); never one born after this call. The next agy
     * launch waits until they are gone ([awaitPendingReap]). True when a restart was started.
     */
    internal fun restartForFreshConnection(reason: String): Boolean {
        if (activeSessionId != null) return false
        val warm = warmPool.discard()
        restarts.request(reason, warm, staleSocket.takeStaleSocket())
        staleSocket.onRestart()
        return true
    }

    /** v2j: the guest's DNS servers follow the current network (shared rootfs: every engine benefits). */
    fun refreshGuestDns(): Boolean = installer.refreshResolver()

    /** v2j: the next agy launch never races the processes a restart is still ending (bounded wait). */
    private fun awaitPendingReap() {
        restarts.awaitPending()
    }

    /**
     * v2j: the TCP connection(s) agy holds right after its first event, by local port (Guest's log could not say whether a
     * retry used a new socket). Best effort: an app targeting Android 10+ cannot read /proc/net/tcp, and the line says so.
     */
    private fun logAgyConnections(warm: Boolean) {
        val previous = staleSocket.lastPort
        Thread({
            runCatching {
                val pids = reaper.snapshot().map { it.pid }
                val conns = reaper.connectionsOf(pids).filter { it.remotePort == HTTPS_PORT && it.state == TCP_ESTABLISHED }
                val words = when {
                    reaper.tcpTable().isEmpty() -> "not observable on this Android (no /proc/net/tcp)"
                    conns.isEmpty() -> "none open to :443"
                    else -> conns.joinToString { "local port ${it.localPort}" + if (it.localPort == previous) " (SAME as the last failure)" else "" }
                }
                AgentDiagnostics.log(context, "agy", "agy connections (all agy processes; this turn's ${if (warm) "warm" else "fresh"} agy): $words" + (previous?.let { "; last failure was port $it" } ?: ""))
            }
        }, "agy-connection-log").apply { isDaemon = true }.start()
    }

    /** F2: an idle warm agy is parked between two messages of a chat (a second resident agy beside any report). */
    fun warmParked(): Boolean = warmPool.parkedSession() != null

    /** UXA S1: ends the warm agy only if it has been idle for at least [idleMillis] (Android 14+ BACKGROUND). */
    fun shutdownWarmSessionIfIdle(idleMillis: Long): Boolean = warmPool.shutdownIfIdleFor(idleMillis)

    /** True from a run's start until its end (a report then waits instead of starting a second agy beside it). */
    fun turnLive(): Boolean = activeSessionId != null

    /**
     * Critic R4 S1, the one « agy busy » gate: a turn, a side call (chat title, auto-review, summary) or a hello is running.
     * A /usage report then waits instead of starting a second agy beside it (two agy at once is what Guest's phone cannot
     * hold), and the after-turn refresh runs once the gate is free.
     */
    fun agyBusy(): Boolean = synchronized(reportLock) { busyLocked() }

    /** Guarded by [reportLock]. */
    private fun busyLocked() = activeSessionId != null || sideCalls > 0

    /** Side calls and hellos in flight (guarded by [reportLock]). */
    private var sideCalls = 0

    /**
     * Critic R4 S1: [block] runs one agy beside the chat (side call or hello). It counts as busy from here to its end, and
     * a /usage report still running is ended first, so the two never overlap; the report is not kept as a failure
     * ([AgyReportPreempted]) and runs again once the gate is free.
     */
    private suspend fun <T> agyWork(block: suspend () -> T): T {
        synchronized(reportLock) { sideCalls++ }
        try {
            withContext(Dispatchers.IO) { stopReport() }
            return block()
        } finally {
            synchronized(reportLock) { sideCalls-- }
        }
    }

    /** The running agy process id, or null when no turn runs (read by the Valider watchdog). */
    fun activeProcessId(): Int? = (activeProcess as? NativeSpawnProcess)?.processId
    @Volatile private var activeSessionId: String? = null
    @Volatile private var userStopRequested = false
    @Volatile private var foregroundResultPosted = false
    @Volatile private var activeProjectSlug = ""
    @Volatile private var taskStartedAtElapsedRealtime = 0L
    @Volatile private var lastForegroundProgressAt = 0L

    fun configureProjectRoot(projectId: String, rootPath: String) = checkpoints.configureProjectRoot(projectId, rootPath)

    /** v22-ag: the guest's /root on the phone (agy's global skills live under it), or null before Linux is installed. */
    fun guestHome(): File? = runCatching { File(installer.installedRuntime().rootfs, "root") }.getOrNull()

    /** v22-ag: names of the skills agy has for [workspace] (project and global), for the prompt's command hoisting. */
    private fun agySkillNames(workspace: File?): Set<String> =
        runCatching { AgySlash.skills(workspace, guestHome()).map { it.name }.toSet() }.getOrDefault(emptySet())

    /**
     * v22-ag: one agy report command (/usage, /credits, …) as its own `agy --print /x` run: agy answers these itself
     * and ends a stream-json session with an error when one arrives as a message (measured on agy 1.3.4). Returns agy's
     * text with ANSI colours removed; throws with agy's own words on a non-zero exit. Not verified on a phone (no account).
     *
     * F2 (pill critic R5 S1): never beside an idle warm agy either. [endsWarm] (a tap: the person asked) ends the parked
     * agy first and waits for it to go, so the chat's next message starts a fresh agy; false (the automatic after-turn
     * refresh) runs nothing while one is parked and throws [AgyReportSkipped].
     */
    suspend fun slashReport(command: String, timeoutMillis: Long = 75_000L, endsWarm: Boolean = true): String = withContext(Dispatchers.IO) {
        // agy's children carry the reaper's marker (RuntimeInstaller adds it to every agy launch), so anything left
        // behind after destroy() below is swept by AgyProcessReaper on its next pass.
        val argv = agySlashReportCommand(command)
        val launcher = reportLauncher
        if (launcher == null && !installer.isAgentInstalled(com.jarves.mh.model.AgentKind.ANTIGRAVITY)) {
            throw AgyReportException(AgyReportException.Kind.NOT_INSTALLED)
        }
        // One folder per call: a parallel call never deletes another's, and the clean-up never follows a symlink.
        val dir = File(context.cacheDir, "agy-report-${System.nanoTime()}").apply { mkdirs() }
        val out = File(context.cacheDir, "agy-report-${System.nanoTime()}.log")
        if (launcher == null) awaitPendingReap()
        // Critic R3 S1 / R4 S1: never beside a turn, a side call or a hello. The check and the launch share [reportLock]
        // with [stopReport], which each of them calls right after it counts as busy: either this report is registered
        // first and is stopped, or it sees the busy gate and does not start.
        val process = try {
            // F2 fix round (critic S1): the parked agy is ended OUTSIDE [reportLock] (its shutdown can sleep ~3 s and the
            // lock is also taken on the main thread by hello / agyBusy); the gate is then read again under the lock.
            val warm = synchronized(reportLock) {
                if (busyLocked()) throw AgyReportPreempted()
                warmPool.parkedSession()?.also { if (!endsWarm) throw AgyReportSkipped() }
            }
            if (warm != null) {
                warmPool.shutdown()
                runCatching { warm.process.waitFor(REPORT_STOP_GRACE_MS, java.util.concurrent.TimeUnit.MILLISECONDS) }
            }
            synchronized(reportLock) {
                // Something started while the parked agy was being ended (a turn, a side call, a hello), or a turn took
                // the warm agy, ran and parked again: either way the report steps aside, as it would have at the start.
                if (busyLocked() || warmPool.parkedSession() != null) throw AgyReportPreempted()
                val p = launcher?.invoke(argv, dir, out) ?: installer.installedRuntime().let { installed ->
                    installer.process(
                        installed.proot, installed.rootfs, dir, agyEnvironment(), argv,
                        guestWorkspacePath = "/workspace/report", emulateHardLinks = false, outputFile = out,
                    )
                }
                reportProcess = p
                p
            }
        } catch (e: Exception) {
            runCatching { deleteNoFollow(dir) }
            throw e
        }
        try {
            runCatching { process.outputStream.close() }
            val deadline = System.currentTimeMillis() + timeoutMillis
            while (process.isAlive && System.currentTimeMillis() < deadline) delay(200)
            if (reportStopped(process)) throw AgyReportPreempted()
            if (process.isAlive) throw AgyReportException(AgyReportException.Kind.TIMEOUT, "${timeoutMillis / 1000}")
            // agy may print the signed-in account's email: the report dialog never shows it.
            val text = runCatching { out.readText() }.getOrDefault("").replace(Regex("\u001B\\[[0-9;?]*[A-Za-z]"), "")
                .replace(EMAIL, "…@…").trim()
            if (process.exitValue() != 0) throw AgyReportException(AgyReportException.Kind.FAILED, text.takeLast(1_000).ifBlank { "exit ${process.exitValue()}" })
            text.take(20_000)
        } finally {
            synchronized(reportLock) {
                if (reportProcess === process) reportProcess = null
                if (stoppedReport === process) stoppedReport = null
            }
            runCatching { process.destroy() }
            runCatching { if (process.isAlive) process.destroyForcibly() }
            runCatching { out.delete() }
            runCatching { deleteNoFollow(dir) }
        }
    }

    private val reportLock = Any()

    /** The `agy --print /x` report running now, if any (guarded by [reportLock]). */
    private var reportProcess: Process? = null

    /** The report a turn stopped (guarded by [reportLock]): its end is « stopped for a turn », not a failure. */
    private var stoppedReport: Process? = null

    private fun reportStopped(process: Process) = synchronized(reportLock) { stoppedReport === process }

    /**
     * Critic R3 S1: a turn is starting, so a /usage report still running is ended (two agy at once is what Guest's
     * phone cannot hold). Waits briefly for it to be gone; what agy left behind carries the reaper's marker.
     */
    private fun stopReport() {
        val p = synchronized(reportLock) {
            reportProcess?.also { stoppedReport = it; reportProcess = null }
        } ?: return
        endAgyAndWait(p)
    }

    /**
     * F2 (pill critic R5 S2): ends an agy the app started beside the chat (a report, a side call, a hello) and waits for
     * it to be gone before the caller gives the busy gate back: SIGTERM first, so PRoot can take its tracees down with it,
     * up to [REPORT_STOP_GRACE_MS], then SIGKILL and the same wait. A side call that failed or timed out used to send
     * SIGKILL at once and open the gate while that agy was still exiting, so the waiting /usage refresh could start a
     * second agy beside it.
     * « Gone » means the direct child (PRoot) has exited: the tracees it ran are PRoot's to end (and the reaper's after a
     * restart). Whether every tracee is gone by then has not been checked on a phone (critic N3).
     */
    private fun endAgyAndWait(p: Process) {
        runCatching { p.destroy() }
        runCatching { if (!p.waitFor(REPORT_STOP_GRACE_MS, java.util.concurrent.TimeUnit.MILLISECONDS)) p.destroyForcibly() }
        runCatching { p.waitFor(REPORT_STOP_GRACE_MS, java.util.concurrent.TimeUnit.MILLISECONDS) }
    }

    /** Tests only: starts the report process instead of PRoot + agy (argv, its folder, its output file). */
    @androidx.annotation.VisibleForTesting
    @Volatile internal var reportLauncher: ((List<String>, File, File) -> Process)? = null

    /** Tests only: starts a side call's process (title, review, summary) instead of PRoot + agy (argv, workspace, output file). */
    @androidx.annotation.VisibleForTesting
    @Volatile internal var sideLauncher: ((List<String>, File, File) -> Process)? = null

    /** Tests only (critic N2): starts the hello's process instead of PRoot + agy (argv, its folder, its output file). */
    @androidx.annotation.VisibleForTesting
    @Volatile internal var helloLauncher: ((List<String>, File, File) -> Process)? = null

    /**
     * Lightweight connectivity probe: sends a tiny hello to agy and returns its
     * reply text. No foreground service, no checkpoints, no saved conversation.
     * The timeout is intentionally internal — callers only see success/failure.
     */
    suspend fun hello(
        timeoutMillis: Long = HELLO_TIMEOUT_MILLIS,
        modelOverride: String? = null,
        /** FL6: the Gemini key check runs with the key being checked, before it is saved as the mode. */
        envOverride: Map<String, String>? = null,
    ): String = agyWork { withContext(Dispatchers.IO) {
        if (helloLauncher == null && !installer.isAgentInstalled(com.jarves.mh.model.AgentKind.ANTIGRAVITY)) {
            throw IllegalStateException("Antigravity CLI is not installed.")
        }
        val startedAtMillis = System.currentTimeMillis()
        val logMarks = agyLogMarks()
        try {
            withTimeout(timeoutMillis) {
                val probeDir = File(context.cacheDir, "agy-hello").apply { mkdirs() }
                val command = buildList {
                    add(RuntimeInstaller.AGY_GUEST_PATH)
                    addAll(listOf("--input-format", "stream-json"))
                    addAll(listOf("--output-format", "stream-json"))
                    addAll(listOf("--print-timeout", "2m"))
                    add("--dangerously-skip-permissions")
                    // FL5: the account check after a sign-in runs on the cheapest listed model, effort agy's own.
                    if (modelOverride != null) addAntigravitySelection(modelOverride, "") else addAntigravitySelection(model(), effort())
                    add("--new-project")
                }
                val outputFile = File(context.cacheDir, "agy-hello-${System.nanoTime()}.log")
                awaitPendingReap()
                val process = helloLauncher?.invoke(command, probeDir, outputFile) ?: installer.installedRuntime().let { installed ->
                    installer.process(
                        installed.proot,
                        installed.rootfs,
                        probeDir,
                        envOverride ?: agyEnvironment(),
                        command,
                        guestWorkspacePath = "/workspace/hello",
                        emulateHardLinks = false,
                        outputFile = outputFile,
                    )
                }
                try {
                    val request = JSONObject()
                        .put("event", "user")
                        .put("message", JSONObject().put("content", "Reply with exactly: ok"))
                        .toString() + "\n"
                    process.outputStream.write(request.toByteArray())
                    process.outputStream.flush()
                    process.outputStream.close()
                    var offset = 0L
                    val pending = StringBuilder()
                    val utf8 = Utf8ChunkDecoder()
                    var reply: String? = null
                    fun handleLine(line: String): Boolean {
                        when (val event = AntigravityEventParser.parse(line)) {
                            is AntigravityParsedEvent.Text -> if (reply == null && event.value.isNotBlank()) reply = event.value
                            is AntigravityParsedEvent.Result -> {
                                if (event.status.equals("SUCCESS", ignoreCase = true)) {
                                    if (reply == null && !event.response.isNullOrBlank()) reply = event.response
                                    return true
                                }
                                throw sessionFailure(event.error ?: event.status)
                            }
                            else -> Unit
                        }
                        return false
                    }
                    var done = false
                    while (!done && (process.isAlive || outputFile.length() > offset)) {
                        val available = outputFile.length() - offset
                        if (available <= 0) {
                            delay(100)
                            continue
                        }
                        val bytes = ByteArray(minOf(available, 16L * 1024).toInt())
                        val count = RandomAccessFile(outputFile, "r").use { file ->
                            file.seek(offset)
                            file.read(bytes)
                        }
                        if (count <= 0) continue
                        offset += count
                        pending.append(utf8.decode(bytes, count))
                        var newline = pending.indexOf("\n")
                        while (newline >= 0) {
                            val line = pending.substring(0, newline).trimEnd('\r')
                            pending.delete(0, newline + 1)
                            if (handleLine(line)) {
                                done = true
                                break
                            }
                            newline = pending.indexOf("\n")
                        }
                    }
                    pending.toString().trim().takeIf(String::isNotEmpty)?.let { if (!done) done = handleLine(it) }
                    if (!done) throw sessionFailure(pending.toString().takeLast(4_000).ifBlank { "Antigravity exited without answering" })
                    stopAfterTerminalResult(process)
                    reply?.trim().takeUnless { it.isNullOrEmpty() } ?: "ok"
                } finally {
                    // F2: gone before agyWork gives the gate back (failure, timeout or success alike).
                    endAgyAndWait(process)
                    runCatching { outputFile.delete() }
                    runCatching { probeDir.deleteRecursively() }
                }
            }
        } catch (e: TimeoutCancellationException) {
            val diagnostic = recentAntigravityDiagnostic(startedAtMillis, logMarks)
            throw AntigravitySessionException(
                if (diagnostic.isBlank()) {
                    AgyFailure(StopReason.TIMEOUT, "Antigravity did not answer. Try again.", e.message.orEmpty())
                } else {
                    antigravityFailure(e.message.orEmpty(), diagnostic)
                },
            )
        } catch (e: AntigravitySessionException) {
            throw e
        } catch (e: Throwable) {
            throw AntigravitySessionException(antigravityFailure(e.message.orEmpty(), recentAntigravityDiagnostic(startedAtMillis, logMarks)))
        }
    } }

    /** What a side call (summary, review) answered: the text, and the conversation agy used. */
    data class SideAnswer(val text: String, val conversationId: String?)

    /**
     * 0.3 L4: one read-only call next to the chat (the "Résumer et continuer" summary and the
     * reviewer pass). Always `--mode plan` (nothing is edited or run), in the project's workspace so
     * agy can read files, resumed in [conversationId] when given, else a new conversation. Its events
     * never reach the chat's event bus or the foreground notification; cancelling the coroutine
     * kills agy. Only call it while no turn runs (the view model guarantees that). Counts as « agy busy » ([agyWork]):
     * a /usage report running is stopped first and none starts beside it (critic R4 S1).
     */
    suspend fun sideQuery(
        projectId: String,
        projectSlug: String,
        prompt: String,
        conversationId: String?,
        timeoutMillis: Long = SIDE_TIMEOUT_MILLIS,
        modelOverride: String? = null,
        effortOverride: String? = null,
    ): SideAnswer = agyWork { withContext(Dispatchers.IO) {
        if (sideLauncher == null && !installer.isAgentInstalled(com.jarves.mh.model.AgentKind.ANTIGRAVITY)) {
            throw AntigravitySessionException(AgyFailure(StopReason.NOT_INSTALLED, "Antigravity CLI is not installed.", ""))
        }
        val startedAtMillis = System.currentTimeMillis()
        val logMarks = agyLogMarks()
        val outputFile = File(context.cacheDir, "agy-side-${System.nanoTime()}.log")
        var process: Process? = null
        try {
            withTimeout(timeoutMillis) {
                val workspace = checkpoints.ensureWorkspace(projectId)
                val command = antigravityCommand(modelOverride ?: model(), effortOverride ?: effort(), conversationId, com.jarves.mh.harness.AgyMode.PLAN)
                val started = sideLauncher?.invoke(command, workspace, outputFile) ?: installer.installedRuntime().let { installed ->
                    installer.process(
                        installed.proot,
                        installed.rootfs,
                        workspace,
                        agyEnvironment(),
                        command,
                        guestWorkspacePath = "/workspace/$projectSlug",
                        emulateHardLinks = false,
                        outputFile = outputFile,
                    )
                }
                process = started
                val request = JSONObject()
                    .put("event", "user")
                    .put("message", JSONObject().put("content", antigravityWorkspacePrompt(projectSlug, prompt, agyWorkspaceSnapshot(workspace), skills = agySkillNames(workspace))))
                    .toString() + "\n"
                started.outputStream.write(request.toByteArray())
                started.outputStream.flush()
                started.outputStream.close()
                val text = StringBuilder()
                var response: String? = null
                var usedConversation: String? = conversationId
                var done = false
                fun handleLine(line: String) {
                    when (val event = AntigravityEventParser.parse(line)) {
                        is AntigravityParsedEvent.Initialized -> usedConversation = event.conversationId
                        is AntigravityParsedEvent.Text -> text.append(event.value)
                        is AntigravityParsedEvent.Result -> {
                            event.conversationId?.let { usedConversation = it }
                            if (!event.status.equals("SUCCESS", ignoreCase = true)) {
                                throw sessionFailure(event.error ?: event.status)
                            }
                            response = event.response
                            done = true
                        }
                        else -> Unit
                    }
                }
                var offset = 0L
                val pending = StringBuilder()
                val utf8 = Utf8ChunkDecoder()
                while (!done && (started.isAlive || outputFile.length() > offset)) {
                    val available = outputFile.length() - offset
                    if (available <= 0) {
                        delay(100)
                        continue
                    }
                    val bytes = ByteArray(minOf(available, 16L * 1024).toInt())
                    val count = RandomAccessFile(outputFile, "r").use { file ->
                        file.seek(offset)
                        file.read(bytes)
                    }
                    if (count <= 0) continue
                    offset += count
                    pending.append(utf8.decode(bytes, count))
                    var newline = pending.indexOf("\n")
                    while (newline >= 0 && !done) {
                        val line = pending.substring(0, newline).trimEnd('\r')
                        pending.delete(0, newline + 1)
                        handleLine(line)
                        newline = pending.indexOf("\n")
                    }
                }
                if (!done) pending.toString().trim().takeIf(String::isNotEmpty)?.let(::handleLine)
                if (!done) throw sessionFailure(pending.toString().takeLast(4_000).ifBlank { "Antigravity exited without answering" })
                stopAfterTerminalResult(started)
                val answer = text.toString().trim().ifEmpty { response?.trim().orEmpty() }
                SideAnswer(answer, usedConversation)
            }
        } catch (e: TimeoutCancellationException) {
            throw AntigravitySessionException(antigravityFailure(e.message.orEmpty(), recentAntigravityDiagnostic(startedAtMillis, logMarks)))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: AntigravitySessionException) {
            throw e
        } catch (e: Throwable) {
            throw AntigravitySessionException(antigravityFailure(e.message.orEmpty(), recentAntigravityDiagnostic(startedAtMillis, logMarks)))
        } finally {
            // F2: gone before agyWork gives the gate back (failure, timeout or success alike).
            process?.let(::endAgyAndWait)
            runCatching { outputFile.delete() }
        }
    } }

    override suspend fun startSession(
        projectId: String,
        projectSlug: String,
        projectKind: ProjectKind,
        prompt: String,
        conversationHistory: List<ChatMessage>,
        provider: ProviderProfile,
    ): String = StoppableStart.io(onStop = { userStopRequested = true; stopProcess(activeProcess) }, onBegin = { userStopRequested = false }) {
        val sessionId = UUID.randomUUID().toString()
        // STOP critic R2 M1: the process THIS run launched (or took warm); its cleanup touches only that one.
        var myProcess: Process? = null
        val sessionStartedAtMillis = System.currentTimeMillis()
        val sessionLogMarks = agyLogMarks()
        // B4H2: what a network drop of this turn logs about itself (network changes since now, agy's last byte).
        val dropMarks = AgyDropProbe.marks(context, sessionStartedAtMillis)
        lastAgyByteAtMillis = sessionStartedAtMillis
        activeSessionId = sessionId
        // Critic R3 S1: a /usage report still running ends here, before this turn's agy can start.
        stopReport()
        foregroundResultPosted = false
        activeProjectSlug = projectSlug
        taskStartedAtElapsedRealtime = android.os.SystemClock.elapsedRealtime()
        lastForegroundProgressAt = 0L
        finished.remove(sessionId)
        // Critic R2 S3: whether this run resumes a saved agy conversation is decided here, from the id this run hands agy,
        // before the run is announced; agy's init line saves its new id moments later, so a read after SessionStarted
        // could take a Retry (no id handed over) for a resume and carry the replaced conversation's %.
        val savedConversation = conversationId(projectId)
        TelemetryHub.agyRunStarting(sessionId, resumesConversation = savedConversation != null)
        eventBus.emit(RuntimeEvent.SessionStarted(sessionId))
        if (!installer.isAgentInstalled(com.jarves.mh.model.AgentKind.ANTIGRAVITY)) {
            emitFailure(sessionId, "Antigravity CLI is not installed. Open Settings → Coding agent to install it.")
            // STOP critic R3 N3: this early return skips the tail; leave no finished id behind as the active session.
            if (activeSessionId == sessionId) { activeSessionId = null; activeProjectSlug = ""; taskStartedAtElapsedRealtime = 0L }
            return@io sessionId
        }

        runCatching {
            RuntimeTaskController.stopAction = {
                userStopRequested = true
                stopProcess(activeProcess)
            }
            startForegroundRuntime(projectSlug)
            pushForegroundProgress(R.string.rt_bridge_starting, "Antigravity")
            val installed = installer.installedRuntime()
            val workspace = checkpoints.ensureWorkspace(projectId)
            // Per-turn checkpoints and diffs live in the VM (CheckpointStore, diff cards); here only
            // the changed paths are reported, so no full copy of the project is made each turn.
            val before = checkpoints.snapshot(workspace)
            val environment = agyEnvironment()
            // v22-ag: the Blender and Godot skills (« /blender », « /godot ») in agy's global skill folder; a copy the person edited stays.
            runCatching { AgyBundledSkills.ensure(File(installed.rootfs, "root")) }
            // 0.2.6 item 4: the built-in UI/UX skill (flawless-ui-ux, offline copy) in the same folder.
            BuiltinUiSkill.forGuest(context, installed.rootfs, listOf("antigravity"))
            val launchMode = mode()
            // AGYCUT2: « Demander » hands agy's permissions to Outlaw's hook only when that hook is intact right now.
            val hookProblems = if (launchMode == com.jarves.mh.harness.AgyMode.REVIEW) {
                runCatching { com.jarves.mh.hooks.ApprovalGuard.problems(File(installed.rootfs, "root"), workspace, projectSlug) }.getOrNull()
            } else emptyList()
            val hookGated = agyHookGated(launchMode, hookProblems)
            if (launchMode == com.jarves.mh.harness.AgyMode.REVIEW) {
                AgentDiagnostics.log(
                    context, "agy",
                    if (hookGated) "launch Demander: approval hook intact -> agy's own headless prompt off, the hook is the only gate"
                    else "launch Demander: approval hook NOT intact (${hookProblems?.joinToString() ?: "check failed"}) -> --mode accept-edits, agy refuses commands by itself",
                )
            }
            // v22-mcp: agy reads ONE global MCP file at start; render the agent tool set into it (the app's `outlaw` bridge for
            // connectors, presets and Coffre-handle servers; handle entries kept off for agy) before agy starts or is reused.
            val agyMcp = runCatching {
                com.jarves.mh.mcp.AgyMcpRender.apply(
                    File(installed.rootfs, "root"),
                    com.jarves.mh.outlaw.tool.mcp.OutlawBridgeHub.current?.endpoint(com.jarves.mh.outlaw.tool.mcp.OutlawBridgeHub.contextFor(projectId, projectSlug, workspace), com.jarves.mh.outlaw.tool.mcp.BridgeTokens.AGY),
                )
            }.getOrDefault("")
            val warmKey = AgyWarmPool.key(projectId, model(), effort(), launchMode.name + if (hookGated) "+hook" else "", environment, agyMcp)
            val request = JSONObject()
                .put("event", "user")
                .put("message", JSONObject().put("content", antigravityWorkspacePrompt(projectSlug, prompt, agyWorkspaceSnapshot(workspace), tree = if (savedConversation == null) agyWorkspaceTree(workspace) else null, skills = agySkillNames(workspace), keyNames = agyKeyNames().filter { it in environment })))
                .toString() + "\n"
            val requestBytes = request.toByteArray()
            // PERF127 #3: the same chat's next message goes to the warm agy on its open stdin; if that agy says
            // nothing within the timeout, it is shut down and this message runs in its own process (the 1.2.6 way).
            var warm = warmPool.take(warmKey, savedConversation)
            warm?.let { activeProcess = it.process; myProcess = it.process }
            // AGYCUT: while agy's approval hook holds a tool call for the person, agy writes nothing; that wait is not silence.
            val approvalsDir = File(installed.rootfs, "root/${com.jarves.mh.hooks.ApprovalProtocol.HOME_DIR}")
            val waitingOnPerson = { com.jarves.mh.hooks.ApprovalWait.pending(approvalsDir) }
            if (warm != null && !warmPool.sendToWarm(warm, requestBytes, stopped = { userStopRequested }, waitingOnPerson = waitingOnPerson)) warm = null
            if (warm == null) awaitPendingReap()
            val process = warm?.process ?: warmPool.freshUnlessStopped({ userStopRequested }) {
                installer.process(
                    installed.proot,
                    installed.rootfs,
                    workspace,
                    environment,
                    antigravityCommand(model(), effort(), savedConversation, launchMode, hookGated),
                    guestWorkspacePath = "/workspace/$projectSlug",
                    emulateHardLinks = false,
                )
            }
            activeProcess = process
            myProcess = process
            if (userStopRequested) stopProcess(process)
            var stdinOpen = warm != null || !warmPool.warmUnsupported
            if (warm == null) {
                process.outputStream.write(requestBytes)
                process.outputStream.flush()
                if (!stdinOpen) process.outputStream.close()
            }
            val requestWrittenAtMillis = System.currentTimeMillis()

            val native = process as? NativeSpawnProcess ?: error("Unsupported Antigravity process")
            var offset = warm?.offset ?: 0L
            var agyConversation: String? = warm?.conversationId
            val pending = StringBuilder()
            val utf8 = Utf8ChunkDecoder()
            var resultSeen = false
            // RV-127 MUST-2: a stderr or telemetry line is not an answer; only an agy JSON event counts.
            var agyEventSeen = false
            var assistantTextSeen = false
            var activeToolName: String? = null
            var activeToolDetail = ""
            var activeToolStartedAtMillis = 0L
            var lastToolProgressAtMillis = 0L
            // AGYCUT: agy's own silence since the request, the person's approval wait excluded.
            var silentMillis = 0L
            var lastSilenceTick = requestWrittenAtMillis
            // AGYCUT2: what « Copier le journal » says about how this turn ended (last agy event, watchdogs, exit).
            var lastEventSummary = "none"
            var lastEventAtMillis = requestWrittenAtMillis
            var lastToolError: String? = null
            var stdinClosedByWatchdog = false
            var deniedByAgy: List<String> = emptyList()
            val textGuard = AgyTextGuard()
            // 0.2.1 R1 M2: a new turn starts with no sub-agent of the last one.
            runCatching { com.jarves.mh.ui.v021.turn.SubAgentHub.clear(projectId) }
            suspend fun showText(text: String?) {
                if (text.isNullOrEmpty()) return
                assistantTextSeen = true
                eventBus.emit(RuntimeEvent.AssistantDelta(sessionId, text))
            }
            suspend fun handleLine(line: String) {
                // 0.2.1 n°6: the sub-agents of this chat (cards, drawer) read agy's own lines; never breaks the turn.
                runCatching { com.jarves.mh.ui.v021.turn.SubAgentHub.onAgyLine(projectId, line) }
                val event = AntigravityEventParser.parse(line)
                if (event != null) {
                    lastEventAtMillis = System.currentTimeMillis()
                    lastEventSummary = agyEventSummary(event, line.length)
                }
                when (event) {
                    is AntigravityParsedEvent.Initialized -> {
                        agyConversation = event.conversationId
                        saveConversationId(projectId, event.conversationId)
                    }
                    is AntigravityParsedEvent.Thinking -> {
                        showText(textGuard.release())
                        eventBus.emit(RuntimeEvent.ThinkingDelta(sessionId, event.value))
                    }
                    is AntigravityParsedEvent.Text -> {
                        pushForegroundProgress(R.string.rt_bridge_working, "Antigravity")
                        // AGYCUT2 (bug fix 4): cleaned, and the last delta held one event so a stray fragment right
                        // before a tool call is dropped.
                        showText(textGuard.onText(event.value))
                    }
                    is AntigravityParsedEvent.ToolStarted -> {
                        showText(textGuard.beforeTool())
                        activeToolName = event.name
                        activeToolDetail = event.detail
                        activeToolStartedAtMillis = System.currentTimeMillis()
                        lastToolProgressAtMillis = activeToolStartedAtMillis
                        pushForegroundProgress(
                            AppStrings.get(context, R.string.rt_bridge_running_tool, event.name, event.detail),
                        )
                        eventBus.emit(RuntimeEvent.ToolStarted(sessionId, event.name, event.detail))
                    }
                    is AntigravityParsedEvent.ToolCompleted -> {
                        showText(textGuard.release())
                        if (activeToolName == event.name) activeToolName = null
                        lastToolError = if (event.failed) event.detail else null
                        pushForegroundProgress(R.string.rt_bridge_working, "Antigravity")
                        eventBus.emit(RuntimeEvent.ToolCompleted(sessionId, event.name, event.detail, event.failed))
                    }
                    is AntigravityParsedEvent.Result -> {
                        showText(textGuard.release())
                        event.conversationId?.let {
                            agyConversation = it
                            saveConversationId(projectId, it)
                        }
                        event.contextTokens?.let { onUsage(projectId, it) }
                        // The chat pill's % comes only from this report of agy's own (never from the streamed text).
                        agyPillContextTokens(event)?.let { TelemetryHub.reportContext(sessionId, it) }
                        deniedByAgy = event.deniedActions
                        if (event.deniedActions.isNotEmpty()) {
                            AgentDiagnostics.log(context, "agy", "result denied_actions=${event.deniedActions.joinToString()} (agy refused by itself; headless print mode cannot ask)")
                        }
                        // AGYCUT2: agy refused a tool by itself and closed the turn with no word: a stop with that reason.
                        agyDenialFailure(event, assistantTextSeen, lastToolError)?.let { throw AntigravitySessionException(it) }
                        if (event.status.equals("SUCCESS", ignoreCase = true)) {
                            if (!assistantTextSeen && !event.response.isNullOrBlank()) {
                                assistantTextSeen = true
                                eventBus.emit(RuntimeEvent.AssistantDelta(sessionId, event.response))
                            }
                            resultSeen = true
                        } else throw sessionFailure(event.error ?: event.status)
                    }
                    null -> Unit
                }
            }
            outputLoop@ while (process.isAlive || native.outputFile.length() > offset) {
                val available = native.outputFile.length() - offset
                if (available <= 0) {
                    val now = System.currentTimeMillis()
                    // PERF127 #3: a fresh agy with no agy event yet (stderr does not count, RV-127 MUST-2) and its stdin open
                    // may be waiting for end-of-input: close it
                    // (this turn then runs exactly as in 1.2.6) and stop keeping agy warm for this app run.
                    val tick = (now - lastSilenceTick).coerceAtLeast(0L)
                    lastSilenceTick = now
                    if (!agyEventSeen && !waitingOnPerson()) silentMillis += tick
                    if (warm == null && AgyWarmPool.mayCloseFreshStdin(stdinOpen, agyEventSeen, silentMillis, warmPool.firstEventTimeoutMillis)) {
                        runCatching { process.outputStream.close() }
                        stdinOpen = false
                        stdinClosedByWatchdog = true
                        AgentDiagnostics.log(context, "agy", "watchdog: fresh agy wrote no event for ${silentMillis / 1000} s of its own time -> stdin closed (warm reuse off for this app run)")
                        warmPool.markUnsupported()
                    }
                    pushForegroundProgress(
                        activeToolName?.let { name ->
                            AppStrings.get(context, R.string.rt_bridge_running_tool, name, activeToolDetail)
                        } ?: AppStrings.get(context, R.string.rt_bridge_working, "Antigravity"),
                    )
                    if (activeToolName == "Bash" && activeToolDetail.contains("gradle", ignoreCase = true) &&
                        now - activeToolStartedAtMillis >= 10_000L && now - lastToolProgressAtMillis >= 10_000L
                    ) {
                        lastToolProgressAtMillis = now
                        eventBus.emit(
                            RuntimeEvent.ToolProgress(
                                sessionId,
                                "Bash",
                                antigravityGradleProgress(activeToolDetail, now - activeToolStartedAtMillis),
                            ),
                        )
                    }
                    delay(50)
                    continue
                }
                val bytes = ByteArray(minOf(available, 16L * 1024).toInt())
                val count = RandomAccessFile(native.outputFile, "r").use { file ->
                    file.seek(offset)
                    file.read(bytes)
                }
                if (count <= 0) continue
                offset += count
                lastAgyByteAtMillis = System.currentTimeMillis()
                pending.append(utf8.decode(bytes, count))
                var newline = pending.indexOf("\n")
                while (newline >= 0) {
                    val line = pending.substring(0, newline).trimEnd('\r')
                    pending.delete(0, newline + 1)
                    if (!agyEventSeen && AgyWarmPool.isAgyEvent(line)) {
                        agyEventSeen = true
                        logAgyConnections(warm = warm != null)
                    }
                    handleLine(line)
                    if (resultSeen) break@outputLoop
                    newline = pending.indexOf("\n")
                }
            }
            if (resultSeen) {
                AgentDiagnostics.log(
                    context, "agy",
                    agyTurnEndLine("result SUCCESS", null, lastEventSummary, 0L, stdinClosedByWatchdog, warm != null, deniedByAgy),
                )
                if (stdinOpen && !userStopRequested && process.isAlive && !warmPool.warmUnsupported) {
                    // Bytes already read past the result line belong to the next turn.
                    val unread = pending.toString().toByteArray().size
                    val session = warm ?: AgyWarmSession(warmKey, process, native.outputFile, offset, agyConversation)
                    session.offset = offset - unread
                    session.conversationId = agyConversation ?: savedConversation
                    activeProcess = null
                    myProcess = null
                    if (warm != null) warmPool.markWorks()
                    warmPool.park(session)
                } else {
                    stopAfterTerminalResult(process)
                }
            } else {
                pending.toString().trim().takeIf(String::isNotEmpty)?.let { handleLine(it) }
                showText(textGuard.release())
                val exit = process.waitFor()
                AgentDiagnostics.log(
                    context, "agy",
                    agyTurnEndLine(
                        how = when {
                            userStopRequested -> "stopped by the person"
                            agyEndedNormally(exit, false, assistantTextSeen, activeToolName != null) -> "agy closed after its answer (no result line)"
                            else -> "agy process ended before its result"
                        },
                        exit = exit,
                        lastEvent = lastEventSummary,
                        sinceLastEventMs = System.currentTimeMillis() - lastEventAtMillis,
                        stdinClosedByWatchdog = stdinClosedByWatchdog,
                        warm = warm != null,
                        denied = deniedByAgy,
                    ),
                )
                // Outlaw 0.1.1 A (Guest 2026-10-31, « Connexion perdue » at the end of every turn): agy that streamed its
                // answer and then exited 0 / closed its output without a result line ended its turn normally.
                if (!agyEndedNormally(exit, userStopRequested, assistantTextSeen, activeToolName != null)) {
                    throw sessionFailure(pending.toString().takeLast(4_000).ifBlank { "Antigravity exited with code $exit" })
                }
            }
            val paths = checkpoints.changedFiles(workspace, before)
            if (paths.isNotEmpty()) {
                eventBus.emit(RuntimeEvent.FilesChanged(sessionId, paths.map { ChangeItem(it, additions = 0, deletions = 0) }))
            }
            staleSocket.onSuccess()
            emitCompleted(sessionId)
            finishForegroundRuntime(true, projectSlug, AppStrings.get(context, R.string.rt_bridge_finished_in, "Antigravity", projectSlug))
        }.onFailure {
            AgentDiagnostics.log(context, "agy", "turn failed: ${it.javaClass.simpleName}: ${(it as? AntigravitySessionException)?.failure?.let { f -> "${f.reason} · ${f.raw.take(400)}" } ?: it.message.orEmpty().take(400)}")
            val diagnostic = recentAntigravityDiagnostic(sessionStartedAtMillis, sessionLogMarks)
            val failure = when {
                userStopRequested -> AgyFailure(StopReason.USER, "Stopped by user", "")
                // Already classified where agy said it: keep that class and agy's own words.
                // FL5: an account refusal without its link takes the link from agy's log.
                it is AntigravitySessionException && it.failure.reason == StopReason.ACCOUNT_NOT_ELIGIBLE &&
                    AgyAccountErrors.urls(it.failure.raw).isEmpty() -> antigravityFailure(it.failure.raw, diagnostic)
                it is AntigravitySessionException -> it.failure
                else -> antigravityFailure(it.message.orEmpty(), diagnostic)
            }
            // B4H2: a drop on the network (or one agy did not explain) logs its context, so the next one tells its cause:
            // the turn's time, agy's last byte, the phone's network then, changes during the turn, foreground, savers.
            if (!userStopRequested && (failure.reason in AGY_NETWORK_REASONS || failure.reason == StopReason.UNKNOWN)) {
                runCatching { AgentDiagnostics.log(context, "agy", agyDropLine(AgyDropProbe.context(context, dropMarks, lastAgyByteAtMillis, agyLogNetworkLine(diagnostic)))) }
            }
            // v2j: only agy's words for THIS failure (an AntigravitySessionException's raw: agy's result, or for an
            // account refusal what agy logged during this turn) feed the stale-socket watch.
            val agyOwnWords = (it as? AntigravitySessionException)?.failure?.raw
            if (failure.reason in AGY_NETWORK_REASONS && agyOwnWords != null) {
                staleSocket.onNetworkFailure(agyOwnWords)?.let { line -> AgentDiagnostics.log(context, "agy", line) }
            }
            val message = failure.message
            emitFailure(sessionId, message, failure.reason, failure.raw)
            if (userStopRequested) cancelForegroundRuntime()
            else finishForegroundRuntime(false, projectSlug, message)
        }
        // 0.2.1 n°6: the turn ended (done, failed or stopped): no sub-agent card keeps « en cours ».
        runCatching { com.jarves.mh.ui.v021.turn.SubAgentHub.onTurnEnd(projectId) }
        // runCatching also swallows a CancellationException (chat closed, scope cancelled):
        // without this the PRoot'd agy kept running orphaned, holding RAM on a 4 GB phone.
        // STOP critic R2 M1: only THIS run's process and fields — a next turn may already own the bridge's state.
        myProcess?.let { orphan ->
            runCatching { orphan.destroy() }
            runCatching { if (orphan.isAlive) orphan.destroyForcibly() }
        }
        if (activeSessionId == sessionId) {
            activeProcess = null
            activeSessionId = null
            activeProjectSlug = ""
            taskStartedAtElapsedRealtime = 0L
            RuntimeTaskController.stopAction = null
        }
        sessionId
    }

    override suspend fun respondToApproval(request: ToolRequest, approved: Boolean) {
        // agy headless streaming rejects control_response messages. This driver is
        // intentionally launched with --dangerously-skip-permissions by explicit
        // product choice, so no Antigravity approval can be pending here.
    }

    override suspend fun stopSession(sessionId: String) {
        if (activeSessionId == sessionId) {
            userStopRequested = true
            stopProcess(activeProcess)
            warmPool.shutdown()
            emitFailure(sessionId, "Stopped by user", StopReason.USER)
        }
    }

    override suspend fun stopActiveSession() = activeSessionId?.let { stopSession(it) } ?: Unit

    /**
     * STOP critic R2 S1: a Stop asks the process to end (SIGTERM); one that is still alive [STOP_KILL_AFTER_MS] later is
     * killed, so a stopped run always winds down and the next turn never waits on it forever. The kill reaches PRoot's
     * process group (NativeSpawnProcess: kill(-pid)); a descendant that left the group with setsid is not reached here,
     * and whether PRoot's own death takes its tracees with it is not verified on the phone (STOP critic R3 N6).
     */
    private fun stopProcess(process: Process?) {
        process ?: return
        runCatching { process.destroy() }
        runCatching {
            stopKiller.schedule({
                if (process.isAlive) {
                    AgentDiagnostics.log(context, "agy", "stop: still alive ${STOP_KILL_AFTER_MS / 1000} s after the Stop -> killed")
                    runCatching { process.destroyForcibly() }
                }
            }, STOP_KILL_AFTER_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    /** STOP critic R3 N2: one daemon thread for every delayed kill (a Stop can ask twice: stopSession, then onStop). */
    private val stopKiller: java.util.concurrent.ScheduledExecutorService by lazy {
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "agy-stop-kill").apply { isDaemon = true } }
    }

    private suspend fun emitCompleted(sessionId: String) {
        if (finished.add(sessionId)) eventBus.emit(RuntimeEvent.SessionCompleted(sessionId))
    }

    private suspend fun emitFailure(sessionId: String, reason: String, kind: StopReason? = null, raw: String? = null) {
        if (finished.add(sessionId)) eventBus.emit(RuntimeEvent.SessionFailed(sessionId, reason, kind, raw?.takeIf(String::isNotBlank)))
    }

    private fun startForegroundRuntime(projectName: String) {
        // Android 12+ refuses a foreground-service start while the app is in the background
        // (ForegroundServiceStartNotAllowedException): run the turn anyway instead of failing it.
        runCatching {
            ContextCompat.startForegroundService(
                context,
                android.content.Intent(context, RuntimeExecutionService::class.java)
                    .setAction(RuntimeExecutionService.ACTION_START)
                    .putExtra(RuntimeExecutionService.EXTRA_PROJECT_NAME, projectName)
                    .putExtra(RuntimeExecutionService.EXTRA_AGENT, RuntimeExecutionService.agentName(com.jarves.mh.model.AgentKind.ANTIGRAVITY)),
            )
        }.onFailure { android.util.Log.w("RuntimeBridge", "Foreground service not started: ${it.javaClass.simpleName}") }
    }

    /** Keeps long, silent Antigravity turns visibly active in Android's foreground service. */
    private fun pushForegroundProgress(@androidx.annotation.StringRes id: Int, vararg args: Any) {
        pushForegroundProgress(AppStrings.get(context, id, *args))
    }

    private fun pushForegroundProgress(detailRaw: String) {
        if (activeSessionId == null) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastForegroundProgressAt < FOREGROUND_PROGRESS_MIN_INTERVAL_MS) return
        lastForegroundProgressAt = now
        val detail = detailRaw.replace(Regex("\\s+"), " ").trim().take(110)
        val elapsed = (now - taskStartedAtElapsedRealtime).coerceAtLeast(0L) / 1_000L
        val minutes = elapsed / 60L
        val seconds = elapsed % 60L
        runCatching {
            context.startService(
                android.content.Intent(context, RuntimeExecutionService::class.java)
                    .setAction(RuntimeExecutionService.ACTION_PROGRESS)
                    .putExtra(RuntimeExecutionService.EXTRA_PROJECT_NAME, activeProjectSlug)
                    .putExtra(RuntimeExecutionService.EXTRA_DETAIL, "$detail · $minutes:${seconds.toString().padStart(2, '0')}"),
            )
        }
    }

    private fun finishForegroundRuntime(completed: Boolean, projectName: String, detail: String) {
        if (foregroundResultPosted) return
        foregroundResultPosted = true
        runCatching {
            context.startService(
                android.content.Intent(context, RuntimeExecutionService::class.java)
                    .setAction(if (completed) RuntimeExecutionService.ACTION_COMPLETE else RuntimeExecutionService.ACTION_FAILED)
                    .putExtra(RuntimeExecutionService.EXTRA_PROJECT_NAME, projectName)
                    .putExtra(RuntimeExecutionService.EXTRA_DETAIL, detail),
            )
        }.onFailure { context.stopService(android.content.Intent(context, RuntimeExecutionService::class.java)) }
    }

    private fun cancelForegroundRuntime() {
        if (foregroundResultPosted) return
        foregroundResultPosted = true
        runCatching {
            context.startService(
                android.content.Intent(context, RuntimeExecutionService::class.java)
                    .setAction(RuntimeExecutionService.ACTION_CANCELLED),
            )
        }.onFailure { context.stopService(android.content.Intent(context, RuntimeExecutionService::class.java)) }
    }

    private fun sessionFailure(raw: String): AntigravitySessionException = AntigravitySessionException(antigravityFailure(raw))

    private fun agyLogDir(): File = File(installer.installedRuntime().rootfs, "root/.gemini/antigravity-cli/log")

    /** v2j: how long each agy log file was when a turn started, so only what agy wrote during THAT turn is read back. */
    private fun agyLogMarks(): Map<String, Long> = runCatching {
        agyLogDir().listFiles().orEmpty().filter { it.isFile && it.name.startsWith("cli-") }.associate { it.name to it.length() }
    }.getOrDefault(emptyMap())

    /**
     * agy's log written since [sinceMillis] (the newest cli-*.log), tail only. v2j: from [marks] on, the bytes the file
     * already had when the turn started are skipped — a log file that outlives one agy process (Guest 2026-10-25: three
     * failures quoting the same socket) must never hand an older turn's network line to this turn's failure.
     */
    private fun recentAntigravityDiagnostic(sinceMillis: Long, marks: Map<String, Long> = emptyMap()): String = runCatching {
        val latest = agyLogDir().listFiles()
            ?.filter { it.isFile && it.name.startsWith("cli-") && it.lastModified() >= sinceMillis - 2_000L }
            ?.maxByOrNull(File::lastModified)
            ?: return@runCatching ""
        AgyLogTail.since(latest, marks[latest.name] ?: 0L, 12_000)
    }.getOrDefault("")

    private companion object {
        /** v22-ag: an email address in agy's report output (the signed-in account): never shown. */
        val EMAIL = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
        /** STOP critic R2 S1: how long a stopped agy may ignore SIGTERM before it is killed. */
        const val STOP_KILL_AFTER_MS = 3_000L
        const val HTTPS_PORT = 443
        /** /proc/net/tcp state 01. */
        const val TCP_ESTABLISHED = 1
        const val FOREGROUND_PROGRESS_MIN_INTERVAL_MS = 10_000L
    }
}

/** Exact text of the sign-in failure; the view model asks agy to confirm before signing out. */
internal const val ANTIGRAVITY_SIGN_IN_ERROR = "Antigravity needs Google sign-in. Open Settings → Coding agent."

/** FL5: exact text of the account refusal (typed [StopReason.ACCOUNT_NOT_ELIGIBLE]); never signs out. */
internal const val ANTIGRAVITY_NOT_ELIGIBLE_ERROR = "Google must verify this account before it can use Antigravity."

/**
 * Turns agy's own error into a short message. Only [raw] (agy's result/stderr) is classified:
 * agy's verbose log (the [diagnostic]) contains transient lines such as "You are not logged into
 * Antigravity" during startup even for signed-in accounts, and 0.1.1 read those as "signed out".
 * The diagnostic is used only as a fallback message when agy gave no error text at all.
 */
internal fun antigravityFriendlyError(raw: String, diagnostic: String = ""): String = antigravityFailure(raw, diagnostic).message

/**
 * agy's failure, typed once here (critique R2-M2): [reason] drives the localized stop card,
 * [message] is the English log line (and the sign-in check's key), [raw] is agy's own words,
 * shown only behind "Détails".
 */
data class AgyFailure(val reason: StopReason, val message: String, val raw: String)

internal const val ANTIGRAVITY_UNREACHABLE_ERROR =
    "Antigravity could not reach Google. Check your internet or DNS connection, then try again."
internal const val ANTIGRAVITY_FAILED_ERROR = "Antigravity could not complete the task."
/** b4h1: ENETUNREACH, typed [StopReason.NETWORK]: the phone had no network for Outlaw. */
internal const val ANTIGRAVITY_NO_NETWORK_ERROR = "The phone had no network for Outlaw."
/** v2j: the phone's network cut agy's open connection (ECONNABORTED / ECONNRESET / EPIPE), typed [StopReason.PHONE_NETWORK]. */
internal const val ANTIGRAVITY_PHONE_NETWORK_ERROR = "The phone’s network cut the connection — try again, or switch Wi-Fi/4G."
/** v2j: the stops that mean the line, not agy (the stale-socket watch logs their local port). */
internal val AGY_NETWORK_REASONS: Set<StopReason> = setOf(StopReason.NETWORK, StopReason.UNREACHABLE, StopReason.PHONE_NETWORK)

internal fun antigravityFailure(raw: String, diagnostic: String = ""): AgyFailure {
    val value = raw.replace(Regex("\\s+"), " ").trim()
    // A message this file already produced (re-thrown through a check or a catch) keeps its class.
    ANTIGRAVITY_OWN_MESSAGES[value]?.let { return AgyFailure(it, value, "") }
    // FL5: Google's account refusal wins over every other reading ("try signing in with another
    // account" is not a sign-in problem, and an eligibility error is never a network one). agy's
    // own words stay whole in raw, with the verification link even when only the log carried it.
    if (AgyAccountErrors.isAccountNotEligible(raw) ||
        AgyAccountErrors.isAccountNotEligible(diagnostic, allowWeak = false)
    ) {
        val words = raw.trim().ifBlank {
            diagnostic.lineSequence().map(String::trim)
                .filter { AgyAccountErrors.isAccountNotEligible(it) || AgyAccountErrors.urls(it).isNotEmpty() }
                .toList().takeLast(6).joinToString("\n")
        }
        val url = AgyAccountErrors.verificationUrl(raw, diagnostic)
        val full = if (url == null || url in AgyAccountErrors.urls(words)) words else listOf(words, url).filter(String::isNotBlank).joinToString("\n")
        return AgyFailure(StopReason.ACCOUNT_NOT_ELIGIBLE, ANTIGRAVITY_NOT_ELIGIBLE_ERROR, full)
    }
    fun diagnosticLine(needles: List<String>): String? = diagnostic.lineSequence()
        .map(String::trim)
        .lastOrNull { line -> needles.any { line.contains(it, ignoreCase = true) } }
        ?.take(500)
    // Network trouble in agy's log explains an auth-looking error (a token refresh that timed out on
    // a slow connection makes agy say "not logged into Antigravity"): it wins over "sign in".
    val authLike = value.isBlank() || ANTIGRAVITY_AUTH_ERRORS.any { value.contains(it, ignoreCase = true) }
    if (authLike) {
        diagnosticLine(ANTIGRAVITY_NETWORK_ERRORS)?.let { line ->
            val words = listOf(value, line).filter(String::isNotBlank).joinToString("\n")
            if (com.jarves.mh.model.PhoneNetworkCut.matches(line)) return AgyFailure(StopReason.PHONE_NETWORK, ANTIGRAVITY_PHONE_NETWORK_ERROR, words)
            return AgyFailure(StopReason.UNREACHABLE, ANTIGRAVITY_UNREACHABLE_ERROR, words)
        }
    }
    if (value.isBlank()) {
        val lastError = diagnostic.lineSequence()
            .map(String::trim)
            .filter { it.startsWith("E") || it.startsWith("F") }
            .filterNot { it.contains("not logged into Antigravity", true) }
            .lastOrNull()
            ?.substringAfter("] ", "")
            ?.takeIf(String::isNotBlank)
            ?.take(300)
        return lastError?.let { AgyFailure(StopReason.UNKNOWN, "Antigravity could not complete the task: $it", it) }
            ?: AgyFailure(StopReason.UNKNOWN, ANTIGRAVITY_FAILED_ERROR, "")
    }
    val exitCode = Regex("exit(?:ed)? (?:with )?code (-?\\d+)", RegexOption.IGNORE_CASE).find(value)?.groupValues?.get(1)
    return when {
        // b4h1 (Guest 2026-10-28 20:30:00): ENETUNREACH means the phone gave Outlaw no network at all (offline, or Android
        // cutting a background app), not a DNS problem, whatever server the lookup named.
        value.contains("network is unreachable", ignoreCase = true) || Regex("\\benetunreach\\b", RegexOption.IGNORE_CASE).containsMatchIn(value) ->
            AgyFailure(StopReason.NETWORK, ANTIGRAVITY_NO_NETWORK_ERROR, value)
        // b4h1: agy's own words for a dropped stream (20:29:57, 20:50:59…) are the network, kept as agy said them.
        value.contains("network issue connecting to the server", ignoreCase = true) -> AgyFailure(StopReason.NETWORK, value, value)
        // v2j: the phone cut the open connection — its own words, retried on a fresh connection (before the generic net).
        com.jarves.mh.model.PhoneNetworkCut.matches(value) -> AgyFailure(StopReason.PHONE_NETWORK, ANTIGRAVITY_PHONE_NETWORK_ERROR, value)
        ANTIGRAVITY_NETWORK_ERRORS.any { value.contains(it, ignoreCase = true) } ->
            AgyFailure(StopReason.UNREACHABLE, ANTIGRAVITY_UNREACHABLE_ERROR, value)
        ANTIGRAVITY_AUTH_ERRORS.any { value.contains(it, ignoreCase = true) } -> AgyFailure(StopReason.AUTH, ANTIGRAVITY_SIGN_IN_ERROR, value)
        value.contains("out of credits", true) || value.contains("quota", true) || value.contains("resource_exhausted", true) ->
            AgyFailure(StopReason.QUOTA, "Your Antigravity account is out of credits. Check the account plan or wait for credits to reset.", value)
        // R3-M3: only agy's own `--print-timeout` wording is the 60-minute limit (agy 1.3.4:
        // "[agy] print timeout after %s with turn in progress"); Go's network timeouts are caught
        // above, and any other timeout is "did not answer", never the task limit.
        ANTIGRAVITY_TIME_LIMIT_WORDING.any { value.contains(it, ignoreCase = true) } ->
            AgyFailure(StopReason.TIME_LIMIT, "Antigravity reached the 60-minute task limit. Your files were kept.", value)
        value.contains("timed out", true) || value.contains("timeout", true) ->
            AgyFailure(StopReason.TIMEOUT, "Antigravity did not answer. Try again.", value)
        value.contains("model", true) && (value.contains("invalid", true) || value.contains("unknown", true)) ->
            AgyFailure(StopReason.MODEL_UNAVAILABLE, "The selected Antigravity model is unavailable. Refresh models in Settings.", value)
        value.contains("exited without answering", true) -> AgyFailure(StopReason.TIMEOUT, "Antigravity did not answer. Try again.", value)
        exitCode != null -> AgyFailure(StopReason.CRASH, "Antigravity exited with code $exitCode", value)
        else -> AgyFailure(StopReason.UNKNOWN, value.take(500), value)
    }
}

/** The English sentences above, by class, so a re-classified message never drops to UNKNOWN. */
private val ANTIGRAVITY_OWN_MESSAGES: Map<String, StopReason> by lazy {
    mapOf(
        ANTIGRAVITY_NO_NETWORK_ERROR to StopReason.NETWORK,
        ANTIGRAVITY_UNREACHABLE_ERROR to StopReason.UNREACHABLE,
        ANTIGRAVITY_PHONE_NETWORK_ERROR to StopReason.PHONE_NETWORK,
        ANTIGRAVITY_SIGN_IN_ERROR to StopReason.AUTH,
        ANTIGRAVITY_NOT_ELIGIBLE_ERROR to StopReason.ACCOUNT_NOT_ELIGIBLE,
        ANTIGRAVITY_FAILED_ERROR to StopReason.UNKNOWN,
        "Your Antigravity account is out of credits. Check the account plan or wait for credits to reset." to StopReason.QUOTA,
        "Antigravity reached the 60-minute task limit. Your files were kept." to StopReason.TIME_LIMIT,
        "The selected Antigravity model is unavailable. Refresh models in Settings." to StopReason.MODEL_UNAVAILABLE,
        "Antigravity did not answer. Try again." to StopReason.TIMEOUT,
        "Antigravity CLI is not installed." to StopReason.NOT_INSTALLED,
        "Stopped by user" to StopReason.USER,
    )
}

private val ANTIGRAVITY_AUTH_ERRORS = listOf(
    "authentication required",
    "authentication failed",
    "not signed in",
    "not logged in",
    "please sign in",
)

/** agy's own words when `--print-timeout` (60m, [antigravityCommand]) runs out (strings of agy 1.3.4). */
private val ANTIGRAVITY_TIME_LIMIT_WORDING = listOf("print timeout after", "print-timeout")

/** Network failures as Go and agy word them on a slow tower (R3-M3: table-tested in AgyFailureTest). */
private val ANTIGRAVITY_NETWORK_ERRORS = listOf(
    "dial tcp",
    // beta2 (Guest 2026-10-24, 4G over IPv6): `read tcp [2c0f:…]:56710->[2001:4860:…]:443: read: software caused
    // connection abort` (ECONNABORTED), plus the other ways a mobile line drops mid-stream.
    "connection abort",
    "read: eof",
    ": eof",
    "no route to host",
    "network is down",
    "client.timeout exceeded",
    "awaiting headers",
    "awaiting response headers",
    "tls handshake",
    "stream timed out",
    "request canceled while waiting for connection",
    "connection timed out",
    "broken pipe",
    "http2: client connection lost",
    "http2: timeout",
    "context deadline exceeded",
    "connection reset",
    "connection refused",
    "tls handshake timeout",
    "no such host",
    "network error",
    "unexpected eof",
    "server misbehaving",
    "i/o timeout",
    "network is unreachable",
    "no address associated with hostname",
    "temporary failure in name resolution",
    "unknownhost",
    "failed to fetch user info",
    "userinfo request failed",
)

/** A side call's failure (summary, review, title), typed: agy's own class when it said one. */
internal fun agyFailureOf(e: Throwable): AgyFailure =
    (e as? AntigravitySessionException)?.failure ?: antigravityFailure(e.message.orEmpty())

private class AntigravitySessionException(val failure: AgyFailure) : IllegalStateException(failure.message)

/** agy 1.3.5 `--mode` values, from its own `--help` (0.4.3). */
internal val AGY_MODE_FLAG_VALUES = setOf("accept-edits", "auto", "plan")

/** What « Valider » (AgyMode.REVIEW) launches: edits accepted then held for Garder/Annuler; commands are not asked. */
internal const val AGY_REVIEW_MODE_FLAG = "accept-edits"

/** agy 1.3.x `--effort` values (agy --help). */
internal val ANTIGRAVITY_EFFORTS = AgyEffort.FLAG_VALUES

internal fun antigravityCommand(
    model: String,
    effort: String,
    conversationId: String?,
    mode: com.jarves.mh.harness.AgyMode = com.jarves.mh.harness.AgyMode.AUTO,
    /**
     * AGYCUT2 (1.4.2): true only when Outlaw's own approval hook is verified intact for this project at launch
     * ([agyHookGated]). « Demander » then hands EVERY permission to that hook (see [AgyMode.REVIEW] below).
     */
    hookGated: Boolean = false,
): List<String> = buildList {
    add(RuntimeInstaller.AGY_GUEST_PATH)
    addAll(listOf("--input-format", "stream-json"))
    addAll(listOf("--output-format", "stream-json"))
    addAll(listOf("--print-timeout", "60m"))
    when (mode) {
        // Plan: agy reads and proposes a plan; nothing is edited or run. Without
        // --dangerously-skip-permissions any tool that would need consent is refused, never run.
        com.jarves.mh.harness.AgyMode.PLAN -> addAll(listOf("--mode", "plan"))
        // Valider: edits are accepted by agy, then held by Outlaw for Garder/Annuler (diff card).
        // 0.4.3: agy 1.3.5 `--help` lists --mode values accept-edits, auto, plan only; agy's own
        // request-review (no --mode) soft-denies a command needing consent in headless -p, it never holds it
        // for the person. So no agy mode asks per command: a command may be refused or may wait (the VM's
        // review watchdog offers a rerun in Auto then), and per-command consent is Outlaw's approval hook
        // (« Demander avant les commandes »). l03_mode_review_desc_agy says exactly that (shown until H0 proves an ask mode), in every language.
        //
        // AGYCUT2 (1.4.2, proven with the real agy 1.3.4 binary): under accept-edits agy keeps its OWN permission check for
        // commands and for files outside the workspace. Headless print mode cannot ask, so agy auto-denies the tool right
        // after Outlaw's hook said « Autoriser » ("a tool required the "command" permission that headless mode cannot
        // prompt for, so it was auto-denied"; result denied_actions=[command]) and the turn ends with no word: every
        // approval cut the reply. So when Outlaw's PreToolUse hook is verified intact ([hookGated]), « Demander » runs
        // agy without its own (headless, deny-only) prompt and the hook is the one gate: every non-read tool waits for a
        // tap, and the real binary blocks the tool on a hook deny, crash, timeout or unreadable answer (fail closed). Without
        // an intact hook, accept-edits stays: agy then refuses commands by itself — never runs one unasked.
        com.jarves.mh.harness.AgyMode.REVIEW -> if (hookGated) add("--dangerously-skip-permissions") else addAll(listOf("--mode", AGY_REVIEW_MODE_FLAG))
        // Auto: intentionally explicit and covered by tests. Tool calls skip approval; every
        // turn is still checkpointed and shown with Undo.
        com.jarves.mh.harness.AgyMode.AUTO -> add("--dangerously-skip-permissions")
    }
    addAntigravitySelection(model, effort)
    conversationId?.takeIf(String::isNotBlank)?.let {
        addAll(listOf("--conversation", it))
    } ?: add("--new-project")
}

/**
 * AGYCUT2: whether this launch may hand « Demander »'s permissions to Outlaw's hook: only for [AgyMode.REVIEW], and only
 * when [hookProblems] (ApprovalGuard.problems for this project, read right before the launch) found nothing wrong.
 * Any doubt (a problem listed, or the check itself failing → null) keeps agy's own deny-only check.
 */
internal fun agyHookGated(mode: com.jarves.mh.harness.AgyMode, hookProblems: List<String>?): Boolean =
    mode == com.jarves.mh.harness.AgyMode.REVIEW && hookProblems != null && hookProblems.isEmpty()

/**
 * `--model` when one is chosen, and `--effort` only for agy's default model (see [AgyEffort.takesFlag]):
 * an id with an effort suffix owns its effort, and an id without one has no effort ladder (R3-M1).
 */
private fun MutableList<String>.addAntigravitySelection(model: String, effort: String) {
    if (model.isNotBlank()) addAll(listOf("--model", model))
    AgyEffort.flagValue(model, effort)?.let { addAll(listOf("--effort", it)) }
}

/**
 * AGYCUT2 (1.4.2, Guest): the block sent with EVERY message is a short context snapshot — where to work, what is at the
 * project root ([snapshot], read from the host workspace right before the send), the project type and whether a debug
 * APK exists — plus the few rules that keep a build from going silent. The build recipe itself lives in `outlaw-build`.
 */
internal fun antigravityWorkspacePrompt(
    projectSlug: String,
    prompt: String,
    snapshot: String? = null,
    tree: String? = null,
    /** v22-ag: the skills agy has for this project (so « /blender » is hoisted and « /tmp est plein ? » is not). */
    skills: Set<String> = emptySet(),
    /** 0.2.1 n°7 / n°22 (lane P): the plugin and automation cards, told on a conversation's first message (with the tree). */
    cards: Boolean = tree != null,
    /** 0.2.2: the person's keys agy has in its environment, by name only ([com.jarves.mh.outlaw.vault.EngineKeyEnv.promptNote]). */
    keyNames: Collection<String> = emptyList(),
): String = buildString {
    // v22-ag: agy expands a workflow command or skill only when it LEADS the prompt; the workspace block used to push
    // « /boost … » down so agy read it as plain text. Leading commands agy knows (its workflows, the skills it has) go
    // first; from the first one it doesn't know (a path like /tmp, an unknown word) the text stays as typed.
    val lead = (AgySlash.check(prompt) as? AgySlash.Verdict.Send)?.commands.orEmpty()
    val known = lead.takeWhile { AgySlash.known(it)?.kind == AgySlash.Kind.WORKFLOW || it in skills }
    val split = if (known.isNotEmpty()) AgySlash.leading(prompt, known.size).takeIf { it.tokens.length <= 80 } else null
    if (split != null) append(split.tokens).append(' ')
    append("<pocketdev_workspace>\n")
    append("Project: /workspace/").append(projectSlug)
    append(" (create, edit, read, run and build only here; Do not create project output under ~/.gemini/antigravity-cli/scratch or any other scratch directory).\n")
    // v22-ag (Guest 12:52Z screenshot): the agent called its own machine a cloud VM. Say where it really runs.
    append("You run in Outlaw's Ubuntu on the person's Android phone, not a cloud VM.\n")
    // v22-ag pill R3 (root steer, Guest): agy answered a French person in « vous »; the register rides every message.
    append("Reply in the language the person writes in; in French, use tutoiement (« tu », never « vous »).\n")
    snapshot?.takeIf(String::isNotBlank)?.let { append(it.trim()).append('\n') }
    // Guest audit v3: the file tree on the first turn of a conversation only (agy keeps it after that).
    tree?.takeIf(String::isNotBlank)?.let { append("Files:\n").append(it.trimEnd()).append('\n') }
    append("Android: never use plain `gradle build` and no Gradle daemon; build only the debug APK with `outlaw-apk-build` ")
    append("(assembleDebug, --no-daemon, --offline under timeout 5m when an existing debug APK is there, online under timeout 15m when there is no existing debug APK, one online retry on a missing cached dependency).\n")
    // 0.2.2 A3-12 (Guest's audit: the prompts disagreed on how to run a long command and on y/n prompts): one rule,
    // the same as the Studio folder's MANIFEST — engine tools first, the outlaw-run/outlaw-wait scripts only outside them.
    append("Long commands: run them normally with run_command; do not use `nohup` or `&`. If one becomes a managed task, use `manage_task` and tail its log about every 10 seconds. Never wait silently.\n")
    append(com.jarves.mh.outlaw.tool.NonInteractiveEnv.PROMPT_LINE).append('\n')
    if (cards) {
        append(com.jarves.mh.ui.v021.turn.TurnFencePrompt.INSTRUCTIONS).append("\n")
        append(com.jarves.mh.ui.v021.viewer.OutlawCharts.AGENT_PROMPT).append("\n")
        append(com.jarves.mh.ui.v021.plugins.V021PluginPrompt.text())
    }
    com.jarves.mh.outlaw.vault.EngineKeyEnv.promptNote(keyNames)?.let { append(it).append('\n') }
    append("</pocketdev_workspace>\n\n")
    append(split?.rest ?: prompt)
}

/**
 * AGYCUT2 (Guest audit v3): the project's file tree for the first turn — [maxDepth] levels, folders first, dot-files and
 * build outputs (build/, node_modules/, .gradle/) left out, at most [maxLines] lines; null when it cannot be read.
 */
internal fun agyWorkspaceTree(workspace: File?, maxDepth: Int = 3, maxLines: Int = 80): String? {
    val dir = workspace?.takeIf(File::isDirectory) ?: return null
    val skip = setOf("build", "node_modules", "__pycache__", "target", "dist")
    val lines = ArrayList<String>()
    var more = 0
    fun walk(d: File, depth: Int) {
        val kids = runCatching { d.listFiles().orEmpty().filterNot { it.name.startsWith(".") || (it.isDirectory && it.name in skip) } }.getOrDefault(emptyList())
            .sortedWith(compareBy({ !it.isDirectory }, { it.name }))
        for (k in kids) {
            if (lines.size >= maxLines) { more++; continue }
            lines += "  ".repeat(depth) + k.name + if (k.isDirectory) "/" else ""
            if (k.isDirectory && depth + 1 < maxDepth) walk(k, depth + 1)
        }
    }
    walk(dir, 0)
    if (lines.isEmpty()) return null
    if (more > 0) lines += "… (+$more)"
    return lines.joinToString("\n")
}

/**
 * AGYCUT2: « Root: a, b/, c (+N) · Type: Android (Gradle) · debug APK: yes » for [workspace] (host path), or null when
 * it cannot be read. Dot-files are left out; at most [maxEntries] names.
 */
internal fun agyWorkspaceSnapshot(workspace: File?, maxEntries: Int = 12): String? {
    val dir = workspace?.takeIf(File::isDirectory) ?: return null
    val entries = runCatching { dir.listFiles().orEmpty().filterNot { it.name.startsWith(".") } }.getOrNull() ?: return null
    val names = entries.sortedWith(compareBy({ !it.isDirectory }, { it.name })).map { if (it.isDirectory) it.name + "/" else it.name }
    val shown = names.take(maxEntries).joinToString(", ").ifEmpty { "(empty)" } + if (names.size > maxEntries) " (+${names.size - maxEntries})" else ""
    val has = { n: String -> File(dir, n).exists() }
    val android = runCatching { findAndroidProjectRoot(dir) }.getOrNull()
    val type = when {
        android != null -> "Android (Gradle)"
        has("settings.gradle") || has("settings.gradle.kts") || has("build.gradle") || has("build.gradle.kts") -> "Gradle"
        has("package.json") -> "Node.js"
        has("pyproject.toml") || has("requirements.txt") || has("setup.py") -> "Python"
        has("Cargo.toml") -> "Rust"
        has("go.mod") -> "Go"
        names.isEmpty() -> "empty"
        else -> "unknown"
    }
    val apk = android?.let { root ->
        File(root, "app/build/outputs/apk/debug").listFiles { f -> f.isFile && f.name.endsWith(".apk") }.orEmpty().isNotEmpty() ||
            runCatching { findDebugApk(root) }.getOrNull() != null
    }
    return buildString {
        append("Root: ").append(shown).append(" · Type: ").append(type)
        if (apk != null) append(" · debug APK: ").append(if (apk) "yes" else "no")
    }
}

internal fun antigravityGradleProgress(command: String, elapsedMillis: Long): String {
    val elapsedSeconds = (elapsedMillis.coerceAtLeast(0L) / 1_000L)
    return "Gradle is running · ${elapsedSeconds}s\n$command\nFull output will appear when the command completes."
}

/** Why a « /usage »-style report did not come back: the dialog says it in the person's language ([detail] is agy's own words or the seconds). */
class AgyReportException(val kind: Kind, val detail: String = "") : Exception("$kind $detail") {
    enum class Kind { NOT_INSTALLED, TIMEOUT, FAILED }
}

/** Deletes [root] and what is under it without following symbolic links (a link is removed, never its target). */
internal fun deleteNoFollow(root: File) {
    val start = root.toPath()
    if (!java.nio.file.Files.exists(start, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return
    java.nio.file.Files.walkFileTree(start, object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
        override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
            java.nio.file.Files.deleteIfExists(file)
            return java.nio.file.FileVisitResult.CONTINUE
        }
        override fun visitFileFailed(file: java.nio.file.Path, exc: java.io.IOException): java.nio.file.FileVisitResult {
            java.nio.file.Files.deleteIfExists(file)
            return java.nio.file.FileVisitResult.CONTINUE
        }
        override fun postVisitDirectory(dir: java.nio.file.Path, exc: java.io.IOException?): java.nio.file.FileVisitResult {
            java.nio.file.Files.deleteIfExists(dir)
            return java.nio.file.FileVisitResult.CONTINUE
        }
    })
}
