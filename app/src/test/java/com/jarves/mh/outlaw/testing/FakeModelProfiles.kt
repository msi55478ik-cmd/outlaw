package com.jarves.mh.outlaw.testing

import com.jarves.mh.outlaw.provider.CacheStrategy
import com.jarves.mh.outlaw.provider.EditStyle
import com.jarves.mh.outlaw.provider.ModelProfile
import com.jarves.mh.outlaw.provider.ModelProfiles
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.TaskKind
import com.jarves.mh.outlaw.provider.ThinkingSetting
import com.jarves.mh.outlaw.provider.ToolDialect

/**
 * In-memory [ModelProfiles] for contract tests (HX0b): longest-prefix match, provider default fallback, versioned
 * history with rollback. H2's real registry must pass the same ModelProfileContractTest scenarios.
 */
class FakeModelProfiles(profiles: List<ModelProfile>) : ModelProfiles {
    private val versions = profiles.groupBy { it.id }.mapValues { e -> e.value.sortedBy { it.version }.toMutableList() }.toMutableMap()
    private val active = versions.mapValues { it.value.last().version }.toMutableMap()

    override fun profileFor(config: ProviderConfig): ModelProfile {
        val current = active.map { (id, v) -> versions.getValue(id).first { it.version == v } }.filter { it.provider == config.id }
        val specific = current
            .flatMap { p -> p.modelPrefixes.filter { it.isNotEmpty() && config.model.startsWith(it) }.map { it.length to p } }
            .maxByOrNull { it.first }?.second
        return specific ?: current.firstOrNull { "" in it.modelPrefixes } ?: error("no default profile for ${config.id}")
    }

    override fun history(profileId: String): List<ModelProfile> = versions[profileId].orEmpty().toList()

    override suspend fun activate(profileId: String, version: Int): Boolean {
        if (versions[profileId]?.any { it.version == version } != true) return false
        active[profileId] = version
        return true
    }

    companion object {
        fun profile(
            id: String,
            provider: ProviderId,
            prefixes: List<String>,
            version: Int = 1,
            dialect: ToolDialect = ToolDialect.nativeFor(provider),
            edit: EditStyle = EditStyle.OLD_NEW_STRING,
            cache: CacheStrategy = CacheStrategy.IMPLICIT,
            parallel: Boolean = true,
            structured: Boolean = true,
        ) = ModelProfile(
            id = id,
            version = version,
            provider = provider,
            modelPrefixes = prefixes,
            dialect = dialect,
            editStyle = edit,
            systemPrompt = "Tu es $id v$version.",
            promptSources = listOf("https://example.invalid/$id"),
            cache = cache,
            thinkingByTask = mapOf(
                TaskKind.CHAT to ThinkingSetting.OFF,
                TaskKind.EDIT to ThinkingSetting("medium", 4_096),
                TaskKind.DEBUG to ThinkingSetting("high", 16_384),
            ),
            parallelToolCalls = parallel,
            structuredOutputs = structured,
            toolNames = if (edit == EditStyle.STR_REPLACE) mapOf("edit_file" to "str_replace_based_edit_tool") else emptyMap(),
        )
    }
}
