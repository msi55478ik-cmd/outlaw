package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.ChangeItem
import com.jarves.mh.model.RiskLevel
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.outlaw.core.LoopLimits
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.OpaqueBlock
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.UsageTotals
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.ToolDialect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * What the host knows about the engine side of a run (H6a), next to status.json: the session id the engine reported
 * (native = the run id; for a CLI chat turn it is informational only — RV-H6a SHOULD 3: no bridge resumes by it today,
 * a CLI turn is resumed as a NEW chat turn carrying the chat's saved history plus the resume prompt) and whether the
 * engine ACKNOWLEDGED the prompt (it said SessionStarted / RunStarted). A resume after process death never re-sends an
 * acknowledged prompt; an unacknowledged one never reached the engine and is sent once.
 */
data class EngineRecord(
    val engineSessionId: String? = null,
    val promptAcknowledged: Boolean = false,
    /** Approval ids that were waiting when the run parked: on restart they are never answered allow (only re-asked). */
    val parkedApprovalIds: List<String> = emptyList(),
    /**
     * A chat turn (RunHostImpl.track), whatever its engine — native « Outlaw » chat turns included. Recovery after process
     * death is routed by this ORIGIN, never by engine (MUST 1, RV-H6a): a chat turn resumes in its chat or ends FAILED.
     */
    val chatTurn: Boolean = false,
)

/**
 * The run journal on disk (NATIVE_HARNESS §11): `files/runs/<runId>/`
 * - `events.jsonl`: one [SequencedEvent] per line, appended; flushed + fsync'd every [syncEvery] events or [syncMillis] ms
 *   (and on every terminal event and every status save), so a process death loses at most that window.
 * - `status.json`: the whole [RunStatus] (spec incl. startMode, end, stopReason, usage), written atomically (tmp + rename).
 * - `engine.json`: the [EngineRecord].
 * - `transcript.jsonl`: the native engine's [ModelMessage] transcript, rewritten atomically at each step boundary.
 * Reads tolerate a torn last line (the process died mid-write): it is skipped, never a crash.
 */
class FileRunJournal(
    private val root: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val syncEvery: Int = SYNC_EVERY_EVENTS,
    private val syncMillis: Long = SYNC_EVERY_MILLIS,
) : RunJournal {

    private class Open(val out: FileOutputStream, var pending: Int = 0, var lastSync: Long = 0)

    private val open = HashMap<String, Open>()

    fun dir(runId: String): File {
        require(SAFE_ID.matches(runId)) { "unsafe run id" }
        return File(root, runId)
    }

    override suspend fun append(runId: String, event: SequencedEvent) = withContext(Dispatchers.IO) { appendNow(runId, event) }

    @Synchronized
    fun appendNow(runId: String, event: SequencedEvent) {
        val o = open.getOrPut(runId) {
            val d = dir(runId).apply { mkdirs() }
            val f = File(d, EVENTS)
            val out = FileOutputStream(f, true)
            // SHOULD 1 (RV-H6a): the previous process died mid-line — end the torn line first, so this first event is not
            // glued onto it (reads skip the torn line only).
            if (f.length() > 0 && !endsWithNewline(f)) out.write('\n'.code)
            Open(out, lastSync = clock())
        }
        o.out.write((com.jarves.mh.outlaw.vault.VaultMask.maskKnown(RunCodec.encodeSequenced(event).toString()) + "\n").toByteArray(Charsets.UTF_8))
        o.pending++
        val terminal = event.event is RuntimeEvent.SessionCompleted || event.event is RuntimeEvent.SessionFailed
        if (terminal || o.pending >= syncEvery || clock() - o.lastSync >= syncMillis) sync(o)
    }

    /** The 2 s rule for a quiet run: the host's tick calls this so a lone event is never left unsynced for long. */
    @Synchronized
    fun flushDue() {
        val now = clock()
        open.values.filter { it.pending > 0 && now - it.lastSync >= syncMillis }.forEach(::sync)
    }

    @Synchronized
    fun flush(runId: String) { open[runId]?.let(::sync) }

    /** The run ended: its stream is synced and closed (a later append reopens it). */
    @Synchronized
    fun close(runId: String) {
        open.remove(runId)?.let { sync(it); runCatching { it.out.close() } }
    }

    private fun endsWithNewline(f: File): Boolean = runCatching {
        java.io.RandomAccessFile(f, "r").use { r -> r.seek(r.length() - 1); r.read() == '\n'.code }
    }.getOrDefault(true)

    private fun sync(o: Open) {
        runCatching { o.out.flush(); o.out.fd.sync() }
        o.pending = 0
        o.lastSync = clock()
    }

    override suspend fun saveStatus(status: RunStatus) = withContext(Dispatchers.IO) { saveStatusNow(status) }

    @Synchronized
    fun saveStatusNow(status: RunStatus) {
        flush(status.spec.runId)
        writeAtomic(File(dir(status.spec.runId).apply { mkdirs() }, STATUS), RunCodec.encodeStatus(status).toString())
    }

    override suspend fun load(): List<RunStatus> = withContext(Dispatchers.IO) { loadNow() }

    fun loadNow(): List<RunStatus> = root.listFiles().orEmpty()
        .filter { it.isDirectory && SAFE_ID.matches(it.name) }
        .mapNotNull { d -> runCatching { RunCodec.decodeStatus(JSONObject(File(d, STATUS).readText())) }.getOrNull() }
        // 0.1.1 J (perf audit P0-1): the status file is not rewritten for every delta, so its lastSeq can lag the journal;
        // the journal's last line is the truth (the next event never reuses a number).
        .map { s -> journalTailSeq(s.spec.runId).let { tail -> if (tail > s.lastSeq) s.copy(lastSeq = tail) else s } }
        // Perf audit P1-4: createdAt read once per run, not once per comparison.
        .map { it to createdAt(it.spec.runId) }
        .sortedBy { it.second }
        .map { it.first }

    /** The seq of the journal's last complete line (0 = none), read from the file's end only. */
    private fun journalTailSeq(runId: String): Long {
        val f = File(dir(runId), EVENTS)
        if (!f.exists() || f.length() == 0L) return 0
        return runCatching {
            java.io.RandomAccessFile(f, "r").use { raf ->
                val n = minOf(raf.length(), 64L * 1024)
                val buf = ByteArray(n.toInt())
                raf.seek(raf.length() - n)
                raf.readFully(buf)
                val seqOf = { line: String -> line.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it).getLong("seq") }.getOrNull() } }
                String(buf, Charsets.UTF_8).split('\n').asReversed().firstNotNullOfOrNull(seqOf)
                    // A last line longer than the window: read the whole file once.
                    ?: f.readLines(Charsets.UTF_8).asReversed().firstNotNullOfOrNull(seqOf) ?: 0L
            }
        }.getOrDefault(0L)
    }

    override suspend fun eventsAfter(runId: String, afterSeq: Long): List<SequencedEvent> =
        withContext(Dispatchers.IO) { eventsAfterNow(runId, afterSeq) }

    fun eventsAfterNow(runId: String, afterSeq: Long): List<SequencedEvent> {
        flush(runId)
        val f = File(dir(runId), EVENTS)
        if (!f.exists()) return emptyList()
        return f.readLines(Charsets.UTF_8).mapNotNull { line ->
            if (line.isBlank()) null else runCatching { RunCodec.decodeSequenced(JSONObject(line)) }.getOrNull()
        }.filter { it.seq > afterSeq }
    }

    @Synchronized
    fun saveEngine(runId: String, record: EngineRecord) {
        writeAtomic(File(dir(runId).apply { mkdirs() }, ENGINE), RunCodec.encodeEngine(record).toString())
    }

    fun loadEngine(runId: String): EngineRecord =
        runCatching { RunCodec.decodeEngine(JSONObject(File(dir(runId), ENGINE).readText())) }.getOrDefault(EngineRecord())

    /** Native engine: the transcript at a step boundary (atomic, so a death mid-write keeps the previous boundary). */
    @Synchronized
    fun saveTranscript(runId: String, messages: List<ModelMessage>) {
        val text = messages.joinToString("\n") { RunCodec.encodeMessage(it).toString() }
        writeAtomic(File(dir(runId).apply { mkdirs() }, TRANSCRIPT), text)
    }

    fun loadTranscript(runId: String): List<ModelMessage> {
        val f = File(dir(runId), TRANSCRIPT)
        if (!f.exists()) return emptyList()
        return f.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
            .mapNotNull { runCatching { RunCodec.decodeMessage(JSONObject(it)) }.getOrNull() }
    }

    /** Ended runs beyond the newest [keep] are deleted (never a live one). Never follows a symlink out of [root]. */
    @Synchronized
    fun prune(keep: Int, isLive: (RunStatus) -> Boolean) {
        val ended = loadNow().filterNot(isLive)
        ended.dropLast(keep).forEach { s ->
            val d = dir(s.spec.runId)
            close(s.spec.runId)
            if (java.nio.file.Files.isSymbolicLink(d.toPath())) { d.delete(); return@forEach }
            d.listFiles().orEmpty().forEach { it.delete() }
            d.delete()
        }
    }

    private fun createdAt(runId: String): Long = File(dir(runId), CREATED).let { f ->
        if (!f.exists()) runCatching { f.parentFile?.mkdirs(); f.writeText(clock().toString()) }
        runCatching { f.readText().trim().toLong() }.getOrDefault(0L)
    }

    private fun writeAtomic(target: File, text: String) {
        val tmp = File(target.parentFile, "." + target.name + ".tmp")
        FileOutputStream(tmp).use { out -> out.write(text.toByteArray(Charsets.UTF_8)); out.flush(); runCatching { out.fd.sync() } }
        if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
        if (target.name == STATUS) createdAt(target.parentFile!!.name)
    }

    companion object {
        const val SYNC_EVERY_EVENTS = 20
        const val SYNC_EVERY_MILLIS = 2_000L
        const val EVENTS = "events.jsonl"
        const val STATUS = "status.json"
        const val ENGINE = "engine.json"
        const val TRANSCRIPT = "transcript.jsonl"
        private const val CREATED = "created"
        val SAFE_ID = Regex("[A-Za-z0-9._-]{1,128}")

        /** `files/runs` of the app. */
        fun forApp(filesDir: File) = FileRunJournal(File(filesDir, "runs"))
    }
}

