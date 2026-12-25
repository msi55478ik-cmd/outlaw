package com.jarves.mh.outlaw.tool.builtin


import android.content.Context
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** Where the person's MCP secrets (GitHub token, Context7 key, search key) live: the app's encrypted vault. */
interface McpSecrets {
    fun get(slot: String): String?
    fun set(slot: String, secret: String?)
}

/**
 * The person's built-in/remote MCP choices (one small app-private JSON file; secrets are NOT in it, only in
 * [McpSecrets]). Defaults: every built-in ON, every remote preset OFF, GitHub read-only ON, search = DuckDuckGo.
 */
class BuiltinMcpSettings(
    private val file: File,
    val secrets: McpSecrets,
    /** MCPX-B: an OAuth preset's Authorization value (`Bearer vault:…`, a handle) when connected, else null. */
    val oauth: (String) -> String? = { null },
) {
    private val lock = Any()
    private fun read(): JSONObject = runCatching { JSONObject(file.readText()) }.getOrNull() ?: JSONObject()
    private fun write(o: JSONObject) { file.parentFile?.mkdirs(); com.jarves.mh.outlaw.tool.fs.writeAtomically(file, o.toString()) }

    /**
     * v22-mcp (Guest 11:19 « la recherche est tout est activé »): the built-ins are always on for every engine and have
     * no switch any more; a value written by an older version is ignored.
     */
    @Suppress("UNUSED_PARAMETER")
    fun builtinOn(id: String): Boolean = true
    fun setBuiltin(id: String, on: Boolean) = synchronized(lock) {
        val o = read(); val off = o.optJSONArray("off")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty().toMutableSet()
        if (on) off -= id else off += id
        write(o.put("off", org.json.JSONArray(off.sorted())))
    }

    fun remoteOn(id: String): Boolean = synchronized(lock) { read().optJSONObject("remote")?.optJSONObject(id)?.optBoolean("on", false) ?: false }
    fun githubReadOnly(): Boolean = synchronized(lock) { read().optJSONObject("remote")?.optJSONObject(RemotePresets.GITHUB.id)?.optBoolean("readOnly", true) ?: true }
    fun setRemote(id: String, on: Boolean, readOnly: Boolean? = null) = synchronized(lock) {
        val o = read(); val r = o.optJSONObject("remote") ?: JSONObject(); val p = r.optJSONObject(id) ?: JSONObject()
        p.put("on", on); readOnly?.let { p.put("readOnly", it) }
        write(o.put("remote", r.put(id, p)))
        // F2 fix round (critic S3): a switch change starts its « Connecté » over (it must be reached again).
        RemotePresets.all.firstOrNull { it.id == id }?.let { com.jarves.mh.mcp.McpStartFailures.forget(it.serverName) }
    }

    /** MCPX-B: the Blender (PC) entry's host and port (no secret). */
    fun blenderHost(): String? = synchronized(lock) { read().optJSONObject("remote")?.optJSONObject(BlenderLan.ID)?.optString("host")?.ifBlank { null } }
    fun blenderPort(): Int = synchronized(lock) { read().optJSONObject("remote")?.optJSONObject(BlenderLan.ID)?.optInt("port", BlenderLan.DEFAULT_PORT) ?: BlenderLan.DEFAULT_PORT }
    fun setBlender(host: String, port: Int) = synchronized(lock) {
        val o = read(); val r = o.optJSONObject("remote") ?: JSONObject(); val p = r.optJSONObject(BlenderLan.ID) ?: JSONObject()
        p.put("host", host.trim()).put("port", port)
        write(o.put("remote", r.put(BlenderLan.ID, p)))
    }

    /** 2.2 « Blender sur ce téléphone »: on/off and port in this file; the pairing code ONLY in the Coffre ([secrets]). */
    fun blenderPhoneOn(): Boolean = remoteOn(BlenderPhone.ID)
    fun blenderPhonePort(): Int = synchronized(lock) {
        read().optJSONObject("remote")?.optJSONObject(BlenderPhone.ID)?.optInt("port", BlenderPhone.DEFAULT_PORT)?.takeIf(BlenderPhone::validPort) ?: BlenderPhone.DEFAULT_PORT
    }
    fun setBlenderPhonePort(port: Int) = synchronized(lock) {
        require(BlenderPhone.validPort(port)) { "port out of range" }
        val o = read(); val r = o.optJSONObject("remote") ?: JSONObject(); val p = r.optJSONObject(BlenderPhone.ID) ?: JSONObject()
        write(o.put("remote", r.put(BlenderPhone.ID, p.put("port", port))))
    }
    fun blenderPhoneCode(): String? = secrets.get(BlenderPhone.CODE_SLOT)?.takeIf(BlenderPhone::validCode)
    /** A valid 6-digit code, or null / "" to remove it. */
    fun setBlenderPhoneCode(code: String?) {
        val clean = code?.let(BlenderPhone::cleanCode)?.takeIf(BlenderPhone::validCode)
        secrets.set(BlenderPhone.CODE_SLOT, clean)
    }

    /** v22-mcp: OAuth servers the person added by URL (id, url, title; never a token). */
    fun customRemotes(): List<RemotePresets.Preset> = synchronized(lock) {
        val a = read().optJSONArray("customRemote") ?: return@synchronized emptyList()
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { o -> RemotePresets.customOAuth(o.optString("url"), o.optString("title"))?.takeIf { it.id == o.optString("id") } } }
    }

    fun addCustomRemote(p: RemotePresets.Preset) = synchronized(lock) {
        val o = read(); val a = o.optJSONArray("customRemote") ?: JSONArray()
        val keep = JSONArray(); for (i in 0 until a.length()) a.optJSONObject(i)?.takeIf { it.optString("id") != p.id }?.let(keep::put)
        keep.put(JSONObject().put("id", p.id).put("url", p.url).put("title", p.title))
        write(o.put("customRemote", keep))
    }

    fun removeCustomRemote(id: String) = synchronized(lock) {
        val o = read(); val a = o.optJSONArray("customRemote") ?: return@synchronized
        val keep = JSONArray(); for (i in 0 until a.length()) a.optJSONObject(i)?.takeIf { it.optString("id") != id }?.let(keep::put)
        write(o.put("customRemote", keep))
    }

    fun searchProvider(): SearchProvider = synchronized(lock) { SearchProvider.of(read().optString("search", "")) }
    fun setSearchProvider(p: SearchProvider) = synchronized(lock) { write(read().put("search", p.id)) }

    companion object {
        /**
         * UXV1 (P-UXV1-1): how many built-in servers are ON, read from the same file without opening the vault (the
         * Réglages summary only needs the switches).
         */
        fun countOn(context: Context): Int =
            BuiltinMcpSettings(File(context.filesDir, "outlaw/mcp_builtin.json"), NoSecrets).let { s -> BuiltinMcp.ids.count(s::builtinOn) }

        private object NoSecrets : McpSecrets {
            override fun get(slot: String): String? = null
            override fun set(slot: String, secret: String?) = Unit
        }

        fun forApp(context: Context): BuiltinMcpSettings = BuiltinMcpSettings(
            File(context.filesDir, "outlaw/mcp_builtin.json"), VaultMcpSecrets(context),
            oauth = { id -> runCatching { com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuthAndroid.flow(context).authorization(id) }.getOrNull() },
        ).also { s -> RemotePresets.custom = runCatching { s.customRemotes() }.getOrDefault(RemotePresets.custom) }
    }
}

