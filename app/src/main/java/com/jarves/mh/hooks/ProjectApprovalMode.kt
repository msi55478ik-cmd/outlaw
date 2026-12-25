package com.jarves.mh.hooks

import com.jarves.mh.harness.AgyMode

/**
 * The person-facing permission mode of a project (DESIGN_DOC §4.6, ADR 0020 §9).
 * - [DEMANDER]: agy `--mode accept-edits` (0.4 « Valider ») AND the approval hook: every command and every non-read
 *   tool waits for a tap through the broker. The never-auto-approve invariant protects this mode and [PLAN].
 * - [PLAN]: agy `--mode plan` (read-only, proposes first), approval hook kept.
 * - [AUTO]: the engine approves by itself, by the person's explicit choice for this project.
 */
enum class ProjectApprovalMode(val key: String, val agyMode: AgyMode, val approvalHook: Boolean) {
    DEMANDER("demander", AgyMode.REVIEW, true),
    PLAN("plan", AgyMode.PLAN, true),
    AUTO("auto", AgyMode.AUTO, false);

    companion object {
        fun fromKey(key: String?): ProjectApprovalMode? = entries.firstOrNull { it.key == key }

        /** The mode a stored 0.4 pair (agy mode, approval switch) means. Nothing stored = [ApprovalDefaults.NEW_PROJECT_MODE]. */
        fun of(stored: AgyMode?, hookWanted: Boolean?): ProjectApprovalMode = when (stored) {
            null -> ApprovalDefaults.NEW_PROJECT_MODE
            AgyMode.PLAN -> PLAN
            AgyMode.REVIEW -> DEMANDER
            AgyMode.AUTO -> if (hookWanted == true) DEMANDER else AUTO
        }
    }
}

/**
 * The single config value for the default project mode of 0.5.
 *
 * « Demander » (confirmed by Guest 2026-10-15 06:46Z): Auto is only ever an explicit per-project choice. Everything else
 * (the hook install, the card, the invariant test, the « En mode Auto, l'agent agit sans te demander » scope line)
 * reads it from here.
 */
object ApprovalDefaults {
    val NEW_PROJECT_MODE: ProjectApprovalMode = ProjectApprovalMode.DEMANDER

    /**
     * The default approval LEVEL ([ApprovalLevel]) of a project with none stored, when the person set no global one.
     *
     * « Auto » — Guest's decision 2026-10-26 10:18Z (« les meilleurs harnais ne demandent pas d'autorisation pour faire des
     * recherches ou des trucs simples »), which SUPERSEDES the 2026-10-15 06:46Z « Demander » default above as far as
     * cards are concerned: the engine still starts in [NEW_PROJECT_MODE] (« Demander », approval hook ON), and the broker
     * then lets the Auto list through ([ApprovalPolicy]). « Prudent » keeps the old behaviour on request.
     */
    val NEW_PROJECT_LEVEL: ApprovalLevel = ApprovalLevel.AUTO
}
