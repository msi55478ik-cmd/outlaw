package com.jarves.mh.atelier

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.LoopLimits
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.ui.theme.AtelierThemeApply
import java.io.File
import java.nio.file.Files

/** Shared fixtures for the Atelier tests: a store in a temp dir, ops over it, and approval ports that record the asks. */
internal object AtelierTestKit {
    val PROMPTS = setOf("gemini", "claude", "generic")

    fun tmp(): File = Files.createTempDirectory("atelier").toFile()

    fun store(dir: File = tmp(), clock: () -> Long = { 1_700_000_000_000L }): AtelierStore =
        AtelierStore(dir, AtelierSchema(PROMPTS, AtelierThemeApply::readabilityProblems), clock)

    fun defaults(path: String): String? = when {
        path == AtelierInvariants.THEME -> DesignTokensSchema.toJson(DesignTokens.DEFAULT)
        path == AtelierInvariants.LOOP -> LoopConfigSchema.defaultsJson(LoopLimits())
        AtelierInvariants.PROMPT.matches(path) -> "Tu es Outlaw.\n"
        else -> null
    }

    fun ops(store: AtelierStore = store(), evaluator: AtelierEvaluator? = null) = AtelierOps(store, ::defaults, PROMPTS.sorted(), evaluator)

    /** A port that answers [verdict] and records every ask. */
    class RecordingPort(var verdict: ApprovalVerdict) : ApprovalPort {
        val asks = ArrayList<ApprovalAsk>()
        override suspend fun ask(ask: ApprovalAsk): ApprovalVerdict { asks += ask; return verdict }
    }

    fun allow() = RecordingPort(ApprovalVerdict.Allowed(AllowSource.CARD_TAP))
    fun deny() = RecordingPort(ApprovalVerdict.Refused(RefusalReason.DENIED))

    fun bridge(ops: AtelierOps, port: ApprovalPort, mode: ProjectApprovalMode = ProjectApprovalMode.DEMANDER, dir: File = tmp()) =
        AtelierBridge(dir, ops, ToolGate(port), modeFor = { mode })

    const val BLUE_THEME = """{"schema":1,"colors":{"dark":{"accent":"#3B82F6"},"light":{"accent":"#2563EB"}},"shape":{"radiusScale":1.5}}"""
}
