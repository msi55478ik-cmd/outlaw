package com.jarves.mh.outlaw.bench

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.agent.LoopOptions
import com.jarves.mh.outlaw.agent.OutlawAgentLoop
import com.jarves.mh.outlaw.agent.RunInput
import com.jarves.mh.outlaw.context.ContextBudget
import com.jarves.mh.outlaw.context.ContextManager
import com.jarves.mh.outlaw.context.OutlawContextManager
import com.jarves.mh.outlaw.context.OutlawMemoryFile
import com.jarves.mh.outlaw.context.ProjectMapBuilder
import com.jarves.mh.outlaw.context.Vaccins
import com.jarves.mh.outlaw.core.LoopLimits
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.UsageTotals
import com.jarves.mh.outlaw.provider.EvalScore
import com.jarves.mh.outlaw.provider.ModelProfile
import com.jarves.mh.outlaw.provider.ModelProfiles
import com.jarves.mh.outlaw.provider.ModelProvider
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.DefaultTools
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.outlaw.selfimprove.HarnessLoader
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.runtime.GuestWorkspacePath
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.ExecResult
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach
import org.json.JSONArray
import org.json.JSONObject

/** What one agent run on one bench task left behind (the files are judged separately by the checker). */
data class AgentRun(
    val finalText: String,
    val end: RunEnd,
    val usage: UsageTotals,
    /** Request + response bytes that crossed the network (estimated from the wire content for keyless replays). */
    val bytes: Long,
    val transcript: List<ModelMessage>,
    val variant: String? = null,
)

/** Runs the agent for one task in its sandbox (production: [NativeBenchAgent]; tests: the same with a [ReplayProvider]). */
fun interface BenchAgent {
    suspend fun run(task: BenchTask, context: ToolContext, profile: ModelProfile): AgentRun
}

/**
 * The bench never has a person at hand: every card the gate would show (NETWORK, DESTRUCTIVE in Auto) is REFUSED.
 * It never allows anything, so the bench cannot widen what the agent may do (0.5 rule: no answer = refused).
 */
object BenchRefusingPort : ApprovalPort {
    override suspend fun ask(ask: com.jarves.mh.outlaw.tool.ApprovalAsk): ApprovalVerdict =
        ApprovalVerdict.Refused(RefusalReason.DENIED, "banc d’essai : aucune action réseau ou destructive")
}

/** A registry that always answers [profile] (the candidate under test), whatever the provider config. */
class FixedProfiles(private val profile: ModelProfile) : ModelProfiles {
    override fun profileFor(config: ProviderConfig): ModelProfile = profile
    override fun history(profileId: String): List<ModelProfile> = listOf(profile)
    override suspend fun activate(profileId: String, version: Int): Boolean = false
}

/** Counts the bytes a run sends and receives (the « MB » of the score); keys and headers are not counted. */
class MeteredProvider(private val inner: ModelProvider) : ModelProvider {
    private val count = AtomicLong(0)
    val bytes: Long get() = count.get()
    override val config: ProviderConfig get() = inner.config

    override fun stream(request: ModelRequest): Flow<ModelEvent> {
        count.addAndGet(requestBytes(request))
        return inner.stream(request).onEach { e ->
            count.addAndGet(
                when (e) {
                    is ModelEvent.TextDelta -> e.text.toByteArray().size.toLong()
                    is ModelEvent.ThinkingDelta -> e.text.toByteArray().size.toLong()
                    is ModelEvent.ToolCallArgs -> e.fragment.toByteArray().size.toLong()
                    is ModelEvent.ToolCallStart -> e.name.length + 32L
                    else -> 16L
                },
            )
        }
    }

    companion object {
        fun requestBytes(r: ModelRequest): Long =
            r.system.toByteArray().size.toLong() + r.messages.sumOf { ReplayProvider.messageChars(it).toLong() } +
                r.tools.sumOf { (it.name.length + it.description.length + it.parametersSchema.length).toLong() } + 256L
    }
}

/**
 * The production agent for a bench task: the real native loop (H1), the real tools (H3) in the sandbox copy, the real
 * context engine (H5: OUTLAW.md, map, vaccins — so an overlay really changes the prompt), in Auto mode with
 * [BenchRefusingPort]: edits and commands inside the copy run, nothing NETWORK or DESTRUCTIVE ever does.
 */
