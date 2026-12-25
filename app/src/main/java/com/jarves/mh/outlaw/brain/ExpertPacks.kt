package com.jarves.mh.outlaw.brain

import org.json.JSONObject

/**
 * F7 « Cerveau d’expert » (Guest 2026-10-25: give an agent an expert's brain — experience, real cases, mistakes and how
 * they were fixed — and let it keep learning from its own trials). A pack is shipped as an app asset (brain/packs.json,
 * built by scripts/build_brain_assets.py from files/outlaw_agents_refs/packs_v2 since 4.3): the expert's method and bans, plus real
 * cases that happened to other people, summarised in our words with the source kept. Nothing here claims the agent lived
 * them: a borrowed case is labelled as borrowed, and only [VecuStore] holds the agent's own verified cases.
 */
data class BrainCase(
    val id: String,
    val title: String,
    val symptom: String,
    val cause: String,
    val fix: String,
    val rule: String = "",
    val tags: List<String> = emptyList(),
    /** The public source a borrowed case summarises (attribution); null for the agent's own Vécu. */
    val source: String? = null,
    /** True for a case of the agent's own Vécu (a fix it made that was verified). */
    val own: Boolean = false,
    /** B4.3 v2: « reussite », « echec » or « erreur » ("" in a v1 pack). */
    val type: String = "",
    /** B4.3 v2: who, what, when, at what scale. */
    val context: String = "",
    val year: Int? = null,
    /** B4.3 v2: one of the pack's best cases, the ones its agent's Vécu opens with ([BrainSeed.seedCases]). */
    val seedPick: Boolean = false,
)

/** B4.3 v2 sections of a pack (see files/outlaw_agents_refs/packs_v2/SCHEMA.md and EXTRA_SCHEMA.md). */
data class PackStep(val id: String, val period: String, val title: String, val text: String)
data class PackNote(val id: String, val text: String, val tags: List<String> = emptyList())
data class PackReflex(val id: String, val trigger: String, val gesture: String)
data class PackRule(val id: String, val rule: String, val unless: String)
data class PackTrap(val id: String, val trap: String, val sign: String)
data class PackHabit(val id: String, val habit: String, val why: String)
/** A tool of the pack's toolbox; [manager] is apt, pip, npm, cargo, go or binaire (a pinned release file), as written. */
data class PackTool(val id: String, val name: String, val role: String, val whenToUse: String, val manager: String, val install: String, val url: String)
data class PackRepo(val id: String, val name: String, val url: String, val why: String, val readFirst: String)
data class PackSkill(val id: String, val name: String, val whenToUse: String, val steps: List<String>, val command: String, val check: String)
data class PackMcp(val id: String, val name: String, val url: String, val exposes: String, val install: String)
data class PackToolbox(
    val tools: List<PackTool> = emptyList(),
    val repos: List<PackRepo> = emptyList(),
    val skills: List<PackSkill> = emptyList(),
    val mcp: List<PackMcp> = emptyList(),
) {
    val isEmpty: Boolean get() = tools.isEmpty() && repos.isEmpty() && skills.isEmpty() && mcp.isEmpty()
}

data class ExpertPack(
    val slug: String,
    /** The pack's role in French as written in the pack (« Débogueuse »); the UI shows a localized title instead. */
    val role: String,
    /** The pack's method, modes and bans: the short « core expertise » written in front of every turn. */
    val core: String,
    val cases: List<BrainCase>,
    /** B4.3 v2 (empty in a v1 pack): the fuller method, the invented career, and the veteran's memory. */
    val persona: String = "",
    val method: String = "",
    val career: List<PackStep> = emptyList(),
    val memory: List<PackNote> = emptyList(),
    val reflexes: List<PackReflex> = emptyList(),
    val rules: List<PackRule> = emptyList(),
    val traps: List<PackTrap> = emptyList(),
    /** B4.3 extra (empty until the pack's extra file ships): « Jamais » (prompts négatifs), habits and the toolbox. */
    val never: List<PackNote> = emptyList(),
    val habits: List<PackHabit> = emptyList(),
    val toolbox: PackToolbox = PackToolbox(),
)

object ExpertPacks {
    const val ASSET = "brain/packs.json"

