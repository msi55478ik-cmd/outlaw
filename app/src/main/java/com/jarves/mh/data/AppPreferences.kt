package com.jarves.mh.data

import android.content.Context
import androidx.core.content.edit
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProjectType
import com.jarves.mh.model.AndroidTemplate
import com.jarves.mh.model.ProjectChat
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.defaultDshApiForProvider
import com.jarves.mh.model.projectSlug
import com.jarves.mh.model.providersForAgent
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant

class AppPreferences(private val context: Context) {
    private val preferences = context.getSharedPreferences("pocket_preferences", Context.MODE_PRIVATE)

    var onboardingComplete: Boolean
        get() = preferences.getBoolean("onboarding_complete", false)
        set(value) { preferences.edit().putBoolean("onboarding_complete", value).apply() }

    /** IDEAS-1b (1): « Compacter au repos » — idle chats are compacted on Wi-Fi or while charging only (default on). */
    /**
     * AGYCUT2 (1.4.2): « Mode strict » (Réglages › Approbations). Off by default (Guest's decision 2026-10-24): « Demander »
     * lets Outlaw's fixed safe list through without a card ([com.jarves.mh.hooks.SafeAutoAllow]); on, every action asks.
     */
    var approvalStrictMode: Boolean
        get() = preferences.getBoolean("approval_strict_mode", false)
        set(value) { preferences.edit().putBoolean("approval_strict_mode", value).apply() }

    /** Approvals rework: the global level (Réglages › Approbations › Par défaut); null = [com.jarves.mh.hooks.ApprovalDefaults.NEW_PROJECT_LEVEL]. */
    var approvalLevelGlobal: com.jarves.mh.hooks.ApprovalLevel?
        get() = com.jarves.mh.hooks.ApprovalLevel.fromKey(preferences.getString("approval_level_global", null))
        set(value) { preferences.edit().apply { if (value == null) remove("approval_level_global") else putString("approval_level_global", value.key) }.apply() }

    /** Approvals rework: the one-time « Passer en Libre ? » warning was confirmed once (it is not shown again). */
    var approvalLibreWarned: Boolean
        get() = preferences.getBoolean("approval_libre_warned", false)
        set(value) { preferences.edit().putBoolean("approval_libre_warned", value).apply() }

    /** Approvals rework: the one-time migration of explicit old « Auto » projects to Libre with the hook ran. */
    var approvalLegacyAutoMigrated: Boolean
        get() = preferences.getBoolean("approval_legacy_auto_migrated", false)
        set(value) { preferences.edit().putBoolean("approval_legacy_auto_migrated", value).apply() }

    var idleCompaction: Boolean
        get() = preferences.getBoolean("idle_compaction", true)
        set(value) { preferences.edit().putBoolean("idle_compaction", value).apply() }

    var runtimeSetupComplete: Boolean
        get() = preferences.getBoolean("runtime_setup_complete", false)
        set(value) { preferences.edit().putBoolean("runtime_setup_complete", value).apply() }

    var backgroundSetupComplete: Boolean
        get() = preferences.getBoolean("background_setup_complete", false)
        set(value) { preferences.edit().putBoolean("background_setup_complete", value).apply() }

    var initialLanguageSelected: Boolean
        get() = preferences.getBoolean("initial_language_selected", onboardingComplete || runtimeSetupComplete)
        set(value) { preferences.edit().putBoolean("initial_language_selected", value).apply() }

    /** Coding agent engine the user picked during setup. Absent = pre-agent-choice install → Claude. */
    var agentKind: String
        get() = preferences.getString("agent_kind", AgentKind.CLAUDE_CODE.stableId) ?: AgentKind.CLAUDE_CODE.stableId
        set(value) { preferences.edit().putString("agent_kind", value).apply() }

    /** Agent chosen for the initial runtime installation; used as the leading UI tab. */
    var primaryAgentKind: String
        get() = preferences.getString("primary_agent_kind", "") ?: ""
        set(value) { preferences.edit().putString("primary_agent_kind", value).apply() }

    /** Default agy mode for projects without their own (plan / review / auto); migrates the 0.2 plan flag. */
    var antigravityMode: String
        get() = preferences.getString("agent_antigravity_mode", null)
            ?: if (preferences.getBoolean("agent_antigravity_plan_mode", false)) "plan" else "auto"
        set(value) { preferences.edit().putString("agent_antigravity_mode", value).apply() }

    /** The send queue (offline / behind a run), JSON by SendQueueStore; survives process death (N-M2). */
    /** 0.4 L5: the "Te prévenir quand c'est fini ?" card was shown once (answered either way): never again. */
    var notificationAskShown: Boolean
        get() = preferences.getBoolean("notification_ask_shown", false)
        set(value) { preferences.edit().putBoolean("notification_ask_shown", value).apply() }

    var queuedSends: String
        get() = preferences.getString("queued_sends", "") ?: ""
        set(value) { preferences.edit().putString("queued_sends", value).apply() }

    fun projectAgentSettings(projectId: String): String =
        preferences.getString("project_agent_settings_$projectId", "") ?: ""

    fun saveProjectAgentSettings(projectId: String, value: String) {
        preferences.edit().putString("project_agent_settings_$projectId", value).apply()
    }

    var antigravityModel: String
        get() = preferences.getString("agent_antigravity_model", "") ?: ""
        set(value) { preferences.edit().putString("agent_antigravity_model", value).apply() }

    /** v22-gem: Gemini CLI's model (one of AcpEngineGemini.MODELS; « auto » = the CLI picks). An unknown id reads as auto. */
    var geminiCliModel: String
        get() = (preferences.getString("agent_gemini_cli_model", null) ?: "")
            .takeIf { it in com.jarves.mh.runtime.acp.AcpEngineGemini.MODELS } ?: com.jarves.mh.runtime.acp.AcpEngineGemini.AUTO_MODEL
        set(value) { preferences.edit().putString("agent_gemini_cli_model", value).apply() }

    /** FL5: a model id typed by hand ("Modèle personnalisé…"), kept when `agy models` does not list it. */
    var antigravityCustomModel: String
        get() = preferences.getString("agent_antigravity_custom_model", "") ?: ""
        set(value) { preferences.edit().putString("agent_antigravity_custom_model", value).apply() }

