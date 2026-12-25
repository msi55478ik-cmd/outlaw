package com.jarves.mh.ui.picker

import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.network.DiscoveredModel
import com.jarves.mh.outlaw.provider.KeyStatus
import com.jarves.mh.outlaw.provider.ProviderKey
import com.jarves.mh.ui.engines.EngineConnection
import com.jarves.mh.ui.engines.EngineId
import com.jarves.mh.ui.engines.EngineRowState
import com.jarves.mh.ui.groupModels

/**
 * Lane P: the model picker's data, built only from what the real controllers already hold — the
 * « Moteurs » rows ([com.jarves.mh.ui.engines.buildEngineRows]), agy's live `agy models` list, the
 * Claude Code / DeepSeek provider profile and its provider's discovered model list, the « Outlaw » engine's
 * saved keys. Nothing here is a hardcoded model list of its own.
 */
enum class PickerAction {
    /** The engine can run now: a tap makes it the engine new chats run on. */
    USE,
    /** Installed but not signed in (or Google / the provider refused it): « Se connecter » opens its sign-in. */
    CONNECT,
    /** Not on the phone yet: « Installer » opens Moteurs. */
    INSTALL,
    /** OpenCode: not a chat engine (its own tab); Moteurs manages it. */
    MANAGE,
}

data class PickerEngine(
    val id: EngineId,
    val active: Boolean,
    val connection: EngineConnection,
    val action: PickerAction,
    val preview: Boolean,
)

data class PickerModel(val id: String, val label: String)

/** The model part of the picker, for the engine new chats run on. */
sealed interface PickerBody {
    /** agy's live list, grouped by model with the efforts each really offers (the existing model sheet content). */
    data class Antigravity(val families: Int, val selected: String, val loading: Boolean, val error: String?) : PickerBody
    /** Claude Code / DeepSeek: the provider profile's model among its provider's catalog. */
    data class Provider(
        val models: List<PickerModel>,
        val selected: String,
        /** P2: true when [models] is the list discovered from the provider's API (persisted); never a hardcoded catalog. */
        val discovered: Boolean = false,
        val loading: Boolean = false,
        val error: String? = null,
    ) : PickerBody
    /** « Outlaw »: the model is chosen per key by the engine itself; the usable keys are listed. */
    data class Outlaw(val keys: List<ProviderKey>, val sharedGemini: Boolean = false) : PickerBody
    /** Cursor / Copilot: the engine picks its model itself. */
    data class Managed(val engine: EngineId) : PickerBody
}

data class PickerState(val engines: List<PickerEngine>, val active: EngineId, val body: PickerBody)

data class PickerInputs(
    val rows: List<EngineRowState>,
    val agentKind: AgentKind,
    val agyModels: List<String> = emptyList(),
    val agyModel: String = "",
    val agyLoading: Boolean = false,
    val agyError: String? = null,
    val provider: ProviderProfile? = null,
    /** P2 (RV-P M1): the provider's models as last discovered from its API ([AppUiState.discoveredModels]); no hardcoded list. */
    val providerModels: List<DiscoveredModel> = emptyList(),
    val providerLoading: Boolean = false,
    val providerError: String? = null,
    val outlawKeys: List<ProviderKey> = emptyList(),
    /** Critic F4 R2 S-4: Antigravity's Gemini key, which an Outlaw run falls back to when no own key works. */
    val outlawSharedGemini: Boolean = false,
)

internal fun pickerActionOf(row: EngineRowState): PickerAction = when {
    row.id.agent == null -> PickerAction.MANAGE
    !row.builtIn && !row.installed -> PickerAction.INSTALL
    // F2: a saved Cursor / Copilot token not tried yet is usable (trying it is how it gets checked).
    row.connection == EngineConnection.CONNECTED || row.connection == EngineConnection.NOT_APPLICABLE || row.connection == EngineConnection.KEY_SAVED -> PickerAction.USE
    else -> PickerAction.CONNECT
}

/** The provider's catalog with the profile's own model first when the catalog does not list it (a custom id). */
internal fun providerPickerModels(provider: ProviderProfile, catalog: List<DiscoveredModel>): List<PickerModel> {
    val listed = catalog.distinctBy { it.id }.map { PickerModel(it.id, it.displayName) }
    val own = provider.model.trim()
    return if (own.isBlank() || listed.any { it.id == own }) listed else listOf(PickerModel(own, own)) + listed
}

fun buildPickerState(inputs: PickerInputs): PickerState {
    val active = EngineId.of(inputs.agentKind)
    val engines = inputs.rows.map { row ->
        PickerEngine(row.id, row.id == active, row.connection, pickerActionOf(row), row.preview)
    }
    val body: PickerBody = when (active) {
        EngineId.ANTIGRAVITY -> PickerBody.Antigravity(
            families = groupModels(inputs.agyModels).size,
            selected = inputs.agyModel,
            loading = inputs.agyLoading,
            error = inputs.agyError,
        )
        EngineId.CLAUDE_CODE, EngineId.DEEPSEEK -> inputs.provider?.let {
            PickerBody.Provider(
                providerPickerModels(it, inputs.providerModels),
                it.model.trim(),
                discovered = inputs.providerModels.isNotEmpty(),
                loading = inputs.providerLoading,
                error = inputs.providerError,
            )
        } ?: PickerBody.Provider(emptyList(), "")
        EngineId.OUTLAW -> PickerBody.Outlaw(
            inputs.outlawKeys.filter { it.status != KeyStatus.INVALID },
            sharedGemini = inputs.outlawSharedGemini,
        )
        else -> PickerBody.Managed(active)
    }
    return PickerState(engines, active, body)
}

/**
 * P2 (RV-P M1): the picker's inputs from the app state, shared by the composer's picker and « Moteurs ». The Claude Code /
 * DeepSeek models are the provider's list as last discovered from its API and persisted per provider; when nothing was
 * discovered yet the list is empty (with « Actualiser »), never the upstream hardcoded catalog.
 */
fun pickerInputsFor(
    state: com.jarves.mh.ui.AppUiState,
    rows: List<EngineRowState>,
    outlawKeys: List<ProviderKey>,
    outlawSharedGemini: Boolean = false,
): PickerInputs = PickerInputs(
    rows = rows,
    agentKind = state.agentKind,
    agyModels = state.antigravityModels,
    agyModel = state.antigravityModel,
    agyLoading = state.antigravityModelsLoading,
    agyError = state.antigravityModelsError,
    provider = state.provider,
    providerModels = state.discoveredModels[state.provider.kind].orEmpty(),
    providerLoading = state.providerModelsLoading,
    providerError = state.providerModelsError,
    outlawKeys = outlawKeys,
    outlawSharedGemini = outlawSharedGemini,
)
