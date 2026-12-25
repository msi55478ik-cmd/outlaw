package com.jarves.mh.outlaw.tool

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.fs.Args
import com.jarves.mh.outlaw.tool.fs.badArgs
import com.jarves.mh.outlaw.tool.fs.intProp
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.tools.ApprovalKind

/**
 * Tools on demand (HARNESS_ALL 53): the request carries only the [core] tools plus `tool_search`; the [deferred] ones
 * (MCP servers' tools, dev tools) are found by `tool_search` and offered from the NEXT step on — smaller requests on
 * 4G and a shorter cached prefix. A call to a deferred tool not loaded yet is "unknown" (never executed), as the
 * contract's [ToolRegistry] requires. Loading a tool does not change its access: it passes the gate like any other.
 */
class OnDemandToolRegistry(
    private val core: List<Tool>,
    deferred: List<Tool>,
    private val maxLoaded: Int = 24,
) : ToolRegistry {
    private val deferredByName = LinkedHashMap<String, Tool>().apply { deferred.forEach { put(it.spec.name, it) } }
    private val loaded = LinkedHashSet<String>()
    val searchTool: Tool = SearchTool()

    init {
        val names = core.map { it.spec.name } + deferred.map { it.spec.name } + NAME
        require(names.size == names.toSet().size) { "Duplicate tool name" }
    }

    override val specs: List<ToolSpec>
        @Synchronized get() = core.map { it.spec } + (if (deferredByName.isEmpty()) emptyList() else listOf(searchTool.spec)) + loaded.mapNotNull { deferredByName[it]?.spec }

    @Synchronized
    override fun get(name: String): Tool? {
        core.firstOrNull { it.spec.name == name }?.let { return it }
        if (name == NAME && deferredByName.isNotEmpty()) return searchTool
        return if (name in loaded) deferredByName[name] else null
    }

    /** Replaces the deferred set (an MCP server came or went); loaded names that no longer exist are dropped. */
    @Synchronized
    fun setDeferred(tools: List<Tool>) {
        deferredByName.clear()
        tools.forEach { deferredByName[it.spec.name] = it }
        loaded.retainAll(deferredByName.keys)
    }

    @Synchronized
    fun loadedNames(): List<String> = loaded.toList()

    /** Ranks deferred tools for [query]: name hits weigh more than description hits. */
    @Synchronized
    fun search(query: String, limit: Int): List<Tool> {
        val words = query.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 2 }
        if (words.isEmpty()) return emptyList()
        return deferredByName.values
            .map { t ->
                val n = t.spec.name.lowercase()
                val d = t.spec.description.lowercase()
                t to words.sumOf { w -> (if (w in n) 3 else 0) + (if (w in d) 1 else 0) }
            }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    @Synchronized
    private fun load(tools: List<Tool>): List<String> {
        val added = ArrayList<String>()
        for (t in tools) {
            if (loaded.size >= maxLoaded) loaded.remove(loaded.first())
            if (loaded.add(t.spec.name)) added += t.spec.name
        }
        return added
    }

    private inner class SearchTool : Tool {
        override val spec = ToolSpec(
            NAME,
            "Find more tools (MCP servers, dev tools) by keywords. Found tools become callable from your next step.",
            objectSchema(listOf("query" to stringProp("What you need, in a few words"), "limit" to intProp("Max tools (default 5)")), listOf("query")),
            ToolAccess.READ,
        )

        override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, NAME, NAME)

        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val args = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", """{"query": "github issues"}""")
            val query = args.str("query")?.takeIf { it.isNotBlank() } ?: return badArgs(NAME, "query is missing", """{"query": "github issues"}""")
            val found = search(query, (args.int("limit") ?: 5).coerceIn(1, 10))
            if (found.isEmpty()) return ToolOutcome("no tool matches '$query'", "tool_search: rien")
            load(found)
            return ToolOutcome(
                "available from your next step:\n" + found.joinToString("\n") { "- ${it.spec.name}: ${it.spec.description.take(200)}" },
                "outils chargés : ${found.size}",
            )
        }
    }

    companion object {
        const val NAME = "tool_search"
    }
}