    /**
     * The packs in [json] (the asset's text): a v1 file (4.0–4.2: slug, role, core, cases) or a v2 file (4.3: the
     * same, plus the method, the invented career, memory, reflexes, rules, traps and, once the pack's extra shipped,
     * « Jamais », habits and the toolbox). A malformed pack or item is skipped; never throws.
     */
    fun parse(json: String): List<ExpertPack> = runCatching {
        val arr = JSONObject(json).optJSONArray("packs") ?: return emptyList()
        (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val p = arr.getJSONObject(i)
                val slug = p.getString("slug").takeIf { SLUG.matches(it) } ?: return@runCatching null
                val cases = p.optJSONArray("cases").objects { c ->
                    BrainCase(
                        id = c.getString("id"),
                        title = c.optString("title"),
                        symptom = c.optString("symptom"),
                        cause = c.optString("root_cause"),
                        fix = c.optString("fix"),
                        rule = c.optString("lesson_rule"),
                        tags = c.optJSONArray("tags").strings(),
                        source = c.optString("source").takeIf { it.startsWith("https://") || it.startsWith("http://") },
                        type = c.optString("type"),
                        context = c.optString("context"),
                        year = if (c.has("year") && !c.isNull("year")) c.optInt("year").takeIf { it > 0 } else null,
                        seedPick = c.optBoolean("seed", false),
                    )
                }
                val o = p.optJSONObject("outils")
                ExpertPack(
                    slug, p.optString("role"), p.optString("core"), cases,
                    persona = p.optString("persona"),
                    method = p.optString("methode"),
                    career = p.optJSONArray("parcours").objects { PackStep(it.getString("id"), it.optString("periode"), it.optString("titre"), it.need("texte")) },
                    memory = p.optJSONArray("memoire").objects { PackNote(it.getString("id"), it.need("texte"), it.optJSONArray("tags").strings()) },
                    reflexes = p.optJSONArray("muscle").objects { PackReflex(it.getString("id"), it.need("declencheur"), it.need("geste")) },
                    rules = p.optJSONArray("heuristiques").objects { PackRule(it.getString("id"), it.need("regle"), it.need("sauf")) },
                    traps = p.optJSONArray("anti_patterns").objects { PackTrap(it.getString("id"), it.need("piege"), it.need("signe")) },
                    never = p.optJSONArray("prompts_negatifs").objects { PackNote(it.getString("id"), it.need("texte")) },
                    habits = p.optJSONArray("habitudes").objects { PackHabit(it.getString("id"), it.need("habitude"), it.optString("pourquoi")) },
                    toolbox = PackToolbox(
                        tools = o?.optJSONArray("paquets").objects {
                            PackTool(it.getString("id"), it.need("nom"), it.optString("role"), it.optString("quand"), it.need("gestionnaire"), it.need("install"), it.optString("url"))
                        },
                        repos = o?.optJSONArray("repos").objects {
                            PackRepo(it.getString("id"), it.need("nom"), it.need("url").takeIf { u -> u.startsWith("https://github.com/") }!!, it.optString("pourquoi"), it.optString("lire_dabord"))
                        },
                        skills = o?.optJSONArray("skills").objects {
                            PackSkill(it.getString("id"), it.need("nom"), it.optString("quand"), it.optJSONArray("etapes").strings(), it.optString("commande"), it.optString("verification"))
                        },
                        mcp = o?.optJSONArray("mcp").objects { PackMcp(it.getString("id"), it.need("nom"), it.optString("url"), it.optString("expose"), it.optString("install")) },
                    ),
                )
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    /** The objects of this array mapped by [f]; a missing array is empty and an item [f] throws on is skipped. */
    private inline fun <T> org.json.JSONArray?.objects(f: (JSONObject) -> T): List<T> {
        if (this == null) return emptyList()
        val out = ArrayList<T>(length())
        for (i in 0 until length()) {
            val o = optJSONObject(i) ?: continue
            runCatching { f(o) }.getOrNull()?.let(out::add)
        }
        return out
    }

    private fun org.json.JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).trim().takeIf(String::isNotEmpty) }

    /** A required text field: absent or blank throws, so [objects] skips the item. */
    private fun JSONObject.need(key: String): String = optString(key).trim().also { require(it.isNotEmpty()) { key } }

    @Volatile private var cached: List<ExpertPack>? = null

    /** The shipped packs, read once from the app's assets (an unreadable asset is « no pack », never a crash). */
    fun load(context: android.content.Context): List<ExpertPack> =
        cached ?: runCatching { context.assets.open(ASSET).use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
            ?.let(::parse).orEmpty().also { if (it.isNotEmpty()) cached = it }

    fun find(packs: List<ExpertPack>, slug: String?): ExpertPack? = slug?.let { s -> packs.firstOrNull { it.slug == s } }

    private val SLUG = Regex("[a-z0-9-]{1,48}")
}