/** JSON for the journal (org.json; schema 1 of the new app, no 0.4 import). Unknown values decode to the SAFE side. */
internal object RunCodec {
    fun encodeSequenced(e: SequencedEvent) = JSONObject().put("seq", e.seq).put("run", e.runId).put("e", encodeEvent(e.event))
    fun decodeSequenced(o: JSONObject) = SequencedEvent(o.getLong("seq"), o.getString("run"), decodeEvent(o.getJSONObject("e")))

    fun encodeEvent(e: RuntimeEvent): JSONObject {
        val o = JSONObject().put("s", e.sessionId)
        when (e) {
            is RuntimeEvent.SessionStarted -> o.put("t", "start")
            is RuntimeEvent.AssistantDelta -> o.put("t", "text").put("x", e.text)
            is RuntimeEvent.ReasoningProgress -> o.put("t", "rprog").put("n", e.estimatedTokens)
            is RuntimeEvent.ThinkingDelta -> o.put("t", "think").put("x", e.text)
            is RuntimeEvent.ReasoningSummary -> o.put("t", "rsum").put("x", e.summary).put("b", e.blockId)
                .put("nb", e.startsNewBlock).put("f", e.isFinal)
            is RuntimeEvent.ToolStarted -> o.put("t", "tstart").put("tool", e.toolName).put("d", e.detail)
            is RuntimeEvent.ToolProgress -> o.put("t", "tprog").put("tool", e.toolName).put("d", e.detail)
            is RuntimeEvent.RuntimeLog -> o.put("t", "log").put("title", e.title).put("d", e.detail)
            is RuntimeEvent.ToolRequested -> o.put("t", "treq").put("r", JSONObject()
                .put("id", e.request.approvalId).put("s", e.request.sessionId).put("tool", e.request.toolName)
                .put("why", e.request.explanation).put("paths", JSONArray(e.request.affectedPaths))
                .put("cmd", e.request.commandPreview ?: JSONObject.NULL).put("risk", e.request.risk.name))
            is RuntimeEvent.ToolApproved -> o.put("t", "tok").put("id", e.approvalId)
            is RuntimeEvent.ToolRejected -> o.put("t", "tno").put("id", e.approvalId)
            is RuntimeEvent.ToolCompleted -> o.put("t", "tdone").put("tool", e.toolName).put("d", e.summary).put("f", e.failed)
            is RuntimeEvent.FilesChanged -> o.put("t", "files").put("c", JSONArray().apply {
                e.changes.forEach { c -> put(JSONObject().put("p", c.path).put("a", c.additions).put("d", c.deletions).put("bin", c.binary)) }
            })
            is RuntimeEvent.PreviewStarted -> o.put("t", "preview").put("u", e.url)
            is RuntimeEvent.SessionCompleted -> o.put("t", "done")
            is RuntimeEvent.SessionFailed -> o.put("t", "fail").put("why", e.reason)
                .put("k", e.kind?.name ?: JSONObject.NULL).put("raw", e.raw ?: JSONObject.NULL)
        }
        return o
    }

