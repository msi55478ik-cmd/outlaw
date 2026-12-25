package com.jarves.mh.model

import java.time.Instant
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import kotlin.random.Random

enum class ProviderProtocol { CLAUDE_LOGIN, ANTHROPIC, ANTHROPIC_GATEWAY, OPENROUTER, OPENAI_RESPONSES, OPENAI_CHAT }

enum class ProviderKind(
    val title: String,
    val subtitle: String,
    val protocol: ProviderProtocol,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val experimental: Boolean = false,
    val fixedBaseUrl: Boolean = false,
    val fixedProtocol: Boolean = false,
) {
    CLAUDE("Claude subscription", "Pro, Max, Team or Enterprise", ProviderProtocol.CLAUDE_LOGIN, "", "default"),
    ANTHROPIC("Anthropic API", "Usage billed through Console", ProviderProtocol.ANTHROPIC, "https://api.anthropic.com", "claude-sonnet-4-6"),
    LLM_ROUTER("OpenRouter", "Use your OpenRouter API key", ProviderProtocol.OPENROUTER, "https://openrouter.ai/api", "~anthropic/claude-sonnet-latest"),
    DEEPSEEK("DeepSeek", "Use your DeepSeek API key", ProviderProtocol.ANTHROPIC_GATEWAY, "https://api.deepseek.com/anthropic", "deepseek-v4-flash"),
    KIMI("Kimi", "Anthropic-compatible endpoint", ProviderProtocol.ANTHROPIC_GATEWAY, "https://api.moonshot.ai/anthropic", "kimi-k2.6", true),
    OPENCODE_ZEN(
        "OpenCode Zen",
        "Models through the OpenCode Zen gateway",
        ProviderProtocol.OPENAI_RESPONSES,
        "https://opencode.ai/zen/v1",
        "deepseek-v4-flash",
        fixedBaseUrl = true,
        fixedProtocol = true,
    ),
    NVIDIA_NIM(
        "NVIDIA NIM",
        "OpenAI-compatible models hosted by NVIDIA",
        ProviderProtocol.OPENAI_CHAT,
        "https://integrate.api.nvidia.com/v1",
        "qwen/qwen2.5-coder-32b-instruct",
        fixedBaseUrl = true,
        fixedProtocol = true,
    ),
    CUSTOM("Custom API", "Anthropic-compatible endpoint", ProviderProtocol.ANTHROPIC_GATEWAY, "", "", true),
}

/**
 * Coding agent engine installed in the private Linux runtime.
 * Each coding agent is installed independently on demand over the shared Core runtime.
 */