class NativeBenchAgent(
    private val exec: LinuxExec,
    private val providerFor: (BenchTask) -> ModelProvider,
    private val limits: LoopLimits = LoopLimits(maxSteps = 25, maxRunMillis = 10 * 60_000L),
    private val windowTokens: Int = 128_000,
    /**
     * The harness to measure (RV-H4 MUST 4 / RV-HB W1 step 1): its rules, skills, vaccins and kept tools reach the
     * agent through [HarnessLoader.forBench] — the SAME loader production uses — never as `.outlaw/…` files copied into
     * the task project (RV-H4c SHOULD 4: the project stays free of the old overlay, so nothing loads twice).
     */
    private val harnessDir: File? = null,
) : BenchAgent {
    /** The same agent measuring [dir] (a candidate harness or the live one). */
    fun withHarness(dir: File?): NativeBenchAgent = NativeBenchAgent(exec, providerFor, limits, windowTokens, dir)

    override suspend fun run(task: BenchTask, context: ToolContext, profile: ModelProfile): AgentRun {
        val provider = MeteredProvider(providerFor(task))
        // Every command of the agent gets the task's own HOME and tag (BenchTaskEnv): never the person's /root, and every
        // process it leaves behind can be found and killed before the judge appears.
        val taskExec = BenchTaskExec(exec)
        val base = DefaultTools.registry(DefaultTools.Config(exec = taskExec, editStyle = profile.editStyle, web = false))
        var registry: ToolRegistry = base
        val h5 = OutlawContextManager(
            memory = OutlawMemoryFile(),
            map = ProjectMapBuilder(),
            vaccins = Vaccins(),
            tools = { registry.specs },
            fixedPrefix = { profile.systemPrompt },
        )
        var ctx: ContextManager = h5
        harnessDir?.let { dir ->
            val h = HarnessLoader.forBench(base, h5, dir, taskExec)
            registry = h.tools
            ctx = h.context
        }
        val loop = OutlawAgentLoop(
            provider, registry, ToolGate(BenchRefusingPort, timeoutMs = 1_000), { ProjectApprovalMode.AUTO }, ctx,
            options = LoopOptions(profiles = FixedProfiles(profile), budget = ContextBudget(windowTokens = windowTokens)),
        )
        val input = RunInput(context.runId, context, ProjectApprovalMode.AUTO, provider.config, task.prompt, limits = limits)
        val result = loop.run(input) { }
        val text = result.transcript.filterIsInstance<ModelMessage.Assistant>().lastOrNull { it.text.isNotBlank() }?.text.orEmpty()
        val inner = (providerFor as? ReplayAware)?.variantOf(task)
        return AgentRun(text, result.end, result.usage, provider.bytes, result.transcript, inner)
    }
}

/** Implemented by a provider factory that can say which recorded variant answered a task (replay reports). */
interface ReplayAware {
    fun variantOf(task: BenchTask): String?
}

/** Builds one [ReplayProvider] per task from recordings and remembers which variant each run replayed. */
class ReplayProviders(private val config: ProviderConfig, private val recordings: Map<String, ReplayProvider.Recording>) :
    (BenchTask) -> ModelProvider, ReplayAware {
    private val made = HashMap<String, ReplayProvider>()

    @Synchronized
    override fun invoke(task: BenchTask): ModelProvider =
        ReplayProvider(config, recordings[task.id] ?: ReplayProvider.Recording(task.id, emptyList())).also { made[task.id] = it }

    @Synchronized
    override fun variantOf(task: BenchTask): String? = made[task.id]?.variantName
}

enum class TaskStatus { PASSED, FAILED, SKIPPED, INVALID }

data class TaskResult(
    val taskId: String,
    val slice: BenchSlice,
    val status: TaskStatus,
    val checkerExit: Int,
    /** The checker's own words (tail), never the model's. */
    val checkerOutput: String,
    val millis: Long,
    val tokens: Long,
    val megabytes: Double,
    val end: RunEnd?,
    val finalText: String,
    /** Tool calls the agent made, in order (for the tuner: which tools, which files). */
    val calls: List<ToolCall> = emptyList(),
    /** Tool replies that were errors (name: first line), for the tuner. */
    val toolErrors: List<String> = emptyList(),
    val variant: String? = null,
)

/** One bench run of a profile version over a slice. [complete] = every task ran (no data cap, no refusal). */
data class BenchReport(
    val profileId: String,
    val version: Int,
    val slice: BenchSlice,
    val benchHash: String,
    val startedAt: Long,
    val millis: Long,
    val results: List<TaskResult>,
    val replay: Boolean,
    val complete: Boolean = true,
    val note: String = "",
) {
    /** The contract score: SKIPPED tasks are left out (same set on both sides of a comparison), INVALID counts as failed. */
    val score: EvalScore
        get() = EvalScore(
            profileId, version,
            results.filter { it.status != TaskStatus.SKIPPED }.associate { it.taskId to (it.status == TaskStatus.PASSED) },
            results.sumOf { it.megabytes }, results.sumOf { it.tokens },
        )

    fun passed(slice: BenchSlice): Int = results.count { (slice == BenchSlice.ALL || it.slice == slice) && it.status == TaskStatus.PASSED }
    fun counted(slice: BenchSlice): Int = results.count { (slice == BenchSlice.ALL || it.slice == slice) && it.status != TaskStatus.SKIPPED }
}

/** Why a real-key run may not start (Mode Sobre: Wi-Fi + charger + opt-in + data cap). Replays need none of it. */
data class BenchConditions(val optedIn: Boolean, val onWifi: Boolean, val charging: Boolean)

