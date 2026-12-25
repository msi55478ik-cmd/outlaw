package com.jarves.mh.ui.v021.plugins

import java.text.Normalizer
import java.util.Locale
import org.json.JSONObject

/**
 * OUTLAW 0.2.1 n°8 — Antigravity's Marketplace on a phone. The catalogue is a curated JSON asset
 * (assets/v021p/plugins.json): partner plugins Antigravity lists, each mapped to the remote MCP preset Outlaw really
 * installs (RemotePresets) — the same server then reaches every engine, the Antigravity engine included, through the
 * app's bridge (AgyMcpRender). A plugin Outlaw cannot install (Figma refuses client registration, Firebase has no
 * remote server) is not in the file, and [PluginCatalog.parse] drops any entry whose preset the app does not know, so
 * no row can carry a dead « Ajouter ».
 *
 * agy's own marketplace (`agy plugin install <name>@antigravity-plugins-official`, `agy plugin list --json`) needs a
 * signed-in agy and network from the PRoot; not verified on a phone yet, so it is not driven from here.
 */
enum class PluginShelf { DEV, PRODUCTIVITY, HOSTING }

/** How « Ajouter » connects: OAuth sign-in in the browser, a key/token page, or nothing to sign in. */
enum class PluginAuth { OAUTH, KEY, NONE }

data class Plugin(
    val id: String,
    /** The RemotePresets id Outlaw installs for it. */
    val preset: String,
    val name: String,
    val developer: String,
    val shelf: PluginShelf,
    val featured: Boolean,
    val site: String,
    val line: String,
    val about: String,
    val prompts: List<String>,
    val auth: PluginAuth = PluginAuth.OAUTH,
)

object PluginCatalog {
    const val ASSET = "v021p/plugins.json"

    /**
     * The ids (→ brand names) the asset carries, readable without a Context: the thread's fence renderer decides from
     * them whether an ```outlaw-plugin block is a card (V021PCatalogTest keeps them equal to the asset).
     */
    val KNOWN_IDS: Map<String, String> = linkedMapOf("linear" to "Linear", "notion" to "Notion", "supabase" to "Supabase", "vercel" to "Vercel", "stripe" to "Stripe", "canva" to "Canva", "sentry" to "Sentry", "neon" to "Neon", "context7" to "Context7", "deepwiki" to "DeepWiki", "atlassian" to "Atlassian", "asana" to "Asana", "monday" to "monday.com", "netlify" to "Netlify", "huggingface" to "Hugging Face", "postman" to "Postman", "appllama" to "Appllama")

    /** The locales the file carries; anything else reads English. */
    private val LOCALES = setOf("en", "fr", "es", "ar", "hi", "ru", "zh")

    fun lang(locale: Locale): String = locale.language.lowercase().let { if (it in LOCALES) it else "en" }

    /**
     * Pure: the plugins of [json] in [lang], keeping only those whose preset is in [presets] (id → how it signs in).
     * A malformed entry is skipped, never shown half-filled.
     */
    fun parse(json: String, lang: String, presets: Map<String, PluginAuth>): List<Plugin> {
        val arr = runCatching { JSONObject(json).getJSONArray("plugins") }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                val preset = o.getString("preset")
                val auth = presets[preset] ?: return@runCatching null
                fun text(key: String) = o.getJSONObject(key).let { m -> m.optString(lang).ifBlank { m.getString("en") } }
                val prompts = o.getJSONObject("prompts").let { m -> m.optJSONArray(lang) ?: m.getJSONArray("en") }
                Plugin(
                    id = o.getString("id"), preset = preset, name = o.getString("name"), developer = o.getString("developer"),
                    shelf = PluginShelf.valueOf(o.getString("shelf").uppercase()), featured = o.optBoolean("featured"),
                    site = o.getString("site").takeIf { it.startsWith("https://") } ?: return@runCatching null,
                    line = text("line"), about = text("about"),
                    prompts = (0 until prompts.length()).map { prompts.getString(it) }.filter(String::isNotBlank).take(4),
                    auth = auth,
                )
            }.getOrNull()
        }.distinctBy { it.id }
    }

    /** The presets the app installs, as the catalogue needs them (production: RemotePresets.all). */
    fun appPresets(): Map<String, PluginAuth> = com.jarves.mh.outlaw.tool.builtin.RemotePresets.all.associate { p ->
        p.id to when {
            p.auth == com.jarves.mh.outlaw.tool.builtin.RemotePresets.AuthKind.OAUTH -> PluginAuth.OAUTH
            p.auth == com.jarves.mh.outlaw.tool.builtin.RemotePresets.AuthKind.KEY && p.keyRequired -> PluginAuth.KEY
            else -> PluginAuth.NONE
        }
    }

    @Volatile private var cached: Pair<String, List<Plugin>>? = null

    fun load(context: android.content.Context): List<Plugin> {
        val lang = lang(context.resources.configuration.locales[0])
        cached?.let { (l, list) -> if (l == lang) return list }
        val json = runCatching { context.assets.open(ASSET).bufferedReader().use { it.readText() } }.getOrDefault("")
        return parse(json, lang, appPresets()).also { cached = lang to it }
    }

    fun byId(list: List<Plugin>, id: String): Plugin? = list.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }

    private fun fold(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()

    /** Search over name, developer and the one line (accents and case ignored). Blank = everything. */
    fun search(list: List<Plugin>, query: String): List<Plugin> {
        val q = fold(query.trim())
        if (q.isEmpty()) return list
        return list.filter { p -> listOf(p.name, p.developer, p.line).any { fold(it).contains(q) } }
    }

    /** Antigravity's shelves, in order: « À la une » (featured), then each shelf; an empty shelf is not shown. */
    fun shelves(list: List<Plugin>): List<Pair<PluginShelf?, List<Plugin>>> = buildList {
        list.filter { it.featured }.takeIf { it.isNotEmpty() }?.let { add(null to it) }
        for (s in PluginShelf.entries) list.filter { it.shelf == s && !it.featured }.takeIf { it.isNotEmpty() }?.let { add(s to it) }
    }
}
