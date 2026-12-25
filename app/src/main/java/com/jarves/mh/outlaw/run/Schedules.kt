package com.jarves.mh.outlaw.run

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolPolicy
import com.jarves.mh.outlaw.tool.fs.Args
import com.jarves.mh.outlaw.tool.fs.boolProp
import com.jarves.mh.outlaw.tool.fs.enumProp
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.outlaw.tool.fs.toolError
import com.jarves.mh.tools.ApprovalKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

enum class ScheduleRepeat { ONCE, HOURLY, DAILY, WEEKDAYS, WEEKLY }

/**
 * A task the « Outlaw » engine runs on its own later (HA 73). [mode] is the stricter of what was asked and the
 * project's mode when it was created; at each run the host's prepare takes the stricter of it and the project's mode
 * THEN — a scheduled run never upgrades to Auto. It runs in the background: an approval it asks is PARKED on the
 * approvals channel and refused after 600 s without an answer, never allowed.
 */
data class TaskSchedule(
    val id: String,
    val projectId: String,
    val chatId: String,
    val title: String,
    val prompt: String,
    val mode: ProjectApprovalMode,
    val hour: Int,
    val minute: Int,
    val repeat: ScheduleRepeat,
    /** WEEKLY: 1 = Monday … 7 = Sunday. */
    val dayOfWeek: Int = 1,
    val conditions: Set<RunCondition> = setOf(RunCondition.NETWORK),
    val enabled: Boolean = true,
    val createdAt: Long = 0,
    val lastFiredAt: Long? = null,
    val nextAt: Long? = null,
    /** PB2-8: submits that failed in a row (each retry waits longer; at [Schedules.MAX_FAILURES] it is turned off). */
    val failures: Int = 0,
    /** IDEAS-1 (4): a repeating loop (HOURLY) stops by itself after [ScheduleGuard.LOOP_EXPIRY_MS]; null = no expiry. */
    val expiresAt: Long? = null,
    /** IDEAS-1 (4): wall-clock cap of one scheduled run (passed to the engine as LoopLimits.maxRunMillis). */
    val maxRunMinutes: Int = ScheduleGuard.DEFAULT_MAX_RUN_MINUTES,
    /** IDEAS-1 (4): the last runs, newest last (lancé / résultat livré / échec), with the mode re-checked at that run. */
    val history: List<ScheduleRun> = emptyList(),
    /** IDEAS-2: the person turned it off (setEnabled false): an interrupted run of it is not re-run. */
    val offByPerson: Boolean = false,
    /**
     * v21 (hf2 critic S4): an agent's routine stores only what the person typed in [prompt] and the agent's id here; the
     * agent's brief, with its memory as of that run, is put around it when the run fires ([Schedules.agentPrompt]).
     * Null for every other schedule (and for 2.0.0-beta2 routines, whose [prompt] is the composed brief).
     */
    val agentId: String? = null,
    /** 0.2.0 X3: runs only when a new mail in the connected box contains these words (null = every time). */
    val mailMatch: String? = null,
    /** 0.2.0 X3: the newest mail already seen by this routine (its uid); null = mails since [createdAt] count as new. */
    val mailSeenUid: Long? = null,
    /**
     * 0.2.1 n°22 (Antigravity's Automations): the engine and model this routine was created for, from the chat it was
     * made in (« chaque matin à 8 h, résume mes PR » in an Antigravity chat runs on Antigravity). Null = as before (its
     * agent's engine, else the default). An agent routine keeps its agent's choice.
     */
    val engine: EngineId? = null,
    val model: String? = null,
    /** 0.2.1 n°22: the in-thread card that created it (message id + block), so the card shows it, never creates twice. */
    val origin: String? = null,
)

/** IDEAS-1 (4): one scheduled run as the person sees it in the schedule's history. */
enum class ScheduleRunState { LAUNCHED, DELIVERED, FAILED }

data class ScheduleRun(
    val runId: String,
    val firedAt: Long,
    val mode: ProjectApprovalMode,
    val state: ScheduleRunState,
    val detail: String = "",
    /** IDEAS-2: 1 = the slot's run, 2 = its one re-run after an interruption ([ScheduleGuard.MAX_ATTEMPTS]). */
    val attempt: Int = 1,
    /** IDEAS-2: the run was cut by an app kill, a crash or a reboot (« interrompue »). */
    val interrupted: Boolean = false,
    /** IDEAS-2: the run id of its re-run (« interrompue · relancée »); null = not re-run. */
    val relaunchedAs: String? = null,
    /**
     * IDEAS-3 (RV-IDEAS2 MUST-2): the token of the [Schedules] instance (= the app process) that wrote this line. Lines of
     * another token belong to a previous process; "" = written by an older build (never re-run, only marked).
     */
    val proc: String = "",
)

/** IDEAS-1 (4) guard-rails (OpenClaw MIT + Grok Build Apache-2.0 ideas: cap on active schedules, expiry for loops). */
/** F5 S7: what a routine's run uses: its agent's engine and, where that engine has one, its model (null = engine's own). */
data class RoutineEngine(val engine: EngineId, val model: String? = null, val known: Boolean = true) {
    companion object {
        /**
         * F5 R3 S-R2-3: the agent (or « Par défaut ») names an engine the run host does not know — its routine fails
         * « Moteur indisponible » and never runs on another engine instead ([engine] is never used).
         */
        val UNKNOWN = RoutineEngine(EngineId.OUTLAW, null, known = false)
    }
}

object ScheduleGuard {
    const val MAX_ACTIVE = 50
    const val LOOP_EXPIRY_MS = 7L * 24 * 60 * 60_000L
    const val DEFAULT_MAX_RUN_MINUTES = 30
    const val MAX_RUN_MINUTES_CAP = 120
    const val HISTORY_KEEP = 10
    /** IDEAS-2: a slot runs at most this many times: its run plus ONE re-run after an interruption (no loop). */
    const val MAX_ATTEMPTS = 2
}

/** 0.2.0 X3: what a routine's mail check found: the new matching mails' subjects and the newest uid read. */
data class MailHits(val subjects: List<String>, val maxUid: Long?) {
    companion object { const val LEAD = "Nouveaux mails : " }
}

class ScheduleLimitException(message: String) : IllegalStateException(message)

