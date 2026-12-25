package com.jarves.mh.runtime.acp

import com.jarves.mh.hooks.AllowLedger
import com.jarves.mh.hooks.ApprovalBroker
import com.jarves.mh.hooks.ApprovalDecisions
import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.hooks.OwnedRequests
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.hooks.SafeAutoAllow
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The approval gate of the ACP engines (Cursor, Copilot): the only place an ACP allow option is ever chosen
 * (NeverAutoApproveInvariantTest lists this file as a known allow source).
 *
 * - A read-type tool call (ACP kind `read`) passes, like the read-only tools of the hooks. `search` asks: ACP does not
 *   say whether it searches the workspace or the web (the hooks' rule R4-M1 asks for web/search tools too).
 * - Every other call, in « Demander » and in Plan, becomes a request file in the broker's `requests/` folder,
 *   exactly what the hook scripts write, so the same card, notification, « Toujours autoriser » list and timeout
 *   apply. The allow option is chosen ONLY when the broker's reply file says `allow` — and that file is written
 *   only by AllowReplyWriter (card tap, unlocked notification, the person's own list).
 * - No reply in time, a deny, an unreadable reply, an error, a cancelled turn: refused.
 * - Auto (only ever the person's explicit choice for the project, see EffectiveMode.claudeRunMode): allowed.
 * - Only `allow_once` is ever chosen, never `allow_always`: a remembered allow inside the agent would bypass
 *   this gate for later calls; the person's « Toujours autoriser » lives in the broker's list instead.
 */
class AcpPermissionGate(
    /** Host path of the guest's `~/.outlaw/approvals` (the broker's folder). */
    private val approvalsDir: File,
    private val slug: String,
    private val engine: String,
    private val mode: () -> ProjectApprovalMode,
    private val waitMs: Long = ApprovalProtocol.WAIT_SECONDS * 1000L,
    private val pollMs: Long = 250L,
    /** v22-gem: [AcpEngineProfile.readOnlyToolIds] — the agent's own workspace-read tools reported as kind `search`. */
    private val readOnlyTools: Set<String> = emptySet(),
    /** v22-gem: [AcpEngineProfile.knownSafeShellUnasked]. */
    val knownSafeShellUnasked: Boolean = false,
    /** v22-gem (critic R1 S3): [AcpEngineProfile.planReadOnly]. */
    private val planReadOnly: Boolean = false,
    /**
     * v22-gem (critic R1 S4): guest path → host file, so a command's operands are judged on their real path (symlinks
     * followed). Null: no unasked command is ever accepted.
     */
    private val resolveGuestPath: ((String) -> File?)? = null,
) : AcpPermissionHandler {
    private val allowedCalls = ConcurrentHashMap.newKeySet<String>()
    /** Broker request ids this gate wrote (for [dropLateReplies]). */
    private val issued = ConcurrentHashMap.newKeySet<String>()

    /**
     * A call that only reads the workspace: ACP kind `read`, or (v22-gem) kind `search` from one of the engine's own
     * workspace-read tools, named by the tool call id the CLI builds itself (`list_directory__…`, `glob__…`). A web
     * search (`google_web_search__…`) or any other tool keeps asking.
     */
    fun isReadCall(toolCallId: String, kind: String?): Boolean =
        isReadType(kind) || (kind == "search" && toolOf(toolCallId)?.let { it in readOnlyTools } == true)

    /**
     * v22-gem (critic R1 S4): a shell command the agent ran unasked that Outlaw accepts afterwards — exactly what
     * Outlaw's own safe list calls a « read-only command » ([SafeAutoAllow.verdict]: ls, cat, head, tail, grep, find
     * without their writing options, git status/diff/log; quote-aware words; no ; & | < > ` $; every operand resolved
     * on its real path inside the project; no secret). Never a build. Without a resolver, nothing is accepted.
     */
    fun isKnownSafeRead(command: String?): Boolean {
        val c = command?.trim()?.takeIf { it.isNotEmpty() && it.length <= 400 } ?: return false
        val resolve = resolveGuestPath ?: return false
        val body = JSONObject().put("toolCall", JSONObject().put("name", "bash").put("args", JSONObject().put("command", c)))
        return runCatching { SafeAutoAllow.verdict("bash", body.toString(), slug, resolve) { false } }.getOrNull() == READ_ONLY_VERDICT
    }

    /** Tool call ids this gate let through in this session (for [AcpUnaskedToolGuard]). */
    fun wasAllowed(toolCallId: String): Boolean = toolCallId in allowedCalls

    override suspend fun decide(request: AcpPermissionRequest): AcpPermissionOutcome {
        val refusal = request.refusal()
        val allowOnce = request.options.firstOrNull { it.kind == ALLOW_ONCE } ?: return refusal
        val allowed = when {
            isReadCall(request.toolCallId, request.kind) -> true
            else -> when (mode()) {
                ProjectApprovalMode.AUTO -> true
                // Critic R1 S3: Plan is read-only for such an engine; a write or a command is refused, never offered.
                ProjectApprovalMode.PLAN -> if (planReadOnly) false else askBroker(request)
                ProjectApprovalMode.DEMANDER -> askBroker(request)
            }
        }
        if (!allowed) return refusal
        allowedCalls += request.toolCallId
        return AcpPermissionOutcome.Selected(allowOnce.id)
    }

    /** Writes the request for the broker and waits for the person. true only on a broker reply `allow`. */
    private suspend fun askBroker(request: AcpPermissionRequest): Boolean {
        val id = "$slug${ApprovalProtocol.SEP}acp-$engine-${UUID.randomUUID().toString().take(12)}"
        val requests = File(approvalsDir, "requests").apply { mkdirs() }
        val replyFile = File(approvalsDir, "replies/$id.json")
        val requestFile = File(requests, "$id.json")
        var decided = false
        issued += id
        // SEC-P5e (RV-125 MUST-2): the gate's own copy, registered before the guest-writable file exists; the broker
        // judges and draws this copy, and the allow counts only for exactly this body.
        val own = requestBody(request, engine).toString()
        val ownSha = OwnedRequests.sha256(own)
        OwnedRequests.register(approvalsDir, id, own)
        try {
            val tmp = File(requests, ".$id.tmp")
            tmp.writeText(own)
            if (!tmp.renameTo(requestFile)) {
                tmp.delete()
                return false
            }
            val deadline = System.currentTimeMillis() + waitMs
            while (System.currentTimeMillis() < deadline) {
                // SEC-P5 (P5): the in-process answer (first answer wins), never the guest-writable reply file; an allow
                // also needs AllowReplyWriter's in-process record (AllowLedger), like the native port.
                val answer = ApprovalDecisions.peek(approvalsDir, id)
                if (answer != null) {
                    val decision = runCatching { JSONObject(answer).optString("decision") }.getOrNull()
                    decided = true
                    return decision == "allow" && AllowLedger.consumeFor(approvalsDir, id, ownSha) != null
                }
                delay(pollMs)
            }
            return false
        } finally {
            withContext(NonCancellable) {
                // Timeout, stop, crash, error: the request is withdrawn and answered "deny". The deny reply stays in
                // place while the turn runs (first answer wins, so a late tap cannot write an allow over it); the
                // turn's end drops it with every other reply of this gate ([dropLateReplies], RV-ACP S8).
                if (!decided) runCatching { ApprovalBroker.writeReplyFile(approvalsDir, id, ApprovalProtocol.denyJson("No answer from the user")) }
                requestFile.delete()
                OwnedRequests.forget(approvalsDir, id)
                AllowLedger.forget(approvalsDir, id)
                if (decided) { replyFile.delete(); ApprovalDecisions.forget(approvalsDir, id) }
            }
        }
    }

    /**
     * End of turn: deletes every reply file left for a request of this gate — the deny of a timed-out request and
     * any late tap that landed after its request was withdrawn. A late reply is never read: the gate is gone.
     */
    fun dropLateReplies() {
        for (id in issued) {
            runCatching { File(approvalsDir, "replies/$id.json").delete() }
            ApprovalDecisions.forget(approvalsDir, id)
        }
        issued.clear()
    }

    companion object {
        private const val ALLOW_ONCE = "allow_once"

        /** ACP tool kinds that only read the workspace. Everything else (search, fetch, think, other…) asks. */
        val READ_KINDS: Set<String> = setOf("read")

        fun isReadType(kind: String?): Boolean = kind != null && kind in READ_KINDS

        /**
         * The tool name in a Gemini CLI tool call id (`<tool>__<call id>`: the CLI puts the real tool name in front of
         * the API's call id, e.g. `glob__abc`), or null for any other shape. MCP tools start with `mcp_`.
         */
        fun toolOf(toolCallId: String): String? =
            toolCallId.substringBefore("__", "").takeIf { it.isNotEmpty() && TOOL_NAME.matches(it) }

        private val TOOL_NAME = Regex("[a-z][a-z0-9_]{0,63}")

        /** [SafeAutoAllow.verdict]'s answer for a read-only command inside the project. */
        const val READ_ONLY_VERDICT = "read-only command"

        /** The tool name the broker's card shows; chosen so ApprovalProtocol.kindOf files it under the right kind. */
        fun toolName(kind: String?): String = when (kind) {
            "execute" -> "bash"
            "edit" -> "edit_file"
            "delete" -> "delete_file"
            "move" -> "move_file"
            "fetch" -> "fetch_url"
            // OUTLAW 0.2.2 A: an ACP search is a search tool for the one classifier (a codebase search reads; it asks only
            // when what it can print holds a secret).
            "search" -> "search"
            null, "" -> "acp_tool"
            else -> "acp_$kind"
        }

        /** The request file, in the hooks' shape (`toolCall.name` + `toolCall.args`). */
        fun requestBody(request: AcpPermissionRequest, engine: String): JSONObject {
            val raw = request.rawInput
            val args = JSONObject()
            val command = raw?.let { r -> listOf("command", "cmd", "commandLine").firstNotNullOfOrNull { k -> r.optCommand(k) } }
            val path = request.locations.firstOrNull() ?: request.diffs.firstOrNull()?.path
                ?: raw?.let { r -> listOf("path", "file_path", "filePath", "url").firstNotNullOfOrNull { k -> r.optString(k).takeIf { it.isNotBlank() } } }
            when {
                command != null -> args.put("command", command)
                // OUTLAW 0.2.2 A: a fetch's address goes where the classifier reads URLs (a plain GET page read is quiet).
                request.kind == "fetch" && path != null && Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(path) -> args.put("url", path)
                path != null -> args.put("file_path", path)
            }
            if (request.kind == "fetch") raw?.let { r ->
                // Anything a fetch would SEND keeps it NETWORK (asks): a method other than GET, a body, headers.
                listOf("method", "body", "data", "headers", "json").forEach { k -> if (r.has(k)) args.put(k, r.opt(k)) }
            }
            request.diffs.firstOrNull()?.let { d ->
                d.oldText?.let { args.put("old_string", it) }
                args.put("new_string", d.newText)
            }
            if (args.length() == 0) args.put("title", request.title)
            return JSONObject()
                .put("toolCall", JSONObject().put("name", toolName(request.kind)).put("args", args))
                .put("engine", engine)
                .put("title", request.title)
        }

        private fun JSONObject.optCommand(key: String): String? {
            val value = opt(key) ?: return null
            return when (value) {
                is String -> value.takeIf { it.isNotBlank() }
                is org.json.JSONArray -> (0 until value.length()).joinToString(" ") { value.optString(it) }.takeIf { it.isNotBlank() }
                else -> null
            }
        }
    }
}

/**
 * Safety net for « Demander » and Plan: an ACP engine that RUNS a tool (status in_progress/completed) that is not
 * proven read-only (ACP kind `read`) without this gate having let that call through is stopped. A CLI that edits
 * without asking would otherwise act behind the chip's back.
 *
 * ACP `tool_call_update` carries only the fields that changed, so `kind` (and `title`) normally arrive once, on the
 * first `tool_call`, and the later in_progress/completed updates have none: the guard remembers them per
 * toolCallId and judges `update.kind ?: kinds[id]` (RV-ACP MUST 1). A kind that is null, `other`, `think`,
 * `search`, `switch_mode` or unknown is not proven read-only and is guarded too (RV-ACP S1) — the same rule as the
 * gate, which asks for every kind but `read`.
 */
class AcpUnaskedToolGuard(private val gate: AcpPermissionGate, private val mode: () -> ProjectApprovalMode) {
    private val kinds = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val titles = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** The call that must stop the turn, or null. Call it for every tool_call / tool_call_update, in order. */
    fun violation(update: AcpUpdate.ToolCall): String? {
        update.kind?.let { kinds[update.id] = it }
        update.title?.takeIf { it.isNotBlank() }?.let { titles[update.id] = it }
        if (mode() == ProjectApprovalMode.AUTO) return null
        if (update.status !in RAN) return null
        val kind = update.kind ?: kinds[update.id]
        if (gate.isReadCall(update.id, kind)) return null
        if (gate.wasAllowed(update.id)) return null
        // v22-gem: Gemini CLI runs a shell command it judges read-only without asking (no policy turns it off); the run
        // stands only if Outlaw's own read-only rule accepts the exact command (its title is the command line).
        if (gate.knownSafeShellUnasked && kind == "execute" &&
            gate.isKnownSafeRead(update.title?.takeIf { it.isNotBlank() } ?: titles[update.id])
        ) return null
        return update.title?.takeIf { it.isNotBlank() } ?: titles[update.id] ?: kind ?: "tool"
    }

    companion object {
        private val RAN = setOf("in_progress", "completed")
    }
}