/** [McpSecrets] on the same encrypted vault as the provider keys (namespace `outlaw.mcp`); ids in a private prefs file. */
class VaultMcpSecrets(context: Context) : McpSecrets {
    private val vault = com.jarves.mh.outlaw.provider.ApiKeyVaultBackend(com.jarves.mh.data.ApiKeyVault(context))
    private val prefs = context.getSharedPreferences("outlaw_mcp_secrets", Context.MODE_PRIVATE)

    override fun get(slot: String): String? = prefs.getString(slot, null)?.let { id -> vault.get(NS, id)?.let { String(it) } }

    override fun set(slot: String, secret: String?) {
        prefs.getString(slot, null)?.let { runCatching { vault.remove(NS, it) } }
        if (secret.isNullOrBlank()) { prefs.edit().remove(slot).apply(); return }
        val id = vault.add(NS, "mcp:$slot", secret.trim().toCharArray())
        prefs.edit().putString(slot, id).apply()
    }

    companion object { const val NS = "outlaw.mcp" }
}

/**
 * The remote presets « En ligne »: OFF by default, one toggle each. They join the native engine's MCP servers through
 * [com.jarves.mh.outlaw.tool.mcp.NativeMcpPool] (HTTP [McpTool] = NETWORK: every call asks in « Demander »).
 */