object ScheduleMath {
    /** The first run time strictly after [after], null for a ONCE schedule that already ran. */
    fun nextAt(s: TaskSchedule, after: Long, zone: ZoneId): Long? {
        if (s.repeat == ScheduleRepeat.ONCE && s.lastFiredAt != null) return null
        val t = Instant.ofEpochMilli(after).atZone(zone)
        if (s.repeat == ScheduleRepeat.HOURLY) {
            var c = t.withMinute(s.minute.coerceIn(0, 59)).withSecond(0).withNano(0)
            if (!c.toInstant().isAfter(t.toInstant())) c = c.plusHours(1)
            return c.toInstant().toEpochMilli()
        }
        var day: ZonedDateTime = t.withHour(s.hour.coerceIn(0, 23)).withMinute(s.minute.coerceIn(0, 59)).withSecond(0).withNano(0)
        repeat(9) {
            if (day.toInstant().isAfter(t.toInstant()) && dayMatches(s, day.dayOfWeek)) return day.toInstant().toEpochMilli()
            day = day.plusDays(1)
        }
        return null
    }

    private fun dayMatches(s: TaskSchedule, d: DayOfWeek) = when (s.repeat) {
        ScheduleRepeat.WEEKDAYS -> d != DayOfWeek.SATURDAY && d != DayOfWeek.SUNDAY
        ScheduleRepeat.WEEKLY -> d.value == s.dayOfWeek.coerceIn(1, 7)
        else -> true
    }
}

/**
 * The schedules' file: its own schema 1, written atomically.
 *
 * C10 (whole-app audit): the write was a plain temp + rename with a non-atomic fallback, errors were swallowed, and an
 * unreadable file read as « no routines », so the next save wiped every routine. Now: [AtomicText] (fsync + rename),
 * an unreadable file is set aside as `schedules.json.corrupt-<time>` before anything is written, and a failed save is
 * kept in [saveFailed] instead of vanishing.
 */
class ScheduleStore(private val file: File) {
    private val _saveFailed = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** C10: true while the latest save failed (disk full…): the routines on screen are not on disk. */
    val saveFailed: kotlinx.coroutines.flow.StateFlow<Boolean> = _saveFailed

    /** C10: the unreadable file set aside by the last [load], or null. */
    @Volatile
    var setAside: File? = null
        private set

    fun load(): List<TaskSchedule> {
        if (!file.isFile) return emptyList()
        return runCatching {
            val o = JSONObject(file.readText())
            if (o.optInt("schema") != SCHEMA) throw org.json.JSONException("unknown schema ${o.opt("schema")}")
            val a = o.optJSONArray("schedules") ?: throw org.json.JSONException("no schedules array")
            (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(::read) }
        }.getOrElse {
            // Never read as « no routines »: the next save would write over them.
            val aside = File(file.parentFile, "${file.name}.corrupt-${System.currentTimeMillis()}")
            if (!file.renameTo(aside)) runCatching { file.copyTo(aside, overwrite = false); file.delete() }
            setAside = aside
            emptyList()
        }
    }

    fun save(list: List<TaskSchedule>) {
        val a = JSONArray()
        list.forEach { a.put(write(it)) }
        val text = JSONObject().put("schema", SCHEMA).put("schedules", a).toString()
        val ok = runCatching {
            file.parentFile?.mkdirs()
            com.jarves.mh.data.AtomicText.write(file, text)
        }.isSuccess
        _saveFailed.value = !ok
    }

    private fun write(s: TaskSchedule) = JSONObject()
        .put("id", s.id).put("projectId", s.projectId).put("chatId", s.chatId).put("title", s.title).put("prompt", s.prompt)
        .put("mode", s.mode.name).put("hour", s.hour).put("minute", s.minute).put("repeat", s.repeat.name).put("dayOfWeek", s.dayOfWeek)
        .put("conditions", JSONArray(s.conditions.map { it.name })).put("enabled", s.enabled).put("createdAt", s.createdAt)
        .put("lastFiredAt", s.lastFiredAt ?: JSONObject.NULL).put("nextAt", s.nextAt ?: JSONObject.NULL).put("failures", s.failures)
        .put("expiresAt", s.expiresAt ?: JSONObject.NULL).put("maxRunMinutes", s.maxRunMinutes).put("offByPerson", s.offByPerson)
        .also { o -> s.agentId?.let { o.put("agentId", it) } }
        .also { o -> s.mailMatch?.let { o.put("mailMatch", it) }; s.mailSeenUid?.let { o.put("mailSeenUid", it) } }
        .also { o -> s.engine?.let { o.put("engine", it.name) }; s.model?.let { o.put("model", it) }; s.origin?.let { o.put("origin", it) } }
        .put("history", JSONArray().also { a ->
            s.history.forEach { h ->
                a.put(JSONObject().put("runId", h.runId).put("firedAt", h.firedAt).put("mode", h.mode.name).put("state", h.state.name).put("detail", h.detail)
                    .put("attempt", h.attempt).put("interrupted", h.interrupted).put("relaunchedAs", h.relaunchedAs ?: JSONObject.NULL).put("proc", h.proc))
            }
        })