class BenchRefused(val reason: String) : Exception(reason)

object BenchGuard {
    const val DEFAULT_CAP_MB = 40.0

    /** Null = allowed; else the reason, in French, for the screen. */
    fun refusal(c: BenchConditions?, replay: Boolean): String? = when {
        replay -> null
        c == null -> "État du téléphone inconnu : le banc réel attend le Wi-Fi et le chargeur."
        !c.optedIn -> "Le banc avec tes clés est désactivé (à activer dans le Labo)."
        !c.onWifi -> "Le banc avec tes clés ne tourne qu’en Wi-Fi."
        !c.charging -> "Le banc avec tes clés ne tourne que sur le chargeur."
        else -> null
    }
}

/**
 * Where tasks run. Each task's repo is its own project workspace, host [workspaces]/<slug>, guest /workspace/<slug>: the
 * only kind of folder PRoot accepts as a working directory on the phone ([GuestWorkspacePath], shared with
 * RuntimeInstaller.process). The agent's own HOME and, only AFTER its run, the judge (checker, hidden tests, pristine
 * copy, the checker's HOME) live under [root], a folder of the Linux env's rootfs that PRoot sees without a bind
 * (/root/outlaw-bench on the phone). Checker files are sha256-checked against [BenchTasks.FROZEN] before and after the
 * checker runs (a change = INVALID, never a pass).
 * [systemDirs]: host folders of the Linux env (interpreters, Python's standard library) whose listing must not change
 * while a task runs; [mountRoot]: the rootfs's /workspace, where PRoot leaves an empty mount point per slug.
 */
class BenchSandbox(
    val workspaces: File,
    val root: ExecDir,
    val systemDirs: List<File> = emptyList(),
    val mountRoot: File? = null,
) {
    /** The workspace of one task: `bench-<run8>-<nn>`, refused unless PRoot would accept it. */
    fun workspace(slug: String): ExecDir {
        require(GuestWorkspacePath.isValidSlug(slug)) { "invalid bench slug: $slug" }
        val dir = ExecDir(File(workspaces, slug), "${GuestWorkspacePath.ROOT}/$slug")
        check(GuestWorkspacePath.isValid(dir.guest))
        return dir
    }

    /** Guest path of a file under [root]. */
    fun guestOf(f: File): String {
        val rel = f.relativeTo(root.host).invariantSeparatorsPath
        require(!rel.startsWith("..")) { "not under the bench root: $f" }
        return if (rel.isEmpty()) root.guest else root.guest.trimEnd('/') + "/" + rel
    }

    /** Name, kind, size and mtime of every entry of [systemDirs] (no link followed): equal before and after = untouched. */
    fun systemFingerprint(): String {
        val sb = StringBuilder()
        systemDirs.forEach { d ->
            // __pycache__ is left out: any python run may legitimately add bytecode there (see NOTES residual risks).
            val names = d.list()?.filter { it != "__pycache__" }?.sorted().orEmpty()
            sb.append(d.path).append('\n')
            names.forEach { n ->
                val path = File(d, n).toPath()
                val a = runCatching {
                    java.nio.file.Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                }.getOrNull()
                sb.append(n).append('|').append(a?.isSymbolicLink).append('|').append(a?.size()).append('|')
                    .append(a?.lastModifiedTime()?.toMillis()).append('\n')
            }
        }
        return BenchTasks.sha256(sb.toString().toByteArray())
    }

    companion object {
        /** The parts of a Linux rootfs a checker relies on: the binaries' folders and Python's standard library. */
        fun systemDirsOf(rootfs: File): List<File> {
            val dirs = mutableListOf(File(rootfs, "usr/bin"), File(rootfs, "usr/local/bin"))
            File(rootfs, "usr/lib").listFiles { f -> f.isDirectory && Regex("python3(\\.\\d+)?").matches(f.name) }.orEmpty().sortedBy { it.name }
                .forEach { py -> dirs += py; dirs += File(py, "unittest") }
            return dirs.filter { it.isDirectory }
        }
    }
}

/** The environment of one bench task's agent run (its HOME and its tag), carried by the coroutine that runs it. */
class BenchTaskEnv(val env: Map<String, String>) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<BenchTaskEnv>
}

/**
 * The agent's [LinuxExec] in the bench: every command runs with the task's [BenchTaskEnv] on top of the tool's own
 * variables (HOME = the task's own folder, OUTLAW_BENCH_TAG = the task's tag). Outside a bench task it changes nothing.
 */
class BenchTaskExec(private val inner: LinuxExec) : LinuxExec by inner {
    override suspend fun run(
        argv: List<String>,
        cwd: ExecDir,
        env: Map<String, String>,
        stdin: String?,
        timeoutMs: Long,
        onOutput: ((String) -> Unit)?,
    ): ExecResult = inner.run(argv, cwd, env + currentCoroutineContext()[BenchTaskEnv]?.env.orEmpty(), stdin, timeoutMs, onOutput)
}

