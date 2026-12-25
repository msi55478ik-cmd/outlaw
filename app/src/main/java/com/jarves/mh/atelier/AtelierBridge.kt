package com.jarves.mh.atelier

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.GateResult
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.tools.ApprovalKind
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * The guest side of `outlaw_config` for the engines that run in the Linux (Antigravity first): their MCP server
 * `outlaw-config` ([AtelierGuest.SCRIPT]) writes `requests/<project>__<id>.json` under the guest's `~/.outlaw/atelier`
 * and waits for `replies/<id>.json` — the same file shape as `outlaw-ask`.
 *
 * The guest is NOT trusted: any process in it can write a request. So the app decides everything here: reads are
 * answered from the store; a write is shown on the normal « Demander » card through [ToolGate] as a DESTRUCTIVE call
 * (asks in Demander and Auto, refused in Plan, never « Toujours autoriser ») and applied by the app only after the
 * person's yes. The guest never writes an Atelier file itself (the store lives in app-private storage).
 */
class AtelierBridge(
    /** Host path of the guest's `~/.outlaw/atelier`. */
    val dir: File,
    private val ops: AtelierOps,
    private val gate: ToolGate,
    /** The project's approval mode, by the slug in the request name (unknown slug = « Demander »). */
    private val modeFor: (String) -> ProjectApprovalMode,
    private val author: String = "agent:antigravity",
    private val pollMs: Long = 500,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Outlaw Studio's workspace ops (`outlaw-studio apply | test | undo harness`), once the workspace is attached. */
    interface Studio {
        suspend fun scan(slug: String): String
        suspend fun test(): String
        suspend fun harnessUndo(): String
        suspend fun status(): String
    }

    @Volatile var studio: Studio? = null

    private val requests get() = File(dir, "requests")
    private val replies get() = File(dir, "replies")
    private val inFlight = HashSet<String>()
    private var job: Job? = null
    private val active = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Polls only while an engine runs (like the approval broker): no wake-ups when nothing can ask. */
    fun setActive(on: Boolean) { active.value = on }

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            while (isActive) {
                active.first { it }
                runCatching { scanOnce(this) }
                delay(pollMs)
            }
        }
    }

    fun stop() { job?.cancel(); job = null }

    /** One pass over requests/: each new request is handled in its own coroutine (a write waits for the person). */
    fun scanOnce(scope: CoroutineScope) {
        val files = requests.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty().sortedBy { it.lastModified() }
        for (f in files) {
            val id = f.name.removeSuffix(".json")
            if (!ID.matches(id)) { f.delete(); continue }
            if (clock() - f.lastModified() > MAX_AGE_MS) { f.delete(); continue }
            synchronized(inFlight) { if (!inFlight.add(id)) continue }
            val body = runCatching { f.readText() }.getOrNull()
            scope.launch(Dispatchers.IO) {
                try {
                    reply(id, handle(id, body))
                } finally {
                    f.delete()
                    synchronized(inFlight) { inFlight.remove(id) }
                }
            }
        }
    }

    /** The answer text for one request (also the unit-test entry). */
    suspend fun handle(id: String, body: String?): String {
        if (body == null || body.length > MAX_REQUEST_BYTES) return "requête illisible ou trop grosse"
        val slugOf = id.substringBefore("__", "")
        when (runCatching { JSONObject(body).optString("op") }.getOrDefault("")) {
            // Each of these ends in the person's card when it changes anything (scan: per file; test: the bench card).
            "scan" -> return studio?.scan(slugOf) ?: "Outlaw Studio n’est pas encore prêt"
            "test" -> return studio?.test() ?: "Outlaw Studio n’est pas encore prêt"
            "studio-status" -> return studio?.status() ?: "Outlaw Studio n’est pas encore prêt"
            "harness-undo" -> {
                val st = studio ?: return "Outlaw Studio n’est pas encore prêt"
                val call = ToolCall("atelier-$id", AtelierOps.TOOL_NAME, body)
                val preview = ApprovalPreview(ApprovalKind.FILE_EDIT, "Outlaw Studio : annuler le dernier changement du harnais", "Outlaw Studio · harness", null, canAlwaysAllow = false)
                val res = runCatching { gate.clear(modeFor(slugOf), ToolAccess.DESTRUCTIVE, buildAsk = { ApprovalAsk("atelier", slugOf.ifEmpty { "outlaw" }, call, preview) }) }
                    .getOrElse { e -> if (e is CancellationException) throw e else GateResult.Blocked(com.jarves.mh.outlaw.tool.RefusalReason.ERROR, e.message.orEmpty()) }
                return if (res is GateResult.Cleared) st.harnessUndo() else "refused — rien n’a changé"
            }
            "undo" -> if (runCatching { JSONObject(body).optInt("change", 0) }.getOrDefault(0) <= 0) {
                val last = ops.lastUndoable() ?: return "aucun changement à annuler"
                return handle(id, JSONObject(body).put("change", last).toString())
            }
        }
        val r = AtelierOps.parse(body) ?: return "arguments invalides : op = list | get | diff | history | set | delete | undo | revert"
        if (!AtelierOps.isWrite(r)) return ops.read(r)
        val p = when (val pv = ops.preview(r)) {
            is AtelierOps.Preview.Refused -> return "refusé, rien n’a changé : ${pv.reason}"
            is AtelierOps.Preview.Ready -> pv
        }
        val slug = id.substringBefore("__", "")
        val decision = ops.judge(r)
        val verdict = when {
            decision == null -> ""
            decision.admissible -> " · banc : ${decision.reason}"
            else -> " · sera refusé : ${decision.reason}"
        }
        val call = ToolCall("atelier-$id", AtelierOps.TOOL_NAME, body)
        val preview = ApprovalPreview(ApprovalKind.FILE_EDIT, "Atelier (Antigravity) : ${p.summary}$verdict".take(160), "Atelier · ${p.path}", p.diff.ifEmpty { null }, canAlwaysAllow = false)
        val result = try {
            gate.clear(modeFor(slug), ToolAccess.DESTRUCTIVE, buildAsk = { ApprovalAsk("atelier", slug.ifEmpty { "outlaw" }, call, preview) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            GateResult.Blocked(com.jarves.mh.outlaw.tool.RefusalReason.ERROR, e.message.orEmpty())
        }
        return when (result) {
            is GateResult.Cleared -> ops.write(r, author, decision)
            is GateResult.Blocked -> "refused: ${result.reason.name.lowercase()} — rien n’a changé" + (if (result.detail.isNotBlank()) " (${result.detail})" else "")
        }
    }

    private fun reply(id: String, text: String) {
        replies.mkdirs()
        val tmp = File(replies, ".$id.tmp")
        tmp.writeText(JSONObject().put("text", text).toString() + "\n")
        val target = File(replies, "$id.json")
        if (!tmp.renameTo(target)) { target.writeText(tmp.readText()); tmp.delete() }
    }

    companion object {
        /** `<slug>__<token>`, as the guest script names it (no path separators, bounded). */
        val ID = Regex("^[A-Za-z0-9._-]{1,80}__c[0-9A-Za-z-]{1,40}$")
        const val MAX_REQUEST_BYTES = 64 * 1024
        /** A request older than the approval wait plus a margin is dropped unanswered (the script gave up). */
        const val MAX_AGE_MS = 11 * 60_000L
        const val GUEST_DIR = ".outlaw/atelier"
    }
}
