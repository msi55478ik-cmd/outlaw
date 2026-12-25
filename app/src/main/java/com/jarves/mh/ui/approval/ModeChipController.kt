package com.jarves.mh.ui.approval

import com.jarves.mh.data.ProjectSettingsRepository
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.hooks.AgyDemanderGate
import com.jarves.mh.hooks.EffectiveMode
import com.jarves.mh.hooks.ModeMigrationStore
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.Project

/**
 * 0.5 lane A logic that MainViewModel (lane N's file) only calls (REVIEW_A item 6): the one-time move to
 * « Demander », the mode chip's derivation, and the save rules that never write a derived chip value back as a choice.
 * MainViewModel keeps one-line call sites (listed in lane A's NOTES.md for the integrator).
 */
class ModeChipController(
    private val projectSettings: ProjectSettingsRepository,
    migrationStore: ModeMigrationStore,
    onModesChanged: () -> Unit,
) {
    /** The one-time move to « Demander » and the Poste notice's state (rendered by lane N). */
    val migration = ModeMigrationController(projectSettings, migrationStore, onModesChanged = onModesChanged)

    /** Runs the migration once (idempotent; call off the main thread). */
    fun migrate(projects: List<Project>) {
        migration.runOnce(projects)
    }

    /** What the chip shows (mode, act mode) when [agentKind] runs [projectId] next — never Auto while Claude asks (root 07:38Z). */
    fun chip(projectId: String, agentKind: AgentKind): Pair<AgyMode, AgyMode> {
        val raw = projectSettings.raw(projectId)
        val engine = EffectiveMode.engineOf(agentKind)
        val proven = AgyDemanderGate.requestModeProven
        return EffectiveMode.chip(raw, engine, proven) to EffectiveMode.chipAct(raw, engine, proven)
    }

    /**
     * The (mode, act mode) to store for the screen's [mode]/[actMode]. [explicitChoice]: the person picked it (chip),
     * stored with `actModeChosenAt` — except that a Plan pick never turns an unchosen (derived) Auto act mode into a
     * chosen one (REVIEW_A2 R1, [EffectiveMode.explicitActToStore]). Otherwise a chip value that is only derived is never
     * written back as a choice, and a chosen act mode is never widened to Auto ([EffectiveMode.implicitActToStore]).
     */
    fun toStore(projectId: String, agentKind: AgentKind, mode: AgyMode, actMode: AgyMode, explicitChoice: Boolean): Pair<AgyMode?, AgyMode> {
        val raw = projectSettings.raw(projectId)
        if (explicitChoice) return mode to EffectiveMode.explicitActToStore(raw, mode, actMode)
        val engine = EffectiveMode.engineOf(agentKind)
        val proven = AgyDemanderGate.requestModeProven
        val em = EffectiveMode
        val modeToStore = em.toStore(raw, mode, em.chip(raw, engine, proven), em.storedMode(raw))
        val actToStore = em.implicitActToStore(
            raw,
            em.toStore(raw, actMode, em.chipAct(raw, engine, proven), em.storedActMode(raw)) ?: AgyDemanderGate.agyDefault(),
        )
        return modeToStore to actToStore
    }
}
