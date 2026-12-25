package com.jarves.mh.ui.projects

import com.jarves.mh.model.AgentKind
import com.jarves.mh.ui.engines.EngineId

/**
 * F4 (audit C #35): the « Nouveau projet » engine choice. Only an engine that can run is selectable (Outlaw is built in,
 * the others once installed); the one picked is the project's own (stored with it, used when it is open), and a project
 * with none follows the app's engine.
 */
object ProjectEngines {
    fun usable(kind: AgentKind, installed: Set<AgentKind>): Boolean = EngineId.entries.firstOrNull { it.agent == kind } == EngineId.OUTLAW || kind in installed

    /** The sheet's chips, in catalogue order, each with whether it can be picked now. */
    fun choices(installed: Set<AgentKind>): List<Pair<EngineId, Boolean>> =
        EngineId.entries.mapNotNull { id -> id.agent?.let { id to usable(it, installed) } }

    /**
     * The engine an opened project runs on: its own when stored and still able to run (critic F4 S7: uninstalled since
     * → the app's engine), else the app's.
     */
    fun toUse(projectEngine: String?, appEngine: String, installed: Set<AgentKind>? = null): AgentKind? {
        val own = projectEngine?.takeIf { it.isNotBlank() }?.let { id -> AgentKind.entries.firstOrNull { it.stableId == id } }
            ?.takeIf { installed == null || usable(it, installed) }
        return own ?: AgentKind.entries.firstOrNull { it.stableId == appEngine }
    }
}