    private fun read(o: JSONObject): TaskSchedule? = runCatching {
        val conds = o.optJSONArray("conditions")?.let { a -> (0 until a.length()).mapNotNull { i -> RunCondition.entries.firstOrNull { it.name == a.optString(i) } } }
        TaskSchedule(
            id = o.getString("id"), projectId = o.getString("projectId"), chatId = o.optString("chatId"), title = o.optString("title"),
            prompt = o.getString("prompt"),
            // Unknown or missing mode = the strictest safe default, never Auto.
            mode = ProjectApprovalMode.entries.firstOrNull { it.name == o.optString("mode") } ?: ProjectApprovalMode.DEMANDER,
            hour = o.optInt("hour"), minute = o.optInt("minute"),
            repeat = ScheduleRepeat.entries.firstOrNull { it.name == o.optString("repeat") } ?: ScheduleRepeat.ONCE,
            dayOfWeek = o.optInt("dayOfWeek", 1),
            conditions = conds?.toSet() ?: setOf(RunCondition.NETWORK),
            enabled = o.optBoolean("enabled", true), createdAt = o.optLong("createdAt"),
            lastFiredAt = if (o.isNull("lastFiredAt")) null else o.optLong("lastFiredAt"),
            nextAt = if (o.isNull("nextAt")) null else o.optLong("nextAt"),
            failures = o.optInt("failures", 0).coerceAtLeast(0),
            expiresAt = if (!o.has("expiresAt") || o.isNull("expiresAt")) null else o.optLong("expiresAt"),
            maxRunMinutes = o.optInt("maxRunMinutes", ScheduleGuard.DEFAULT_MAX_RUN_MINUTES).coerceIn(1, ScheduleGuard.MAX_RUN_MINUTES_CAP),
            history = o.optJSONArray("history")?.let { a ->
                (0 until a.length()).mapNotNull { i ->
                    val h = a.optJSONObject(i) ?: return@mapNotNull null
                    ScheduleRun(
                        runId = h.optString("runId"), firedAt = h.optLong("firedAt"),
                        mode = ProjectApprovalMode.entries.firstOrNull { it.name == h.optString("mode") } ?: ProjectApprovalMode.DEMANDER,
                        state = ScheduleRunState.entries.firstOrNull { it.name == h.optString("state") } ?: ScheduleRunState.FAILED,
                        detail = h.optString("detail"),
                        attempt = h.optInt("attempt", 1).coerceAtLeast(1),
                        interrupted = h.optBoolean("interrupted", false),
                        relaunchedAs = if (!h.has("relaunchedAs") || h.isNull("relaunchedAs")) null else h.optString("relaunchedAs"),
                        proc = h.optString("proc", ""),
                    )
                }
            }.orEmpty(),
            // IDEAS-3 (RV-IDEAS2 S5): a file from before IDEAS-2 has no offByPerson; a schedule that was off then is read as
            // turned off by the person (fail-safe: its open line is only marked « interrompue », never re-run).
            offByPerson = if (o.has("offByPerson")) o.optBoolean("offByPerson", false) else !o.optBoolean("enabled", true),
            agentId = (o.opt("agentId") as? String)?.takeIf { it.isNotBlank() },
            mailMatch = (o.opt("mailMatch") as? String)?.takeIf { it.isNotBlank() },
            mailSeenUid = if (o.has("mailSeenUid")) o.optLong("mailSeenUid") else null,
            engine = (o.opt("engine") as? String)?.let { n -> EngineId.entries.firstOrNull { it.name == n } },
            model = (o.opt("model") as? String)?.takeIf { it.isNotBlank() },
            origin = (o.opt("origin") as? String)?.takeIf { it.isNotBlank() },
        )
    }.getOrNull()

    companion object { const val SCHEMA = 1 }
}

/**
 * Scheduled tasks (HA 73). Each due schedule is [submit]ted to the RunHost as a native run (it then waits on the queue's
 * conditions like any queued task); the next alarm is armed through [arm] (production: [ScheduleAlarm], AlarmManager —
 * no WorkManager in this build). A schedule missed while the phone was off fires once, not once per missed slot.
 */