enum class AgentKind(
    val stableId: String,
    val title: String,
    val subtitle: String,
    val downloadNote: String,
    /**
     * 0.6 preview engine (driven through ACP, real-account checks still open): offered in Settings → Coding agent,
     * not in the first-run setup list.
     */
    val preview: Boolean = false,
) {
    CLAUDE_CODE(
        "claude-code",
        "Claude Code",
        "Anthropic's coding agent · broad provider support",
        "71.8 MB",
    ),
    DEEPSEEK_HARNESS(
        "deepseek-harness",
        "DeepSeek Harness",
        "Official DeepSeek coding agent · API-key providers",
        "26.5 MB",
    ),
    ANTIGRAVITY(
        "antigravity",
        "Antigravity CLI",
        "Google's official coding agent · Google account",
        "39.9 MB",
    ),
    CURSOR(
        "cursor",
        "Cursor",
        "Cursor's coding agent · Cursor account",
        "182 MB",
        preview = true,
    ),
    COPILOT(
        "github-copilot",
        "GitHub Copilot CLI",
        "GitHub's coding agent · GitHub account",
        "118 MB",
        preview = true,
    ),
    /**
     * Outlaw's own native engine (NATIVE_HARNESS §14, lane H1b): Outlaw's agent loop with the person's API keys (Gemini first),
     * Outlaw's tools and the « Demander » approvals. Nothing to download; it needs the Linux env for the approval broker,
     * the shell and git. Appended last (append-only enum); the pickers put it first.
     */
    OUTLAW(
        "outlaw",
        "Outlaw",
        "Outlaw's own engine · your API keys (Gemini, DeepSeek…)",
        "0 MB",
    ),
    /** v2e: Hermes Agent (NousResearch, MIT) through ACP (`hermes acp`); « expérimental » (see AcpEnginesB2). */
    HERMES_AGENT(
        "hermes-agent",
        "Hermes Agent",
        "Nous Research's agent · OpenRouter key",
        "",
        preview = true,
    ),
    /** v2e: OpenClaw (MIT) through ACP (`openclaw acp` + its loopback Gateway); « expérimental » (see AcpEnginesB2). */
    OPENCLAW(
        "openclaw",
        "OpenClaw",
        "OpenClaw's agent · OpenRouter key",
        "",
        preview = true,
    ),
    /**
     * v22-gem: Google's Gemini CLI through ACP (`gemini --acp`, see AcpEngineGemini); Gemini API key from the Coffre.
     * « expérimental » until a phone run (arm64 PRoot) is done.
     */
    GEMINI_CLI(
        "gemini-cli",
        "Gemini CLI",
        "Google's open-source coding agent · Gemini API key",
        "21 MB",
        preview = true,
    ),
    /**
     * 0.2.1: OpenAI's Codex CLI through ACP (codex-acp, see AcpEngineCodex); ChatGPT sign-in by code or an OpenAI key.
     * « expérimental » until a phone run (arm64 PRoot) is done.
     */
    CODEX(
        "codex",
        "Codex",
        "OpenAI's coding agent · ChatGPT account or OpenAI key",
        "",
        preview = true,
    ),
    ;

    companion object {
        fun fromStored(value: String?): AgentKind = entries.firstOrNull {
            it.stableId == value || it.name == value
        } ?: CLAUDE_CODE

        /** The engines the first-run setup offers (preview engines live in Settings → Coding agent). */
        val firstRunChoices: List<AgentKind> get() = entries.filterNot { it.preview }.sortedBy { if (it == OUTLAW) 0 else 1 }
    }
}

/** Provider kinds usable with [AgentKind.DEEPSEEK_HARNESS]. Claude OAuth login has no dsh equivalent. */
val DEEPSEEK_HARNESS_PROVIDERS: Set<ProviderKind> = setOf(
    ProviderKind.DEEPSEEK,
    ProviderKind.ANTHROPIC,
    ProviderKind.LLM_ROUTER,
    ProviderKind.KIMI,
    ProviderKind.OPENCODE_ZEN,
    ProviderKind.NVIDIA_NIM,
    ProviderKind.CUSTOM,
)

val DSH_PROTOCOL_PROVIDERS: Set<ProviderKind> = setOf(
    ProviderKind.KIMI,
    ProviderKind.OPENCODE_ZEN,
    ProviderKind.NVIDIA_NIM,
    ProviderKind.CUSTOM,
)

fun defaultDshApiForProvider(kind: ProviderKind): String = when (kind) {
    ProviderKind.OPENCODE_ZEN -> "openai-responses"
    ProviderKind.NVIDIA_NIM -> "openai-completions"
    else -> "anthropic-messages"
}

/**
 * Best-effort protocol choice for a user-entered custom gateway URL.
 * The picker remains editable because a URL alone cannot prove a gateway's wire format.
 */
fun inferredDshApiForUrl(baseUrl: String): String {
    val normalized = baseUrl.trim().trimEnd('/').lowercase(Locale.ROOT)
    return when {
        normalized.endsWith("/responses") -> "openai-responses"
        "/anthropic" in normalized || "api.anthropic.com" in normalized -> "anthropic-messages"
        normalized.endsWith("/v1") -> "openai-completions"
        else -> "anthropic-messages"
    }
}