object RemotePresets {
    /** MCPX-B: how a preset authenticates — nothing, a key the person pastes, or OAuth 2.1 (no key at all). */
    enum class AuthKind { NONE, KEY, OAUTH }

    data class Preset(
        val id: String,
        val serverName: String,
        val url: String,
        val keyHeader: String?,
        val keyRequired: Boolean,
        val keyPrefix: String = "",
        val auth: AuthKind = if (keyHeader == null) AuthKind.NONE else AuthKind.KEY,
        /** v22-mcp: the name on the Connecteurs row (brands are not translated). */
        val title: String = id.replaceFirstChar(Char::uppercase),
    )

    /**
     * v22-mcp (Guest 11:16 « Pourquoi tu n'as pas mis de connecteur oauth »): a remote server that signs in with OAuth —
     * no key to paste. Only servers whose real metadata was read from the box on 2026-10-26 (protected-resource +
     * authorization-server documents, S256, Dynamic Client Registration accepted for `outlaw://oauth/callback` or the
     * loopback redirect) are listed; GitHub, Slack, Box, HubSpot and Google Drive offer no registration and Figma refuses
     * it, so they are not here.
     */
    private fun oauth(id: String, title: String, url: String) =
        Preset(id, "outlaw-$id", url, "Authorization", keyRequired = true, keyPrefix = "Bearer ", auth = AuthKind.OAUTH, title = title)