class Schedules(
    private val store: ScheduleStore,
    private val submit: suspend (RunSpec) -> Unit,
    private val projectMode: (projectId: String) -> ProjectApprovalMode,
    private val arm: (Long?) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /** IDEAS-1 (4): re-checked at each run; a schedule whose project is gone is turned off, never run. */
    private val projectExists: (projectId: String) -> Boolean = { true },
    /** IDEAS-2: (next alarm, a run line is still open) — the boot receiver stays on while a run is open. Null = [arm]. */
    private val armWithOpen: ((Long?, Boolean) -> Unit)? = null,
    /**
     * IDEAS-3 (RV-IDEAS2 MUST-2): this instance's (= this process's) token, written on every run line it creates. A line
     * belongs to a previous process when its token differs — never decided by the wall clock, which can step back (NITZ/NTP
     * at boot, the person changing the time) or start behind (dead RTC battery).
     */
    private val processToken: String = UUID.randomUUID().toString(),
    /** SEC12 (IDEAS-1 RV SHOULD-5): the run host's cancel (production: RunHost.cancel). */
    private val cancelRun: suspend (runId: String) -> Unit = {},
    /** SEC12: where the max-duration watchdog waits (production: the app's scope); null = only [enforceMaxDuration] calls. */
    private val watchdog: kotlinx.coroutines.CoroutineScope? = null,
    /**
     * v21 (hf2 critic S4): the prompt an agent routine's run gets — the agent's brief (its memory read now) around the
     * stored instruction; null when the agent is gone, and the run then gets the instruction alone.
     */
    private val agentPrompt: (agentId: String, instruction: String) -> String? = { _, _ -> null },
    /** Code critic B1 R3 SHOULD: true when the routine's agent was archived (« Supprimer l’agent »): its routines stop. */
    private val agentArchived: (agentId: String) -> Boolean = { false },
    /**
     * F5 S7 (root decision 2026-10-27): the engine and model an agent routine's run uses — its agent's own choice, read
     * when it fires; null = the agent is on « Par défaut » (or gone): [defaultEngine]. Never silently Outlaw.
     */
    private val agentEngine: (agentId: String) -> RoutineEngine? = { null },
    /** F5 S7: the engine a routine with no engine choice runs on (production: the engine chosen in Outlaw now). */
    private val defaultEngine: () -> EngineId? = { EngineId.OUTLAW },
) {
    /**
     * 0.2.0 X3: reads the connected mailbox when a routine with [TaskSchedule.mailMatch] wakes: (words, newest uid already
     * seen, the routine's creation time) → the new matching mails, or null when no mailbox can be read. Null = no mailbox
     * wired: such a routine does not run (it never runs « blind »).
     */
    @Volatile var mailCheck: (suspend (words: String, afterUid: Long?, since: Long) -> MailHits?)? = null

    private val timedOut: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private fun capMs(s: TaskSchedule): Long = s.maxRunMinutes.coerceIn(1, ScheduleGuard.MAX_RUN_MINUTES_CAP) * 60_000L

    /**
     * SEC12 (IDEAS-1 RV SHOULD-5): the schedule's wall-clock cap enforced by the HOST, not only by the engine's step
     * check — a run of this process still « lancé » at firedAt + cap + [MAX_DURATION_GRACE_MS] (stuck in a long tool call
     * or waiting on an approval nobody answers) is cancelled through the run host and its line ends FAILED with
     * [MAX_DURATION_DETAIL]. Never approves anything: a pending approval is cancelled with its run. Returns the ids cut.
     */
    suspend fun enforceMaxDuration(): List<String> {
        val now = clock()
        val over = _list.value.flatMap { s ->
            s.history.filter { h ->
                h.state == ScheduleRunState.LAUNCHED && !h.interrupted && h.proc == processToken && h.runId !in timedOut &&
                    now >= h.firedAt + capMs(s) + MAX_DURATION_GRACE_MS
            }.map { it.runId }
        }
        for (id in over) {
            timedOut += id
            // RV-SEC12 SHOULD: the line says why BEFORE the host's own CANCELLED status can land with another detail.
            // RV-SEC12b S-1: a failing bookkeeping write (store / alarm re-arm) never keeps the run alive — cancel anyway.
            bookkeeping("status") { onRunStatus(id, RunState.CANCELLED, MAX_DURATION_DETAIL) }
            bookkeeping("cancel") { cancelRun(id) }
        }
        if (over.isNotEmpty()) bookkeeping("rearm") { rearm() }
        return over
    }

    /**
     * RV-SEC12c NIT-1/2: a failing bookkeeping step is swallowed so the cut still happens, and logged by exception CLASS
     * only (never its message, which could carry a path or a value). CancellationException is rethrown (structured
     * concurrency) and so is anything that is not an Exception (an Error such as OutOfMemoryError is never swallowed).
     */
    private inline fun bookkeeping(step: String, block: () -> Unit) {
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            bookkeepingLog("max-duration $step failed: ${e.javaClass.name}")
        }
    }

    /** Where swallowed bookkeeping failures are reported (class name only); tests replace it. */
    @Volatile internal var bookkeepingLog: (String) -> Unit = { msg ->
        try { android.util.Log.w("OutlawSchedules", msg) } catch (ignored: RuntimeException) { /* plain-JVM unit tests: no Log */ }
    }

    private fun armWatchdog(s: TaskSchedule) {
        val w = watchdog ?: return
        val wait = capMs(s) + MAX_DURATION_GRACE_MS
        w.launch { kotlinx.coroutines.delay(wait); bookkeeping("watchdog") { enforceMaxDuration() } }
    }

    private val lock = Any()
    /** IDEAS-3 (RV-IDEAS2 S4): called after a re-run was submitted (production: brings the engine up in the background). */
    @Volatile var onRelaunched: () -> Unit = {}
    private val _list = MutableStateFlow(store.load())
    val list: StateFlow<List<TaskSchedule>> = _list.asStateFlow()

    fun add(
        projectId: String,
        chatId: String,
        title: String,
        prompt: String,
        requestedMode: ProjectApprovalMode,
        hour: Int,
        minute: Int,
        repeat: ScheduleRepeat,
        dayOfWeek: Int = 1,
        conditions: Set<RunCondition> = setOf(RunCondition.NETWORK),
        agentId: String? = null,
        mailMatch: String? = null,
        engine: EngineId? = null,
        model: String? = null,
        origin: String? = null,
    ): TaskSchedule {
        val now = clock()
        if (_list.value.count { it.enabled } >= ScheduleGuard.MAX_ACTIVE) {
            throw ScheduleLimitException("Trop de tâches planifiées actives (max ${ScheduleGuard.MAX_ACTIVE}) : désactive-en une d’abord.")
        }
        val draft = TaskSchedule(
            id = newId(), projectId = projectId, chatId = chatId, title = title.ifBlank { prompt.take(40) }, prompt = prompt,
            mode = ToolPolicy.stricter(requestedMode, projectMode(projectId)), hour = hour, minute = minute, repeat = repeat,
            dayOfWeek = dayOfWeek, conditions = conditions + RunCondition.NETWORK, createdAt = now,
            expiresAt = if (repeat == ScheduleRepeat.HOURLY) now + ScheduleGuard.LOOP_EXPIRY_MS else null,
            agentId = agentId,
            mailMatch = mailMatch?.trim()?.take(80)?.takeIf { it.isNotBlank() },
            engine = engine.takeIf { agentId == null }, model = model?.trim()?.take(80)?.takeIf { it.isNotBlank() && engine != null && agentId == null },
            origin = origin?.take(120),
        )
        val s = draft.copy(nextAt = ScheduleMath.nextAt(draft, now, zone()))
        mutate { it + s }
        return s
    }

    fun remove(id: String) = mutate { l -> l.filterNot { it.id == id } }

    fun setEnabled(id: String, on: Boolean) = mutate { l ->
        l.map { if (it.id != id) it else it.copy(enabled = on, offByPerson = !on, nextAt = if (on) ScheduleMath.nextAt(it, clock(), zone()) else it.nextAt, failures = if (on) 0 else it.failures) }
    }

    /**
     * Submits every enabled schedule that is due; returns the run ids.
     *
     * RV-H6b M1: the due schedules are CLAIMED (lastFiredAt/nextAt advanced and saved) in the same locked block that selects
     * them, before the suspending [submit]. Two concurrent callers (the app's onCreate and the alarm's receiver when the
     * alarm wakes a dead process) therefore never submit the same slot twice. RV-H6b SHOULD 3: if [submit] fails the claim
     * is rolled back to the schedule's previous lastFiredAt and retried [RETRY_AFTER_MS] later — a ONCE schedule is never
     * consumed by a failed submit. A slot missed while the phone was off still fires once.
     */
    suspend fun fireDue(): List<String> {
        val now = clock()
        val claimed: List<TaskSchedule> = synchronized(lock) {
            val due = _list.value.filter { it.enabled && it.nextAt != null && it.nextAt <= now }
            if (due.isNotEmpty()) {
                val ids = due.map { it.id }.toSet()
                _list.value = _list.value.map { if (it.id in ids) advanced(it, now) else it }
                store.save(_list.value)
            }
            due
        }
        val fired = mutableListOf<String>()
        for (s in claimed) {
            val runId = "sched-" + newId()
            // IDEAS-1 (4): permissions are re-checked at EACH run, not only at creation — the project must still exist and
            // the run takes the stricter of the schedule's mode and the project's mode NOW (never upgrades to Auto).
            if (!runCatching { projectExists(s.projectId) }.getOrDefault(false)) {
                mutate { l -> l.map { if (it.id != s.id) it else withRun(it.copy(enabled = false, nextAt = null), ScheduleRun(runId, now, s.mode, ScheduleRunState.FAILED, "projet introuvable : planification désactivée")) } }
                continue
            }
            // Code critic B1 R3 SHOULD: an archived agent works no more — its routine turns off instead of running.
            val agent = s.agentId
            if (agent != null && runCatching { agentArchived(agent) }.getOrDefault(false)) {
                mutate { l -> l.map { if (it.id != s.id) it else withRun(it.copy(enabled = false, nextAt = null), ScheduleRun(runId, now, s.mode, ScheduleRunState.FAILED, AGENT_ARCHIVED)) } }
                continue
            }
            // F5 R3 S-R2-3: an engine the run host does not know fails loudly; the routine stays on for when it is back.
            val engine = engineFor(s)
            if (!engine.known) {
                mutate { l -> l.map { if (it.id != s.id) it else withRun(it, ScheduleRun(runId, now, s.mode, ScheduleRunState.FAILED, ENGINE_UNAVAILABLE)) } }
                continue
            }
            // 0.2.0 X3: a « nouveau mail qui correspond à… » routine reads the connected box now and runs only for new matching
            // mails (their subjects go with the instruction); nothing new = this slot passes quietly.
            var fire = s
            val words = s.mailMatch
            if (words != null) {
                val hits = runCatching { mailCheck?.invoke(words, s.mailSeenUid, s.createdAt) }.getOrNull()
                if (hits != null && hits.maxUid != null) mutate { l -> l.map { if (it.id != s.id) it else it.copy(mailSeenUid = maxOf(hits.maxUid, it.mailSeenUid ?: 0L)) } }
                if (hits == null || hits.subjects.isEmpty()) continue
                // Gauntlet R1 (code S8): the subjects are written by outsiders — they go in the outside-text envelope.
                fire = s.copy(prompt = s.prompt + "\n\n" + MailHits.LEAD + com.jarves.mh.outlaw.tool.Provenance.envelope("mail_list", hits.subjects.take(5).joinToString(" ; ") { it.take(120) }))
            }
            val mode = ToolPolicy.stricter(s.mode, projectMode(s.projectId))
            // IDEAS-2: the run's line (« lancé », attempt 1) is persisted BEFORE the submit: a kill between here and the run
            // host's journal leaves a line [recoverInterrupted] finds at the next start, never a silently lost slot.
            mutate { l -> l.map { if (it.id != s.id) it else withRun(it, ScheduleRun(runId, now, mode, ScheduleRunState.LAUNCHED, proc = processToken)) } }
            val r = runCatching { submit(specFor(fire, runId, mode, engine)) }
            val err = r.exceptionOrNull()
            if (err is kotlinx.coroutines.CancellationException) { rollBack(s, now, runId, counted = false); throw err }
            if (r.isSuccess) { fired += runId; armWatchdog(s) } else rollBack(s, now, runId)
        }
        rearm()
        return fired
    }

    /** F5 S7: the engine + model this routine runs on now (its agent's choice, else [defaultEngine]). */
    fun engineFor(s: TaskSchedule): RoutineEngine =
        s.agentId?.let { id -> runCatching { agentEngine(id) }.getOrNull() }
            ?: s.engine?.takeIf { s.agentId == null }?.let { RoutineEngine(it, s.model) }
            ?: runCatching { defaultEngine() }.getOrDefault(EngineId.OUTLAW)?.let { RoutineEngine(it, null) }
            ?: RoutineEngine.UNKNOWN

    private fun specFor(s: TaskSchedule, runId: String, mode: ProjectApprovalMode, engine: RoutineEngine = engineFor(s)) = RunSpec(
        // CRITIC_F5_R3 SHOULD-R3-1: an unknown engine can never be submitted, whatever the path (fire, Tester, re-run).
        runId = runId, engine = engine.engine.takeIf { engine.known } ?: error(ENGINE_UNAVAILABLE), model = engine.model, projectId = s.projectId, chatId = s.chatId,
        // STOP critic R3 N4: every fired prompt is masked before it reaches the engine and the run journal — a beta2
        // routine's stored composed brief and the agent-deleted fallback included (agentPrompt masks its own output).
        prompt = com.jarves.mh.outlaw.connect.KeyDetector.redact(s.agentId?.let { id -> runCatching { agentPrompt(id, s.prompt) }.getOrNull() } ?: s.prompt),
        startMode = mode, conditions = s.conditions,
        limits = com.jarves.mh.outlaw.core.LoopLimits(maxRunMillis = s.maxRunMinutes.coerceIn(1, ScheduleGuard.MAX_RUN_MINUTES_CAP) * 60_000L),
    )

    /**
     * F5 S7: « Tester » — the routine runs once now through the SAME path as its scheduled run (same [specFor]: its agent's
     * engine and model, the stricter mode, the masked brief, the run host's queue); its slot (nextAt) is untouched. Returns
     * the run id, or null when it cannot run (project gone, agent archived, submit refused: the line says why).
     */
    suspend fun runNow(id: String): String? {
        val s = _list.value.firstOrNull { it.id == id } ?: return null
        if (!runCatching { projectExists(s.projectId) }.getOrDefault(false)) return null
        val agent = s.agentId
        if (agent != null && runCatching { agentArchived(agent) }.getOrDefault(false)) return null
        // F5 R3 S-R2-3: never « Tester » on another engine than the agent's.
        val engine = engineFor(s)
        if (!engine.known) return null
        val runId = "sched-" + newId()
        val now = clock()
        val mode = ToolPolicy.stricter(s.mode, projectMode(s.projectId))
        mutate { l -> l.map { if (it.id != s.id) it else withRun(it, ScheduleRun(runId, now, mode, ScheduleRunState.LAUNCHED, proc = processToken)) } }
        val r = runCatching { submit(specFor(s, runId, mode, engine)) }
        val err = r.exceptionOrNull()
        if (err != null) {
            mutate { l -> l.map { if (it.id != s.id) it else it.copy(history = it.history.filterNot { h -> h.runId == runId }) } }
            if (err is kotlinx.coroutines.CancellationException) throw err
            return null
        }
        armWatchdog(s)
        return runId
    }

    /** IDEAS-2: a run line still « lancé » (not ended, not marked interrupted). */
    fun hasOpenRun(): Boolean = _list.value.any { s -> s.history.any { it.state == ScheduleRunState.LAUNCHED && !it.interrupted } }

    /**
     * IDEAS-2 — process start (app kill, crash, reboot: the Application runs this after the run host rebuilt its journal).
     * A run line fired by a PREVIOUS process, still « lancé », that the run host has no record of ([hostState] null: lost
     * between the claim and the host's journal) was interrupted: it is marked « interrompue » and re-run once ([relaunch]).
     * A run the host still holds is left to the host (it resumes it, or ends it FAILED/crash, which reaches [onHostStatus]);
     * a run started by this process is never taken for lost. Returns the re-run ids.
     */
    suspend fun recoverInterrupted(hostState: (runId: String) -> RunState?): List<String> {
        val now = clock()
        // IDEAS-3 (MUST-2): a previous process's line is one with another token, not one fired before this process's start.
        // IDEAS-4 (RV-IDEAS3 SHOULD-1): whether the line is stale (S1) is decided in [relaunch], under the schedules' lock,
        // not on this snapshot — a concurrent fireDue (the alarm receiver) may claim the next slot in between.
        val lost = _list.value.flatMap { s ->
            s.history.filter { h -> h.state == ScheduleRunState.LAUNCHED && !h.interrupted && h.proc != processToken }.map { it.runId }
        }.filter { id -> runCatching { hostState(id) }.getOrNull() == null }
        val out = lost.mapNotNull { id -> relaunch(id, INTERRUPTED_DETAIL).newRunId }
        rearm()
        return out
    }

    /**
     * IDEAS-2: the run host's status of a scheduled run. FAILED with [interrupted] (the host's crash end: a recovered run
     * nobody could resume after a restart, or an engine that died) re-runs it once ([relaunch]); everything else is
     * [onRunStatus].
     */
    suspend fun onHostStatus(runId: String, state: RunState, detail: String, interrupted: Boolean) {
        if (interrupted && state == RunState.FAILED && relaunch(runId, detail).handled) { rearm(); return }
        onRunStatus(runId, state, detail)
    }

    private class Relaunch(val handled: Boolean, val newRunId: String? = null)

    /**
     * IDEAS-3 (S1), IDEAS-4 (RV-IDEAS3 SHOULD-1/2): an interrupted line [old] of [s] is re-run only when it is a fresh slot of
     * a build that persists tokens. It is stale — only marked « interrompue » — when it comes from an older build (no token),
     * is older than a day, is not the schedule's last line, another slot was claimed since it fired ([TaskSchedule.lastFiredAt]
     * no longer its fire time — fireDue claims a slot before it adds its line, and a step back of the clock does not hide the
     * claim; a failed newer claim is rolled back to it), or the schedule is already due again (the missed slot fires
     * instead): the same job never runs twice in a row. Called under the schedules' lock.
     */
    private fun isStale(s: TaskSchedule, old: ScheduleRun, now: Long): Boolean =
        old.proc.isEmpty() || now - old.firedAt > STALE_RERUN_MS || s.history.lastOrNull()?.runId != old.runId ||
            s.lastFiredAt != old.firedAt || (s.enabled && s.nextAt != null && s.nextAt <= now)

    /**
     * IDEAS-2: [runId] was interrupted. Checked and marked under the schedules' lock, so two triggers (the start-up sweep
     * and the host's crash end, or two process starts) handle it ONCE. Its line becomes « interrompue »; when the schedule
     * still exists, the person did not turn it off, its project still exists and this was the slot's first attempt
     * ([ScheduleGuard.MAX_ATTEMPTS]), a fresh run line is claimed (attempt 2, « interrompue · relancée ») and submitted in
     * the stricter of the schedule's mode and the project's mode NOW — exactly like a normal run, never upgraded to Auto.
     * A project that is gone turns the schedule off. A re-run interrupted again is only marked « interrompue ».
     */
    private suspend fun relaunch(runId: String, detail: String, allowRerun: Boolean = true): Relaunch {
        // IDEAS-4 (RV-IDEAS3 SHOULD-1/2): every re-run — the start-up sweep's AND the host's crash end — passes the S1 stale
        // rule ([isStale]), evaluated inside the locked map below on the schedule as it is at that moment.
        val owner = _list.value.firstOrNull { s -> s.history.any { it.runId == runId && it.state == ScheduleRunState.LAUNCHED && !it.interrupted } }
            ?: return Relaunch(false)
        val alive = runCatching { projectExists(owner.projectId) }.getOrDefault(false)
        val mode = ToolPolicy.stricter(owner.mode, projectMode(owner.projectId))
        val now = clock()
        val newRunId = "sched-" + newId()
        var handled = false
        var claimed: TaskSchedule? = null
        mutate { l ->
            l.map { s ->
                val old = s.history.firstOrNull { it.runId == runId }
                if (old == null || old.state != ScheduleRunState.LAUNCHED || old.interrupted) return@map s
                handled = true
                val rerun = allowRerun && alive && !s.offByPerson && old.attempt < ScheduleGuard.MAX_ATTEMPTS && !isStale(s, old, now)
                val why = if (alive) detail.take(200) else PROJECT_GONE
                var h = s.history.map {
                    if (it.runId != runId) it
                    else it.copy(state = ScheduleRunState.FAILED, interrupted = true, relaunchedAs = if (rerun) newRunId else null, detail = why)
                }
                if (rerun) {
                    h = h + ScheduleRun(newRunId, now, mode, ScheduleRunState.LAUNCHED, attempt = old.attempt + 1, proc = processToken)
                    claimed = s
                }
                val next = s.copy(history = h.takeLast(ScheduleGuard.HISTORY_KEEP))
                if (alive) next else next.copy(enabled = false, nextAt = null)
            }
        }
        val s = claimed ?: return Relaunch(handled)
        val r = runCatching { submit(specFor(s, newRunId, mode)) }
        if (r.isSuccess) armWatchdog(s) // SEC12: a re-run gets the same host-enforced cap
        if (r.isFailure) {
            val err = r.exceptionOrNull()
            mutate { l ->
                l.map { x ->
                    if (x.history.none { it.runId == newRunId }) x
                    else x.copy(history = x.history.map { if (it.runId == newRunId) it.copy(state = ScheduleRunState.FAILED, detail = (err?.message ?: "").take(200)) else it })
                }
            }
            if (err is kotlinx.coroutines.CancellationException) throw err
            return Relaunch(true)
        }
        runCatching { onRelaunched() }
        return Relaunch(true, newRunId)
    }

    private fun advanced(s: TaskSchedule, now: Long): TaskSchedule {
        val ran = s.copy(lastFiredAt = now)
        val next = ScheduleMath.nextAt(ran, now, zone())
        // IDEAS-1 (4): a loop past its expiry fires this last claimed slot and is then turned off.
        val expired = s.expiresAt != null && (next == null || next > s.expiresAt)
        return ran.copy(nextAt = if (expired) null else next, enabled = s.enabled && next != null && !expired, failures = 0)
    }

    private fun withRun(s: TaskSchedule, run: ScheduleRun): TaskSchedule =
        s.copy(history = (s.history.filterNot { it.runId == run.runId } + run).takeLast(ScheduleGuard.HISTORY_KEEP))

    /**
     * IDEAS-1 (4): the run host's status for a scheduled run moves its history line — DONE = « résultat livré »,
     * FAILED/CANCELLED = « échec ». Other states leave it « lancé ». Unknown run ids are ignored.
     */
    fun onRunStatus(runId: String, state: RunState, detail: String = "") {
        val next = when (state) {
            RunState.DONE -> ScheduleRunState.DELIVERED
            RunState.FAILED, RunState.CANCELLED -> ScheduleRunState.FAILED
            else -> return
        }
        if (_list.value.none { s -> s.history.any { it.runId == runId && it.state != next } }) return
        mutate { l ->
            l.map { s ->
                if (s.history.none { it.runId == runId }) s
                else s.copy(history = s.history.map { if (it.runId == runId) it.copy(state = next, detail = detail.take(200)) else it })
            }
        }
    }

    /**
     * Undoes a claim whose submit failed: the schedule keeps its previous lastFiredAt and comes due again. PB2-8 (RV-H6b2 S4):
     * each failure in a row doubles the wait ([retryDelayMs]); after [MAX_FAILURES] the schedule is turned off and the
     * autonomy card says so (« désactivée après N lancements échoués »). A cancelled submit (the app is stopping) is not
     * counted.
     */
    private fun rollBack(before: TaskSchedule, now: Long, runId: String, counted: Boolean = true) = mutate { l ->
        l.map { cur ->
            // IDEAS-2: the line persisted before the submit goes with the claim (the run never reached the host).
            val it = if (cur.id != before.id) cur else cur.copy(history = cur.history.filterNot { h -> h.runId == runId })
            if (it.id != before.id || it.lastFiredAt != now) it
            else if (!counted) it.copy(lastFiredAt = before.lastFiredAt, enabled = before.enabled, nextAt = now + RETRY_AFTER_MS, failures = before.failures)
            else {
                val failures = before.failures + 1
                if (failures >= MAX_FAILURES) it.copy(lastFiredAt = before.lastFiredAt, enabled = false, nextAt = null, failures = failures)
                else it.copy(lastFiredAt = before.lastFiredAt, enabled = before.enabled, nextAt = now + retryDelayMs(failures), failures = failures)
            }
        }
    }

    fun rearm() {
        val at = _list.value.filter { it.enabled }.mapNotNull { it.nextAt }.minOrNull()
        val withOpen = armWithOpen
        if (withOpen != null) withOpen(at, hasOpenRun()) else arm(at)
    }

    private fun mutate(f: (List<TaskSchedule>) -> List<TaskSchedule>) {
        synchronized(lock) {
            _list.value = f(_list.value)
            store.save(_list.value)
        }
        rearm()
    }

    companion object {
        /** A schedule whose submit failed is tried again this long after (RV-H6b SHOULD 3). */
        const val RETRY_AFTER_MS = 15 * 60_000L
        /** PB2-8: failed submits in a row after which a schedule is turned off (retries at 15, 30, 60, 120, 240 min). */
        const val MAX_FAILURES = 6
        /** IDEAS-3 (RV-IDEAS2 S1): an interrupted line older than this is only marked « interrompue » at start-up, not re-run. */
        const val STALE_RERUN_MS = 24 * 60 * 60_000L
        const val MAX_RETRY_MS = 4 * 60 * 60_000L
        /** IDEAS-2: the detail of a run line found open at a process start with no record in the run host. */
        const val INTERRUPTED_DETAIL = "interrompue : app arrêtée ou téléphone redémarré"
        /** SEC12: the margin after the cap before the host cuts the run (the engine's own step check usually ends it first). */
        const val MAX_DURATION_GRACE_MS = 60_000L
        const val MAX_DURATION_DETAIL = "durée maximale dépassée : arrêtée par l’app"
        const val PROJECT_GONE = "projet introuvable : planification désactivée"
        /** Stored as a stable token; the schedule card shows R.string.f22h_sched_agent_archived for it (code critic B1 R7 NIT 6). */
        const val AGENT_ARCHIVED = "agent archivé : routine arrêtée"
        /** F5 R3 S-R2-3: the run line when the routine's engine is one the run host does not know. */
        const val ENGINE_UNAVAILABLE = "Moteur indisponible"

        /** The wait before retry number [failures] (1 = the first failure): 15 min doubling, at most [MAX_RETRY_MS]. */
        fun retryDelayMs(failures: Int): Long = (RETRY_AFTER_MS shl (failures - 1).coerceIn(0, 10)).coerceAtMost(MAX_RETRY_MS)

        fun forApp(
            filesDir: File,
            submit: suspend (RunSpec) -> Unit,
            projectMode: (String) -> ProjectApprovalMode,
            arm: (Long?, Boolean) -> Unit,
            projectExists: (String) -> Boolean = { true },
            cancelRun: suspend (String) -> Unit = {},
            watchdog: kotlinx.coroutines.CoroutineScope? = null,
            agentPrompt: (String, String) -> String? = { _, _ -> null },
            agentArchived: (String) -> Boolean = { false },
            agentEngine: (String) -> RoutineEngine? = { null },
            defaultEngine: () -> EngineId? = { EngineId.OUTLAW },
        ) = Schedules(
            ScheduleStore(File(filesDir, "outlaw/schedules.json")), submit, projectMode, projectExists = projectExists, armWithOpen = arm,
            cancelRun = cancelRun, watchdog = watchdog, agentPrompt = agentPrompt, agentArchived = agentArchived,
            agentEngine = agentEngine, defaultEngine = defaultEngine,
        )
    }
}