    fun decodeEvent(o: JSONObject): RuntimeEvent {
        val s = o.getString("s")
        return when (val t = o.getString("t")) {
            "start" -> RuntimeEvent.SessionStarted(s)
            "text" -> RuntimeEvent.AssistantDelta(s, o.getString("x"))
            "rprog" -> RuntimeEvent.ReasoningProgress(s, o.getInt("n"))
            "think" -> RuntimeEvent.ThinkingDelta(s, o.getString("x"))
            "rsum" -> RuntimeEvent.ReasoningSummary(s, o.getString("x"), o.getLong("b"), o.optBoolean("nb"), o.optBoolean("f"))
            "tstart" -> RuntimeEvent.ToolStarted(s, o.getString("tool"), o.optString("d"))
            "tprog" -> RuntimeEvent.ToolProgress(s, o.getString("tool"), o.optString("d"))
            "log" -> RuntimeEvent.RuntimeLog(s, o.optString("title"), o.optString("d"))
            "treq" -> o.getJSONObject("r").let { r ->
                RuntimeEvent.ToolRequested(s, ToolRequest(
                    approvalId = r.getString("id"), sessionId = r.optString("s", s), toolName = r.getString("tool"),
                    explanation = r.optString("why"), affectedPaths = r.optJSONArray("paths").strings(),
                    commandPreview = r.optStringOrNull("cmd"),
                    risk = runCatching { RiskLevel.valueOf(r.getString("risk")) }.getOrDefault(RiskLevel.HIGH),
                ))
            }
            "tok" -> RuntimeEvent.ToolApproved(s, o.getString("id"))
            "tno" -> RuntimeEvent.ToolRejected(s, o.getString("id"))
            "tdone" -> RuntimeEvent.ToolCompleted(s, o.getString("tool"), o.optString("d"), o.optBoolean("f"))
            "files" -> RuntimeEvent.FilesChanged(s, o.getJSONArray("c").let { a ->
                (0 until a.length()).map { i -> a.getJSONObject(i).let { c ->
                    ChangeItem(c.getString("p"), c.optInt("a"), c.optInt("d"), binary = c.optBoolean("bin"))
                } }
            })
            "preview" -> RuntimeEvent.PreviewStarted(s, o.getString("u"))
            "done" -> RuntimeEvent.SessionCompleted(s)
            "fail" -> RuntimeEvent.SessionFailed(s, o.optString("why"),
                o.optStringOrNull("k")?.let { k -> runCatching { StopReason.valueOf(k) }.getOrNull() }, o.optStringOrNull("raw"))
            else -> error("unknown event $t")
        }
    }