/** Resolves the protocol DeepSeek Harness will actually use for this saved profile. */
fun providerProtocolForAgent(profile: ProviderProfile, agent: AgentKind): ProviderProtocol {
    if (agent != AgentKind.DEEPSEEK_HARNESS || profile.kind !in DSH_PROTOCOL_PROVIDERS) {
        return profile.kind.protocol
    }
    val api = if (profile.kind.fixedProtocol) defaultDshApiForProvider(profile.kind) else profile.dshApi
    return when (api) {
        "openai-completions" -> ProviderProtocol.OPENAI_CHAT
        "openai-responses" -> ProviderProtocol.OPENAI_RESPONSES
        else -> ProviderProtocol.ANTHROPIC_GATEWAY
    }
}

/** Provider choices shown for the selected coding agent. */
fun providersForAgent(agent: AgentKind): List<ProviderKind> = when (agent) {
    AgentKind.DEEPSEEK_HARNESS -> ProviderKind.entries.filter { it in DEEPSEEK_HARNESS_PROVIDERS }
    AgentKind.CLAUDE_CODE -> ProviderKind.entries.filterNot { it == ProviderKind.OPENCODE_ZEN }
    AgentKind.ANTIGRAVITY -> emptyList()
    // ACP engines sign in with their own account (login or saved token); no provider picker.
    AgentKind.CURSOR, AgentKind.COPILOT, AgentKind.HERMES_AGENT, AgentKind.OPENCLAW, AgentKind.GEMINI_CLI, AgentKind.CODEX -> emptyList()
    // The native engine reads its own key store (« Clés » card in Settings → Coding agent), not the 0.5 provider profiles.
    AgentKind.OUTLAW -> emptyList()
}

data class ProviderProfile(
    val kind: ProviderKind,
    val baseUrl: String = kind.defaultBaseUrl,
    val model: String = kind.defaultModel,
    val hasSecret: Boolean = false,
    /** dsh custom-route wire protocol for CUSTOM: anthropic-messages | openai-completions | openai-responses. */
    val dshApi: String = defaultDshApiForProvider(kind),
    /** Comma-separated OpenRouter provider slugs, tried in order. Blank keeps automatic routing. */
    val openRouterProviderOrder: String = "",
    /** Whether OpenRouter may use providers outside [openRouterProviderOrder]. */
    val openRouterAllowFallbacks: Boolean = true,
) {
    /** Effective base URL: fixed kinds always resolve to their constant, ignoring stored drift. */
    val resolvedBaseUrl: String get() = if (kind.fixedBaseUrl) kind.defaultBaseUrl else baseUrl

    val openRouterProviders: List<String>
        get() = openRouterProviderOrder.split(',')
            .map(String::trim)
            .filter(String::isNotBlank)
            .distinct()
}

enum class ProjectKind { PROJECT, QUICK_PROJECT }

enum class ProjectType { GENERAL, ANDROID }

enum class AndroidTemplate(val label: String) {
    COMPOSE("Jetpack Compose"),
    XML("Kotlin + XML"),
}

data class Project(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String,
    val language: String,
    val slug: String = projectSlug(name),
    val rootPath: String = "",
    val updatedAtMillis: Long = System.currentTimeMillis(),
    val kind: ProjectKind = ProjectKind.PROJECT,
    val type: ProjectType = ProjectType.GENERAL,
    val androidTemplate: AndroidTemplate? = null,
) {
    val formattedUpdatedAt: String
        get() {
            val diff = System.currentTimeMillis() - updatedAtMillis
            val seconds = diff / 1000
            val minutes = seconds / 60
            val hours = minutes / 60
            val days = hours / 24

            return when {
                diff < 0 || seconds < 60 -> "Just now"
                minutes < 60 -> "${minutes}m ago"
                hours < 24 -> "${hours}h ago"
                days == 1L -> "Yesterday"
                days < 7 -> "${days}d ago"
                else -> {
                    val sdf = java.text.SimpleDateFormat("MMM d", java.util.Locale.getDefault())
                    sdf.format(java.util.Date(updatedAtMillis))
                }
            }
        }
}