/** AlarmManager for the next due schedule (allowed while idle; no WorkManager in this build). */
object ScheduleAlarm {
    const val ACTION = "com.jarves.mh.SCHEDULE_DUE"
    private const val REQUEST = 73

    fun arm(context: Context, at: Long?, keepBoot: Boolean = false) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, ScheduleReceiver::class.java).setAction(ACTION)
        val pi = PendingIntent.getBroadcast(context, REQUEST, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        // RV-H6b SHOULD 2: the boot/update receiver is enabled only while a schedule is armed (the app does not start
        // at every boot for nothing).
        // IDEAS-2: it also stays enabled while a scheduled run is open, so a reboot mid-run starts the app and the run is
        // recovered (Schedules.recoverInterrupted) even when no other slot is armed.
        ScheduleBootReceiver.setEnabled(context, at != null || keepBoot)
        if (at == null) {
            am.cancel(pi)
            am.cancel(PendingIntent.getBroadcast(context, REQUEST + 1, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            return
        }
        // Inexact while idle (no exact-alarm permission asked): Doze may move it by a few minutes.
        runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) }
        // 0.2.0 J1 « réveils fiables »: outside Doze the same slot also has a bounded window (never early, at most
        // [WINDOW_MS] late) instead of the system's open-ended batching. Still no exact-alarm permission (Play rules);
        // a second wake finds nothing due (the slot is marked fired) and does nothing.
        val w = window(at)
        val pw = PendingIntent.getBroadcast(context, REQUEST + 1, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        runCatching { am.setWindow(AlarmManager.RTC_WAKEUP, w.first, w.second, pw) }
    }

    /** 0.2.0 J1: at most this late outside Doze. */
    const val WINDOW_MS = 10L * 60_000L

    /** The (start, length) of the bounded window for a slot due at [at]: it starts at [at], never before. */
    fun window(at: Long): Pair<Long, Long> = at to WINDOW_MS
}

