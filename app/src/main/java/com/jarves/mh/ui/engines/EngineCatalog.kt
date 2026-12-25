package com.jarves.mh.ui.engines

import com.jarves.mh.model.AgentKind
import com.jarves.mh.outlaw.provider.KeyStatus
import com.jarves.mh.outlaw.provider.ProviderKey
import com.jarves.mh.runtime.AgyPin
import com.jarves.mh.runtime.RuntimeInstaller
import com.jarves.mh.runtime.acp.AcpEngines
import com.jarves.mh.ui.AcpAuthUiState
import com.jarves.mh.ui.AppUiState
import com.jarves.mh.ui.agyReady

/**
 * Lane S1 « Moteurs »: the one list of engines Outlaw can code with, in the order the screen shows them.
 * [agent] is the chat engine behind the row; OpenCode is the OpenCode Web tool (no chat engine of its own).
 */
enum class EngineId(val agent: AgentKind?, val brand: String) {
    OUTLAW(AgentKind.OUTLAW, "Outlaw"),
    ANTIGRAVITY(AgentKind.ANTIGRAVITY, "Antigravity"),
    CLAUDE_CODE(AgentKind.CLAUDE_CODE, "Claude Code"),
    DEEPSEEK(AgentKind.DEEPSEEK_HARNESS, "DeepSeek"),
    OPENCODE(null, "OpenCode"),
    CURSOR(AgentKind.CURSOR, "Cursor"),
    COPILOT(AgentKind.COPILOT, "Copilot"),
    HERMES(AgentKind.HERMES_AGENT, "Hermes Agent"),
    OPENCLAW(AgentKind.OPENCLAW, "OpenClaw"),
    GEMINI_CLI(AgentKind.GEMINI_CLI, "Gemini CLI"),
    CODEX(AgentKind.CODEX, "Codex"),
    ;

    companion object {
        fun of(agent: AgentKind): EngineId = entries.first { it.agent == agent }

        /**
         * beta2 (audit B M3): how many engines come besides the built-in Outlaw — the number the welcome and the Poste
         * card say (« ou 8 autres moteurs »), derived from this list so it can never go stale again.
         */
        val othersCount: Int get() = entries.count { it != OUTLAW }
    }
}

/** Where the engine's sign-in stands, from the real controllers' state. */
enum class EngineConnection {
    /** A usable account, token or key is saved. */
    CONNECTED,
    /** Nothing saved yet: the engine needs its sign-in. */
    TO_CONNECT,
    /** Antigravity: Google refused the account (403, « Vérifier mon compte ») and no Gemini key is on. */
    ACCOUNT_BLOCKED,
    /** Outlaw: every saved key was refused by its provider (« Revérifier » / replace it). */
    KEY_REFUSED,
    /** OpenCode: its providers are set inside OpenCode itself. */
    NOT_APPLICABLE,
    /** F2: a pasted token is saved but nothing has tried it yet (Cursor, Copilot): « Clé enregistrée », not « Connecté ». */
    KEY_SAVED,
}

/** One row of the Moteurs list. */
data class EngineRowState(
    val id: EngineId,
    /** 0.2.1: the version before the last update can be put back. */
    val rollback: Boolean = false,
    /** Part of the app (the native « Outlaw » harness): nothing to download. */
    val builtIn: Boolean,
    val installed: Boolean,
    /** The version installed on the phone, when known. */
    val version: String?,
    /** The checksum-verified version Outlaw installs (« version épinglée »), when the engine is pinned. */
    val pinnedVersion: String?,
    /** A newer pinned build is offered (« Mettre à jour vers … »). */
    val updateTo: String?,
    val connection: EngineConnection,
    /** The engine new chats run on right now. */
    val active: Boolean,
    val installing: Boolean,
    val updating: Boolean,
    /** 0.6 preview engines (real-account checks still open). */
    val preview: Boolean,
)

/** Everything the list reads, gathered from the existing controllers (no state of its own). */
data class EngineInputs(
    val state: AppUiState,
    val acp: AcpAuthUiState = AcpAuthUiState(),
    val acpHasToken: (AgentKind) -> Boolean = { false },
    val outlawKeys: List<ProviderKey> = emptyList(),
    val outlawSharedGemini: Boolean = false,
    /** Claude Code / DeepSeek: a credential is saved in that engine's provider profile. */
    val providerConfigured: (AgentKind) -> Boolean = { false },
)

