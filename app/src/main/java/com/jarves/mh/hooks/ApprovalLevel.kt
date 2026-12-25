package com.jarves.mh.hooks

import org.json.JSONObject

/**
 * The person-facing approval LEVEL (Guest, 2026-10-26 10:18Z: « Les autorisations des agents n'ont aucun sens. Les
 * meilleurs harnais ne demandent pas d'autorisation pour faire des recherches ou des trucs simples. »).
 *
 * It sits ABOVE [ProjectApprovalMode] (the engine side: agy's CLI flag and whether the approval hook is installed) and
 * decides, in the approval broker ([ApprovalBroker], the only caller of `decideRequest`), what passes without a card
 * ([ApprovalPolicy]). The native engine's own permission gate does not read the levels yet (critic B1 R1 S5):
 *
 * - [PRUDENT] « Prudent »: exactly the old « Demander » — every command and non-read tool asks, except Outlaw's fixed
 *   safe list ([SafeAutoAllow], while « Mode strict » is off) and the person's « Toujours » list. Engine: DEMANDER.
 * - [AUTO] « Auto » (the new default): searches, reads, edits inside the project, tests/builds, package installs inside the
 *   PRoot, read-only MCP tools, memory reads and the Blender render run without a card; push, deletes outside the project,
 *   uploads, messages, payments, the Coffre, sensitive SSH and host packages ask. Engine: DEMANDER (hook ON), so the
 *   broker sees every call.
 * - [LIBRE] « Libre »: everything runs except the hard-deny list (and protected instruction/policy files, which still
 *   ask), after a one-time warning. Engine: DEMANDER too — the hook stays ON so the broker still sees every call and the
 *   hard-deny list holds. The old engine « Auto » (no hook) is no longer offered: a stored explicit old Auto is migrated
 *   once to DEMANDER + Libre ([ApprovalLevels.migrateLegacyAuto]); until that runs it already reads as Libre.
 *
 * Plan stays a [ProjectApprovalMode] of its own; a Plan project's level is [PRUDENT] for the broker.
 * The hard-deny list ([ApprovalPolicy], [ActionKind.Risk.FORBIDDEN]) is enforced in every level.
 */
enum class ApprovalLevel(val key: String) {
    PRUDENT("prudent"),
    AUTO("auto"),
    LIBRE("libre");

    /** The engine mode a level runs in: « Demander » (agy accept-edits + the approval hook) for all three. */
    val engineMode: ProjectApprovalMode get() = ProjectApprovalMode.DEMANDER

    /** True when a turn of this level takes an automatic checkpoint first (Auto and Libre: actions run without a card). */
    val checkpointsEveryTurn: Boolean get() = this != PRUDENT

    companion object {
        fun fromKey(key: String?): ApprovalLevel? = entries.firstOrNull { it.key == key }
    }
}

/** What the mode picker offers: the three levels and Plan. */
enum class ApprovalChoice(val level: ApprovalLevel?, val mode: ProjectApprovalMode) {
    PRUDENT(ApprovalLevel.PRUDENT, ProjectApprovalMode.DEMANDER),
    AUTO(ApprovalLevel.AUTO, ProjectApprovalMode.DEMANDER),
    LIBRE(ApprovalLevel.LIBRE, ProjectApprovalMode.DEMANDER),
    PLAN(null, ProjectApprovalMode.PLAN);

    companion object {
        /** The choice a stored (engine mode, level) pair shows. */
        fun of(mode: ProjectApprovalMode, level: ApprovalLevel): ApprovalChoice = when {
            mode == ProjectApprovalMode.PLAN -> PLAN
            mode == ProjectApprovalMode.AUTO -> LIBRE
            level == ApprovalLevel.LIBRE -> LIBRE
            level == ApprovalLevel.AUTO -> AUTO
            else -> PRUDENT
        }
    }
}

/** Pure resolution of the level one run uses, plus its storage in the per-project settings JSON. */
object ApprovalLevels {
    /** Key of the per-project level in the project settings JSON (absent = follow the global default). */
    const val KEY = "approvalLevel"

