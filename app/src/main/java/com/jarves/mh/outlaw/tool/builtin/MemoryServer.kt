package com.jarves.mh.outlaw.tool.builtin


import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringArrayProp
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.outlaw.tool.fs.writeAtomically
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Built-in « Mémoire »: the knowledge-graph tool shape (entities, relations, observations) kept in ONE bounded JSON file
 * next to Outlaw's own memory ([file], app-private). Bounded: [maxChars] for the whole graph, [MAX_OBSERVATION] per
 * observation; a write past the bound is refused (delete something first) — never a silent cut. Writes ask (WRITE).
 */
class KnowledgeGraph(private val file: File, private val maxChars: Int = 200_000) {
    data class Entity(val name: String, val type: String, val observations: MutableList<String>)
    data class Relation(val from: String, val to: String, val type: String)

    private val lock = Any()

    fun load(): Pair<MutableList<Entity>, MutableList<Relation>> = synchronized(lock) {
        val o = runCatching { JSONObject(file.readText()) }.getOrNull() ?: JSONObject()
        val es = o.optJSONArray("entities") ?: JSONArray()
        val rs = o.optJSONArray("relations") ?: JSONArray()
        val entities = (0 until es.length()).mapNotNull { es.optJSONObject(it) }.map { e ->
            val obs = e.optJSONArray("observations") ?: JSONArray()
            Entity(e.optString("name"), e.optString("entityType"), (0 until obs.length()).map { obs.optString(it) }.toMutableList())
        }.toMutableList()
        val relations = (0 until rs.length()).mapNotNull { rs.optJSONObject(it) }.map { Relation(it.optString("from"), it.optString("to"), it.optString("relationType")) }.toMutableList()
        entities to relations
    }

    fun toJson(entities: List<Entity>, relations: List<Relation>): JSONObject = JSONObject()
        .put("entities", JSONArray(entities.map { JSONObject().put("name", it.name).put("entityType", it.type).put("observations", JSONArray(it.observations)) }))
        .put("relations", JSONArray(relations.map { JSONObject().put("from", it.from).put("to", it.to).put("relationType", it.type) }))

    /** Applies [change] and saves, or returns the refusal (graph unchanged). */
    fun update(change: (MutableList<Entity>, MutableList<Relation>) -> String?): String? = synchronized(lock) {
        val (e, r) = load()
        change(e, r)?.let { return it }
        val text = toJson(e, r).toString()
        if (text.length > maxChars) return "memory is full (${text.length} > $maxChars chars); delete entities or observations first"
        file.parentFile?.mkdirs()
        writeAtomically(file, text)
        null
    }

    companion object {
        const val MAX_OBSERVATION = 1000
    }
}

object MemoryServer {
    const val ID = "memory"

