package com.jarves.mh.outlaw.tool

import com.jarves.mh.hooks.AllowLedger
import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ApprovalBroker
import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.outlaw.tool.fs.DiffEngine
import com.jarves.mh.tools.ApprovalKind
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The native engine's [ApprovalPort] over the EXISTING approval broker files (NATIVE_HARNESS §5), so the native engine
 * uses the same « Te demande » card, notification, unlock activity and « Toujours autoriser » list as agy and Claude.
 *
 * It writes `requests/<slug>__<id>.json` = `{"toolCall":{"name", "args":{command | file_path | url, old_string,
 * new_string}}}` (the keys ApprovalProtocol.parseRequest reads) and waits for `replies/<slug>__<id>.json`.
 * - Allowed ONLY when the reply says `"decision":"allow"` with the reason of one AllowSource AND [AllowLedger] (the
 *   app-process record AllowReplyWriter keeps) confirms that exact request id and source — the reply dir is writable from
 *   inside PRoot, so a file alone (even with a known reason) is never trusted (RV-H3 MUST 1).
 *   A « Toujours » answer for a call whose card may not offer it (DESTRUCTIVE, compound) is refused.
 * - A deny, an unreadable reply, an allow with an unknown reason, a request that vanished = Refused.
 * - Cancel (stop, the gate's timeout): the port first writes a DENY reply (first answer wins, so a tap racing the stop
 *   cannot flip it), then deletes its request, so AllowReplyWriter refuses any late answer (request no longer live).
 * This file builds no allow reply; NeverAutoApproveInvariantTest lists it as the one native place that maps a broker
 * reply to ApprovalVerdict.Allowed, and its dynamic case checks every non-person path here ends refused.
 */
