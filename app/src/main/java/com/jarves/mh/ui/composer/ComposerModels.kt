package com.jarves.mh.ui.composer

import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.ui.engines.EngineId

/**
 * Lane P: what the composer's engine chip says for an engine other than Antigravity (agy keeps its model + effort + mode
 * pill). The brand of the engine new chats run on, with the provider profile's model for Claude Code / DeepSeek —
 * the model the run really sends. Null only for an engine that is not a chat engine.
 */
fun composerEngineLabel(agentKind: AgentKind, provider: ProviderProfile?): String? {
    val engine = EngineId.entries.firstOrNull { it.agent == agentKind } ?: return null
    val model = provider?.model?.trim().orEmpty()
    return when (engine) {
        EngineId.CLAUDE_CODE, EngineId.DEEPSEEK -> if (model.isBlank()) engine.brand else "${engine.brand} · $model"
        else -> engine.brand
    }
}