    fun encodeStatus(st: RunStatus): JSONObject = JSONObject()
        .put("v", 1)
        .put("spec", encodeSpec(st.spec))
        .put("state", st.state.name)
        .put("step", st.step)
        .put("lastSeq", st.lastSeq)
        .put("detail", st.detail)
        .put("end", st.end?.name ?: JSONObject.NULL)
        .put("stop", st.stopReason?.name ?: JSONObject.NULL)
        .put("code", st.endCode ?: JSONObject.NULL)
        .put("usage", JSONObject().put("in", st.usage.inputTokens).put("out", st.usage.outputTokens)
            .put("cr", st.usage.cachedInputTokens).put("cw", st.usage.cacheWriteTokens).put("r", st.usage.reasoningTokens))

    fun decodeStatus(o: JSONObject): RunStatus = RunStatus(
        spec = decodeSpec(o.getJSONObject("spec")),
        // An unknown state word (a newer build wrote it) is treated as FAILED: never resumed blindly.
        state = runCatching { RunState.valueOf(o.getString("state")) }.getOrDefault(RunState.FAILED),
        step = o.optInt("step"),
        lastSeq = o.optLong("lastSeq"),
        detail = o.optString("detail"),
        end = o.optStringOrNull("end")?.let { runCatching { RunEnd.valueOf(it) }.getOrNull() },
        stopReason = o.optStringOrNull("stop")?.let { runCatching { StopReason.valueOf(it) }.getOrNull() },
        usage = o.optJSONObject("usage")?.let { u ->
            UsageTotals(u.optLong("in"), u.optLong("out"), u.optLong("cr"), u.optLong("cw"), u.optLong("r"))
        } ?: UsageTotals(),
        // IH27: absent in journals written before 1.2.3 -> null (ScheduleWiring.isRestartEnd then reads the legacy detail).
        endCode = o.optStringOrNull("code"),
    )

