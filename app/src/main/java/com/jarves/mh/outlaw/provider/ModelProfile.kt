package com.jarves.mh.outlaw.provider

import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.ToolSpec

/**
 * Model-native profiles (NATIVE_HARNESS.md §7.3, lane HX0b; ROOT 22:31Z « use models the way the labs' own harnesses do »).
 *
 * A [ModelProfile] says how Outlaw talks to one model family: which wire/tool dialect it was trained on, which edit tool
 * it handles best, its system prompt (built by H2 from that lab's published prompting guide), how the prompt prefix is
 * cached on 4G, how much thinking each kind of task gets, and whether parallel tool calls and structured outputs are used.
 * The loop (H1) stays provider-neutral: it asks [ModelProfiles.profileFor] once per run and [ModelProfile.shape] once per
 * step; the codec (H2) reads [RequestShape] to put the right fields on the wire. The eval bench (HB) tunes profiles and
 * may only replace one when [TuningRule.keeps] says the score rose. Pure Kotlin: no Android, no JSON, no network.
 */

/** The request/stream format a profile speaks on the wire (H2 owns one codec per value). */
enum class ToolDialect {
    /** Messages API: tool_use / tool_result blocks, input_json_delta, cache_control breakpoints, thinking blocks. */
    ANTHROPIC_MESSAGES,
    /** Responses API: function_call / function_call_output items, built-in apply_patch, reasoning.effort, prompt_cache_key. */
    OPENAI_RESPONSES,
    /** generateContent: functionDeclarations, functionCall / functionResponse parts, thinkingConfig, cachedContents. */
    GEMINI_FUNCTIONS,
    /** chat/completions with tools[].function (DeepSeek, OpenRouter, any OpenAI-compatible base URL). */
    OPENAI_CHAT_COMPAT;

    companion object {
        /** The dialect a provider's own API speaks natively (a profile may override it, e.g. OpenRouter → a Claude model). */
        fun nativeFor(provider: ProviderId): ToolDialect = when (provider) {
            ProviderId.ANTHROPIC -> ANTHROPIC_MESSAGES
            ProviderId.OPENAI -> OPENAI_RESPONSES
            ProviderId.GEMINI -> GEMINI_FUNCTIONS
            ProviderId.DEEPSEEK, ProviderId.OPENROUTER, ProviderId.META, ProviderId.OPENAI_COMPATIBLE -> OPENAI_CHAT_COMPAT
        }
    }
}

/** The file-editing tool shape a model handles best. The neutral tools (H3) are exposed under this shape's names. */
enum class EditStyle {
    /** Claude text editor: view / create / str_replace(old_str, new_str) / insert. */
    STR_REPLACE,
    /** Codex: one apply_patch call carrying a V4A patch (*** Begin Patch … *** End Patch), several files at once. */
    APPLY_PATCH,
    /** Gemini CLI / generic: replace(file_path, old_string, new_string) + write_file. */
    OLD_NEW_STRING,
}

/** How the stable prompt prefix (system + tools + project memory) is reused across steps, to spend less 4G data and quota. */
enum class CacheStrategy {
    /** Explicit cache_control breakpoints (Anthropic; also OpenRouter → Anthropic models). */
    EXPLICIT_BREAKPOINTS,
    /** Automatic prefix cache, steered with a stable key (OpenAI prompt_cache_key). */
    IMPLICIT_KEYED,
    /** Automatic prefix cache, nothing to send (Gemini implicit, DeepSeek disk cache). */
    IMPLICIT,
    /** A server-side cached-content handle created once per run (Gemini cachedContents), when the prefix is big enough. */
    EXPLICIT_HANDLE,
    NONE,
}

/** What a step is for: the profile picks the thinking budget (and later, the bench may pick the model) per kind. */
enum class TaskKind { CHAT, EXPLORE, PLAN, EDIT, DEBUG, VERIFY, CRITIC, SUMMARIZE }

/**
 * Thinking for one step. [effort] is the provider word (minimal | low | medium | high) for Responses/Gemini levels;
 * [budgetTokens] is used where the provider takes a token budget (Anthropic budget_tokens, Gemini thinkingBudget).
 * Both null = thinking off.
 */
data class ThinkingSetting(val effort: String?, val budgetTokens: Int? = null) {
    companion object {
        val OFF = ThinkingSetting(null, null)
    }
}

/** What the codec must put on the wire for one step, beyond the neutral [ModelRequest] content. */
data class RequestShape(
    val profileId: String? = null,
    val dialect: ToolDialect? = null,
    val cache: CacheStrategy = CacheStrategy.NONE,
    /** Stable per project+profile, so the provider routes repeat prefixes to the same cache (OpenAI prompt_cache_key). */
    val cacheKey: String? = null,
    /** Message index after which the prefix is stable (EXPLICIT_BREAKPOINTS places its marks up to here). */
    val cacheablePrefixMessages: Int = 0,
    val thinking: ThinkingSetting = ThinkingSetting.OFF,
    val parallelToolCalls: Boolean = false,
    /** JSON Schema text the final answer must follow (structured outputs), or null for free text. */
    val responseSchema: String? = null,
) {
    companion object {
        val DEFAULT = RequestShape()
    }
}

