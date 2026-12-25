package com.jarves.mh.outlaw.agent

import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.RunEnd
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONObject

/**
 * What really ran in a run, recorded by Kotlin (never by the agent: DGM faked its own test logs): every check the
 * « Vérifié » gate or `run_checks` ran with its real exit code, every check-like shell command and its result, and when
 * files last changed. Sub-agent events count for their root run. Thread-safe.
 */
class RunEvidence {
    /**
     * [fixed]: run by the « Vérifié » gate / run_checks / the goal checker (the plan command fixed before the run, real
     * exit code read by Kotlin). An agent's own `shell` check is recorded too, but it is never proof (RV-H4 SHOULD 3:
     * `echo pytest`, `true; jest --listTests` look like checks): at most « plausible ».
     */
    data class Check(val seq: Long, val command: String, val ok: Boolean, val exitCode: Int?, val fixed: Boolean = true)

    private class Log {
        var lastWrite = -1L
        val checks = mutableListOf<Check>()
        val changed = LinkedHashSet<String>()
    }

    private val seq = AtomicLong()
    private val logs = ConcurrentHashMap<String, Log>()

    private fun log(runId: String) = logs.getOrPut(rootOf(runId)) { Log() }

    fun recordCheck(runId: String, command: String, exitCode: Int, timedOut: Boolean, fixed: Boolean = true) {
        val l = log(runId)
        synchronized(l) { l.checks += Check(seq.incrementAndGet(), command, exitCode == 0 && !timedOut, exitCode, fixed) }
    }

    fun recordWrite(runId: String) {
        val l = log(runId)
        synchronized(l) { l.lastWrite = seq.incrementAndGet() }
    }

    /** Feeds the run's own event stream (also sub-agent events, unwrapped). */
    fun observe(ev: EngineEvent) {
        when (ev) {
            is EngineEvent.SubAgent -> observe(ev.event)
            is EngineEvent.FilesChanged -> if (ev.paths.isNotEmpty()) {
                recordWrite(ev.runId)
                val l = log(ev.runId)
                synchronized(l) { l.changed += ev.paths }
            }
            is EngineEvent.ToolFinished -> {
                val cmd = runCatching { JSONObject(ev.call.argumentsJson).optString("command") }.getOrNull().orEmpty()
                if (ev.call.name != RunChecksTool.NAME && cmd.isNotBlank() && ClaimScanner.isCheckCommand(cmd)) {
                    val l = log(ev.runId)
                    synchronized(l) { l.checks += Check(seq.incrementAndGet(), cmd, !ev.failed, null, fixed = false) }
                }
            }
            else -> Unit
        }
    }

    /** The newest check that ran after the last write, or null (nothing was checked since the code last changed). */
    fun checkSinceLastWrite(runId: String): Check? {
        val l = logs[rootOf(runId)] ?: return null
        return synchronized(l) { l.checks.lastOrNull { it.seq > l.lastWrite } }
    }

    /** The newest FIXED check (gate / run_checks / goal) that ran after the last write, or null. */
    fun fixedCheckSinceLastWrite(runId: String): Check? {
        val l = logs[rootOf(runId)] ?: return null
        return synchronized(l) { l.checks.lastOrNull { it.seq > l.lastWrite && it.fixed } }
    }

    /** Paths the run (and its sub-agents) changed, in order. */
    fun changedPaths(runId: String): List<String> = logs[rootOf(runId)]?.let { synchronized(it) { it.changed.toList() } }.orEmpty()

    fun anyCheck(runId: String): Boolean = logs[rootOf(runId)]?.let { synchronized(it) { it.checks.isNotEmpty() } } ?: false

    fun forget(runId: String) { logs.remove(rootOf(runId)) }

    companion object {
        fun rootOf(runId: String): String = runId.substringBefore(".sub")
    }
}

/** The checkable claims of a final message (scope 22 « Vérificateur de faits », CROSS_IDEAS 13a). Pure. */
object ClaimScanner {
    enum class Kind { TESTS_PASS, BUILDS, VERIFIED, NO_REGRESSION, RAN_CHECKS }

    data class Claim(val kind: Kind, val text: String, val range: IntRange)

    private val patterns: List<Pair<Kind, Regex>> = listOf(
        Kind.TESTS_PASS to Regex("""(?i)\b(?:tous\s+les\s+|les\s+)?tests?\s+(?:passent|pass(?:es|ed)?|sont\s+(?:verts|ok)|(?:are\s+)?green|ok)\b|\ball\s+tests\s+pass\w*"""),
        Kind.BUILDS to Regex("""(?i)(?:ça|cela|le\s+projet|it)\s+compile\b|\bcompiles?\s+(?:fine|cleanly|sans\s+erreur)|\bbuild\s+(?:ok|réussi|passes|succeeded|is\s+green)\b"""),
        Kind.NO_REGRESSION to Regex("""(?i)\baucune\s+régression\b|\bno\s+regressions?\b"""),
        Kind.RAN_CHECKS to Regex("""(?i)\bj'ai\s+(?:lancé|relancé|exécuté)\s+(?:les\s+)?(?:tests?|contrôles?|le\s+build)\b|\bI\s+(?:ran|re-ran)\s+the\s+(?:tests?|build|checks?)\b"""),
        Kind.VERIFIED to Regex("""(?i)(?<![«\w])(?:vérifié|verified)(?!\w)"""),
    )