    val GITHUB = Preset("github", "outlaw-github", "https://api.githubcopilot.com/mcp/", "Authorization", keyRequired = true, keyPrefix = "Bearer ", title = "GitHub")
    val CONTEXT7 = Preset("context7", "outlaw-context7", "https://mcp.context7.com/mcp", "CONTEXT7_API_KEY", keyRequired = false, title = "Context7")
    val DEEPWIKI = Preset("deepwiki", "outlaw-deepwiki", "https://mcp.deepwiki.com/mcp", null, keyRequired = false, title = "DeepWiki")
    /** MCPX-B (plan §0.1 / §1.2): Higgsfield takes no API key — « Se connecter » runs the MCP OAuth flow. */
    val HIGGSFIELD = Preset("higgsfield", "outlaw-higgsfield", "https://mcp.higgsfield.ai/mcp", "Authorization", keyRequired = true, keyPrefix = "Bearer ", auth = AuthKind.OAUTH)
    /** 2.0 Reason Machines (Guest 2026-10-24 17:23Z): the Reason Network team MCP — OFF by default, opt-in like the others. */
    val REASON = Preset("reason", "outlaw-reason-network", com.jarves.mh.v2arch.reason.ReasonNetwork.URL, null, keyRequired = false, title = "Reason Network")
    /** v22-mcp: the OAuth catalog (searchable in Connecteurs; connected ones go to every engine through the bridge). */
    val CATALOG_OAUTH = listOf(
        oauth("notion", "Notion", "https://mcp.notion.com/mcp"),
        oauth("linear", "Linear", "https://mcp.linear.app/mcp"),
        oauth("sentry", "Sentry", "https://mcp.sentry.dev/mcp"),
        oauth("atlassian", "Atlassian", "https://mcp.atlassian.com/v1/mcp"),
        oauth("stripe", "Stripe", "https://mcp.stripe.com"),
        oauth("vercel", "Vercel", "https://mcp.vercel.com"),
        oauth("supabase", "Supabase", "https://mcp.supabase.com/mcp"),
        oauth("canva", "Canva", "https://mcp.canva.com/mcp"),
        oauth("asana", "Asana", "https://mcp.asana.com/mcp"),
        oauth("paypal", "PayPal", "https://mcp.paypal.com/mcp"),
        oauth("huggingface", "Hugging Face", "https://huggingface.co/mcp"),
        oauth("zapier", "Zapier", "https://mcp.zapier.com/api/mcp/mcp"),
        oauth("dropbox", "Dropbox", "https://mcp.dropbox.com/mcp"),
        oauth("intercom", "Intercom", "https://mcp.intercom.com/mcp"),
        oauth("monday", "monday.com", "https://mcp.monday.com/mcp"),
        oauth("webflow", "Webflow", "https://mcp.webflow.com/mcp"),
        oauth("wix", "Wix", "https://mcp.wix.com/mcp"),
        oauth("square", "Square", "https://mcp.squareup.com/mcp"),
        oauth("neon", "Neon", "https://mcp.neon.tech/mcp"),
        oauth("netlify", "Netlify", "https://netlify-mcp.netlify.app/mcp"),
        // 0.2.4 (GAPS B6): metadata read from the box on 2026-11-06 — S256, DCR accepted outlaw://oauth/callback.
        oauth("postman", "Postman", "https://mcp.postman.com/mcp"),
        // 0.2.4 (Guest 5 nov. 16:36, appllama.io): metadata read 2026-11-06 — S256, DCR accepted outlaw://oauth/callback.
        oauth("appllama", "Appllama", "https://mcp.appllama.io/mcp"),
    )

    /**
     * v22-mcp: servers the person added by URL whose sign-in is OAuth (discovered when they tapped « Connecter »), loaded
     * from the settings file by the app; same rules as a catalog entry (USER scope, app provenance, exact URL).
     */
    @Volatile var custom: List<Preset> = emptyList()

    private val builtins = listOf(GITHUB, CONTEXT7, DEEPWIKI, HIGGSFIELD, REASON) + CATALOG_OAUTH
    val all: List<Preset> get() = builtins + custom.filter { c -> builtins.none { it.id == c.id || it.url == c.url } }

