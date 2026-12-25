package com.jarves.mh.outlaw.profile

import com.jarves.mh.outlaw.provider.CacheStrategy
import com.jarves.mh.outlaw.provider.EditStyle
import com.jarves.mh.outlaw.provider.ModelProfile
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.TaskKind
import com.jarves.mh.outlaw.provider.ThinkingSetting
import com.jarves.mh.outlaw.provider.ToolDialect

/**
 * The shipped model-native profiles (NATIVE_HARNESS §7.3), version 1 of each, « non mesuré » until the bench (HB) runs
 * them with the person's keys. Each prompt lives in `assets/outlaw/prompts/<id>.md`, written by Outlaw from the lab's
 * public prompting guide cited in [ModelProfile.promptSources] (never copied from a proprietary harness).
 *
 * Neutral tool names and argument schemas are H3's ([ToolWireNames] mirrors them): read_file, list_dir, glob, grep,
 * write_file, and one edit tool per [EditStyle] (str_replace_editor / apply_patch / edit_file), delete_file, shell, git_*,
 * web_fetch, web_search. [ModelProfile.toolNames] renames them to what each family was trained on (exactly
 * [ToolWireNames.forStyle]); the codecs translate both ways.
 */
object Profiles {
    private fun t(effort: String?, budget: Int?) = ThinkingSetting(effort, budget)

    /** Claude: str_replace_based_edit_tool + bash, explicit cache breakpoints, budget_tokens per task. */
    fun claude(prompt: String) = ModelProfile(
        id = "claude",
        version = 1,
        provider = ProviderId.ANTHROPIC,
        modelPrefixes = listOf("", "claude-"),
        dialect = ToolDialect.ANTHROPIC_MESSAGES,
        editStyle = EditStyle.STR_REPLACE,
        systemPrompt = prompt,
        promptSources = listOf(
            "https://docs.claude.com/en/docs/build-with-claude/prompt-engineering/claude-prompting-best-practices",
            "https://docs.claude.com/en/docs/agents-and-tools/tool-use/text-editor-tool",
            "https://docs.claude.com/en/docs/build-with-claude/prompt-caching",
            "https://docs.claude.com/en/docs/build-with-claude/extended-thinking",
        ),
        cache = CacheStrategy.EXPLICIT_BREAKPOINTS,
        thinkingByTask = mapOf(
            TaskKind.CHAT to ThinkingSetting.OFF,
            TaskKind.EXPLORE to t("low", 2_048),
            TaskKind.EDIT to t("low", 4_096),
            TaskKind.PLAN to t("high", 16_384),
            TaskKind.DEBUG to t("high", 16_384),
            TaskKind.CRITIC to t("medium", 8_192),
            TaskKind.VERIFY to t("low", 2_048),
            TaskKind.SUMMARIZE to ThinkingSetting.OFF,
        ),
        parallelToolCalls = true,
        structuredOutputs = true,
        toolNames = CLAUDE_TOOLS,
    )

    /** Codex / GPT-5: built-in apply_patch + shell, prompt_cache_key, reasoning.effort per task, strict json_schema. */
    fun codex(prompt: String) = ModelProfile(
        id = "codex",
        version = 1,
        provider = ProviderId.OPENAI,
        modelPrefixes = listOf("", "gpt-5", "o3", "o4", "codex"),
        dialect = ToolDialect.OPENAI_RESPONSES,
        editStyle = EditStyle.APPLY_PATCH,
        systemPrompt = prompt,
        promptSources = listOf(
            "https://cookbook.openai.com/examples/gpt-5/gpt-5_prompting_guide",
            "https://platform.openai.com/docs/guides/tools-apply-patch",
            "https://platform.openai.com/docs/guides/prompt-caching",
            "https://platform.openai.com/docs/guides/structured-outputs",
        ),
        cache = CacheStrategy.IMPLICIT_KEYED,
        thinkingByTask = mapOf(
            TaskKind.CHAT to t("minimal", null),
            TaskKind.EXPLORE to t("low", null),
            TaskKind.EDIT to t("medium", null),
            TaskKind.PLAN to t("high", null),
            TaskKind.DEBUG to t("high", null),
            TaskKind.CRITIC to t("medium", null),
            TaskKind.VERIFY to t("low", null),
            TaskKind.SUMMARIZE to t("low", null),
        ),
        parallelToolCalls = true,
        structuredOutputs = true,
        toolNames = CODEX_TOOLS,
    )

    /** Gemini: Gemini CLI tool names, implicit cache (explicit cachedContents on long runs), thinkingLevel/Budget per task. */
    fun gemini(prompt: String) = ModelProfile(
        id = "gemini",
        version = 1,
        provider = ProviderId.GEMINI,
        modelPrefixes = listOf("", "gemini-"),
        dialect = ToolDialect.GEMINI_FUNCTIONS,
        editStyle = EditStyle.OLD_NEW_STRING,
        systemPrompt = prompt,
        promptSources = listOf(
            "https://ai.google.dev/gemini-api/docs/prompting-strategies",
            "https://ai.google.dev/gemini-api/docs/function-calling",
            "https://ai.google.dev/gemini-api/docs/caching",
            "https://ai.google.dev/gemini-api/docs/thinking",
        ),
        cache = CacheStrategy.EXPLICIT_HANDLE,
        thinkingByTask = GEMINI_THINKING,
        parallelToolCalls = true,
        structuredOutputs = true,
        toolNames = GEMINI_TOOLS,
    )