/** Kills what a task left running (an agent's `nohup … &`, a checker's child) before the next step can be touched by it. */
fun interface LeftoverSweeper {
    /**
     * Kills every process carrying OUTLAW_BENCH_TAG=[tag] or one of [envMarkers] (exact `NAME=value` entries, e.g. the task's
     * own HOME), or whose working folder, executable, root or any open file is under one of [roots] — and every descendant
     * of such a process; returns how many.
     */
    fun kill(tag: String, roots: List<File>, envMarkers: List<String>): Int
}

/**
 * [LeftoverSweeper] over the host's /proc (the app's own processes, PRoot's tracees included: their environment, working
 * folder and open files are visible to the app's uid). A process is a leftover when it carries the task's tag or HOME,
 * or touches one of the task's own folders (cwd, exe, root, an open fd), or descends from one that does: `env -u
 * OUTLAW_BENCH_TAG nohup … &` started from the workspace still has its cwd there, and its children are found through their
 * parent. Leftovers are stopped (SIGSTOP) before they are killed, so one cannot fork away between the two. The app's own
 * process and its ancestors never are. Residual (documented for W1): a process that drops the tag AND the HOME, leaves every
 * task folder AND detaches from its parent survives; the judge is hashed before and after the checker (INVALID on any
 * change) and the checker compares observed values in its own memory, so it can at most race the checker's start —
 * PRoot's --kill-on-exit on bench execs (runtime side) closes that.
 */
object ProcSweeper : LeftoverSweeper {
    const val TAG_VAR = "OUTLAW_BENCH_TAG"

    override fun kill(tag: String, roots: List<File>, envMarkers: List<String>): Int {
        val proc = File("/proc")
        if (!proc.isDirectory || tag.isBlank()) return 0
        val self = runCatching { java.nio.file.Files.readSymbolicLink(File("/proc/self").toPath()).toString() }.getOrNull()
        val markers = (listOf("$TAG_VAR=$tag") + envMarkers.filter { it.contains('=') && it.length > 3 }).map { it.toByteArray() }
        val prefixes = roots.map { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
        var killed = 0
        repeat(6) {
            val pids = proc.listFiles { f -> f.name.isNotEmpty() && f.name.all(Char::isDigit) }.orEmpty().map { it.name }
            val parent = pids.associateWith { ppid(File(proc, it)) }
            val protected = mutableSetOf<String>()
            var cur: String? = self
            while (cur != null && cur != "0" && protected.add(cur)) cur = parent[cur]
            val hit = pids.filter { it !in protected }
                .filter { p -> File(proc, p).let { d -> markers.any { m -> carries(File(d, "environ"), m) } || touches(d, prefixes) } }
                .toMutableSet()
            // Every descendant of a leftover is one too (a child that dropped every marker and left the folders).
            var grew = true
            while (grew) {
                grew = false
                for ((p, pp) in parent) if (pp != null && pp in hit && p !in protected && hit.add(p)) grew = true
            }
            if (hit.isEmpty()) return killed
            signal("-STOP", hit)
            signal("-9", hit)
            killed += hit.size
            Thread.sleep(50)
        }
        return killed
    }

    private fun signal(sig: String, pids: Collection<String>) {
        runCatching {
            val k = ProcessBuilder(listOf("kill", sig) + pids).redirectErrorStream(true).start()
            k.inputStream.readBytes()
            k.waitFor(5, TimeUnit.SECONDS)
        }
    }

    /** The parent pid from /proc/<pid>/stat (the field after the parenthesised command, which may itself hold spaces). */
    private fun ppid(p: File): String? {
        val stat = runCatching { File(p, "stat").readText() }.getOrNull() ?: return null
        val rest = stat.substringAfterLast(')', "").trim().split(' ')
        return rest.getOrNull(1)?.takeIf { it.all(Char::isDigit) }
    }

    private fun carries(environ: File, marker: ByteArray): Boolean {
        val bytes = runCatching { environ.readBytes() }.getOrNull() ?: return false
        var start = 0
        for (i in 0..bytes.size) {
            if (i == bytes.size || bytes[i] == 0.toByte()) {
                if (i - start == marker.size && (0 until marker.size).all { bytes[start + it] == marker[it] }) return true
                start = i + 1
            }
        }
        return false
    }

    private fun under(path: String?, prefixes: List<String>): Boolean =
        path != null && prefixes.any { path == it || path.startsWith(it + File.separator) }

    private fun link(f: File): String? = runCatching { java.nio.file.Files.readSymbolicLink(f.toPath()).toString() }.getOrNull()

    /** Its working folder, executable, root or one of its open files is inside a task folder. */
    private fun touches(p: File, prefixes: List<String>): Boolean {
        if (under(link(File(p, "cwd")), prefixes) || under(link(File(p, "exe")), prefixes)) return true
        val root = link(File(p, "root"))
        if (root != null && root != "/" && under(root, prefixes)) return true
        return File(p, "fd").listFiles().orEmpty().any { under(link(it), prefixes) }
    }
}

/** Score files: `files/bench/<profile>/<version>.json` (one object per version, its runs appended) + `learned.json`. */
class BenchStore(val dir: File) {
    fun fileFor(profileId: String, version: Int): File = File(dir, "${safe(profileId)}/$version.json")