/**
 * RV-H6b SHOULD 2: alarms do not survive a reboot or an app update. After BOOT_COMPLETED / MY_PACKAGE_REPLACED the process
 * starts (OutlawApplication fires a slot missed while off, once, and re-arms); this receiver re-arms too. Not exported:
 * only the system's broadcasts reach it.
 */
class ScheduleBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        runCatching { Autonomy.schedules?.rearm() }
    }

    companion object {
        fun setEnabled(context: Context, on: Boolean) = runCatching {
            val pm = context.packageManager
            val cn = android.content.ComponentName(context, ScheduleBootReceiver::class.java)
            val want = if (on) android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED else android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            if (pm.getComponentEnabledSetting(cn) != want) pm.setComponentEnabledSetting(cn, want, android.content.pm.PackageManager.DONT_KILL_APP)
        }
    }
}

/** The alarm: fires the due schedules, then brings the engine up in the background so the queued run starts. */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val schedules = Autonomy.schedules ?: return
        val pending = goAsync()
        val app = context.applicationContext as? Application
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                if (schedules.fireDue().isNotEmpty() && app != null) onFired(app)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** Production: the app-scoped view model in the background (it registers the native engine's adapter). */
        @Volatile var onFired: (Application) -> Unit = {}
    }
}

/**
 * `schedule_task` (HA 73): the native engine schedules a task when the person asks for one in the chat (« tous les
 * matins à 7 h, lance les tests »). EXEC: it asks through the broker in « Demander » like any action; the schedule's
 * mode is the stricter of this run's mode and the project's, so a schedule can never run in a looser mode than the chat.
 */
