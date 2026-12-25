package com.jarves.mh.runtime

import com.jarves.mh.data.ProjectSettingsRepository
import com.jarves.mh.hooks.ModeMigration
import com.jarves.mh.hooks.ProjectApprovalMode

/**
 * HF126d (RV-126 MUST-1): the mode DeepSeek Harness is judged on — the project's SAVED mode only, read by Claude's rule
 * ([ModeMigration.claudeMode]): Plan → PLAN, review / unknown / unreadable / unchosen → « Demander », Auto only as an
 * explicit choice (`actModeChosenAt`). No one-turn override: the session's `turnMode` is AUTO for every engine but agy
 * (ChatSession.startPrompt), and passed as an override it made [com.jarves.mh.hooks.EffectiveMode.claudeRunMode] read
 * the act half of a Plan project (Plan with a chosen Auto underneath → AUTO → dsh ran with danger-full-access).
 * [DshRuntimeBridge] launches only on AUTO.
 */
object DshApprovalWiring {
    fun modeFor(settings: ProjectSettingsRepository, projectId: String): ProjectApprovalMode {
        val saved = settings.approvalMode(projectId, ModeMigration.Engine.CLAUDE)
        if (saved == ProjectApprovalMode.PLAN) return ProjectApprovalMode.PLAN
        // F5 (beta 4, root steer): the old engine « Auto » is saved by no screen any more, so dsh could never launch. It
        // runs (AUTO = DshRuntimeBridge's « may act ») only when the project's approval LEVEL is Libre — « acts without
        // asking », the old Auto's meaning (Guest 2026-10-26: old Auto → Libre), so no wider than beta 3. Prudent, the new
        // Auto, Plan and a free chat (capped at Auto) are refused (« Demander »).
        val level = settings.approvalLevel(projectId, settings.globalApprovalLevel())
        return if (level == com.jarves.mh.hooks.ApprovalLevel.LIBRE) ProjectApprovalMode.AUTO else ProjectApprovalMode.DEMANDER
    }
}