    fun encodeSpec(s: RunSpec): JSONObject = JSONObject()
        .put("runId", s.runId).put("engine", s.engine.stableId).put("projectId", s.projectId).put("chatId", s.chatId)
        .put("prompt", s.prompt).put("mode", s.startMode.key)
        .put("conditions", JSONArray(s.conditions.map { it.name }))
        .put("provider", s.provider?.let { p ->
            JSONObject().put("id", p.id.stableId).put("model", p.model).put("key", p.keyAlias).put("url", p.baseUrl)
        } ?: JSONObject.NULL)
        .put("profileId", s.profileId ?: JSONObject.NULL)
        .put("images", JSONArray(s.imagePaths))
        .put("limits", s.limits?.let { l ->
            JSONObject().put("steps", l.maxSteps).put("calls", l.maxToolCallsPerStep).put("ms", l.maxRunMillis).put("chars", l.maxToolOutputChars)
        } ?: JSONObject.NULL)
        .put("parent", s.parentRunId ?: JSONObject.NULL)
        .put("model", s.model ?: JSONObject.NULL)

    fun decodeSpec(o: JSONObject): RunSpec = RunSpec(
        runId = o.getString("runId"),
        engine = EngineId.entries.first { it.stableId == o.getString("engine") },
        projectId = o.getString("projectId"),
        chatId = o.getString("chatId"),
        prompt = o.optString("prompt"),
        // 0.5 safety: a missing/unknown mode is « Demander », NEVER Auto.
        startMode = ProjectApprovalMode.fromKey(o.optStringOrNull("mode")) ?: ProjectApprovalMode.DEMANDER,
        conditions = o.optJSONArray("conditions").strings().mapNotNull { n -> runCatching { RunCondition.valueOf(n) }.getOrNull() }.toSet(),
        provider = o.optJSONObject("provider")?.let { p ->
            ProviderConfig(ProviderId.entries.first { it.stableId == p.getString("id") }, p.getString("model"), p.getString("key"), p.optString("url"))
        },
        profileId = o.optStringOrNull("profileId"),
        imagePaths = o.optJSONArray("images").strings(),
        limits = o.optJSONObject("limits")?.let { l ->
            LoopLimits(l.getInt("steps"), l.getInt("calls"), l.getLong("ms"), l.getInt("chars"))
        },
        parentRunId = o.optStringOrNull("parent"),
        model = o.optStringOrNull("model"),
    )

    fun encodeEngine(r: EngineRecord): JSONObject = JSONObject()
        .put("session", r.engineSessionId ?: JSONObject.NULL).put("ack", r.promptAcknowledged)
        .put("parked", JSONArray(r.parkedApprovalIds)).put("chat", r.chatTurn)

    fun decodeEngine(o: JSONObject) =
        EngineRecord(o.optStringOrNull("session"), o.optBoolean("ack"), o.optJSONArray("parked").strings(), o.optBoolean("chat"))

    fun encodeMessage(m: ModelMessage): JSONObject = when (m) {
        is ModelMessage.User -> JSONObject().put("r", "u").put("x", m.text).put("img", JSONArray(m.imagePaths))
        is ModelMessage.Assistant -> JSONObject().put("r", "a").put("x", m.text)
            .put("calls", JSONArray().apply {
                m.toolCalls.forEach { c -> put(JSONObject().put("id", c.id).put("n", c.name).put("a", c.argumentsJson).put("sig", c.signature ?: JSONObject.NULL)) }
            })
            .put("op", JSONArray().apply {
                m.opaque.forEach { b -> put(JSONObject().put("d", b.dialect.name).put("k", b.kind).put("p", b.payload)) }
            })
        is ModelMessage.ToolReply -> JSONObject().put("r", "t").put("id", m.callId).put("n", m.toolName)
            .put("x", m.content).put("err", m.isError).put("img", JSONArray(m.imagePaths))
    }

    fun decodeMessage(o: JSONObject): ModelMessage = when (o.getString("r")) {
        "u" -> ModelMessage.User(o.getString("x"), o.optJSONArray("img").strings())
        "a" -> ModelMessage.Assistant(
            o.optString("x"),
            o.optJSONArray("calls").objects().map { c -> ToolCall(c.getString("id"), c.getString("n"), c.getString("a"), c.optStringOrNull("sig")) },
            o.optJSONArray("op").objects().mapNotNull { b ->
                runCatching { OpaqueBlock(ToolDialect.valueOf(b.getString("d")), b.getString("k"), b.getString("p")) }.getOrNull()
            },
        )
        else -> ModelMessage.ToolReply(o.getString("id"), o.getString("n"), o.getString("x"), o.optBoolean("err"), o.optJSONArray("img").strings())
    }

    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { getString(it) }
    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }
    private fun JSONObject.optStringOrNull(k: String): String? = if (!has(k) || isNull(k)) null else getString(k)
}
