package com.jarves.mh.runtime

/**
 * Lane B: the DeepSeek Harness (dsh) bridge's failures as typed values. The bridge reports `message` (also kept in logs and
 * transcripts) and [com.jarves.mh.ui.AgentTurnReducer] matches the enum constant, never a copied English sentence,
 * so a wording change here cannot silently drop the translation.
 */
enum class DshFailure(val message: String) {
    STOPPED_BEFORE_PROMPT("DeepSeek Harness stopped before processing the prompt"),
    NO_KEY("No API key reached DeepSeek Harness. Re-save the provider key in Settings."),
    COULD_NOT_START("DeepSeek Harness could not start."),
    UNSPECIFIED("DeepSeek Harness reported an unspecified error"),
    TURN_FAILED("DeepSeek Harness turn failed"),
    BLOCKED("DeepSeek Harness was blocked from completing the task"),
    NOT_INSTALLED("DeepSeek Harness is not installed. Open Settings → Coding agent to install it."),
    CLAUDE_UNSUPPORTED("Claude subscription login is not supported by DeepSeek Harness. Pick a key-based provider in Settings."),
    OVERSIZED("DeepSeek Harness sent an oversized response"),
    AUTO_ONLY("DeepSeek Harness never asks before acting, so it only runs in projects set to \"Auto\".");

    companion object {
        fun fromMessage(message: String): DshFailure? = entries.firstOrNull { it.message == message.trim() }
    }
}