    /** DeepSeek: chat-compatible, stable prefix for its disk KV cache; reasoner model chosen by routing for PLAN/DEBUG. */
    fun deepseek(prompt: String) = ModelProfile(
        id = "deepseek",
        version = 1,
        provider = ProviderId.DEEPSEEK,
        modelPrefixes = listOf("", "deepseek-"),
        dialect = ToolDialect.OPENAI_CHAT_COMPAT,
        editStyle = EditStyle.OLD_NEW_STRING,
        systemPrompt = prompt,
        promptSources = listOf("https://api-docs.deepseek.com/guides/function_calling", "https://api-docs.deepseek.com/guides/kv_cache"),
        cache = CacheStrategy.IMPLICIT,
        thinkingByTask = emptyMap(),
        parallelToolCalls = true,
        structuredOutputs = true,
        toolNames = GEMINI_TOOLS,
    )

    /** OpenRouter default (unknown family): chat-compatible, reasoning effort passed through. */
    fun openRouter(prompt: String) = ModelProfile(
        id = "openrouter",
        version = 1,
        provider = ProviderId.OPENROUTER,
        modelPrefixes = listOf(""),
        dialect = ToolDialect.OPENAI_CHAT_COMPAT,
        editStyle = EditStyle.OLD_NEW_STRING,
        systemPrompt = prompt,
        promptSources = listOf("https://openrouter.ai/docs/guides/best-practices/prompt-caching", "https://openrouter.ai/docs/use-cases/reasoning-tokens"),
        cache = CacheStrategy.IMPLICIT,
        thinkingByTask = mapOf(TaskKind.PLAN to t("high", null), TaskKind.DEBUG to t("high", null), TaskKind.EDIT to t("medium", null)),
        parallelToolCalls = true,
        structuredOutputs = false,
        toolNames = GEMINI_TOOLS,
    )

    /** OpenRouter → Anthropic models: Claude's prompt and tool names, cache_control on the system part. */
    fun openRouterClaude(prompt: String) = claude(prompt).copy(
        id = "openrouter-claude",
        provider = ProviderId.OPENROUTER,
        modelPrefixes = listOf("anthropic/"),
        dialect = ToolDialect.OPENAI_CHAT_COMPAT,
    )

    /** OpenRouter → Google models: Gemini's prompt and tool names over the chat wire. */
    fun openRouterGemini(prompt: String) = gemini(prompt).copy(
        id = "openrouter-gemini",
        provider = ProviderId.OPENROUTER,
        modelPrefixes = listOf("google/"),
        dialect = ToolDialect.OPENAI_CHAT_COMPAT,
        cache = CacheStrategy.IMPLICIT,
    )

    /** Any OpenAI-compatible base URL: the safe default (one tool at a time, no thinking, no schema). */
    fun generic(prompt: String) = ModelProfile(
        id = "generic",
        version = 1,
        provider = ProviderId.OPENAI_COMPATIBLE,
        modelPrefixes = listOf(""),
        dialect = ToolDialect.OPENAI_CHAT_COMPAT,
        editStyle = EditStyle.OLD_NEW_STRING,
        systemPrompt = prompt,
        promptSources = listOf("https://platform.openai.com/docs/guides/function-calling"),
        cache = CacheStrategy.NONE,
        thinkingByTask = emptyMap(),
        parallelToolCalls = false,
        structuredOutputs = false,
        toolNames = GEMINI_TOOLS,
    )

    val CLAUDE_TOOLS = ToolWireNames.forStyle(EditStyle.STR_REPLACE)

    val CODEX_TOOLS = ToolWireNames.forStyle(EditStyle.APPLY_PATCH)

    val GEMINI_TOOLS = ToolWireNames.forStyle(EditStyle.OLD_NEW_STRING)

    val GEMINI_THINKING = mapOf(
        TaskKind.CHAT to ThinkingSetting("minimal", 0),
        TaskKind.EXPLORE to ThinkingSetting("low", 1_024),
        TaskKind.EDIT to ThinkingSetting("medium", 4_096),
        TaskKind.PLAN to ThinkingSetting("high", 16_384),
        TaskKind.DEBUG to ThinkingSetting("high", 16_384),
        TaskKind.CRITIC to ThinkingSetting("medium", 8_192),
        TaskKind.VERIFY to ThinkingSetting("low", 1_024),
        TaskKind.SUMMARIZE to ThinkingSetting("minimal", 0),
    )

    /** Prompt file per profile id (assets/outlaw/prompts/<file>.md). */
    fun promptFile(profileId: String): String = when (profileId) {
        "openrouter-claude" -> "claude"
        "openrouter-gemini" -> "gemini"
        "openrouter" -> "generic"
        else -> profileId
    }

    /** All shipped defaults, prompts read through [prompt] (asset text with its source comment stripped). */
    fun defaults(prompt: (String) -> String): List<ModelProfile> {
        fun p(id: String) = prompt(promptFile(id))
        return listOf(
            gemini(p("gemini")),
            deepseek(p("deepseek")),
            claude(p("claude")),
            codex(p("codex")),
            openRouter(p("openrouter")),
            openRouterClaude(p("openrouter-claude")),
            openRouterGemini(p("openrouter-gemini")),
            generic(p("generic")),
        )
    }
}
