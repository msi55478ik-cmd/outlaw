package com.jarves.mh.hooks

import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.AgentKind
import org.json.JSONObject

/**
 * What the mode chip shows: the mode the next run of [ModeMigration.Engine] actually uses (root decision
 * 2026-10-15 07:38Z: the chip never reads Auto while Claude asks). The settings JSON is shared by the engines, so the
 * chip value can be DERIVED (a project with no explicit choice) — [toStore] keeps a derived value from ever being
 * written back as if the person had picked it. Only an explicit pick stamps `actModeChosenAt`.
 *
 * - Claude Code: Auto only as an explicit choice; otherwise « Demander » (or Plan when Plan is stored).
 * - agy once H0 item 0 (b) is proven: the same rule.
 * - agy before that: its stored mode, which is what runs (the migration notice says agy kept its mode). Root decision
 *   2026-10-15 08:50Z: an unchosen 0.4 agy project keeps its Auto label until the H0 probe proves approval works in
 *   accept-edits (agy 1.3.5 has no ask mode); a label never says it asks while the agent acts.
 */
object EffectiveMode {
    fun engineOf(kind: AgentKind): ModeMigration.Engine = when (kind) {
        AgentKind.CLAUDE_CODE -> ModeMigration.Engine.CLAUDE
        AgentKind.ANTIGRAVITY -> ModeMigration.Engine.AGY
        // 0.6 ACP engines follow Claude's rule: « Demander » unless the person chose Auto for the project.
        AgentKind.CURSOR, AgentKind.COPILOT, AgentKind.HERMES_AGENT, AgentKind.OPENCLAW, AgentKind.GEMINI_CLI, AgentKind.CODEX -> ModeMigration.Engine.CLAUDE
        // The native engine asks through the same broker: « Demander » unless the person chose Auto for the project.
        AgentKind.OUTLAW -> ModeMigration.Engine.CLAUDE
        else -> ModeMigration.Engine.OTHER
    }

    fun isChosen(raw: String?): Boolean = json(raw)?.optLong(ModeMigration.CHOSEN_AT, 0L)?.let { it > 0L } == true

    fun storedMode(raw: String?): AgyMode? = json(raw)?.optString("mode")?.let { AgyMode.fromKey(it) }

    fun storedActMode(raw: String?): AgyMode? = json(raw)?.optString("actMode")?.let { AgyMode.fromKey(it) }?.takeUnless { it.isPlan }

    /** The chip's mode for [raw] when [engine] runs next. */
    fun chip(raw: String?, engine: ModeMigration.Engine, agyProven: Boolean): AgyMode = when {
        engine == ModeMigration.Engine.CLAUDE -> ModeMigration.claudeMode(raw).agyMode
        engine == ModeMigration.Engine.AGY && agyProven ->
            if (ModeMigration.needsMove(raw)) ApprovalDefaults.NEW_PROJECT_MODE.agyMode else storedMode(raw) ?: ApprovalDefaults.NEW_PROJECT_MODE.agyMode
        else -> storedMode(raw) ?: AgyDemanderGate.agyDefault()
    }

    /** The non-plan mode that goes with [chip] (what « Exécuter le plan » runs in). */
    fun chipAct(raw: String?, engine: ModeMigration.Engine, agyProven: Boolean): AgyMode =
        chip(raw, engine, agyProven).takeUnless { it.isPlan }
            ?: storedActMode(raw)?.let { act ->
                if (engine == ModeMigration.Engine.CLAUDE && act == AgyMode.AUTO && !isChosen(raw)) ApprovalDefaults.NEW_PROJECT_MODE.agyMode else act
            }
            ?: AgyDemanderGate.agyDefault()

    /**
     * REVIEW_A item 4: the mode Claude Code runs a turn in, given the turn's one-turn [override] (« Exécuter le plan »
     * passes the act mode). No override = the stored mode ([ModeMigration.claudeMode]). A plan override plans; any
     * other override is mapped by the [chipAct] rule: Auto only when the project's act mode is an explicit Auto choice
     * (`actModeChosenAt`), otherwise « Demander ». An override can never widen a project to Auto.
     */
    fun claudeRunMode(raw: String?, override: AgyMode?): ProjectApprovalMode = when {
        override == null -> ModeMigration.claudeMode(raw)
        override.isPlan -> ProjectApprovalMode.PLAN
        override == AgyMode.AUTO && chipAct(raw, ModeMigration.Engine.CLAUDE, agyProven = false) == AgyMode.AUTO -> ProjectApprovalMode.AUTO
        else -> ProjectApprovalMode.DEMANDER
    }

    /**
     * REVIEW_A2 R1: the act mode an explicit pick of [mode] stores. A Plan pick keeps the screen's act half, but an act
     * value on a project with no explicit choice ([prevRaw] has no `actModeChosenAt`) that reads Auto is only derived
     * (the 0.4 default, agy's default before H0): it is stored as « Demander »'s act mode, never as a chosen Auto the
     * person never tapped (Claude's « Exécuter le plan » would otherwise run with the blanket allow).
     */
    fun explicitActToStore(prevRaw: String?, mode: AgyMode, actMode: AgyMode): AgyMode =
        if (mode.isPlan && !isChosen(prevRaw) && actMode == AgyMode.AUTO) ApprovalDefaults.NEW_PROJECT_MODE.agyMode else actMode

    /**
     * REVIEW_A2 R1 (second path): a save the person did not make as a mode pick (model, effort, review toggle) never
     * widens a chosen project's act mode to Auto — only an explicit Auto pick stores Auto as chosen.
     */
    fun implicitActToStore(prevRaw: String?, actMode: AgyMode): AgyMode {
        val stored = storedActMode(prevRaw)
        return if (actMode == AgyMode.AUTO && isChosen(prevRaw) && stored != AgyMode.AUTO) {
            stored ?: ApprovalDefaults.NEW_PROJECT_MODE.agyMode
        } else {
            actMode
        }
    }

    /**
     * The value to store for a screen value [displayed] whose derived chip value is [derived]: with no explicit
     * choice on file and the screen still showing the derived value, the stored value [stored] is kept.
     */
    fun toStore(prevRaw: String?, displayed: AgyMode, derived: AgyMode, stored: AgyMode?): AgyMode? =
        if (!isChosen(prevRaw) && displayed == derived) stored else displayed

    private fun json(raw: String?): JSONObject? = raw?.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() }
}