    /** v22-mcp: an OAuth entry for a URL the person typed (id from the host, stable across launches). */
    fun customOAuth(url: String, title: String? = null): Preset? {
        val host = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        if (!url.startsWith("https://")) return null
        val id = "u-" + host.replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40)
        return oauth(id, title?.takeIf { it.isNotBlank() } ?: host.removePrefix("mcp.").substringBefore('.').replaceFirstChar(Char::uppercase), url)
    }

    fun secretSlot(p: Preset) = "remote.${p.id}"

    /**
     * The servers to connect now: only presets switched on (and, for GitHub, with a token; for an OAuth preset,
     * connected — its header is a vault handle, resolved at the transport edge), plus Blender (PC) when on.
     */
    /** Test seam only (MCPX-A7-b): points a preset at a local fake; production code never writes it. */
    internal val testUrls = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun urlOf(p: Preset): String = testUrls[p.id] ?: p.url

    /**
     * MCPX-A7-a (RV-MCPX3 MUST-1): the OAuth preset that owns [server], or null. Requires the app-side provenance a config
     * file cannot set ([McpServer.appPreset], stamped by [servers] only), USER scope, the preset's server name/id AND the
     * preset's exact URL. A guest-written agy entry with the same name, at any URL, is never a preset server.
     */
    fun oauthPresetOf(server: McpServer): Preset? {
        if (server.scope != McpScope.USER) return null
        return all.firstOrNull {
            it.auth == AuthKind.OAUTH && server.appPreset == it.id && it.serverName == server.name && it.serverName == server.id && server.url == urlOf(it)
        }
    }

    fun servers(s: BuiltinMcpSettings): List<McpServer> = all.filter { s.remoteOn(it.id) }.mapNotNull { p ->
        if (p.auth == AuthKind.OAUTH) {
            val auth = s.oauth(p.id) ?: return@mapNotNull null
            return@mapNotNull McpServer(id = p.serverName, name = p.serverName, transport = McpTransport.HTTP, url = urlOf(p), headers = mapOf(p.keyHeader!! to auth), scope = McpScope.USER, appPreset = p.id)
        }
        val key = p.keyHeader?.let { s.secrets.get(secretSlot(p))?.takeIf(String::isNotBlank) }
        if (p.keyRequired && key == null) return@mapNotNull null
        val headers = LinkedHashMap<String, String>()
        if (key != null) headers[p.keyHeader] = p.keyPrefix + key
        if (p == GITHUB && s.githubReadOnly()) headers["X-MCP-Readonly"] = "true"
        McpServer(id = p.serverName, name = p.serverName, transport = McpTransport.HTTP, url = urlOf(p), headers = headers, scope = McpScope.USER, appPreset = p.id)
    } + listOfNotNull(BlenderLan.serverFor(s))
}

/** The catalog « Intégrés »: in-process, offline, zero download. */
object BuiltinMcp {
    const val SEARCH_SLOT = "search.key"
    val ids = listOf(FilesystemServer.ID, GitServer.ID, FetchServer.ID, MemoryServer.ID, ThinkingServer.ID, TimeServer.ID, SqliteServer.ID, KeyedSearchTool.ID)

    data class Deps(
        val exec: LinuxExec?,
        val memoryFile: File,
        val fetcher: SafeFetcher = SafeFetcher(),
        val sql: SqlBackend = AndroidSql,
        val search: () -> Pair<SearchProvider, String?> = { SearchProvider.DUCKDUCKGO to null },
    )

    fun tools(d: Deps, on: (String) -> Boolean = { true }): List<Tool> = buildList {
        if (on(FilesystemServer.ID)) addAll(FilesystemServer.tools())
        if (on(GitServer.ID) && d.exec != null) addAll(GitServer.tools(d.exec))
        if (on(FetchServer.ID)) addAll(FetchServer.tools(d.fetcher))
        if (on(MemoryServer.ID)) addAll(MemoryServer.tools(KnowledgeGraph(d.memoryFile)))
        if (on(ThinkingServer.ID)) addAll(ThinkingServer.tools())
        if (on(TimeServer.ID)) addAll(TimeServer.tools())
        if (on(SqliteServer.ID)) addAll(SqliteServer.tools(d.sql))
        if (on(KeyedSearchTool.ID)) add(KeyedSearchTool(d.search))
    }

    /**
     * The app's set for one run (offered through tool_search with the other deferred tools). v22-mcp: the native engine
     * passes [connectors] = false — it gets the connected connectors as direct tools (OutlawEngineWiring's mcp list).
     */
    fun forApp(context: Context, exec: LinuxExec?, connectors: Boolean = true): List<Tool> {
        val s = BuiltinMcpSettings.forApp(context)
        return tools(Deps(exec, File(context.filesDir, "outlaw/memory-graph.json"), search = webSearch(context, s)), s::builtinOn) +
            blenderTools(context, s, exec) +
            // 2.2: 3D assets for every agent — free libraries (Poly Haven) and generators behind the person's own key (Coffre).
            com.jarves.mh.outlaw.assets.AssetTools.forApp { slot -> s.secrets.get(slot) } +
            godotTools(context, exec) +
            // 2.0.0-beta2 « Connecteurs »: the connected connectors' tools (mail read/triage/draft, GitHub, Notion…).
            // 0.2.0 AC3: the phone's calendar, contacts and alarms (each call on its card).
            if (connectors) com.jarves.mh.outlaw.connect.ConnectorTools.forApp(context) + com.jarves.mh.outlaw.connect.PhoneTools.forApp(context) else emptyList()
    }