    /** Last live `agy models` result (one id per line) and when it was fetched. */
    var antigravityModelsCache: List<String>
        get() = (preferences.getString("agent_antigravity_models_cache", "") ?: "")
            .lines().map(String::trim).filter(String::isNotEmpty)
        set(value) { preferences.edit().putString("agent_antigravity_models_cache", value.joinToString("\n")).apply() }

    var antigravityModelsFetchedAt: Long
        get() = preferences.getLong("agent_antigravity_models_fetched_at", 0L)
        set(value) { preferences.edit().putLong("agent_antigravity_models_fetched_at", value).apply() }

    var antigravityEffort: String
        get() = preferences.getString("agent_antigravity_effort", "high") ?: "high"
        set(value) { preferences.edit().putString("agent_antigravity_effort", value).apply() }

    var antigravitySignedIn: Boolean
        get() = preferences.getBoolean("agent_antigravity_signed_in", false)
        set(value) { preferences.edit().putBoolean("agent_antigravity_signed_in", value).apply() }

    /** FL6: agy runs on a Gemini API key (secondary to Google sign-in; never turned on by itself). */
    var agyKeyMode: Boolean
        get() = preferences.getBoolean("agent_antigravity_key_mode", false)
        set(value) { preferences.edit().putBoolean("agent_antigravity_key_mode", value).apply() }

    /**
     * AGY-FIX: Google refused this phone's agy account (403 "Verify your account", VALIDATION_REQUIRED)
     * and no turn has gone through since. Keeps the Gemini API-key route open on the Agent screen.
     */
    var agyAccountRefused: Boolean
        get() = preferences.getBoolean("agent_antigravity_account_refused", false)
        set(value) { preferences.edit().putBoolean("agent_antigravity_account_refused", value).apply() }

    var antigravityAccountEmail: String
        get() = preferences.getString("agent_antigravity_account_email", "") ?: ""
        set(value) { preferences.edit().putString("agent_antigravity_account_email", value).apply() }

    var githubLogin: String
        get() = preferences.getString("github_login", "") ?: ""
        set(value) { preferences.edit().putString("github_login", value).apply() }

    fun saveAgentConversation(agent: AgentKind, projectId: String, chatId: String, conversationId: String?) {
        val key = agentConversationKey(agent, projectId, chatId)
        preferences.edit().apply {
            if (conversationId.isNullOrBlank()) remove(key) else putString(key, conversationId)
        }.commit()
    }

    fun loadAgentConversation(agent: AgentKind, projectId: String, chatId: String): String? =
        preferences.getString(agentConversationKey(agent, projectId, chatId), null)

    fun clearAgentConversations(agent: AgentKind) {
        val stable = agent.stableId
        val keys = preferences.all.keys.filter { key ->
            key.startsWith("agent_conversation_${stable}_") ||
                key.startsWith("agent_conversation_v2_${stable}_")
        }
        if (keys.isEmpty()) return
        preferences.edit().apply { keys.forEach(::remove) }.apply()
    }

    private fun agentConversationKey(agent: AgentKind, projectId: String, chatId: String): String {
        // Antigravity v2 sessions are created with an explicit CLI project so
        // old default-project conversations cannot redirect writes to scratch.
        val version = if (agent == AgentKind.ANTIGRAVITY) "v2_" else ""
        return "agent_conversation_${version}${agent.stableId}_${projectId}_$chatId"
    }

    /** Pinned dsh version recorded when DeepSeek Harness was installed. */
    var dshVersion: String
        get() = preferences.getString("dsh_version", "") ?: ""
        set(value) { preferences.edit().putString("dsh_version", value).apply() }

    /** ChatGPT iOS (Guest 2026-10-24): light and dark, following the system until the person picks one in Réglages. */
    var themeMode: String
        get() = preferences.getString("theme_mode", "system") ?: "system"
        set(value) { preferences.edit().putString("theme_mode", value).apply() }

    var languageCode: String
        get() = preferences.getString("language_code", "system") ?: "system"
        set(value) { preferences.edit().putString("language_code", value).apply() }

    var legacySeededCredentialRemoved: Boolean
        get() = preferences.getBoolean("legacy_seeded_credential_removed", false)
        set(value) { preferences.edit().putBoolean("legacy_seeded_credential_removed", value).apply() }

    var testProviderDefaultsVersion: Int
        get() = preferences.getInt("test_provider_defaults_version", 0)
        set(value) { preferences.edit().putInt("test_provider_defaults_version", value).apply() }

    var lastAppUpdateCheckMillis: Long
        get() = preferences.getLong("last_app_update_check_millis", 0L)
        set(value) { preferences.edit().putLong("last_app_update_check_millis", value).apply() }

    /**
     * Debug-only manifest URL override. Empty in release builds; populated via
     * Settings → Update channel in debug builds so a local server (exposed via
     * Cloudflare Tunnel or ngrok) can be tested without publishing a release.
     */
    var debugUpdateManifestUrl: String
        get() = preferences.getString("debug_update_manifest_url", "") ?: ""
        set(value) { preferences.edit().putString("debug_update_manifest_url", value).apply() }