fun projectSlug(name: String): String {
    val ascii = Normalizer.normalize(name, Normalizer.Form.NFKD)
        .replace(Regex("\\p{M}+"), "")
        .lowercase(Locale.US)
        .replace(Regex("[^a-z0-9]+"), "-")
        .trim('-')
        .take(48)
        .trimEnd('-')
    return ascii.ifBlank { "project" }
}

data class QuickChatIdentity(val displayName: String, val slug: String)

fun generateQuickChatIdentity(usedSlugs: Set<String>, random: Random = Random.Default): QuickChatIdentity {
    val adjectives = listOf("bright", "calm", "clever", "curious", "gentle", "nimble", "quiet", "swift", "wise", "bold")
    val pioneers = listOf("turing", "lovelace", "hopper", "tesla", "curie", "ramanujan", "bose", "kalam", "faraday", "darwin")
    repeat(20) {
        val base = "${adjectives.random(random)}-${pioneers.random(random)}"
        if (base !in usedSlugs) return QuickChatIdentity(base.toDisplayName(), base)
    }
    val base = "${adjectives.random(random)}-${pioneers.random(random)}"
    val slug = generateSequence(2) { it + 1 }.map { "$base-$it" }.first { it !in usedSlugs }
    return QuickChatIdentity(slug.toDisplayName(), slug)
}

private fun String.toDisplayName(): String = split('-').joinToString(" ") { word ->
    word.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
}

data class WorkspaceEntry(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val depth: Int,
    val sizeBytes: Long = 0,
    /** Null until the directory's direct children have been counted off the UI thread. */
    val childCount: Int? = null,
    /** Last modification (epoch ms), 0 when unknown; shown as "1,8 ko · il y a 2 h" in Files. */
    val modifiedMillis: Long = 0,
)

enum class RiskLevel { SAFE, REVIEW, HIGH }

/**
 * Optional development toolchains the user can pick during onboarding.
 * Node.js, npm, Git, and Claude Code itself are always installed because the
 * agent runtime depends on them; these stacks add heavier extras on demand.
 */
enum class DevStack(
    val label: String,
    val description: String,
    val installsSummary: String,
) {
    WEB(
        "Web (JavaScript / TypeScript)",
        "Websites and web apps with HTML, CSS, and JS frameworks.",
        "Node.js and npm (already included)",
    ),
    PYTHON(
        "Python",
        "Scripts, automation, data work, and Python backends.",
        "python3, pip, venv, and build tools",
    ),
    ANDROID(
        "Android (Java / Kotlin)",
        "Build Android app projects and install them directly on this phone.",
        "JDK 17, ARM64 Android SDK 36, Build Tools 35, Gradle 8.14.3, and an offline Maven cache",
    ),
    CPP(
        "C / C++",
        "Fast compiled programs, algorithms, and systems code.",
        "gcc, g++, make, cmake, gdb",
    ),
    PHP(
        "PHP",
        "Websites and apps with PHP — classic sites and Laravel projects.",
        "php-cli, common extensions, and Composer",
    ),
}

data class ToolRequest(
    val approvalId: String = UUID.randomUUID().toString(),
    val sessionId: String,
    val toolName: String,
    val explanation: String,
    val affectedPaths: List<String> = emptyList(),
    val commandPreview: String? = null,
    val risk: RiskLevel,
)

sealed interface RuntimeEvent {
    val sessionId: String