    fun scan(text: String): List<Claim> {
        val out = mutableListOf<Claim>()
        for ((kind, re) in patterns) {
            re.findAll(text).forEach { m -> if (out.none { it.range.first <= m.range.last && m.range.first <= it.range.last }) out += Claim(kind, m.value, m.range) }
        }
        return out.sortedBy { it.range.first }
    }

    private val check = Regex(
        """(?i)(?:^|[;&|\s])(?:\./gradlew\b|gradle\b|npm\s+(?:test|run\s+(?:test|build|check|lint|typecheck))|yarn\s+(?:-s\s+)?(?:test|build|check|lint)|pnpm\s+(?:test|run\s+\w+)|""" +
            """bun\s+(?:test|run\s+\w+)|npx\s+(?:--no-install\s+)?(?:tsc|jest|vitest|eslint)|pytest|python3?\s+-m\s+(?:pytest|unittest|compileall)|cargo\s+(?:test|check|build|clippy)|""" +
            """go\s+(?:test|vet|build)|make\s+(?:test|check|build)?|mvn\b|tsc\b|jest\b|vitest\b|ruff\b|eslint\b|ktlint\b)""",
    )

    fun isCheckCommand(command: String): Boolean = check.containsMatchIn(command)
}

/**
 * The fact-checker's deterministic pass: each claim of the final message is matched against [RunEvidence]. A claim is
 * proven only by a FIXED check (the « Vérifié » gate / run_checks / the goal checker) that exited 0 AFTER the last file
 * change. The agent's own shell check that exited 0 makes it at most [Result.plausible] (still not proven). Unproven
 * claims come back with the reason, worded for the Fil (struck through in amber there).
 */
object FactChecker {
    data class Result(val claim: ClaimScanner.Claim, val proven: Boolean, val why: String, val plausible: Boolean = false)

    fun check(finalText: String, runId: String, evidence: RunEvidence): List<Result> {
        val claims = ClaimScanner.scan(finalText)
        if (claims.isEmpty()) return emptyList()
        val since = evidence.checkSinceLastWrite(runId)
        val fixed = evidence.fixedCheckSinceLastWrite(runId)
        return claims.map { c ->
            when {
                since == null && !evidence.anyCheck(runId) -> Result(c, false, "non vérifié : aucun contrôle n’a été lancé pendant cette mission")
                since == null -> Result(c, false, "non vérifié : aucun contrôle lancé après la dernière modification")
                !since.ok -> Result(c, false, "contredit : le dernier contrôle a échoué (${since.command}${since.exitCode?.let { " → exit $it" } ?: ""})")
                fixed != null && !fixed.ok -> Result(c, false, "contredit : le contrôle du projet a échoué (${fixed.command}${fixed.exitCode?.let { " → exit $it" } ?: ""})")
                fixed != null -> Result(c, true, "prouvé par ${fixed.command} (exit 0)")
                else -> Result(c, false, "plausible : ${since.command} a réussi dans le shell de l’agent, mais pas le contrôle fixé du projet", plausible = true)
            }
        }
    }

    const val NOTE_TITLE = "Fait non prouvé"
}

/**
 * Wraps a native run's emit (H1b's NativeRunFactory: `FactCheckingEmitter(evidence, emit)::emit`). It records the
 * evidence, keeps the last step's text, and when the run ends: emits one [EngineEvent.Note] per unproven claim (title
 * [FactChecker.NOTE_TITLE], detail = « claim » — why) BEFORE RunEnded, and turns a VERIFIED end that rests on an unproven
 * claim into UNVERIFIED (scope 22: the run cannot end VERIFIED on it). [lastVerdicts] keeps the result for the host.
 */
class FactCheckingEmitter(private val evidence: RunEvidence, private val downstream: suspend (EngineEvent) -> Unit) {
    private val text = StringBuilder()
    @Volatile var lastVerdicts: List<FactChecker.Result> = emptyList()
        private set

    suspend fun emit(ev: EngineEvent) {
        evidence.observe(ev)
        when (ev) {
            is EngineEvent.StepStarted -> synchronized(text) { text.setLength(0) }
            is EngineEvent.Text -> synchronized(text) { text.append(ev.text) }
            is EngineEvent.RunEnded -> {
                val finalText = synchronized(text) { text.toString() }
                val verdicts = if (ev.end in CHECKED_ENDS) FactChecker.check(finalText, ev.runId, evidence) else emptyList()
                lastVerdicts = verdicts
                val unproven = verdicts.filterNot { it.proven }
                unproven.forEach { downstream(EngineEvent.Note(ev.runId, FactChecker.NOTE_TITLE, "« ${it.claim.text} » — ${it.why}")) }
                if (ev.end == RunEnd.VERIFIED && unproven.isNotEmpty()) {
                    downstream(ev.copy(end = RunEnd.UNVERIFIED, detail = "Non vérifié : « ${unproven.first().claim.text} » n’est pas prouvé"))
                    return
                }
            }
            else -> Unit
        }
        downstream(ev)
    }

    companion object {
        private val CHECKED_ENDS = setOf(RunEnd.DONE, RunEnd.VERIFIED, RunEnd.UNVERIFIED)
    }
}
