package com.jarves.mh.ui.nav

import android.net.Uri
import kotlinx.serialization.Serializable

/**
 * Lane N (ADR 0002, DESIGN_DOC §2): the full-screen routes. Sheets are local state, never routes.
 * SEAMS for later lanes (F1 Le Fil, P picker/composer, H6 runs): route names below are stable; the Mission
 * route's content is a slot ([OutlawNavHost] missionContent), Poste's composer is a slot (PosteScreen composer).
 * Onboarding stays the app's startup gate (PocketDevAppContent) and hands over to [Poste] when it is done.
 */
@Serializable data object Poste

/** A mission is a chat: same id, same transcript store (DESIGN_DOC §6). */
@Serializable data class Mission(val projectId: String, val missionId: String)

/** The engine's page (account, sign-in, API key, model sync). [kind] is reserved for per-engine pages. */
@Serializable data class Agent(val kind: String? = null)

/**
 * [fromAgent] (v22-mcp R4): set when Connecteurs is opened from an agent's page (« Boîte mail »): that agent's name, the
 * title of the page back returns to ("" when unknown), so the back link names it instead of « Discussion ».
 * [connector] (F2): the connector to open on its own page ([com.jarves.mh.outlaw.connect.ConnectorId] name), or null.
 */
@Serializable data class Settings(
    val section: String? = null,
    val fromAgent: String? = null,
    val connector: String? = null,
    /** v23-int (decision 3c): with section APPROVALS, the project whose level picker opens. */
    val project: String? = null,
)

/**
 * DSP-A (C70/P22): the current project's memory, skills and sessions (HermesRoute). UXV1 (D-UXV1-1): no longer a tab of
 * its own — a page of the Agents tab (and of a chat's … menu); the route name is kept for the deep wiring.
 */
@Serializable data object HermesTab

/**
 * F4 (audit B #23): the same « Mémoire et skills » page pushed from Réglages: it belongs to Réglages (the drawer marks
 * Réglages, back returns there), not to Agents.
 */
@Serializable data object MemoryFromSettings

/** UXV1 (D-UXV1-1): the Projets tab root — the projects list (the same screen the home's project pill opens). */
@Serializable data object ProjectsTab

/** UXV1 (D-UXV1-1): the Agents tab root — engines, specialized agents, memory and skills, MCP and connectors, self-improvement. */
@Serializable data object AgentsHub

/** 2.0 (Guest 2026-10-24): the Agents space — named agents with their own memory (drawer › Agents). */
@Serializable data object MyAgents

object OutlawDeepLinks {
    const val SCHEME = "outlaw"
    const val HOST_MISSION = "mission"

    /** outlaw://mission/{projectId}/{missionId} — the notification and share target. Opening only focuses. */
    fun mission(projectId: String, missionId: String): String =
        "$SCHEME://$HOST_MISSION/${Uri.encode(projectId)}/${Uri.encode(missionId)}"

    /** Parses [mission]'s form back; null for anything else (never throws on a hostile link). */
    fun parseMission(uri: Uri?): Mission? {
        if (uri == null || uri.scheme != SCHEME || uri.host != HOST_MISSION) return null
        val seg = uri.pathSegments ?: return null
        if (seg.size != 2) return null
        val (p, m) = seg
        if (p.isBlank() || m.isBlank() || p.length > 200 || m.length > 200) return null
        return Mission(p, m)
    }
}