    data class SessionStarted(override val sessionId: String) : RuntimeEvent
    data class AssistantDelta(override val sessionId: String, val text: String) : RuntimeEvent
    data class ReasoningProgress(override val sessionId: String, val estimatedTokens: Int) : RuntimeEvent
    data class ThinkingDelta(override val sessionId: String, val text: String) : RuntimeEvent
    data class ReasoningSummary(
        override val sessionId: String,
        val summary: String,
        val blockId: Long,
        val startsNewBlock: Boolean = false,
        val isFinal: Boolean = false,
    ) : RuntimeEvent
    data class ToolStarted(
        override val sessionId: String,
        val toolName: String,
        val detail: String,
    ) : RuntimeEvent
    data class ToolProgress(
        override val sessionId: String,
        val toolName: String,
        val detail: String,
    ) : RuntimeEvent
    data class RuntimeLog(
        override val sessionId: String,
        val title: String,
        val detail: String,
    ) : RuntimeEvent
    data class ToolRequested(override val sessionId: String, val request: ToolRequest) : RuntimeEvent
    data class ToolApproved(override val sessionId: String, val approvalId: String) : RuntimeEvent
    data class ToolRejected(override val sessionId: String, val approvalId: String) : RuntimeEvent
    data class ToolCompleted(override val sessionId: String, val toolName: String, val summary: String, val failed: Boolean = false) : RuntimeEvent
    data class FilesChanged(override val sessionId: String, val changes: List<ChangeItem>) : RuntimeEvent {
        val paths: List<String> get() = changes.map { it.path }
    }
    data class PreviewStarted(override val sessionId: String, val url: String) : RuntimeEvent
    data class SessionCompleted(override val sessionId: String) : RuntimeEvent
    /** [kind]/[raw]: a bridge that typed its failure (agy, R2-M2); null = classify [reason]'s words. */
    data class SessionFailed(
        override val sessionId: String,
        val reason: String,
        val kind: StopReason? = null,
        val raw: String? = null,
    ) : RuntimeEvent
}

/**
 * beta2.1 (hf2): the words Outlaw puts around what the person typed before the engine gets it (an agent's brief:
 * connectors, persona, memory, block docs, « Tâche : »; a delegation's framing). The engine receives
 * [before] + typed text + [after]; the chat shows, copies, titles and searches only the typed text.
 */
data class PromptWrap(
    val before: String,
    val after: String = "",
    /** 0.1.1 groups: the group member (agent id) whose turn this prompt starts; its answer is signed with that member. */
    val speaker: String? = null,
    /** 0.1.1 groups: the same message handed to the next member of a group — the engine gets it, the thread shows no bubble. */
    val silent: Boolean = false,
    /** 0.2.5 Buzz threads: the id of the room message whose thread this message is in (null = the main line). */
    val thread: String? = null,
    /** 0.2.5 Buzz B: the person's reaction (👍 / ❌ / emoji) — the id of the room message it answers; never a bubble. */
    val answers: String? = null,
) {
    fun around(text: String): String = before + text + after

    /** The same wrap with a key masker applied to each part (the typed text is masked on its own). */
    fun map(mask: (String) -> String): PromptWrap = copy(before = mask(before), after = if (after.isEmpty()) after else mask(after))

    fun toJson(): org.json.JSONObject = org.json.JSONObject().put("before", before).also {
        if (after.isNotEmpty()) it.put("after", after)
        if (speaker != null) it.put("speaker", speaker)
        if (silent) it.put("silent", true)
        if (thread != null) it.put("thread", thread)
        if (answers != null) it.put("answers", answers)
    }

    companion object {
        /** Null for a missing, malformed or empty wrap (chats saved before hf2 have none). */
        fun fromJson(o: org.json.JSONObject?): PromptWrap? {
            if (o == null) return null
            val before = o.optString("before")
            val after = o.optString("after")
            val speaker = o.optString("speaker").takeIf { it.isNotBlank() }
            val silent = o.optBoolean("silent", false)
            val thread = o.optString("thread").takeIf { it.isNotBlank() }
            val answers = o.optString("answers").takeIf { it.isNotBlank() }
            return if (before.isEmpty() && after.isEmpty() && speaker == null && thread == null && answers == null) null else PromptWrap(before, after, speaker, silent, thread, answers)
        }
    }
}

/** 0.2.5 item 6 (Hermes): the model and the tokens one answer cost (native engine only). */
data class ReplyUsage(val model: String, val inputTokens: Long, val outputTokens: Long) {
    fun toJson(): org.json.JSONObject = org.json.JSONObject().put("m", model).put("i", inputTokens).put("o", outputTokens)