    fun tools(graph: KnowledgeGraph): List<Tool> = listOf(
        W(graph, "create_entities", "Create entities [{name, entityType, observations[]}] (existing names are skipped).", """{"type":"object","properties":{"entities":{"type":"array","items":{"type":"object","properties":{"name":{"type":"string"},"entityType":{"type":"string"},"observations":{"type":"array","items":{"type":"string"}}},"required":["name","entityType"]}}},"required":["entities"]}""") { o, es, _ ->
            val arr = o.optJSONArray("entities") ?: return@W "entities is missing"
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                val name = e.optString("name").trim().ifEmpty { return@W "entity ${i + 1} has no name" }
                if (es.any { it.name == name }) continue
                val obs = e.optJSONArray("observations")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
                if (obs.any { it.length > KnowledgeGraph.MAX_OBSERVATION }) return@W "an observation is longer than ${KnowledgeGraph.MAX_OBSERVATION} chars"
                es += KnowledgeGraph.Entity(name, e.optString("entityType"), obs.toMutableList())
            }
            null
        },
        W(graph, "create_relations", "Create relations [{from, to, relationType}] (active voice).", """{"type":"object","properties":{"relations":{"type":"array","items":{"type":"object","properties":{"from":{"type":"string"},"to":{"type":"string"},"relationType":{"type":"string"}},"required":["from","to","relationType"]}}},"required":["relations"]}""") { o, _, rs ->
            val arr = o.optJSONArray("relations") ?: return@W "relations is missing"
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                val rel = KnowledgeGraph.Relation(r.optString("from"), r.optString("to"), r.optString("relationType"))
                if (rel.from.isBlank() || rel.to.isBlank() || rel.type.isBlank()) return@W "relation ${i + 1} is incomplete"
                if (rel !in rs) rs += rel
            }
            null
        },
        W(graph, "add_observations", "Add observations [{entityName, contents[]}] to existing entities.", """{"type":"object","properties":{"observations":{"type":"array","items":{"type":"object","properties":{"entityName":{"type":"string"},"contents":{"type":"array","items":{"type":"string"}}},"required":["entityName","contents"]}}},"required":["observations"]}""") { o, es, _ ->
            val arr = o.optJSONArray("observations") ?: return@W "observations is missing"
            for (i in 0 until arr.length()) {
                val x = arr.optJSONObject(i) ?: continue
                val e = es.firstOrNull { it.name == x.optString("entityName") } ?: return@W "no entity named ${x.optString("entityName")}"
                val c = x.optJSONArray("contents") ?: continue
                for (j in 0 until c.length()) {
                    val s = c.optString(j)
                    if (s.length > KnowledgeGraph.MAX_OBSERVATION) return@W "an observation is longer than ${KnowledgeGraph.MAX_OBSERVATION} chars"
                    if (s !in e.observations) e.observations += s
                }
            }
            null
        },
        W(graph, "delete_entities", "Delete entities by name (and their relations).", objectSchema(listOf("entityNames" to stringArrayProp("Names")), listOf("entityNames"))) { o, es, rs ->
            val names = o.optJSONArray("entityNames")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() } ?: return@W "entityNames is missing"
            es.removeAll { it.name in names }; rs.removeAll { it.from in names || it.to in names }; null
        },
        W(graph, "delete_observations", "Delete observations [{entityName, observations[]}].", """{"type":"object","properties":{"deletions":{"type":"array","items":{"type":"object","properties":{"entityName":{"type":"string"},"observations":{"type":"array","items":{"type":"string"}}}}}},"required":["deletions"]}""") { o, es, _ ->
            val arr = o.optJSONArray("deletions") ?: return@W "deletions is missing"
            for (i in 0 until arr.length()) {
                val d = arr.optJSONObject(i) ?: continue
                val gone = d.optJSONArray("observations")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }.orEmpty()
                es.firstOrNull { it.name == d.optString("entityName") }?.observations?.removeAll { it in gone }
            }
            null
        },
        W(graph, "delete_relations", "Delete relations [{from, to, relationType}].", """{"type":"object","properties":{"relations":{"type":"array","items":{"type":"object"}}},"required":["relations"]}""") { o, _, rs ->
            val arr = o.optJSONArray("relations") ?: return@W "relations is missing"
            val gone = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { KnowledgeGraph.Relation(it.optString("from"), it.optString("to"), it.optString("relationType")) }.toSet()
            rs.removeAll { it in gone }; null
        },
        R(graph, "read_graph", "The whole memory graph.", objectSchema(emptyList())) { _, es, rs -> es to rs },
        R(graph, "search_nodes", "Entities whose name, type or observations contain the query.", objectSchema(listOf("query" to stringProp("Text")), listOf("query"))) { o, es, rs ->
            val q = o.optString("query").lowercase()
            val hit = es.filter { e -> e.name.lowercase().contains(q) || e.type.lowercase().contains(q) || e.observations.any { it.lowercase().contains(q) } }
            val names = hit.map { it.name }.toSet()
            hit to rs.filter { it.from in names && it.to in names }
        },
        R(graph, "open_nodes", "Entities by exact name, with the relations between them.", objectSchema(listOf("names" to stringArrayProp("Names")), listOf("names"))) { o, es, rs ->
            val names = o.optJSONArray("names")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }.orEmpty()
            es.filter { it.name in names } to rs.filter { it.from in names && it.to in names }
        },
    )

    class W(
        private val graph: KnowledgeGraph,
        name: String,
        description: String,
        schema: String,
        private val change: (JSONObject, MutableList<KnowledgeGraph.Entity>, MutableList<KnowledgeGraph.Relation>) -> String?,
    ) : BuiltinTool(ID, name, description, schema, ToolAccess.WRITE) {
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val o = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrNull() ?: return err("arguments are not a JSON object")
            graph.update { es, rs -> change(o, es, rs) }?.let { return err(it) }
            return ToolOutcome("ok", "mémoire : ${tool.replace('_', ' ')}")
        }
    }

    class R(
        private val graph: KnowledgeGraph,
        name: String,
        description: String,
        schema: String,
        private val pick: (JSONObject, List<KnowledgeGraph.Entity>, List<KnowledgeGraph.Relation>) -> Pair<List<KnowledgeGraph.Entity>, List<KnowledgeGraph.Relation>>,
    ) : BuiltinTool(ID, name, description, schema, ToolAccess.READ) {
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val o = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrNull() ?: return err("arguments are not a JSON object")
            val (es, rs) = graph.load()
            val (e, r) = pick(o, es, rs)
            return ToolOutcome(graph.toJson(e, r).toString(), "mémoire : ${e.size} entité(s)")
        }
    }
}