class ScheduleTaskTool(
    private val schedules: () -> Schedules?,
    private val runMode: (ToolContext) -> ProjectApprovalMode,
    private val chatOf: (ToolContext) -> String = { it.runId },
) : Tool {
    override val spec = ToolSpec(
        NAME,
        "Schedule a task this engine runs later on its own, in this project: time HH:MM (phone's time zone), repeat " +
            "once|hourly|daily|weekdays|weekly (weekly: day 1=Monday..7=Sunday). It runs in this chat's approval mode or " +
            "stricter; an approval it needs in the background is refused after 10 minutes. Only when the person asked for it.",
        objectSchema(
            listOf(
                "prompt" to stringProp("What the scheduled run must do, self-contained."),
                "time" to stringProp("HH:MM, 24 h"),
                "repeat" to enumProp("How often", ScheduleRepeat.entries.map { it.name.lowercase() }),
                "day" to stringProp("weekly only: 1..7 (1 = Monday)"),
                "title" to stringProp("Short title shown in the settings"),
                "wifi_only" to boolProp("Wait for Wi-Fi before running"),
            ),
            required = listOf("prompt", "time", "repeat"),
        ),
        ToolAccess.EXEC,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val a = Args.parse(call.argumentsJson)
        val title = a?.str("title") ?: a?.str("prompt").orEmpty().take(40)
        return ApprovalPreview(ApprovalKind.OTHER, "Planifier : $title", "${a?.str("time").orEmpty()} · ${a?.str("repeat").orEmpty()}\n${a?.str("prompt").orEmpty()}")
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val s = schedules() ?: return toolError(NAME, "schedules are not available")
        val a = Args.parse(call.argumentsJson) ?: return toolError(NAME, "bad arguments")
        val prompt = a.str("prompt")?.takeIf(String::isNotBlank) ?: return toolError(NAME, "prompt is required")
        val m = Regex("""^(\d{1,2}):(\d{2})$""").find(a.str("time").orEmpty().trim()) ?: return toolError(NAME, "time must be HH:MM")
        val hour = m.groupValues[1].toInt()
        val minute = m.groupValues[2].toInt()
        if (hour > 23 || minute > 59) return toolError(NAME, "time must be HH:MM")
        val repeat = ScheduleRepeat.entries.firstOrNull { it.name.equals(a.str("repeat"), true) } ?: return toolError(NAME, "unknown repeat")
        val day = a.str("day")?.toIntOrNull()?.coerceIn(1, 7) ?: 1
        val conds = if (a.bool("wifi_only") == true) setOf(RunCondition.NETWORK, RunCondition.UNMETERED) else setOf(RunCondition.NETWORK)
        val created = try {
            s.add(context.projectId, chatOf(context), a.str("title").orEmpty(), prompt, runMode(context), hour, minute, repeat, day, conds)
        } catch (e: ScheduleLimitException) {
            return toolError(NAME, "too many active schedules (max ${ScheduleGuard.MAX_ACTIVE}); ask the person to turn one off first")
        }
        val next = created.nextAt?.let { Instant.ofEpochMilli(it).toString() } ?: "never"
        return ToolOutcome(
            content = "Scheduled (id ${created.id}, mode ${created.mode.name}, next run $next). The person can remove it in Settings › Agent › Autonomie.",
            summary = "tâche planifiée : ${created.title}",
        )
    }

    companion object { const val NAME = "schedule_task" }
}

/** [base] plus [extra] tools (the extra ones win no name clash: a duplicate name keeps the base tool). */
class PlusToolsRegistry(private val base: com.jarves.mh.outlaw.tool.ToolRegistry, private val extra: List<Tool>) : com.jarves.mh.outlaw.tool.ToolRegistry {
    override val specs get() = base.specs + extra.filter { e -> base[e.spec.name] == null }.map { it.spec }
    override fun get(name: String): Tool? = base[name] ?: extra.firstOrNull { it.spec.name == name }
}