/** One model family's tuned way of being used. [version] grows each time the bench keeps a change (for 1-tap rollback). */
data class ModelProfile(
    val id: String,
    val version: Int,
    val provider: ProviderId,
    /** Model ids this profile serves, by prefix ("gemini-3", "claude-", "deepseek-"); "" = the provider default. */
    val modelPrefixes: List<String>,
    val dialect: ToolDialect,
    val editStyle: EditStyle,
    /** The base system prompt (role, tone, tool rules); project memory and the map are appended by the context manager. */
    val systemPrompt: String,
    /** The published guides [systemPrompt] was written from (cited in the profile file and the « Ce qu'Outlaw a appris » screen). */
    val promptSources: List<String>,
    val cache: CacheStrategy,
    val thinkingByTask: Map<TaskKind, ThinkingSetting>,
    val parallelToolCalls: Boolean,
    val structuredOutputs: Boolean,
    /** Neutral tool name → the name this model was trained on (edit_file → str_replace_based_edit_tool, …). */
    val toolNames: Map<String, String> = emptyMap(),
) {
    fun serves(model: String): Boolean = modelPrefixes.any { it.isEmpty() || model.startsWith(it) }

    fun thinkingFor(task: TaskKind): ThinkingSetting = thinkingByTask[task] ?: ThinkingSetting.OFF

    /** The name the model sees for a neutral tool. */
    fun wireName(tool: ToolSpec): String = toolNames[tool.name] ?: tool.name

    /**
     * Shapes one step's request. The system prompt is this profile's text followed by [projectContext] in a fixed
     * order with no timestamps, so the prefix is byte-identical across steps and caches. [schema] is honoured only
     * when the profile supports structured outputs.
     */
    fun shape(request: ModelRequest, task: TaskKind, projectContext: String, cacheKey: String?, schema: String? = null): ModelRequest {
        val thinking = thinkingFor(task)
        val system = if (projectContext.isEmpty()) systemPrompt else systemPrompt + "\n\n" + projectContext
        return request.copy(
            system = system,
            effort = thinking.effort,
            shape = RequestShape(
                profileId = "$id@$version",
                dialect = dialect,
                cache = cache,
                cacheKey = if (cache == CacheStrategy.NONE) null else cacheKey,
                cacheablePrefixMessages = (request.messages.size - 1).coerceAtLeast(0),
                thinking = thinking,
                parallelToolCalls = parallelToolCalls,
                responseSchema = if (structuredOutputs) schema else null,
            ),
        )
    }
}

/** The registry the loop reads (H2 implements it over shipped defaults + the bench's kept versions). */
interface ModelProfiles {
    /** The most specific profile for [config] (longest matching prefix), else the provider default; never null. */
    fun profileFor(config: ProviderConfig): ModelProfile
    /** Every version kept so far for [profileId], oldest first (« Ce qu'Outlaw a appris », rollback in 1 tap). */
    fun history(profileId: String): List<ModelProfile>
    /** Makes [version] the active one again (rollback); false when that version is unknown. */
    suspend fun activate(profileId: String, version: Int): Boolean
}

/** One bench run of a profile over the phone task set (HB). [passed] per task id; [megabytes] = 4G data used. */
data class EvalScore(
    val profileId: String,
    val version: Int,
    val passed: Map<String, Boolean>,
    val megabytes: Double,
    val tokens: Long,
) {
    val passRate: Double get() = if (passed.isEmpty()) 0.0 else passed.values.count { it }.toDouble() / passed.size
}

/**
 * The bench's acceptance rule (H-e): a candidate profile replaces the current one only when, on the SAME task set and
 * without losing any [mustKeep] task the current one passes, it passes strictly more tasks — or it passes exactly the
 * same tasks while using at least [dataSavingRatio] less 4G data. Anything else (a tie, a swap of passed tasks, fewer
 * passes) keeps the current profile.
 */
object TuningRule {
    fun keeps(current: EvalScore, candidate: EvalScore, mustKeep: Set<String> = emptySet(), dataSavingRatio: Double = 0.15): Boolean {
        if (current.passed.keys != candidate.passed.keys || current.passed.isEmpty()) return false
        val lost = current.passed.filter { it.value && candidate.passed[it.key] != true }.keys
        if (lost.any { it in mustKeep }) return false
        val cur = current.passed.values.count { it }
        val cand = candidate.passed.values.count { it }
        if (cand > cur) return true
        if (cand == cur && lost.isEmpty() && current.megabytes > 0.0) {
            return candidate.megabytes <= current.megabytes * (1.0 - dataSavingRatio)
        }
        return false
    }
}
