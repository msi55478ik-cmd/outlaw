package com.jarves.mh.data

import com.jarves.mh.harness.AgyMode
import com.jarves.mh.hooks.AgyDemanderGate
import com.jarves.mh.hooks.ApprovalDefaults
import com.jarves.mh.hooks.ModeMigration
import com.jarves.mh.hooks.ModeMigrationStore
import com.jarves.mh.hooks.ProjectApprovalMode
import org.json.JSONObject

/**
 * The agy settings Outlaw remembers per project (PRD: "mémorisé par projet"): model, effort,
 * mode (Plan / Valider / Auto), the mode a plan runs in, the verify loop and auto review.
 *
 * Fields are nullable where "nothing saved" must fall back to the app-wide value.
 *
 * 0.5 lane A: the fallback mode is « Demander » ([ApprovalDefaults.NEW_PROJECT_MODE]) — for agy behind
 * [AgyDemanderGate] (H0 item 0 (b)); [actModeChosenAt] records when the person picked the mode (null = never).
 */
data class ProjectAgentSettings(
    val model: String? = null,
    val effort: String? = null,
    val mode: AgyMode? = null,
    val actMode: AgyMode = AgyDemanderGate.agyDefault(),
    val verifyEnabled: Boolean = true,
    val verifyCommand: String = "",
    val autoReview: Boolean = false,
    val actModeChosenAt: Long? = null,
    /** Approvals rework: the project's own level (null = follow the global default). */
    val approvalLevel: com.jarves.mh.hooks.ApprovalLevel? = null,
    /** F4 (audit C #35): the engine picked for this project (AgentKind.stableId); null = the app's engine. */
    val engine: String? = null,
) {
    companion object {
        /**
         * Reads the stored JSON. Returns null for a blank or unreadable value. Accepts the 0.2 layout,
         * where a boolean "plan" stood for the mode.
         */
        fun decode(raw: String?): ProjectAgentSettings? {
            if (raw.isNullOrBlank()) return null
            val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
            val mode = AgyMode.fromKey(json.optString("mode"))
                ?: if (json.has("plan")) {
                    if (json.optBoolean("plan")) AgyMode.PLAN else AgyMode.AUTO
                } else {
                    null
                }
            return ProjectAgentSettings(
                model = json.optString("model").takeIf(String::isNotBlank),
                effort = json.optString("effort").takeIf(String::isNotBlank),
                mode = mode,
                actMode = AgyMode.fromKey(json.optString("actMode"))?.takeUnless { it.isPlan } ?: AgyDemanderGate.agyDefault(),
                verifyEnabled = json.optBoolean("verify", true),
                verifyCommand = json.optString("verifyCmd"),
                autoReview = json.optBoolean("autoReview", false),
                actModeChosenAt = json.optLong(ModeMigration.CHOSEN_AT, 0L).takeIf { it > 0L },
                approvalLevel = com.jarves.mh.hooks.ApprovalLevel.fromKey(json.optString(com.jarves.mh.hooks.ApprovalLevels.KEY)),
                engine = json.optString(ENGINE_KEY).takeIf(String::isNotBlank),
            )
        }
    }

    /** The stored JSON; the same keys 0.2/0.3 wrote, so old saves stay readable both ways. */
    fun encode(): String = JSONObject()
        .put("model", model.orEmpty())
        .put("effort", effort.orEmpty())
        .put("mode", (mode ?: AgyDemanderGate.agyDefault()).key)
        .put("actMode", actMode.key)
        .put("verify", verifyEnabled)
        .put("verifyCmd", verifyCommand)
        .put("autoReview", autoReview)
        .apply { actModeChosenAt?.let { put(ModeMigration.CHOSEN_AT, it) } }
        .apply { approvalLevel?.let { put(com.jarves.mh.hooks.ApprovalLevels.KEY, it.key) } }
        .apply { engine?.let { put(ENGINE_KEY, it) } }
        .toString()
}

private const val ENGINE_KEY = "engine"