    /** Development stacks the user picked during onboarding (names of DevStack). */
    var selectedDevStacks: Set<String>
        get() {
            val raw = preferences.getString("selected_dev_stacks", null) ?: return emptySet()
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.toSet()
            }.getOrDefault(emptySet())
        }
        set(value) {
            val arr = JSONArray()
            value.sorted().forEach(arr::put)
            preferences.edit().putString("selected_dev_stacks", arr.toString()).apply()
        }


    /** P2 (RV-P M1): the provider's model list as « Moteurs » / the picker last discovered it, kept per provider kind. */
    fun discoveredModels(kind: com.jarves.mh.model.ProviderKind): List<com.jarves.mh.network.DiscoveredModel> {
        val raw = preferences.getString("discovered_models_${kind.name}", null) ?: return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id").trim()
                if (id.isEmpty()) null else com.jarves.mh.network.DiscoveredModel(id, o.optString("name").ifBlank { id }, o.optBoolean("free"))
            }
        }.getOrDefault(emptyList())
    }

    fun saveDiscoveredModels(kind: com.jarves.mh.model.ProviderKind, models: List<com.jarves.mh.network.DiscoveredModel>) {
        val arr = org.json.JSONArray()
        models.distinctBy { it.id }.forEach { m ->
            arr.put(org.json.JSONObject().put("id", m.id).put("name", m.displayName).put("free", m.isFree))
        }
        preferences.edit().putString("discovered_models_${kind.name}", arr.toString()).apply()
    }

    fun allDiscoveredModels(): Map<com.jarves.mh.model.ProviderKind, List<com.jarves.mh.network.DiscoveredModel>> =
        com.jarves.mh.model.ProviderKind.entries.associateWith { discoveredModels(it) }.filterValues { it.isNotEmpty() }

    fun saveProvider(profile: ProviderProfile, agent: AgentKind? = null) {
        val editor = preferences.edit()
            .putString("provider_kind", profile.kind.name)
            .putString("provider_base_url", profile.baseUrl)
            .putString("provider_model", profile.model)
            .putString("provider_dsh_api", profile.dshApi)
            .putString("provider_openrouter_order", profile.openRouterProviderOrder)
            .putBoolean("provider_openrouter_allow_fallbacks", profile.openRouterAllowFallbacks)
        if (agent != null) {
            val prefix = providerPrefix(agent)
            editor
                .putString("${prefix}kind", profile.kind.name)
                .putString("${prefix}base_url", profile.baseUrl)
                .putString("${prefix}model", profile.model)
                .putString("${prefix}dsh_api", profile.dshApi)
                .putString("${prefix}openrouter_order", profile.openRouterProviderOrder)
                .putBoolean("${prefix}openrouter_allow_fallbacks", profile.openRouterAllowFallbacks)
        }
        editor.apply()
    }

    fun loadProvider(vault: ApiKeyVault, agent: AgentKind? = null): ProviderProfile {
        val prefix = agent?.let(::providerPrefix)
        val hasAgentProfile = prefix != null && preferences.contains("${prefix}kind")
        val sourcePrefix = if (hasAgentProfile) prefix.orEmpty() else "provider_"
        val storedKind = runCatching {
            ProviderKind.valueOf(preferences.getString("${sourcePrefix}kind", null).orEmpty())
        }.getOrNull()
        val storedBaseUrl = storedKind?.let {
            preferences.getString("${sourcePrefix}base_url", it.defaultBaseUrl) ?: it.defaultBaseUrl
        }.orEmpty()
        val storedModel = storedKind?.let {
            preferences.getString("${sourcePrefix}model", it.defaultModel) ?: it.defaultModel
        }.orEmpty()
        // Older builds copied the global Claude/Anthropic default into a new
        // DeepSeek Harness profile. Treat that untouched, keyless placeholder
        // as unconfigured so DeepSeek opens on its own official provider.
        val legacyClaudeDefaultInDeepSeek = agent == AgentKind.DEEPSEEK_HARNESS &&
            storedKind == ProviderKind.ANTHROPIC &&
            !vault.contains(ProviderKind.ANTHROPIC.name) &&
            storedBaseUrl == ProviderKind.ANTHROPIC.defaultBaseUrl &&
            storedModel == ProviderKind.ANTHROPIC.defaultModel
        val kind = when {
            agent == null -> storedKind ?: ProviderKind.ANTHROPIC
            agent == AgentKind.DEEPSEEK_HARNESS && (!hasAgentProfile || legacyClaudeDefaultInDeepSeek) -> ProviderKind.DEEPSEEK
            storedKind != null && storedKind in providersForAgent(agent) -> storedKind
            agent == AgentKind.DEEPSEEK_HARNESS -> ProviderKind.DEEPSEEK
            else -> ProviderKind.ANTHROPIC
        }
        val useStoredValues = storedKind == kind
        val savedModel = if (useStoredValues) {
            preferences.getString("${sourcePrefix}model", kind.defaultModel) ?: kind.defaultModel
        } else {
            kind.defaultModel
        }
        // DeepSeek retired its legacy alias. Migrate only DeepSeek profiles so
        // custom and gateway providers keep their independently selected model.
        val model = if (
            kind == ProviderKind.DEEPSEEK &&
            savedModel in setOf("deepseek-chat", "deepseek-reasoner")
        ) {
            kind.defaultModel.also {
                preferences.edit().putString("${sourcePrefix}model", it).apply()
            }
        } else {
            savedModel
        }
        return ProviderProfile(
            kind = kind,
            baseUrl = if (useStoredValues) {
                preferences.getString("${sourcePrefix}base_url", kind.defaultBaseUrl) ?: kind.defaultBaseUrl
            } else {
                kind.defaultBaseUrl
            },
            model = model,
            hasSecret = vault.contains(kind.name),
            dshApi = if (useStoredValues) {
                preferences.getString("${sourcePrefix}dsh_api", defaultDshApiForProvider(kind))
                    ?: defaultDshApiForProvider(kind)
            } else {
                defaultDshApiForProvider(kind)
            },
            openRouterProviderOrder = if (useStoredValues) {
                preferences.getString("${sourcePrefix}openrouter_order", "").orEmpty()
            } else {
                ""
            },
            openRouterAllowFallbacks = if (useStoredValues) {
                preferences.getBoolean("${sourcePrefix}openrouter_allow_fallbacks", true)
            } else {
                true
            },
        )
    }

    private fun providerPrefix(agent: AgentKind): String = "provider_${agent.stableId.replace('-', '_')}_"

    fun saveProjects(projects: List<Project>) {
        preferences.edit().putString("projects_json", projectsJson(projects)).apply()
    }

    /**
     * Code critic r9 S1: the projects list written now, and whether it reached the disk. [saveProjects] (apply) fails in
     * silence on a full disk: a new project then lives in memory only and is gone, with its chat, at the next app start.
     * Creating a project checks this instead and refuses. On false the in-memory list already holds [projects]; the
     * caller puts the old list back.
     */
    fun saveProjectsNow(projects: List<Project>): Boolean =
        preferences.edit().putString("projects_json", projectsJson(projects)).commit()

    private fun projectsJson(projects: List<Project>): String {
        val arr = JSONArray()
        projects.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("description", p.description)
                put("language", p.language)
                put("slug", p.slug)
                put("rootPath", p.rootPath)
                put("updatedAtMillis", p.updatedAtMillis)
                put("kind", p.kind.name)
                put("type", p.type.name)
                p.androidTemplate?.let { put("androidTemplate", it.name) }
            })
        }
        return arr.toString()
    }

    fun loadProjects(): List<Project> {
        val raw = preferences.getString("projects_json", null) ?: return emptyList()
        var needsSave = false
        val list = runCatching {
            val arr = JSONArray(raw)
            val usedSlugs = mutableSetOf<String>()
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                val id = obj.getString("id")
                val name = obj.getString("name")
                val storedKind = obj.optString("kind", ProjectKind.PROJECT.name)
                if (!obj.has("kind") || storedKind == "QUICK_CHAT") needsSave = true
                val requestedSlug = obj.optString("slug").ifBlank { projectSlug(name) }
                var slug = requestedSlug
                if (!usedSlugs.add(slug)) {
                    slug = "$requestedSlug-${id.take(6)}"
                    var suffix = 2
                    while (!usedSlugs.add(slug)) slug = "$requestedSlug-${suffix++}"
                }
                if (slug != obj.optString("slug")) needsSave = true
                var millis = obj.optLong("updatedAtMillis", 0L)
                if (millis <= 0L) {
                    val workspaceDir = File(context.filesDir, "workspaces/$id")
                    millis = if (workspaceDir.exists() && workspaceDir.lastModified() > 0L) {
                        workspaceDir.lastModified()
                    } else {
                        System.currentTimeMillis() - 3600_000L
                    }
                    needsSave = true
                }
                Project(
                    id = id,
                    name = name,
                    description = obj.optString("description", ""),
                    language = obj.optString("language", ""),
                    slug = slug,
                    rootPath = obj.optString("rootPath", "").takeIf { root ->
                        root.isBlank() || (!root.startsWith('/') && !root.contains(".."))
                    } ?: "",
                    updatedAtMillis = millis,
                    kind = when (storedKind) {
                        "QUICK_CHAT" -> ProjectKind.QUICK_PROJECT
                        else -> runCatching { ProjectKind.valueOf(storedKind) }
                            .getOrDefault(ProjectKind.PROJECT)
                    },
                    type = runCatching {
                        ProjectType.valueOf(obj.optString("type", ProjectType.GENERAL.name))
                    }.getOrDefault(ProjectType.GENERAL),
                    androidTemplate = obj.optString("androidTemplate").takeIf(String::isNotBlank)?.let {
                        runCatching { AndroidTemplate.valueOf(it) }.getOrNull()
                    },
                )
            }
        }.getOrDefault(emptyList())

        if (needsSave && list.isNotEmpty()) {
            saveProjects(list)
        }
        return list
    }

    private val chatsDir = File(context.filesDir, "chats").also { it.mkdirs() }

    fun saveProjectChats(projectId: String, chats: List<ProjectChat>) {
        val projectDir = File(chatsDir, projectId).also { it.mkdirs() }
        val arr = JSONArray()
        chats.forEach { chat ->
            arr.put(JSONObject().apply {
                put("id", chat.id)
                put("title", chat.title)
                put("createdAtMillis", chat.createdAtMillis)
                put("updatedAtMillis", chat.updatedAtMillis)
                put("titleSource", chat.titleSource.name)
            })
        }
        AtomicText.write(File(projectDir, "index.json"), arr.toString()) // ARCH-4: never a half-written index
        com.jarves.mh.mission.TranscriptEvents.saved(projectId, null) // lane N: mission index
    }

    /**
     * Chats saved before 0.3.0 have no titleSource: a title equal to the app's default chat names
     * (in the current language, or the English model default) was a default. Read once, here.
     */
    private fun legacyTitleSource(title: String): com.jarves.mh.model.ChatTitleSource {
        val defaults = legacyDefaultTitles ?: buildSet {
            add("New chat"); add("Main chat"); add("Chat")
            runCatching { add(context.getString(com.jarves.mh.R.string.vm_new_chat)) }
            runCatching { add(context.getString(com.jarves.mh.R.string.vm_main_chat)) }
        }.also { legacyDefaultTitles = it }
        return if (title in defaults) com.jarves.mh.model.ChatTitleSource.DEFAULT else com.jarves.mh.model.ChatTitleSource.PROMPT
    }

    @Volatile private var legacyDefaultTitles: Set<String>? = null

    /**
     * Code critic r3 M1: whether [chatId] is in its project's chat index, read-only: no folder is made, nothing is
     * migrated, no `.corrupt` copy is written. False when the project's folder is gone (deleted) or its index lists no
     * such chat; null when that cannot be told (no index yet, one that cannot be read, or one that lists no chat at all:
     * code critic r7 S1, the fresh chat of a project opened with an empty index on a full disk is not in it yet).
     */
    fun chatListed(projectId: String, chatId: String): Boolean? {
        val projectDir = File(chatsDir, projectId)
        if (!projectDir.isDirectory) {
            // A project from before per-chat files, not migrated yet: its one conversation becomes the chat "main".
            return if (File(chatsDir, "$projectId.json").isFile) chatId == "main" else false
        }
        val index = File(projectDir, "index.json")
        if (!index.isFile) return null
        return runCatching {
            val arr = JSONArray(index.readText())
            if (arr.length() == 0) null else (0 until arr.length()).any { arr.getJSONObject(it).getString("id") == chatId }
        }.getOrNull()
    }

    fun loadProjectChats(projectId: String): List<ProjectChat> {
        val projectDir = File(chatsDir, projectId).also { it.mkdirs() }
        val index = File(projectDir, "index.json")
        if (index.exists()) {
            return runCatching {
                val arr = JSONArray(index.readText())
                (0 until arr.length()).map { i ->
                    val obj = arr.getJSONObject(i)
                    val stored = obj.optString("title", "Chat")
                    val storedSource = com.jarves.mh.model.ChatTitleSource.entries.firstOrNull { it.name == obj.optString("titleSource") }
                    // OUTLAW 0.2.2 E + A3-1 (migration): a chat an earlier version named after a greeting (« Salut ») is
                    // shown as a new chat again, and its next real request names it.
                    val greeting = storedSource != com.jarves.mh.model.ChatTitleSource.GENERATED && com.jarves.mh.harness.SmartTitles.isGreeting(stored)
                    val title = if (greeting) runCatching { context.getString(com.jarves.mh.R.string.vm_new_chat) }.getOrDefault("New chat") else stored
                    ProjectChat(
                        id = obj.getString("id"),
                        title = title,
                        createdAtMillis = obj.optLong("createdAtMillis", System.currentTimeMillis()),
                        updatedAtMillis = obj.optLong("updatedAtMillis", System.currentTimeMillis()),
                        titleSource = if (greeting) com.jarves.mh.model.ChatTitleSource.DEFAULT else storedSource ?: legacyTitleSource(title),
                    )
                }.sortedByDescending { it.updatedAtMillis }
            }.getOrElse {
                // ARCH-4: a broken index is set aside before the empty list goes back, so the next save cannot erase it.
                runCatching { index.copyTo(File(projectDir, "index.json.corrupt-${System.currentTimeMillis()}"), overwrite = false) }
                emptyList()
            }
        }

        // Migrate the original one-file-per-project conversation without losing it.
        val legacy = File(chatsDir, "$projectId.json")
        val legacyMessages = loadLegacyMessages(legacy)
        val now = System.currentTimeMillis()
        val chat = ProjectChat(
            id = "main",
            title = legacyMessages.firstOrNull { it.fromUser }?.text?.toChatTitle() ?: "Main chat",
            titleSource = if (legacyMessages.any { it.fromUser }) com.jarves.mh.model.ChatTitleSource.PROMPT else com.jarves.mh.model.ChatTitleSource.DEFAULT,
            createdAtMillis = now,
            updatedAtMillis = now,
        )
        // Code critic r7 S1: on a full disk this runs on the main thread (a project opened, the launch restore) and must
        // not throw. The messages go first and the index last: until the index is written the migration runs again at
        // the next load, and the old file is never removed, so nothing is lost. A main chat already saved (a migration
        // whose index write failed, then written to) is not overwritten.
        try {
            if (legacyMessages.isNotEmpty() && !File(File(chatsDir, projectId), "${chat.id}.json").exists()) {
                saveMessages(projectId, chat.id, legacyMessages)
            }
            saveProjectChats(projectId, listOf(chat))
        } catch (e: java.io.IOException) {
            android.util.Log.w("Outlaw", "old chat not migrated yet: ${e.javaClass.simpleName}")
        }
        return listOf(chat)
    }

    /**
     * Minor 8: a long chat is saved every ~2 s while an answer streams. Finished messages are
     * immutable and keep their instance across state copies, so their JSON is cached by identity:
     * a save re-encodes only the messages that changed (the one being written), not 300 others.
     */
    private val encodedMessages = object : LinkedHashMap<String, Pair<ChatMessage, String>>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<ChatMessage, String>>?) = size > 4_000
    }

    /** C14 (whole-app audit): the cache is also bounded by its total JSON length, not only by its entry count. */
    private var encodedChars = 0L

    /** 0.1.1 J (perf audit P0-3): 1 M characters on a phone under 6 Go, 8 M above. */
    internal var encodeCacheMaxChars: Long = com.jarves.mh.runtime.MemoryProbe.encodeCacheMaxChars(com.jarves.mh.runtime.MemoryProbe.totalMem(context))

    private fun encodedMessage(m: ChatMessage): String = synchronized(encodedMessages) {
        encodedMessages[m.id]?.takeIf { it.first === m }?.second
    } ?: encodeMessage(m).toString().also { json -> synchronized(encodedMessages) { cacheEncoded(m, json) } }

    private fun cacheEncoded(m: ChatMessage, json: String) {
        encodedMessages.put(m.id, m to json)?.let { encodedChars -= it.second.length }
        encodedChars += json.length
        // Entries dropped by the count bound (removeEldestEntry) are re-counted here, so the total never drifts up.
        if (encodedMessages.size >= 4_000) encodedChars = encodedMessages.values.sumOf { it.second.length.toLong() }
        val iter = encodedMessages.entries.iterator()
        while (encodedChars > encodeCacheMaxChars && iter.hasNext()) {
            val eldest = iter.next()
            if (eldest.key == m.id) continue
            encodedChars -= eldest.value.second.length
            iter.remove()
        }
    }

    /** C14: drops the encode cache (memory trim RUNNING_LOW and up); the next save re-encodes what it writes. */
    fun releaseEncodeCache() = synchronized(encodedMessages) {
        encodedMessages.clear()
        encodedChars = 0
    }

    /** C14: the cache's size, for tests. */
    internal fun encodeCacheStats(): Pair<Int, Long> = synchronized(encodedMessages) { encodedMessages.size to encodedChars }

    @Synchronized
    fun saveMessages(projectId: String, chatId: String, messages: List<ChatMessage>) {
        writeMain(projectId, chatId, afterArchived(projectId, chatId, messages))
        com.jarves.mh.mission.TranscriptEvents.saved(projectId, chatId) // lane N: mission index
    }

    /** Writes `<chat>.json` exactly as given (the recent part when the chat has an archive). */
    private fun writeMain(projectId: String, chatId: String, messages: List<ChatMessage>) {
        val body = StringBuilder(messages.size * 256).append('[')
        messages.forEachIndexed { index, m ->
            if (index > 0) body.append(',')
            body.append(encodedMessage(m))
        }
        body.append(']')
        val projectDir = File(chatsDir, projectId).also { it.mkdirs() }
        val destination = File(projectDir, "$chatId.json")
        // C9: atomic and fsynced (a battery death mid-write leaves the previous file whole); throws on a failed write,
        // which the transcript writer catches (C8).
        AtomicText.write(destination, body.toString())
    }

    private fun encodeMessage(m: ChatMessage): JSONObject {
        return JSONObject().apply {
            put("id", m.id)
            put("fromUser", m.fromUser)
            put("text", m.text)
            put("createdAt", m.createdAt.toString())
            put("attachments", JSONArray().apply {
                m.attachments.forEach { attachment ->
                    put(JSONObject().apply {
                        put("id", attachment.id)
                        put("displayName", attachment.displayName)
                        put("relativePath", attachment.relativePath)
                        put("mimeType", attachment.mimeType)
                        put("sizeBytes", attachment.sizeBytes)
                    })
                }
            })
            put("workedMillis", m.workedMillis)
            if (m.thinking.isNotEmpty()) put("thinking", m.thinking.takeLast(8_000))
            if (m.planMode) put("planMode", true)
            m.checkpointId?.let { put("checkpointId", it) }
            if (m.auto) put("auto", true)
            m.autoKind?.let { put("autoKind", it.name); put("autoAttempt", m.autoAttempt); put("autoMax", m.autoMax) }
            if (m.welcome) put("welcome", true)
            m.changes?.let { put("changes", it.toJson()) }
            m.contextSummary?.let { put("summary", it.toJson()) }
            m.review?.let { put("review", it.toJson()) }
            // hf2: the engine-only brief around a person's message (absent on every ordinary message and in older chats).
            m.brief?.let { put("brief", it.toJson()) }
            m.usage?.let { put("usage", it.toJson()) }
            m.verify?.let { v ->
                put("verify", JSONObject().put("command", v.command).put("exit", v.exitCode).put("log", v.log.takeLast(6_000))
                    .put("ms", v.durationMillis).put("attempt", v.attempt).put("timedOut", v.timedOut))
            }
            put("workItems", JSONArray().apply {
                m.workItems.forEach { item ->
                    put(JSONObject().apply {
                        put("title", item.title)
                        put("detail", item.detail)
                        put("isComplete", item.isComplete)
                        put("isCommand", item.isCommand)
                        put("kind", item.kind.name)
                        item.tool?.let { put("tool", it) }
                        item.stopReason?.let { put("stopReason", it.name) }
                        item.raw?.let { put("raw", it.take(4_000)) }
                        put("id", item.id)
                        item.durationMillis?.let { put("ms", it) }
                        if (item.failed) put("failed", true)
                        item.output?.let { put("output", it.takeLast(4_000)) }
                        item.fullRef?.let { put("fullRef", it) }
                    })
                }
            })
        }
    }

    /** The whole transcript: archived chunks (1.0 memory, 0.4 L8) + the recent part. Use [loadRecentMessages] to show a chat. */
    fun loadMessages(projectId: String, chatId: String): List<ChatMessage> {
        val file = File(File(chatsDir, projectId), "$chatId.json")
        val main = loadLegacyMessages(file, "$projectId/$chatId")
        val chunks = archiveChunks(projectId, chatId)
        if (chunks.isEmpty()) return main
        val archived = chunks.flatMap { loadLegacyMessages(it.file, "$projectId/$chatId") }
        val ids = archived.mapTo(HashSet()) { it.id }
        return archived + main.filterNot { it.id in ids }
    }

    // ---------------------------------------------------------------------------------------------
    // 1.0 memory (0.4 L8): a long chat keeps only its recent messages in `<chat>.json` (and in memory);
    // older ones move to immutable chunk files `<chat>.older/NNNNNN-COUNT.json`, written atomically and
    // paged back in on demand. A kill between a chunk write and the main write leaves an overlap, which
    // every read drops (the chunks are always a prefix of the transcript).
    // ---------------------------------------------------------------------------------------------

    /** What a chat screen holds: the recent messages and how many older ones stay on disk. */
    data class RecentTranscript(val olderCount: Int, val messages: List<ChatMessage>)

    internal data class ArchiveChunk(val file: File, val seq: Int, val count: Int)

    private fun archiveDir(projectId: String, chatId: String) = File(File(chatsDir, projectId), "$chatId.older")

    internal fun archiveChunks(projectId: String, chatId: String): List<ArchiveChunk> =
        archiveDir(projectId, chatId).listFiles().orEmpty().mapNotNull { f ->
            val m = CHUNK_NAME.matchEntire(f.name) ?: return@mapNotNull null
            ArchiveChunk(f, m.groupValues[1].toInt(), m.groupValues[2].toInt())
        }.sortedBy { it.seq }

    private val lastArchivedIds = HashMap<String, String?>()

    /** Id of the last archived message (parses only the last, small chunk; cached). */
    @Synchronized
    fun lastArchivedId(projectId: String, chatId: String): String? = lastArchivedIds.getOrPut("$projectId/$chatId") {
        archiveChunks(projectId, chatId).lastOrNull()?.let { loadLegacyMessages(it.file, "$projectId/$chatId").lastOrNull()?.id }
    }

    fun archivedCount(projectId: String, chatId: String): Int = archiveChunks(projectId, chatId).sumOf { it.count }

    /** Code critic r6 N2: [afterArchived] for a chat's unsaved snapshot; reads only. */
    fun withoutArchived(projectId: String, chatId: String, messages: List<ChatMessage>): List<ChatMessage> =
        afterArchived(projectId, chatId, messages)

    /** [messages] without the archived prefix it may still carry (paged-in messages, a full-list writer). */
    private fun afterArchived(projectId: String, chatId: String, messages: List<ChatMessage>): List<ChatMessage> {
        val last = lastArchivedId(projectId, chatId) ?: return messages
        val i = messages.indexOfFirst { it.id == last }
        return if (i >= 0) messages.subList(i + 1, messages.size).toList() else messages
    }

    /**
     * The recent part of a chat, at most [window] (+[slack] before trimming) messages; a longer recent part
     * (a 0.3 chat, a long session) is archived first.
     */
    @Synchronized
    fun loadRecentMessages(projectId: String, chatId: String, window: Int = RECENT_WINDOW, slack: Int = RECENT_SLACK): RecentTranscript {
        val file = File(File(chatsDir, projectId), "$chatId.json")
        var main = afterArchived(projectId, chatId, loadLegacyMessages(file, "$projectId/$chatId"))
        if (main.size > window + slack) {
            // Code critic r6 M2: on a full disk the trim waits (the recent part is just longer until space returns);
            // the open never throws. A chunk that did land is not shown twice.
            try {
                val excess = main.subList(0, main.size - window).toList()
                archiveMessages(projectId, chatId, excess)
                val recent = main.subList(excess.size, main.size).toList()
                writeMain(projectId, chatId, recent)
                main = recent
            } catch (e: java.io.IOException) {
                android.util.Log.w("Outlaw", "chat trim waits for space: ${e.javaClass.simpleName}") // r7 N2: class only
                main = afterArchived(projectId, chatId, main)
            }
        }
        return RecentTranscript(archivedCount(projectId, chatId), capToolOutputs(projectId, chatId, main))
    }

    /** Long finished tool outputs leave memory (their whole text goes to [ToolOutputStore]). */
    fun capToolOutputs(projectId: String, chatId: String, messages: List<ChatMessage>): List<ChatMessage> {
        if (messages.none { m -> m.workItems.any { it.isComplete && ToolOutputStore.needsCap(it) } }) return messages
        val dir = ToolOutputStore.dir(chatsDir.parentFile ?: chatsDir, projectId, chatId)
        return messages.map { ToolOutputStore.cap(dir, it) }
    }

    /** Moves [messages] (the oldest of the recent part, in order) into a new chunk. Already archived ones are skipped. */
    @Synchronized
    fun archiveMessages(projectId: String, chatId: String, messages: List<ChatMessage>) {
        val fresh = afterArchived(projectId, chatId, messages)
        if (fresh.isEmpty()) return
        val dir = archiveDir(projectId, chatId).also { it.mkdirs() }
        val seq = (archiveChunks(projectId, chatId).lastOrNull()?.seq ?: 0) + 1
        val body = StringBuilder(fresh.size * 256).append('[')
        fresh.forEachIndexed { i, m -> if (i > 0) body.append(','); body.append(encodedMessage(m)) }
        body.append(']')
        val target = File(dir, "%06d-%d.json".format(java.util.Locale.ROOT, seq, fresh.size))
        // C9: atomic + fsync, like the chat file.
        AtomicText.write(target, body.toString())
        lastArchivedIds["$projectId/$chatId"] = fresh.last().id
        // Finished messages leave memory: drop their cached JSON too.
        synchronized(encodedMessages) { fresh.forEach { m -> encodedMessages.remove(m.id)?.let { encodedChars -= it.second.length } } }
    }

    /** Archived messages [endExclusive - limit, endExclusive) (indexes from the start of the chat); reads only the chunks needed. */
    fun loadArchivedPage(projectId: String, chatId: String, endExclusive: Int, limit: Int): List<ChatMessage> {
        val start = (endExclusive - limit).coerceAtLeast(0)
        if (endExclusive <= start) return emptyList()
        val out = ArrayList<ChatMessage>()
        var offset = 0
        for (chunk in archiveChunks(projectId, chatId)) {
            val from = offset
            val to = offset + chunk.count
            offset = to
            if (to <= start) continue
            if (from >= endExclusive) break
            val msgs = loadLegacyMessages(chunk.file, "$projectId/$chatId")
            out += msgs.subList((start - from).coerceIn(0, msgs.size), (endExclusive - from).coerceIn(0, msgs.size))
        }
        return capToolOutputs(projectId, chatId, out)
    }

    /** "Résumer et continuer": agy's last reported context size for a chat (null clears it). */
    fun saveChatContextTokens(projectId: String, chatId: String, tokens: Long?) {
        val key = "chat_ctx_tokens_${projectId}_$chatId"
        preferences.edit { if (tokens == null) remove(key) else putLong(key, tokens) }
    }

    fun chatContextTokens(projectId: String, chatId: String): Long? =
        preferences.getLong("chat_ctx_tokens_${projectId}_$chatId", -1L).takeIf { it > 0 }

    /** The turn count at which the person said "Plus tard" to the summary suggestion (null clears it). */
    fun saveCompactSnooze(projectId: String, chatId: String, turns: Int?) {
        val key = "chat_compact_snooze_${projectId}_$chatId"
        preferences.edit { if (turns == null) remove(key) else putInt(key, turns) }
    }

    fun compactSnooze(projectId: String, chatId: String): Int? =
        preferences.getInt("chat_compact_snooze_${projectId}_$chatId", -1).takeIf { it >= 0 }

    /** M12: remove one chat's saved messages (the drawer's Delete, after its Undo window). */
    fun deleteChatMessages(projectId: String, chatId: String) {
        File(File(chatsDir, projectId), "$chatId.json").delete()
        archiveDir(projectId, chatId).deleteRecursively()
        synchronized(this) { lastArchivedIds.remove("$projectId/$chatId") }
    }

    fun deleteProjectChats(projectId: String) {
        synchronized(this) { lastArchivedIds.keys.removeAll { it.startsWith("$projectId/") } }
        File(chatsDir, projectId).deleteRecursively()
        File(chatsDir, "$projectId.json").delete()
    }

    /** C9: chats whose file could not be read since the last [takeDamagedNotice] ("project/chat"). */
    private val damagedChats = java.util.Collections.synchronizedSet(LinkedHashSet<String>())

    /**
     * C9: true once for a chat whose file (or an archived chunk) could not be read and was set aside as
     * `<file>.corrupt-<time>`: the chat says « Discussion endommagée » once.
     */
    fun takeDamagedNotice(projectId: String, chatId: String): Boolean = damagedChats.remove("$projectId/$chatId")

    /**
     * C9: true when a chat file (or the chat index) of [projectId] was set aside as unreadable. The quick-project
     * cleanup then never deletes the project: what is left of the person's chat stays on the phone.
     */
    fun hasDamagedChatData(projectId: String): Boolean {
        val dir = File(chatsDir, projectId)
        if (!dir.isDirectory) return false
        return dir.walkTopDown().maxDepth(2).any { it.isFile && CORRUPT_MARK in it.name }
    }

    /** C9: moves an unreadable [file] aside (never deleted, never overwritten by the next save). */
    private fun quarantine(file: File, chatKey: String?) {
        val aside = File(file.parentFile, "${file.name}$CORRUPT_MARK${System.currentTimeMillis()}")
        if (!file.renameTo(aside)) runCatching { file.copyTo(aside, overwrite = false); file.delete() }
        if (chatKey != null) damagedChats += chatKey
        android.util.Log.w("Outlaw", "unreadable chat file set aside: ${aside.name}")
    }

    /**
     * Reads a chat file. C9 (whole-app audit, MUST): an empty or torn file (a battery death mid-write before AtomicText)
     * used to read as an empty chat, which the next save then wrote over. Now it is set aside first ([quarantine]).
     */
    private fun loadLegacyMessages(file: File, chatKey: String? = null): List<ChatMessage> {
        if (!file.exists()) return emptyList()
        return runCatching {
            // We always write at least "[]": a zero-byte file is a torn write, not an empty chat.
            if (file.length() == 0L) throw org.json.JSONException("empty chat file")
            val arr = JSONArray(file.readText())
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                ChatMessage(
                    id = obj.getString("id"),
                    fromUser = obj.getBoolean("fromUser"),
                    text = obj.getString("text"),
                    createdAt = runCatching { Instant.parse(obj.getString("createdAt")) }
                        .getOrDefault(Instant.now()),
                    attachments = obj.optJSONArray("attachments")?.let { attachments ->
                        (0 until attachments.length()).mapNotNull { index ->
                            runCatching {
                                attachments.getJSONObject(index).let { attachment ->
                                    ChatAttachment(
                                        id = attachment.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                                        displayName = attachment.getString("displayName"),
                                        relativePath = attachment.getString("relativePath"),
                                        mimeType = attachment.optString("mimeType", "application/octet-stream"),
                                        sizeBytes = attachment.optLong("sizeBytes", 0L),
                                    )
                                }
                            }.getOrNull()
                        }
                    }.orEmpty(),
                    workedMillis = obj.optLong("workedMillis", 0L),
                    thinking = obj.optString("thinking", ""),
                    planMode = obj.optBoolean("planMode", false),
                    checkpointId = obj.optString("checkpointId").takeIf(String::isNotBlank),
                    auto = obj.optBoolean("auto", false),
                    autoKind = com.jarves.mh.model.AutoKind.entries.firstOrNull { it.name == obj.optString("autoKind") },
                    autoAttempt = obj.optInt("autoAttempt"),
                    autoMax = obj.optInt("autoMax"),
                    welcome = obj.optBoolean("welcome", false) ||
                        (!obj.getBoolean("fromUser") && obj.getString("text") == com.jarves.mh.model.LEGACY_WELCOME_TEXT),
                    changes = obj.optJSONObject("changes")?.let(com.jarves.mh.harness.TurnChanges::fromJson),
                    contextSummary = obj.optJSONObject("summary")?.let(com.jarves.mh.harness.ContextSummary::fromJson),
                    review = obj.optJSONObject("review")?.let(com.jarves.mh.harness.TurnReview::fromJson),
                    brief = com.jarves.mh.model.PromptWrap.fromJson(obj.optJSONObject("brief")),
                    usage = com.jarves.mh.model.ReplyUsage.fromJson(obj.optJSONObject("usage")),
                    verify = obj.optJSONObject("verify")?.let { v ->
                        com.jarves.mh.model.VerifyResult(v.optString("command"), v.optInt("exit"), v.optString("log"), v.optLong("ms"), v.optInt("attempt", 1), v.optBoolean("timedOut"))
                    },
                    workItems = obj.optJSONArray("workItems")?.let { workItems ->
                        (0 until workItems.length()).mapNotNull { index ->
                            runCatching {
                                workItems.getJSONObject(index).let { item ->
                                    val title = item.optString("title")
                                    com.jarves.mh.model.ActivityItem(
                                        title = title,
                                        detail = item.optString("detail"),
                                        isComplete = item.optBoolean("isComplete", true),
                                        isCommand = item.optBoolean("isCommand", false),
                                        // Typed since 0.3; older chats are mapped from their title once.
                                        kind = runCatching { com.jarves.mh.model.ActivityKind.valueOf(item.getString("kind")) }
                                            .getOrElse { com.jarves.mh.model.ActivityKind.fromLegacyTitle(title) },
                                        tool = item.optString("tool").takeIf(String::isNotBlank) ?: com.jarves.mh.model.legacyToolOf(title),
                                        id = item.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                                        durationMillis = item.optLong("ms", -1L).takeIf { it >= 0 },
                                        failed = item.optBoolean("failed", false),
                                        output = item.optString("output").takeIf(String::isNotEmpty),
                                        fullRef = item.optString("fullRef").takeIf(String::isNotBlank),
                                        stopReason = runCatching { com.jarves.mh.model.StopReason.valueOf(item.getString("stopReason")) }.getOrNull(),
                                        raw = item.optString("raw").takeIf(String::isNotBlank),
                                    )
                                }
                            }.getOrNull()
                        }
                    }.orEmpty(),
                ).let(::splitLegacyBrief)
            }
        }.getOrElse { e ->
            // Code critic r1 S2: only a file that really cannot be parsed is set aside. An OutOfMemoryError (a big but
            // valid chat under memory pressure) or any other surprise propagates instead of hiding a good chat.
            if (e !is org.json.JSONException && e !is IllegalArgumentException && e !is java.io.IOException) throw e
            quarantine(file, chatKey)
            emptyList()
        }
    }

    /**
     * hf2: a person's message saved by 2.0.0-beta2 carried an agent's whole brief as its text. It is split once on
     * load: the bubble shows what they typed, the engine still gets the same bytes (brief + text). Never throws.
     */
    private fun splitLegacyBrief(m: ChatMessage): ChatMessage {
        if (!m.fromUser || m.brief != null) return m
        val (wrap, shown) = runCatching { com.jarves.mh.outlaw.agents.AgentBrief.splitComposed(m.text) }.getOrNull() ?: return m
        return m.copy(text = shown, brief = wrap)
    }

    private fun String.toChatTitle(): String {
        val clean = replace(Regex("\\s+"), " ").trim()
        return if (clean.length <= 42) clean else clean.take(39).trimEnd() + "…"
    }

    companion object {
        /** Messages a chat keeps in memory and in `<chat>.json` (1.0 memory, 0.4 L8). */
        const val RECENT_WINDOW = 200
        /** Growth allowed before the next trim (a trim writes one chunk; not on every message). */
        const val RECENT_SLACK = 50
        /** Messages paged back in per "earlier messages" tap. */
        const val OLDER_PAGE = 100
        private val CHUNK_NAME = Regex("(\\d{6})-(\\d+)\\.json")
        /** C14: the encode cache keeps at most this many JSON characters (~16 MB of UTF-16). */
        const val ENCODE_CACHE_MAX_CHARS = 8_000_000L
        /** C9: suffix of an unreadable chat file set aside (followed by the time in ms). */
        const val CORRUPT_MARK = ".corrupt-"
    }
}