/** The pinned (checksum-verified) version Outlaw installs for [id], or null when the engine is not pinned. */
fun pinnedVersionOf(id: EngineId): String? = when (id) {
    EngineId.OUTLAW -> null
    EngineId.ANTIGRAVITY -> AgyPin.VERSION
    EngineId.CLAUDE_CODE -> RuntimeInstaller.CLAUDE_BUNDLED_VERSION
    EngineId.DEEPSEEK -> RuntimeInstaller.DSH_VERSION
    EngineId.OPENCODE -> RuntimeInstaller.OPENCODE_VERSION
    EngineId.CURSOR -> AcpEngines.CURSOR_VERSION
    EngineId.COPILOT -> AcpEngines.COPILOT_VERSION
    EngineId.HERMES -> com.jarves.mh.runtime.acp.AcpEnginesB2.HERMES_VERSION
    EngineId.OPENCLAW -> com.jarves.mh.runtime.acp.AcpEnginesB2.OPENCLAW_VERSION
    EngineId.GEMINI_CLI -> com.jarves.mh.runtime.acp.AcpEngineGemini.VERSION
    EngineId.CODEX -> com.jarves.mh.runtime.acp.AcpEngineCodex.CODEX_VERSION
}

internal fun outlawConnection(keys: List<ProviderKey>, sharedGemini: Boolean): EngineConnection = when {
    sharedGemini -> EngineConnection.CONNECTED
    keys.isEmpty() -> EngineConnection.TO_CONNECT
    keys.all { it.status == KeyStatus.INVALID } -> EngineConnection.KEY_REFUSED
    else -> EngineConnection.CONNECTED
}

internal fun antigravityConnection(state: AppUiState): EngineConnection = when {
    state.agyKey.active -> EngineConnection.CONNECTED
    state.antigravityAccountBlock != null -> EngineConnection.ACCOUNT_BLOCKED
    state.agyReady -> EngineConnection.CONNECTED
    else -> EngineConnection.TO_CONNECT
}

/** The Moteurs list, one row per [EngineId], in that order. */
fun buildEngineRows(inputs: EngineInputs): List<EngineRowState> {
    val s = inputs.state
    return EngineId.entries.map { id ->
        val agent = id.agent
        when (id) {
            EngineId.OPENCODE -> EngineRowState(
                id = id,
                builtIn = false,
                installed = s.openCodeInstalled,
                version = s.openCodeVersion.ifBlank { null },
                pinnedVersion = pinnedVersionOf(id),
                updateTo = s.openCodeUpdateVersion?.ifBlank { null },
                connection = EngineConnection.NOT_APPLICABLE,
                active = false,
                installing = s.openCodeInstalling,
                updating = false,
                preview = false,
            )
            else -> {
                checkNotNull(agent)
                val builtIn = id == EngineId.OUTLAW
                val connection = when (id) {
                    EngineId.OUTLAW -> outlawConnection(inputs.outlawKeys, inputs.outlawSharedGemini)
                    EngineId.ANTIGRAVITY -> antigravityConnection(s)
                    // F2 (audit C #42): Hermes Agent / OpenClaw keys are saved only once OpenRouter accepted them.
                    EngineId.HERMES, EngineId.OPENCLAW ->
                        if (inputs.acpHasToken(agent)) EngineConnection.CONNECTED else EngineConnection.TO_CONNECT
                    // F2 (audit B #29): a pasted Cursor / Copilot token nothing tried yet is « Clé enregistrée »; the CLI's own
                    // sign-in is « Connecté ».
                    // 0.2.1: Codex signs in like Copilot (ChatGPT by code) or with a pasted OpenAI key.
                    EngineId.CURSOR, EngineId.COPILOT, EngineId.CODEX -> when {
                        inputs.acp.agent == agent && inputs.acp.signedIn -> EngineConnection.CONNECTED
                        inputs.acpHasToken(agent) -> EngineConnection.KEY_SAVED
                        else -> EngineConnection.TO_CONNECT
                    }
                    // beta-4 F3: Gemini CLI connects with its own key (or the CLI's sign-in).
                    EngineId.GEMINI_CLI ->
                        if (inputs.acpHasToken(agent) || (inputs.acp.agent == agent && inputs.acp.signedIn)) EngineConnection.CONNECTED
                        else EngineConnection.TO_CONNECT
                    else -> if (inputs.providerConfigured(agent)) EngineConnection.CONNECTED else EngineConnection.TO_CONNECT
                }
                EngineRowState(
                    id = id,
                    builtIn = builtIn,
                    installed = builtIn || s.installedAgentVersions.containsKey(agent),
                    version = if (builtIn) null else s.installedAgentVersions[agent]?.ifBlank { null },
                    pinnedVersion = pinnedVersionOf(id),
                    updateTo = s.agentUpdates[agent]?.latestVersion?.ifBlank { null },
                    connection = connection,
                    active = s.agentKind == agent,
                    installing = s.agentInstalling == agent,
                    updating = s.agentUpdating == agent,
                    preview = agent.preview,
                    rollback = agent in s.agentRollbacks,
                )
            }
        }
    }
}