/** Typed access to the per-project agy settings, so no caller parses JSON by hand. */
class ProjectSettingsRepository(
    private val preferences: AppPreferences,
    /** UX-B S2: true for a free chat (a QUICK_PROJECT container): always « Demander », the mode cannot be changed. */
    private val isFreeChat: (String) -> Boolean = { false },
) {
    fun load(projectId: String): ProjectAgentSettings? =
        ProjectAgentSettings.decode(preferences.projectAgentSettings(projectId))?.let { clampFreeChat(projectId, it) }

    /**
     * Stores [settings]. `actModeChosenAt` is kept from what was stored unless [settings] carries one: only an
     * explicit pick (the mode chip, « Remettre Auto », the migration) stamps it, and a later model or effort change
     * never erases it. The caller stores derived chip values through [EffectiveMode.toStore].
     */
    fun save(projectId: String, settings: ProjectAgentSettings) {
        val stored = load(projectId)
        val chosenAt = settings.actModeChosenAt ?: stored?.actModeChosenAt
        // Approvals rework: a model/effort save never drops the project's level.
        val level = settings.approvalLevel ?: stored?.approvalLevel
        // F4: nor the project's engine.
        val engine = settings.engine ?: stored?.engine
        preferences.saveProjectAgentSettings(projectId, clampFreeChat(projectId, settings.copy(actModeChosenAt = chosenAt, approvalLevel = level, engine = engine)).encode())
    }

    /** F4 (audit C #35): the engine this project runs on (AgentKind.stableId), or null to follow the app's engine. */
    fun engine(projectId: String): String? = load(projectId)?.engine

    fun setEngine(projectId: String, stableId: String) = save(projectId, (load(projectId) ?: ProjectAgentSettings()).copy(engine = stableId))

    /**
     * The project's settings JSON as stored (null when none). RV_UXB1 M1: for a free chat, always « Demander » (agy
     * REVIEW, no explicit choice), even when nothing or an old Auto is stored: the mode chip and agy’s flag read this.
     */
    fun raw(projectId: String): String? {
        val stored = preferences.projectAgentSettings(projectId).takeIf { it.isNotBlank() }
        if (!isFreeChat(projectId)) return stored
        return freeChatSettings(ProjectAgentSettings.decode(stored) ?: ProjectAgentSettings()).encode()
    }

    private fun clampFreeChat(projectId: String, settings: ProjectAgentSettings): ProjectAgentSettings =
        if (isFreeChat(projectId)) freeChatSettings(settings) else settings

    private fun freeChatSettings(settings: ProjectAgentSettings): ProjectAgentSettings {
        val demander = ProjectApprovalMode.DEMANDER.agyMode
        return settings.copy(mode = demander, actMode = demander, actModeChosenAt = null)
    }

    /**
     * A2: the project's approval mode — the ONE source of truth for every engine's approvals (agy's hook + broker,
     * Claude Code, the ACP engines, the native « Outlaw » engine, MCP tools). Nothing stored → « Demander »; Auto only
     * as an explicit choice of the person (`actModeChosenAt`), for every [engine] (kept for callers; it no longer
     * changes the answer). agy's own CLI flag is a separate matter ([EffectiveMode.chip]); its approval hook follows this.
     */
    @Suppress("UNUSED_PARAMETER")
    fun approvalMode(projectId: String, engine: ModeMigration.Engine, override: com.jarves.mh.harness.AgyMode? = null): ProjectApprovalMode =
        if (isFreeChat(projectId)) ProjectApprovalMode.DEMANDER // UX-B S2: a free chat is always « Demander », whatever is stored
        else com.jarves.mh.hooks.EffectiveMode.claudeRunMode(preferences.projectAgentSettings(projectId), override)

    /**
     * Approvals rework (Guest 2026-10-26 10:18Z): the level a run of [projectId] uses ([com.jarves.mh.hooks.ApprovalLevels.effective]):
     * the agent's [agentOverride], else the project's stored level, else [global], else « Auto ». Plan → Prudent; a free
     * chat is never Libre.
     */
    fun approvalLevel(projectId: String, global: com.jarves.mh.hooks.ApprovalLevel?, agentOverride: com.jarves.mh.hooks.ApprovalLevel? = null): com.jarves.mh.hooks.ApprovalLevel =
        com.jarves.mh.hooks.ApprovalLevels.effective(
            approvalMode(projectId, ModeMigration.Engine.OTHER),
            storedApprovalLevel(projectId),
            global,
            agentOverride,
            freeChat = isFreeChat(projectId),
        )

    /** F5: the global level (Réglages › Approbations › Par défaut), null = the default; read by DshApprovalWiring. */
    fun globalApprovalLevel(): com.jarves.mh.hooks.ApprovalLevel? = preferences.approvalLevelGlobal

    /** The project's own level as stored (null = it follows the global default). */
    fun storedApprovalLevel(projectId: String): com.jarves.mh.hooks.ApprovalLevel? =
        com.jarves.mh.hooks.ApprovalLevels.stored(preferences.projectAgentSettings(projectId))

    /** [projectId] is a free chat (no project folder): its level stops at Auto. */
    fun freeChat(projectId: String): Boolean = isFreeChat(projectId)

    /** What the picker shows for [projectId] (Prudent / Auto / Libre / Plan). */
    fun approvalChoice(projectId: String, global: com.jarves.mh.hooks.ApprovalLevel?): com.jarves.mh.hooks.ApprovalChoice =
        com.jarves.mh.hooks.ApprovalChoice.of(approvalMode(projectId, ModeMigration.Engine.OTHER), approvalLevel(projectId, global))

    /**
     * The person picked [choice] in the picker: the engine mode (« Demander » for the three levels, so the hook stays on;
     * Plan) and the level. [level] null on a level choice = « follow the default ». A free chat takes Prudent/Auto only.
     */
    fun setApprovalChoice(projectId: String, choice: com.jarves.mh.hooks.ApprovalChoice, now: Long, followDefault: Boolean = false) {
        if (isFreeChat(projectId) && choice !in setOf(com.jarves.mh.hooks.ApprovalChoice.PRUDENT, com.jarves.mh.hooks.ApprovalChoice.AUTO)) return
        val raw = ModeMigration.withMode(preferences.projectAgentSettings(projectId), choice.mode, now)
        val withLevel = when {
            choice == com.jarves.mh.hooks.ApprovalChoice.PLAN -> raw
            followDefault -> com.jarves.mh.hooks.ApprovalLevels.withLevel(raw, null)
            else -> com.jarves.mh.hooks.ApprovalLevels.withLevel(raw, choice.level)
        }
        preferences.saveProjectAgentSettings(projectId, withLevel)
    }

    /**
     * One-time: every project whose explicit old « Auto » ran WITHOUT the approval hook becomes « Demander » + Libre, so
     * the hard-deny list holds there too ([com.jarves.mh.hooks.ApprovalLevels.migrateLegacyAuto]). Returns the moved ids.
     */
    fun migrateLegacyAuto(projectIds: Collection<String>): List<String> = projectIds.filter { id ->
        val next = com.jarves.mh.hooks.ApprovalLevels.migrateLegacyAuto(preferences.projectAgentSettings(id)) ?: return@filter false
        preferences.saveProjectAgentSettings(id, next)
        true
    }

    /** A2: the Réglages row « Demander · 3 · Auto · 1 »: how many of [projectIds] are in each mode (modes with 0 omitted). */
    fun approvalCounts(projectIds: Collection<String>): Map<ProjectApprovalMode, Int> =
        projectIds.groupingBy { approvalMode(it, ModeMigration.Engine.OTHER) }.eachCount()
            .let { counts -> ProjectApprovalMode.entries.filter { (counts[it] ?: 0) > 0 }.associateWith { counts.getValue(it) } }

    /** The person picked [mode] (mode chip, project settings, « Remettre Auto »): stored with `actModeChosenAt`. */
    fun setApprovalMode(projectId: String, mode: ProjectApprovalMode, now: Long) {
        if (isFreeChat(projectId) && mode != ProjectApprovalMode.DEMANDER) return // UX-B S2: not changeable in a free chat
        preferences.saveProjectAgentSettings(projectId, ModeMigration.withMode(preferences.projectAgentSettings(projectId), mode, now))
    }

    /**
     * ADR 0020 §9 one-time migration: moves every project with no explicit choice and Auto/no mode to « Demander »
     * (agy only when [AgyDemanderGate] is proven), records the run in [store] and leaves its notice there.
     * Idempotent: moved projects carry `actModeChosenAt`, covered engines are skipped next time.
     */
    fun migrateModesOnce(projects: List<ModeMigration.Project>, store: ModeMigrationStore, now: Long): ModeMigration.Result {
        val covered = store.covered()
        val agyProven = AgyDemanderGate.requestModeProven
        if (ModeMigration.Engine.CLAUDE in covered && (ModeMigration.Engine.AGY in covered || !agyProven)) {
            return ModeMigration.Result(emptyMap(), emptyList(), agyKept = false, agyCovered = ModeMigration.Engine.AGY in covered)
        }
        val withRaw = projects.map { it.copy(rawSettings = preferences.projectAgentSettings(it.id)) }
        val result = ModeMigration.planShared(withRaw, now, agyProven, covered)
        result.writes.forEach { (id, raw) -> preferences.saveProjectAgentSettings(id, raw) }
        store.record(result, now)
        return result
    }
}