    companion object {
        fun fromJson(o: org.json.JSONObject?): ReplyUsage? =
            if (o == null) null else runCatching { ReplyUsage(o.optString("m"), o.optLong("i"), o.optLong("o")) }.getOrNull()
    }
}

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val fromUser: Boolean,
    /** What the chat shows: for the person's messages, exactly what they typed (key-masked). */
    val text: String,
    val createdAt: Instant = Instant.now(),
    val attachments: List<ChatAttachment> = emptyList(),
    val workItems: List<ActivityItem> = emptyList(),
    val workedMillis: Long = 0L,
    /** Reasoning text the agent streamed while working (agy `thinking_delta`), shown folded. */
    val thinking: String = "",
    /** True when the answer was produced in plan mode (offers "Run this plan"). */
    val planMode: Boolean = false,
    /** Project snapshot taken just before this request ran (user messages only); restorable. */
    val checkpointId: String? = null,
    /** Runtime only (not saved): the restore point [checkpointId] was pruned by retention (N-M6). */
    val checkpointExpired: Boolean = false,
    /** A verification run the harness made after the agent's changes (0.3 verify loop). */
    val verify: VerifyResult? = null,
    /** The files the turn before this message changed, shown as a diff card (0.3, critique B2). */
    val changes: com.jarves.mh.harness.TurnChanges? = null,
    /** A request Outlaw sent on its own (auto-fix), shown as a small system line, not a bubble. */
    val auto: Boolean = false,
    /** For [auto] messages: what kind, and for a verify fix the attempt number and the maximum. */
    val autoKind: AutoKind? = null,
    val autoAttempt: Int = 0,
    val autoMax: Int = 0,
    /**
     * The greeting a new chat opens with (typed, so no UI logic compares display text). The default
     * only migrates chats saved before 0.3, whose greeting carried no flag.
     */
    val welcome: Boolean = !fromUser && text == LEGACY_WELCOME_TEXT,
    /**
     * "Résumer et continuer": this message is the summary divider ([text] is the summary). Turns
     * after it run in a new agy conversation with the summary as preamble.
     */
    val contextSummary: com.jarves.mh.harness.ContextSummary? = null,
    /** The reviewer pass over this diff card's turn (only on messages with [changes]). */
    val review: com.jarves.mh.harness.TurnReview? = null,
    /** hf2: the engine-only words around [text] (an agent's brief); never shown. Null for every ordinary message. */
    val brief: PromptWrap? = null,
    /** 0.2.5 item 6: what this answer cost (model, tokens); null for the person's messages and engines without usage. */
    val usage: ReplyUsage? = null,
) {
    /** What the engine got for this message: [text] inside its [brief], exactly once. */
    val engineText: String get() = brief?.around(text) ?: text
}

/** The greeting text stored by builds before 0.3 (used only to migrate saved chats). */
const val LEGACY_WELCOME_TEXT = "Hi! Tell me what you want to build or change."

data class VerifyResult(
    val command: String,
    val exitCode: Int,
    val log: String,
    val durationMillis: Long,
    val attempt: Int,
    val timedOut: Boolean = false,
) {
    val passed: Boolean get() = exitCode == 0 && !timedOut
}

data class ChatAttachment(
    val id: String = UUID.randomUUID().toString(),
    val displayName: String,
    val relativePath: String,
    val mimeType: String,
    val sizeBytes: Long,
)

data class ProjectChat(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "New chat",
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis(),
    /** Where [title] came from (N-M8): only a DEFAULT or PROMPT title may be replaced by the app. */
    val titleSource: ChatTitleSource = ChatTitleSource.DEFAULT,
)

/** DEFAULT = "Nouvelle discussion"; PROMPT = the first message, cut; GENERATED = agy's 3-5 word title (minor 3). */
enum class ChatTitleSource { DEFAULT, PROMPT, GENERATED }

/** Why Outlaw sent a message on its own (N-M8): typed, so the chat never parses the prompt text. */
enum class AutoKind {
    VERIFY_FIX, RESUME,
    /** 0.1.1 groups: the person's group message handed to the next member; no bubble (the person's own is above). */
    GROUP_TURN,
}