    /**
     * v22-mcp: the « Intégrés » a CLI engine gets through the app's bridge: the ones switched on, minus those the engine
     * already has natively and that act on paths (filesystem, git) or only make sense inside the native loop (thinking).
     */
    val bridgeExcluded: Set<String> = setOf(FilesystemServer.ID, GitServer.ID, ThinkingServer.ID)

    /** v22-mcp: the search key from the Coffre only (an older version's saved key still works until it is filed there). */
    private fun webSearch(context: Context, s: BuiltinMcpSettings): () -> Pair<SearchProvider, String?> = {
        WebSearchKeys.resolve(
            runCatching { WebSearchKeys.coffreOf(com.jarves.mh.outlaw.vault.KeystoreSecretVault.forApp(context)) }.getOrDefault { null },
        ) { s.searchProvider() to s.secrets.get(SEARCH_SLOT) }
    }

    /**
     * 2.2: Blender for every agent — Outlaw's own headless Blender in its Linux (installed on demand), or the Blender app
     * on this phone when the person switched it on with its pairing code. S7: behind its own switch (Réglages › Outils ›
     * Blender), on by default. Empty when neither target is there.
     */
    private fun blenderTools(context: Context, s: BuiltinMcpSettings, exec: LinuxExec?): List<Tool> =
        if (s.builtinOn(BlenderPhone.TOOLS_ID)) BlenderPhone.tools(s, exec?.takeIf { it.available() }?.let { BlenderEngine.forApp(context, it) }) else emptyList()

    /** 2.2 « Godot dans Outlaw »: game tools for every agent — Outlaw's own headless Godot in its Linux (installed on demand). */
    private fun godotTools(context: Context, exec: LinuxExec?): List<Tool> = com.jarves.mh.outlaw.godot.GodotTools.forApp(context, exec)

    /**
     * The bridge's tool-set ids (its config signature). F2: Blender and Godot count too, so an engine's config is rewritten
     * (and a warm engine restarted) when they appear or go.
     */
    fun bridgeToolIds(context: Context, exec: LinuxExec? = null): List<String> {
        val s = BuiltinMcpSettings.forApp(context)
        return ids.filter { it !in bridgeExcluded && s.builtinOn(it) }.map { "builtin:$it" } +
            blenderTools(context, s, exec).map { "blender:" + it.spec.name } +
            godotTools(context, exec).map { "godot:" + it.spec.name }
    }

    /**
     * What a CLI engine (Claude Code, agy, the ACP engines) gets from the app's bridge: the « Intégrés » switched on and,
     * F2 (beta-3: the bridge carried only those), Blender and Godot under the same conditions as the native engine
     * ([forApp]): Blender when its switch is on and a target is there (the paired Blender app, or Outlaw's Linux),
     * Godot when Outlaw's Linux is there. Each Blender or Godot call still asks in the broker like any bridge call.
     */
    fun bridgeTools(context: Context, exec: LinuxExec?): List<Tool> {
        val s = BuiltinMcpSettings.forApp(context)
        return tools(Deps(exec, File(context.filesDir, "outlaw/memory-graph.json"), search = webSearch(context, s))) { id ->
            id !in bridgeExcluded && s.builtinOn(id)
        } + blenderTools(context, s, exec) + godotTools(context, exec)
    }
}
