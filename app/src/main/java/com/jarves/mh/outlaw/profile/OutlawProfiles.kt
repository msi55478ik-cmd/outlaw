package com.jarves.mh.outlaw.profile

import android.content.Context
import com.jarves.mh.outlaw.provider.CacheStrategy
import com.jarves.mh.outlaw.provider.EditStyle
import com.jarves.mh.outlaw.provider.ModelProfile
import com.jarves.mh.outlaw.provider.ModelProfiles
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.TaskKind
import com.jarves.mh.outlaw.provider.ThinkingSetting
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Persistence of bench-kept versions and the active version per profile (one small JSON file). */
interface ProfileStore {
    fun load(): String?
    fun save(json: String)

    companion object {
        fun file(f: File): ProfileStore = object : ProfileStore {
            override fun load(): String? = f.takeIf { it.isFile }?.readText()
            override fun save(json: String) {
                f.parentFile?.mkdirs()
                val tmp = File(f.path + ".tmp")
                tmp.writeText(json)
                if (!tmp.renameTo(f)) { f.writeText(json); tmp.delete() }
            }
        }
        val MEMORY: ProfileStore get() = object : ProfileStore {
            private var text: String? = null
            override fun load(): String? = text
            override fun save(json: String) { text = json }
        }
    }
}

/**
 * The real [ModelProfiles] registry (H2): shipped defaults ([Profiles.defaults]) + versions the bench kept
 * ([add], after [com.jarves.mh.outlaw.provider.TuningRule.keeps] said yes) + the active version per id with 1-tap
 * rollback ([activate]). [profileFor] = the most specific active profile of the provider (longest model-id prefix),
 * else its default. Kept versions persist only what the bench may tune (prompt, thinking table, edit style, cache,
 * parallel calls) on top of the shipped base, so an app update can still fix the rest.
 */