enum class DiffLineType { CONTEXT, ADDITION, DELETION, INFO }

data class DiffLine(
    val type: DiffLineType,
    val text: String,
    val oldLine: Int? = null,
    val newLine: Int? = null,
)

data class ChangeItem(
    val path: String,
    val additions: Int,
    val deletions: Int,
    val diffLines: List<DiffLine> = emptyList(),
    val binary: Boolean = false,
    val accepted: Boolean? = null,
)

data class ActivityItem(
    val title: String,
    val detail: String,
    val isComplete: Boolean = true,
    val isCommand: Boolean = false,
    /** What this item is; UI and logic read this, never the title text (critique M10). */
    val kind: ActivityKind = ActivityKind.fromLegacyTitle(title),
    /** The tool id ("Bash", "Read"…) for tool items, language-neutral. */
    val tool: String? = legacyToolOf(title),
    /** Why a task stopped (STOPPED items). */
    val stopReason: StopReason? = null,
    /** The runtime's raw words for a stop, shown behind "Détails". */
    val raw: String? = null,
    /** Stable identity: a tool card keeps its expanded state while its output grows (M9). */
    val id: String = java.util.UUID.randomUUID().toString(),
    /** When a tool started (live items) and how long it took once done; null when unknown. */
    val startedAtMillis: Long? = null,
    val durationMillis: Long? = null,
    /** A tool that ended in error (agy step state ERROR); the card opens itself. */
    val failed: Boolean = false,
    /** What a finished tool printed (its result), when it differs from [detail] (the command/target). */
    val output: String? = null,
    /** 1.0 memory (0.4 L8): the whole text was cut to its tail in memory; "Voir tout" reads it from [com.jarves.mh.data.ToolOutputStore]. */
    val fullRef: String? = null,
)

enum class ActivityKind {
    GENERIC, THINK, TOOL, STOPPED,

    /** Minor 11: the oldest steps of a long run, folded; the count is the item's detail. */
    EARLIER;

    companion object {
        /**
         * Items saved before 0.3 carried only an internal English title ("Think", "Task stopped",
         * "Running Bash", "Bash completed"). This maps them once, at construction; nothing else
         * in the app compares titles.
         */
        fun fromLegacyTitle(title: String): ActivityKind = when {
            title == "Think" -> THINK
            title.startsWith("Task stopped") -> STOPPED
            legacyToolOf(title) != null -> TOOL
            else -> GENERIC
        }
    }
}

/** Typed reason a task stopped; each has its own localized explanation. */
enum class StopReason { USER, NETWORK, UNREACHABLE, TIMEOUT, QUOTA, AUTH, MODEL_UNAVAILABLE, NOT_INSTALLED, TIME_LIMIT, CRASH, UNKNOWN,

    /** FL5: Google refuses the signed-in account until it is verified (agy's "not eligible for Antigravity"). Retrying cannot help. */
    ACCOUNT_NOT_ELIGIBLE,

    /**
     * AGYCUT2 (1.4.2): agy refused a tool BY ITSELF (its result's `denied_actions`): headless print mode cannot ask, so its
     * own permission check can only deny. Not a dropped stream: resuming would hit the same refusal.
     */
    PERMISSION_DENIED,

    /**
     * v2j: the phone's network cut an open connection (ECONNABORTED « software caused connection abort », ECONNRESET,
     * EPIPE). The line is there again a moment later: retried on a fresh connection like [NETWORK], with its own words.
     */
    PHONE_NETWORK,
}

/** Tool id from a pre-0.3 tool title ("Running Bash" / "Bash completed"), else null. */
fun legacyToolOf(title: String): String? = when {
    title.startsWith("Running ") -> title.removePrefix("Running ").trim().takeIf(String::isNotEmpty)
    title.endsWith(" completed") && title != "Task completed" ->
        title.removeSuffix(" completed").trim().takeIf(String::isNotEmpty)
    else -> null
}