    fun stored(raw: String?): ApprovalLevel? =
        raw?.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() }?.optString(KEY)?.let { ApprovalLevel.fromKey(it) }

    /** [raw] with the project's level set ([level] null = follow the global default again). Other keys are kept. */
    fun withLevel(raw: String?, level: ApprovalLevel?): String {
        val json = raw?.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
        if (level == null) json.remove(KEY) else json.put(KEY, level.key)
        return json.toString()
    }

    /**
     * One-time migration of an explicit old « Auto » (engine Auto, no hook) to Libre WITH the hook: the stored engine mode
     * becomes « Demander » (agy REVIEW) and the level Libre (Guest 2026-10-26). F5 (AUDIT A P1 #16): never in silence —
     * the Poste notice lists the project « Maintenant en Libre » with a one-tap « Repasser en Auto ». Returns the new
     * JSON, or null when nothing changes (no stored mode, a mode other than Auto, an Auto nobody chose, or a level
     * already stored).
     */
    fun migrateLegacyAuto(raw: String?): String? {
        val json = raw?.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        if (json.has(KEY)) return null
        if (json.optString("mode") != com.jarves.mh.harness.AgyMode.AUTO.key) return null
        if (json.optLong(ModeMigration.CHOSEN_AT, 0L) <= 0L) return null
        json.put("mode", ProjectApprovalMode.DEMANDER.agyMode.key)
        if (json.optString("actMode") == com.jarves.mh.harness.AgyMode.AUTO.key) json.put("actMode", ProjectApprovalMode.DEMANDER.agyMode.key)
        json.put(KEY, ApprovalLevel.LIBRE.key)
        return json.toString()
    }

    /**
     * The level that applies to one run.
     * - Plan → [ApprovalLevel.PRUDENT] (the engine only reads and proposes; the broker allows nothing more).
     * - The legacy engine mode [ProjectApprovalMode.AUTO] (an explicit old « Auto » not yet migrated) → [ApprovalLevel.LIBRE]
     *   unless a level is stored for the project or set on the agent.
     * - Otherwise the agent's override, then the project's stored level, then [global], then [ApprovalDefaults.NEW_PROJECT_LEVEL].
     * - A free chat (no project folder) is never Libre: capped at Auto.
     *
     * [agentOverride] is the per-agent field (null = follow the project); the agents lane wires it.
     */
    fun effective(
        mode: ProjectApprovalMode,
        projectLevel: ApprovalLevel?,
        global: ApprovalLevel?,
        agentOverride: ApprovalLevel? = null,
        freeChat: Boolean = false,
    ): ApprovalLevel {
        if (mode == ProjectApprovalMode.PLAN) return ApprovalLevel.PRUDENT
        val base = agentOverride
            ?: projectLevel
            ?: (if (mode == ProjectApprovalMode.AUTO) ApprovalLevel.LIBRE else null)
            ?: global
            ?: ApprovalDefaults.NEW_PROJECT_LEVEL
        return if (freeChat && base == ApprovalLevel.LIBRE) ApprovalLevel.AUTO else base
    }
}

/**
 * Code critic B1 R2 S3 / R3 S5: the engine picker's « Auto » is the old engine Auto, which is now Libre (with the hook).
 * Libre is never set before the one-time Libre warning was seen: the first pick shows it, « J’ai compris » sets Libre,
 * anything else changes nothing; once confirmed, the next pick sets Libre at once. The ViewModel follows these answers.
 */
object LibreWarningGate {
    enum class Step { SHOW_WARNING, SET_LIBRE, NOTHING }

    /** The person picked the engine's « Auto » for a project; [warned] = the warning was confirmed before. */
    fun onEngineAutoPick(warned: Boolean): Step = if (warned) Step.SET_LIBRE else Step.SHOW_WARNING

    /** The warning was answered: [ok] = « J’ai compris ». */
    fun onWarningAnswer(ok: Boolean): Step = if (ok) Step.SET_LIBRE else Step.NOTHING
}