class BrokerApprovalPort(
    /** Host path of the guest's `~/.outlaw/approvals` (the broker's [ApprovalBroker.dir]). */
    private val dir: File,
    /** The live broker (its poll runs only while active); null in tests that drive the files directly. */
    private val broker: ApprovalBroker? = null,
    private val pollMs: Long = 200,
) : ApprovalPort {
    private val waiting = AtomicInteger(0)

    override suspend fun ask(ask: ApprovalAsk): ApprovalVerdict {
        val id = requestId(ask)
        val requests = File(dir, "requests")
        val request = File(requests, "$id.json")
        val reply = File(File(dir, "replies"), "$id.json")
        // SEC-P5e (RV-125 MUST-2): the app's own copy, registered before the guest-writable file exists; the broker
        // judges and draws this copy, and an allow counts only for exactly this body.
        val own = requestJson(ask)
        val ownSha = com.jarves.mh.hooks.OwnedRequests.sha256(own)
        com.jarves.mh.hooks.OwnedRequests.register(dir, id, own)
        try {
            withContext(Dispatchers.IO) {
                requests.mkdirs()
                val tmp = File(requests, ".$id.tmp")
                tmp.writeText(own)
                if (!tmp.renameTo(request)) {
                    tmp.delete()
                    throw java.io.IOException("could not write the approval request")
                }
            }
        } catch (t: Throwable) {
            com.jarves.mh.hooks.OwnedRequests.forget(dir, id)
            throw t
        }
        waiting.incrementAndGet()
        BrokerActivity.acquire(broker) { on -> broker?.setActive(on) }
        var answered = false
        try {
            while (true) {
                // SEC-P5: the in-process answer, never the guest-writable reply file.
                val body = com.jarves.mh.hooks.ApprovalDecisions.peek(dir, id)
                if (body != null) {
                    answered = true
                    return withContext(Dispatchers.IO) { readVerdict(body, id, ask, ownSha) }
                }
                if (!request.isFile) {
                    answered = true
                    return ApprovalVerdict.Refused(RefusalReason.ERROR, "the approval request disappeared")
                }
                delay(pollMs)
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                if (!answered) runCatching { ApprovalBroker.writeReplyFile(dir, id, ApprovalProtocol.denyJson("stopped or timed out before an answer")) }
                request.delete()
                reply.delete()
                com.jarves.mh.hooks.ApprovalDecisions.forget(dir, id)
                AllowLedger.forget(dir, id)
                com.jarves.mh.hooks.HunkLedger.forget(dir, id)
                com.jarves.mh.hooks.OwnedRequests.forget(dir, id)
            }
            waiting.decrementAndGet()
            BrokerActivity.release(broker) { on -> broker?.setActive(on) }
        }
    }

    private fun readVerdict(body: String, id: String, ask: ApprovalAsk, ownSha: String): ApprovalVerdict {
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return ApprovalVerdict.Refused(RefusalReason.ERROR, "unreadable reply")
        val reason = o.optString("reason", "")
        if (o.optString("decision") != "allow") return ApprovalVerdict.Refused(RefusalReason.DENIED, reason)
        val source = AllowSource.entries.firstOrNull { it.reason == reason }
            ?: return ApprovalVerdict.Refused(RefusalReason.ERROR, "allow reply from an unknown writer")
        // RV-H3 MUST 1: the file is guest-writable; only AllowReplyWriter's in-process record makes it a person's answer.
        // SEC-P5e (RV-125 MUST-2): and only for the very body this port wrote (a swapped request file is refused).
        if (AllowLedger.consumeFor(dir, id, ownSha) != source) {
            return ApprovalVerdict.Refused(RefusalReason.ERROR, "allow reply not written by Outlaw (refused)")
        }
        // H8 (scope 24): the subset the person kept, from the in-process record only (never the guest-writable file).
        // PB1-1: with the diff the card showed, so the ids are never mapped onto a diff re-computed at run time.
        com.jarves.mh.hooks.HunkLedger.consume(dir, id)?.let { com.jarves.mh.outlaw.ux.HunkSelections.put(ask.runId, ask.call.id, it, ask.preview.diffPreview) }
        if ((source == AllowSource.ALWAYS_LIST || source == AllowSource.SAFE_LIST) && !ask.preview.canAlwaysAllow) {
            return ApprovalVerdict.Refused(RefusalReason.DENIED, "« Toujours autoriser » does not cover this action; it needs a tap")
        }
        return ApprovalVerdict.Allowed(source)
    }

    companion object {
        private val seq = AtomicInteger(0)

        /** `<slug>__n<seq>-<callId>`, safe for ApprovalLiveness.isSafeId (no path characters). */
        fun requestId(ask: ApprovalAsk): String {
            val slug = ask.projectSlug.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { "project" }.take(60)
            val call = ask.call.id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(60)
            return "$slug${ApprovalProtocol.SEP}n${System.currentTimeMillis()}-${seq.incrementAndGet()}-$call"
        }

        /** The request in the agy hook's shape, so the broker, the card and the « Toujours » matcher read it unchanged. */
        fun requestJson(ask: ApprovalAsk): String {
            val p = ask.preview
            val args = JSONObject()
            when (p.kind) {
                ApprovalKind.COMMAND -> args.put("command", p.commandOrPath)
                ApprovalKind.NETWORK -> if (p.commandOrPath.startsWith("http")) args.put("url", p.commandOrPath) else args.put("command", p.commandOrPath)
                else -> args.put("file_path", p.commandOrPath)
            }
            p.diffPreview?.takeIf { it.isNotBlank() }?.let { diff ->
                val (old, new) = splitDiff(diff)
                args.put("old_string", old)
                args.put("new_string", new)
            }
            val call = JSONObject().put("name", ask.call.name).put("args", args)
            val outlaw = JSONObject()
                .put("runId", ask.runId)
                .put("summary", p.summary)
                .put("canAlwaysAllow", p.canAlwaysAllow)
                .put("callId", ask.call.id)
            p.diffPreview?.let { outlaw.put("diff", it.take(200_000)) }
            return JSONObject().put("toolCall", call).put("outlaw", outlaw).toString()
        }

        /** The removed and added lines of a unified diff (what the card's ±preview shows). */
        fun splitDiff(diff: String): Pair<String, String> {
            val old = StringBuilder()
            val new = StringBuilder()
            diff.lineSequence().forEach { l ->
                when {
                    l.startsWith("---") || l.startsWith("+++") || l.startsWith("@@") -> Unit
                    l.startsWith("-") -> old.append(l.substring(1)).append('\n')
                    l.startsWith("+") -> new.append(l.substring(1)).append('\n')
                }
            }
            val (add, del) = DiffEngine.stats(diff)
            return (if (del == 0) "" else old.toString().trimEnd('\n')) to (if (add == 0) "" else new.toString().trimEnd('\n'))
        }
    }
}
