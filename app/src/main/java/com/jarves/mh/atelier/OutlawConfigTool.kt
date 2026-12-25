package com.jarves.mh.atelier

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.tools.ApprovalKind
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * `outlaw_config` for the native Outlaw engine (the same operations Antigravity reaches through [AtelierBridge]).
 * Reads are READ calls (no card). A write is DESTRUCTIVE (ToolPolicy: asks in « Demander » AND « Auto », refused in
 * « Plan ») and its card never offers « Toujours autoriser » — the Atelier is never auto-approved. A write that is
 * already invalid is answered without a card (nothing would change) and is never applied, even if the state moved
 * between the check and the run.
 */
class OutlawConfigTool(private val ops: AtelierOps, private val author: String = "agent:outlaw") : Tool, CallAccess {
    override val spec = ToolSpec(AtelierOps.TOOL_NAME, AtelierOps.DESCRIPTION, AtelierOps.SCHEMA, ToolAccess.DESTRUCTIVE)

    /** Write calls answered as refused without a card: [run] must never apply them. */
    private val refusedWithoutCard: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** RRSI's measured verdict per call id, computed once in [preview] (before the card) and read by [run]. */
    private val decisions = ConcurrentHashMap<String, com.jarves.mh.atelier.rrsi.RrsiSelection.Decision>()

    override fun accessFor(call: ToolCall): ToolAccess {
        val r = AtelierOps.parse(call.argumentsJson) ?: return ToolAccess.READ // answered as an error by run()
        if (!AtelierOps.isWrite(r)) return ToolAccess.READ
        return if (ops.preview(r) is AtelierOps.Preview.Refused) {
            refusedWithoutCard += call.id
            ToolAccess.READ
        } else ToolAccess.DESTRUCTIVE
    }

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview = withContext(Dispatchers.IO) {
        val r = AtelierOps.parse(call.argumentsJson)
        when (val p = r?.let(ops::preview)) {
            is AtelierOps.Preview.Ready -> {
                val d = ops.judge(r)?.also { decisions[call.id] = it }
                val verdict = when {
                    d == null -> ""
                    d.admissible -> " · banc : ${d.reason}"
                    else -> " · sera refusé : ${d.reason}"
                }
                ApprovalPreview(ApprovalKind.FILE_EDIT, "Atelier : ${p.summary}$verdict".take(160), "Atelier · ${p.path}", p.diff.ifEmpty { null }, canAlwaysAllow = false)
            }
            is AtelierOps.Preview.Refused -> ApprovalPreview(ApprovalKind.OTHER, "Atelier : refusé — ${p.reason}".take(160), "Atelier", null, canAlwaysAllow = false)
            null -> ApprovalPreview(ApprovalKind.OTHER, "Atelier : arguments invalides", "Atelier", null, canAlwaysAllow = false)
        }
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome = withContext(Dispatchers.IO) {
        val r = AtelierOps.parse(call.argumentsJson)
            ?: return@withContext ToolOutcome("arguments invalides : op = list | get | diff | history | set | delete | undo | revert", "Atelier : arguments invalides", isError = true)
        if (!AtelierOps.isWrite(r)) return@withContext ToolOutcome(ops.read(r), "Atelier : ${r.op}${r.path?.let { " $it" }.orEmpty()}")
        if (refusedWithoutCard.remove(call.id)) {
            val why = (ops.preview(r) as? AtelierOps.Preview.Refused)?.reason ?: "l’Atelier a changé pendant la vérification ; redemande"
            return@withContext ToolOutcome("refusé, rien n’a changé : $why", "Atelier : refusé", isError = true)
        }
        val text = ops.write(r, author, decisions.remove(call.id))
        ToolOutcome(text, if (text.startsWith("appliqué")) "Atelier : changement appliqué" else "Atelier : ${text.substringBefore(':')}", isError = !text.startsWith("appliqué") && !text.startsWith("rien"))
    }
}