class OutlawProfiles(
    defaults: List<ModelProfile>,
    private val store: ProfileStore = ProfileStore.MEMORY,
) : ModelProfiles {
    private val lock = Mutex()
    private val base = defaults.associateBy { it.id }
    private val versions: MutableMap<String, MutableList<ModelProfile>> = defaults.associate { it.id to mutableListOf(it) }.toMutableMap()
    private val active: MutableMap<String, Int> = defaults.associate { it.id to it.version }.toMutableMap()

    init {
        restore()
    }

    @Synchronized
    override fun profileFor(config: ProviderConfig): ModelProfile {
        val current = active.mapNotNull { (id, v) -> versions[id]?.firstOrNull { it.version == v } }.filter { it.provider == config.id }
        val specific = current
            .flatMap { p -> p.modelPrefixes.filter { it.isNotEmpty() && config.model.startsWith(it) }.map { it.length to p } }
            .maxByOrNull { it.first }?.second
        return specific ?: current.firstOrNull { "" in it.modelPrefixes }
            ?: current.firstOrNull()
            ?: error("no profile for ${config.id}")
    }

    /** Neutral → wire tool names for a shaped request's profileId ("claude@2"), for the codecs. */
    @Synchronized
    fun toolNamesFor(profileId: String?): Map<String, String> {
        profileId ?: return emptyMap()
        val id = profileId.substringBefore('@')
        val v = profileId.substringAfter('@', "").toIntOrNull()
        val list = versions[id] ?: return emptyMap()
        return (list.firstOrNull { it.version == v } ?: list.last()).toolNames
    }

    @Synchronized
    override fun history(profileId: String): List<ModelProfile> = versions[profileId].orEmpty().toList()

    @Synchronized
    fun activeVersion(profileId: String): Int? = active[profileId]

    override suspend fun activate(profileId: String, version: Int): Boolean = lock.withLock {
        synchronized(this) {
            if (versions[profileId]?.any { it.version == version } != true) return@withLock false
            active[profileId] = version
            persist()
            true
        }
    }

    /** Records a bench-kept candidate as version n+1 and makes it active; returns the stored profile. */
    suspend fun add(candidate: ModelProfile): ModelProfile = lock.withLock {
        synchronized(this) {
            val list = versions.getOrPut(candidate.id) { mutableListOf() }
            val next = candidate.copy(version = (list.maxOfOrNull { it.version } ?: 0) + 1)
            list.add(next)
            active[next.id] = next.version
            persist()
            next
        }
    }

    private fun persist() {
        val kept = JSONArray()
        versions.values.flatten().filter { p -> base[p.id]?.version != p.version }.forEach { kept.put(encode(it)) }
        val act = JSONObject()
        active.forEach { (k, v) -> act.put(k, v) }
        store.save(JSONObject().put("v", 1).put("active", act).put("kept", kept).toString())
    }

    private fun restore() {
        val text = runCatching { store.load() }.getOrNull() ?: return
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return
        o.optJSONArray("kept")?.let { arr ->
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i)?.let(::decode) ?: continue
                val list = versions[p.id] ?: continue
                if (list.none { it.version == p.version }) list.add(p)
            }
            versions.values.forEach { l -> l.sortBy { it.version } }
        }
        o.optJSONObject("active")?.let { act ->
            act.keys().forEach { k -> val v = act.optInt(k); if (versions[k]?.any { it.version == v } == true) active[k] = v }
        }
    }

    private fun encode(p: ModelProfile): JSONObject {
        val th = JSONObject()
        p.thinkingByTask.forEach { (k, v) -> th.put(k.name, JSONObject().put("effort", v.effort ?: JSONObject.NULL).put("budget", v.budgetTokens ?: JSONObject.NULL)) }
        return JSONObject().put("id", p.id).put("version", p.version).put("prompt", p.systemPrompt).put("edit", p.editStyle.name)
            .put("cache", p.cache.name).put("parallel", p.parallelToolCalls).put("thinking", th)
            // RV-HB SHOULD 4 (lane W1): a kept EditStyle change keeps ITS wire names after a restart.
            .put("toolNames", JSONObject(p.toolNames))
    }

    private fun decode(o: JSONObject): ModelProfile? {
        val b = base[o.optString("id")] ?: return null
        val th = o.optJSONObject("thinking")
        val table = if (th == null) b.thinkingByTask else TaskKind.entries.mapNotNull { k ->
            th.optJSONObject(k.name)?.let { t ->
                k to ThinkingSetting(t.optString("effort").takeIf { t.has("effort") && !t.isNull("effort") }, if (t.has("budget") && !t.isNull("budget")) t.optInt("budget") else null)
            }
        }.toMap()
        return b.copy(
            version = o.optInt("version", b.version),
            systemPrompt = o.optString("prompt", b.systemPrompt),
            editStyle = runCatching { EditStyle.valueOf(o.optString("edit")) }.getOrDefault(b.editStyle),
            cache = runCatching { CacheStrategy.valueOf(o.optString("cache")) }.getOrDefault(b.cache),
            parallelToolCalls = o.optBoolean("parallel", b.parallelToolCalls),
            thinkingByTask = table,
            toolNames = o.optJSONObject("toolNames")?.let { t -> t.keys().asSequence().associateWith { k -> t.optString(k) }.filterValues { it.isNotEmpty() } }
                ?: b.toolNames,
        )
    }

    companion object {
        /** Strips the leading `<!-- sources -->` comment so only the instructions reach the model (the URLs live in promptSources). */
        fun cleanPrompt(text: String): String = text.replace(Regex("^\\s*<!--.*?-->\\s*", RegexOption.DOT_MATCHES_ALL), "").trim()

        /** Fallback when an asset is missing (should not happen in a built APK). */
        const val FALLBACK_PROMPT = "You are Outlaw, a coding agent working on the person's project through tools. Read before editing, verify with real checks, keep answers short, reply in the person's language."

        /** The production registry: prompts from assets, kept versions in files/outlaw/profiles.json. */
        fun android(context: Context): OutlawProfiles {
            val assets = context.assets
            val defaults = Profiles.defaults { name ->
                runCatching { assets.open("outlaw/prompts/$name.md").use { cleanPrompt(it.readBytes().toString(Charsets.UTF_8)) } }.getOrDefault(FALLBACK_PROMPT)
            }
            return OutlawProfiles(defaults, ProfileStore.file(File(context.filesDir, "outlaw/profiles.json")))
        }

        /** Registry over prompt files on disk (tests, the bench's replay on the box). */
        fun fromDir(dir: File, store: ProfileStore = ProfileStore.MEMORY): OutlawProfiles =
            OutlawProfiles(Profiles.defaults { name -> File(dir, "$name.md").takeIf { it.isFile }?.readText()?.let(::cleanPrompt) ?: FALLBACK_PROMPT }, store)
    }
}