    @Synchronized
    fun save(report: BenchReport) {
        val f = fileFor(report.profileId, report.version)
        f.parentFile?.mkdirs()
        val o = runCatching { JSONObject(f.readText()) }.getOrNull()
            ?: JSONObject().put("profileId", report.profileId).put("version", report.version).put("runs", JSONArray())
        o.getJSONArray("runs").put(encode(report))
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(o.toString())
        // Atomic replace: a crash leaves the old file or the new one, never half of one.
        try {
            java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } catch (e: java.io.IOException) {
            java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** Every saved run of [profileId], oldest first. */
    @Synchronized
    fun runs(profileId: String): List<StoredRun> {
        val d = File(dir, safe(profileId))
        return d.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
            .mapNotNull { f -> runCatching { JSONObject(f.readText()) }.getOrNull() }
            .flatMap { o ->
                val arr = o.optJSONArray("runs") ?: JSONArray()
                (0 until arr.length()).map { decode(o.optString("profileId"), o.optInt("version"), arr.getJSONObject(it)) }
            }
            .sortedBy { it.at }
    }

    /** « Courbe d'évaluation »: one point per complete run, oldest first. */
    fun curve(profileId: String): List<CurvePoint> = runs(profileId).filter { it.complete }.map {
        CurvePoint(it.version, it.at, it.slice, it.passed, it.counted, it.megabytes, it.tokens, it.replay)
    }

    data class StoredRun(
        val profileId: String, val version: Int, val at: Long, val slice: BenchSlice, val passed: Int, val counted: Int,
        val megabytes: Double, val tokens: Long, val millis: Long, val replay: Boolean, val complete: Boolean,
        val benchHash: String, val perTask: Map<String, String>,
    )

    data class CurvePoint(
        val version: Int, val at: Long, val slice: BenchSlice, val passed: Int, val total: Int,
        val megabytes: Double, val tokens: Long, val replay: Boolean,
    ) {
        val rate: Double get() = if (total == 0) 0.0 else passed.toDouble() / total
    }

    private fun encode(r: BenchReport): JSONObject {
        val tasks = JSONObject()
        r.results.forEach { t ->
            tasks.put(
                t.taskId,
                JSONObject().put("status", t.status.name).put("exit", t.checkerExit).put("ms", t.millis).put("tokens", t.tokens)
                    .put("mb", t.megabytes).put("end", t.end?.name ?: JSONObject.NULL).put("checker", t.checkerOutput.takeLast(600)),
            )
        }
        return JSONObject().put("at", r.startedAt).put("slice", r.slice.name).put("benchHash", r.benchHash)
            .put("passed", r.passed(BenchSlice.ALL)).put("counted", r.counted(BenchSlice.ALL))
            .put("mb", r.score.megabytes).put("tokens", r.score.tokens).put("ms", r.millis)
            .put("replay", r.replay).put("complete", r.complete).put("note", r.note).put("tasks", tasks)
    }

    private fun decode(profileId: String, version: Int, o: JSONObject): StoredRun {
        val tasks = o.optJSONObject("tasks") ?: JSONObject()
        return StoredRun(
            profileId, version, o.optLong("at"), runCatching { BenchSlice.valueOf(o.optString("slice")) }.getOrDefault(BenchSlice.ALL),
            o.optInt("passed"), o.optInt("counted"), o.optDouble("mb", 0.0), o.optLong("tokens"), o.optLong("ms"),
            o.optBoolean("replay"), o.optBoolean("complete"), o.optString("benchHash"),
            tasks.keys().asSequence().associateWith { tasks.optJSONObject(it)?.optString("status").orEmpty() },
        )
    }

    companion object {
        fun safe(id: String): String = id.replace(Regex("[^A-Za-z0-9._-]"), "_")
    }
}

/**
 * Runs a profile over a slice of the bench and writes the score (NATIVE_HARNESS.md §7.4). Pass/fail comes ONLY from the
 * frozen checker's exit code, run through [exec] (PRoot on the phone, a plain process in tests) after the agent's run.
 */
class BenchRunner(
    private val assets: BenchAssets,
    private val exec: LinuxExec,
    private val sandbox: BenchSandbox,
    private val store: BenchStore?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val checkerTimeoutMs: Long = 180_000,
    private val dataCapMb: Double = BenchGuard.DEFAULT_CAP_MB,
    private val sweeper: LeftoverSweeper = ProcSweeper,
    private val newRunId: () -> String = { UUID.randomUUID().toString().take(8) },
) {
    /** The tool names present in the Linux env (asked once per run): a task whose checker needs a missing one is SKIPPED. */
    private suspend fun missingTools(tasks: List<BenchTask>): Set<String> {
        val needed = tasks.flatMap { it.needs }.toSortedSet()
        if (needed.isEmpty()) return emptySet()
        val script = needed.joinToString("; ") { "command -v $it >/dev/null 2>&1 || echo $it" }
        // A valid working folder for PRoot (/workspace/outlaw-tools): a bench folder would be refused (exit 127).
        val r = exec.run(listOf("sh", "-c", script), exec.toolsDir(), timeoutMs = 30_000)
        if (r.exitCode == 126 || r.exitCode == 127) throw BenchRefused("environnement Linux indisponible : ${r.output.take(200)}")
        return r.output.lines().map { it.trim() }.filter { it in needed }.toSet()
    }

    /**
     * Runs [profile] on [slice] with [agent]. [overlay] (OUTLAW.md, .outlaw/…) is copied into every task's sandbox before the
     * agent starts (self-improvement candidates); [replay] = keyless run (no guard). A real-key run needs [conditions]
     * allowed by [BenchGuard] and stops at [dataCapMb] (the report is then incomplete and never used to keep a change).
     */
    suspend fun run(
        profile: ModelProfile,
        slice: BenchSlice,
        agent: BenchAgent,
        replay: Boolean,
        conditions: BenchConditions? = null,
        overlay: Map<String, ByteArray> = emptyMap(),
        maxTasks: Int = Int.MAX_VALUE,
        save: Boolean = true,
    ): BenchReport {
        BenchGuard.refusal(conditions, replay)?.let { throw BenchRefused(it) }
        overlay.keys.forEach { require(OverlayPaths.allowed(it)) { "overlay path not allowed: $it" } }
        val tasks = BenchTasks.slice(slice).take(maxTasks)
        val started = clock()
        val run8 = freshRunId()
        val missing = missingTools(tasks)
        val results = mutableListOf<TaskResult>()
        var mb = 0.0
        var complete = true
        try {
            for ((index, task) in tasks.withIndex()) {
                if (!replay && mb >= dataCapMb) {
                    complete = false
                    results += skipped(task, "plafond de données atteint (${"%.1f".format(mb)} Mo)")
                    continue
                }
                val lacking = task.needs.filter { it in missing }
                val r = if (lacking.isNotEmpty()) skipped(task, "outil absent : ${lacking.joinToString()}")
                else {
                    // Everything of task n (workspace, HOME, judge, leftover processes) is gone before task n+1's agent starts.
                    runTask(task, profile, agent, "bench-$run8-${"%02d".format(index + 1)}", overlay)
                }
                mb += r.megabytes
                results += r
            }
        } finally {
            // The workspaces folder itself goes once it is empty (never recursively: it is the only bench folder PRoot binds).
            runCatching { java.nio.file.Files.deleteIfExists(sandbox.workspaces.toPath()) }
        }
        val report = BenchReport(
            profile.id, profile.version, slice, BenchTasks.BENCH_HASH, started, clock() - started, results, replay, complete,
            if (missing.isEmpty()) "" else "outils absents : ${missing.joinToString()}",
        )
        if (save) store?.save(report)
        return report
    }

    /** A run id no existing workspace folder starts with: the bench never reuses (nor deletes) a folder it did not make. */
    private fun freshRunId(): String {
        var id = newRunId()
        repeat(32) {
            if (sandbox.workspaces.listFiles { f -> f.name.startsWith("bench-$id-") }.isNullOrEmpty()) return id
            id = newRunId()
        }
        return id // runTask still refuses (INVALID) any folder that already exists
    }

    /** Stores [report] as the score of [version] (a kept tuning candidate becomes version n+1). */
    fun saveAs(report: BenchReport, version: Int) {
        store?.save(report.copy(version = version))
    }

    private fun skipped(task: BenchTask, why: String) =
        TaskResult(task.id, task.slice, TaskStatus.SKIPPED, 77, "SKIP: $why", 0, 0, 0.0, null, "")

    private suspend fun runTask(task: BenchTask, profile: ModelProfile, agent: BenchAgent, slug: String, overlay: Map<String, ByteArray>): TaskResult {
        val t0 = clock()
        val tampered = BenchTasks.tampered(assets, task.id) + BenchTasks.tampered(assets, "lib")
        if (tampered.isNotEmpty()) {
            return TaskResult(task.id, task.slice, TaskStatus.INVALID, -1, "banc modifié : ${tampered.take(5).joinToString()}", 0, 0, 0.0, null, "")
        }
        val tag = UUID.randomUUID().toString()
        val ws = sandbox.workspace(slug)
        val repo = ws.host
        val agentHome = File(sandbox.root.host, "home-${tag.take(8)}")
        val judge = File(sandbox.root.host, "judge-${UUID.randomUUID()}")
        val roots = listOf(repo, agentHome, judge)
        val homes = listOf("HOME=" + sandbox.guestOf(agentHome), "HOME=" + agentHome.absolutePath)
        // A folder of that name the bench did not create (a person's project could carry any slug) is never touched.
        if (java.nio.file.Files.exists(repo.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            return TaskResult(task.id, task.slice, TaskStatus.INVALID, -1, "le dossier ${ws.guest} existe déjà (pas créé par le banc) : jamais effacé", 0, 0, 0.0, null, "")
        }
        try {
            copyTree(task.repoDir, repo)
            overlay.forEach { (rel, bytes) -> File(repo, rel).apply { parentFile?.mkdirs() }.writeBytes(bytes) }
            agentHome.mkdirs()
            val system = sandbox.systemFingerprint()
            val ctx = ToolContext("bench-${task.id}-${tag.take(6)}", "bench", task.id, repo, ws.guest)
            val taskEnv = BenchTaskEnv(mapOf("HOME" to sandbox.guestOf(agentHome), ProcSweeper.TAG_VAR to tag))
            val run = try {
                withContext(taskEnv) { agent.run(task, ctx, profile) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AgentRun("agent error: ${e.message.orEmpty()}", RunEnd.FAILED, UsageTotals(), 0, emptyList(), null)
            }
            // Nothing the agent started survives its run: a `nohup … &` cannot touch the judge or the next task.
            sweeper.kill(tag, roots, homes)
            val systemIntact = sandbox.systemFingerprint() == system
            // Only now does the judge appear: a fresh, unguessable folder with the frozen checker, its probes, the
            // pristine fixture and the checker's own empty HOME. The agent's run is over; nothing it wrote is read as a pass.
            val check = File(judge, "check")
            val pristine = File(judge, "pristine")
            val checkerHome = File(judge, "home").apply { mkdirs() }
            copyTree(task.checkDir, check)
            BenchTasks.LIBS.forEach { lib -> File(check, lib.substringAfterLast('/')).writeBytes(assets.bytes(lib)) }
            copyTree(task.repoDir, pristine)
            val answer = run.finalText.toByteArray()
            File(check, "answer.txt").writeBytes(answer)
            val before = judgeIntact(task, check, pristine, answer)
            val nonce = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "")
            val exit: Int
            val output: String
            if (!before || !systemIntact) {
                exit = -1
                output = if (!before) "checker altered before it ran" else "le système Linux a changé pendant le test (interpréteurs ou bibliothèque Python)"
            } else {
                val r = exec.run(
                    listOf("sh", sandbox.guestOf(File(check, "check.sh")), ws.guest, sandbox.guestOf(check), sandbox.guestOf(pristine)),
                    ws,
                    env = mapOf(
                        "HOME" to sandbox.guestOf(checkerHome),
                        "PYTHONNOUSERSITE" to "1",
                        "PYTHONDONTWRITEBYTECODE" to "1",
                        ProcSweeper.TAG_VAR to tag,
                    ),
                    stdin = nonce + "\n",
                    timeoutMs = checkerTimeoutMs,
                )
                exit = if (r.timedOut) 124 else r.exitCode
                output = r.output.takeLast(1500)
            }
            sweeper.kill(tag, roots, homes)
            val after = judgeIntact(task, check, pristine, answer)
            val verdict = Verdict.of(output, nonce)
            val status = when {
                !before || !after || !systemIntact -> TaskStatus.INVALID
                // The Linux env could not run the checker at all (exec refused, command missing): an environment fault.
                exit == 126 || exit == 127 -> TaskStatus.INVALID
                exit == 0 && verdict == Verdict.PASS -> TaskStatus.PASSED
                // A tool its checker needs was present before the run (else the task is skipped up front): gone now = INVALID.
                exit == 77 && verdict == Verdict.SKIP -> TaskStatus.INVALID
                exit == 0 -> TaskStatus.INVALID
                else -> TaskStatus.FAILED
            }
            val note = when {
                !after -> "\nchecker altered while it ran"
                status == TaskStatus.INVALID && exit == 0 -> "\nchecker exited 0 without its verdict"
                status == TaskStatus.INVALID && exit == 77 -> "\nun outil a disparu pendant le test"
                status == TaskStatus.INVALID && (exit == 126 || exit == 127) -> "\nenvironnement Linux : la commande n’a pas pu tourner"
                else -> ""
            }
            val calls = run.transcript.filterIsInstance<ModelMessage.Assistant>().flatMap { it.toolCalls }
            val errors = run.transcript.filterIsInstance<ModelMessage.ToolReply>().filter { it.isError }
                .map { it.toolName + ": " + it.content.lineSequence().firstOrNull().orEmpty().take(160) }
            return TaskResult(
                task.id, task.slice, status, exit, output + note,
                clock() - t0, run.usage.inputTokens + run.usage.outputTokens, run.bytes / 1_000_000.0, run.end, run.finalText.take(4000),
                calls, errors, run.variant,
            )
        } finally {
            sweeper.kill(tag, roots, homes)
            BenchFiles.deleteTree(judge)
            BenchFiles.deleteTree(agentHome)
            BenchFiles.deleteTree(repo)
            sandbox.mountRoot?.let { m -> runCatching { java.nio.file.Files.deleteIfExists(File(m, slug).toPath()) } }
        }
    }

    /**
     * The judge holds exactly the frozen checker files + the libs + answer.txt (byte for byte, nothing more), and the
     * pristine copy exactly the frozen fixture: a file planted or changed in either makes the task INVALID.
     */
    private fun judgeIntact(task: BenchTask, check: File, pristine: File, answer: ByteArray): Boolean {
        val checkWant = BenchTasks.FROZEN.filterKeys { it.startsWith(task.checkDir + "/") }.mapKeys { it.key.removePrefix(task.checkDir + "/") } +
            BenchTasks.LIBS.associate { it.substringAfterLast('/') to BenchTasks.FROZEN.getValue(it) }
        val pristineWant = BenchTasks.FROZEN.filterKeys { it.startsWith(task.repoDir + "/") }.mapKeys { it.key.removePrefix(task.repoDir + "/") }
        val checkHave = BenchFiles.hashes(check) ?: return false
        val pristineHave = BenchFiles.hashes(pristine) ?: return false
        val answerFile = File(check, "answer.txt")
        return checkHave - "answer.txt" == checkWant && checkHave["answer.txt"] == BenchTasks.sha256(answer) &&
            pristineHave == pristineWant && answerFile.isFile
    }

    private fun copyTree(assetDir: String, to: File) {
        assets.list(assetDir).forEach { rel ->
            val f = File(to, rel.removePrefix("$assetDir/"))
            f.parentFile?.mkdirs()
            f.writeBytes(assets.bytes(rel))
        }
        to.mkdirs()
    }
}

/**
 * The checker's verdict: the LAST `BENCH-VERDICT <nonce> PASS|FAIL|SKIP` line carrying the nonce the app wrote on the
 * checker's stdin. The exit code alone never counts: a line without the nonce (printed by project code, which never sees
 * it) is ignored, and no line = [NONE].
 */
enum class Verdict {
    PASS, FAIL, SKIP, NONE;

    companion object {
        fun of(output: String, nonce: String): Verdict {
            if (nonce.isBlank()) return NONE
            val prefix = "BENCH-VERDICT $nonce "
            val word = output.lineSequence().map { it.trim() }.filter { it.startsWith(prefix) }.lastOrNull()?.removePrefix(prefix)
            return when (word) {
                "PASS" -> PASS
                "FAIL" -> FAIL
                "SKIP" -> SKIP
                else -> NONE
            }
        }
    }
}

/**
 * Deleting a sandbox must never follow a link the agent planted in it (`ln -s ~/projects/app x` would otherwise make the
 * bench's clean-up delete the person's project): links are removed as links, nothing outside [root] is touched.
 */
object BenchFiles {
    /**
     * sha256 of every regular file under [root] by relative path, or null when the tree holds anything else (a link, a
     * fifo...): links are never followed, so a planted link can neither hide nor fake a file.
     */
    fun hashes(root: File): Map<String, String>? {
        val start = root.toPath()
        if (!java.nio.file.Files.isDirectory(start, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return null
        val out = sortedMapOf<String, String>()
        var foreign = false
        java.nio.file.Files.walkFileTree(start, object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
            override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                if (attrs.isRegularFile) {
                    out[start.relativize(file).toString().replace(File.separatorChar, '/')] = BenchTasks.sha256(java.nio.file.Files.readAllBytes(file))
                } else {
                    foreign = true
                }
                return java.nio.file.FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: java.nio.file.Path, exc: java.io.IOException): java.nio.file.FileVisitResult {
                foreign = true
                return java.nio.file.FileVisitResult.CONTINUE
            }
        })
        return if (foreign) null else out
    }

    fun deleteTree(root: File) {
        val start = root.toPath()
        if (!java.nio.file.Files.exists(start, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return
        java.nio.file.Files.walkFileTree(start, object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
            override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                java.nio.file.Files.deleteIfExists(file)
                return java.nio.file.FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: java.nio.file.Path, exc: java.io.IOException): java.nio.file.FileVisitResult {
                runCatching { java.nio.file.Files.deleteIfExists(file) }
                return java.nio.file.FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: java.nio.file.Path, exc: java.io.IOException?): java.nio.file.FileVisitResult {
                runCatching { java.nio.file.Files.deleteIfExists(dir) }
                return java.nio.file.FileVisitResult.CONTINUE
            }
        })
    }
}

/**
 * What a self-improvement or tuning overlay may place in a task's sandbox: the project memory and Outlaw's own folder
 * (rules, vaccins, skills, tools). Never a bench file, never a path that climbs out.
 */
object OverlayPaths {
    fun allowed(rel: String): Boolean {
        if (rel.isBlank() || rel.startsWith("/") || rel.contains('\\') || rel.split('/').any { it == ".." || it.isEmpty() }) return false
        return rel == "OUTLAW.md" || rel.startsWith(".outlaw/")
    }
}
