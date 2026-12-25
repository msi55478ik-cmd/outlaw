package com.jarves.mh.outlaw.agents

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * 2.0.0-beta2 agents B (Guest's refs: « Créer un groupe », the « À : » field with agent chips): a named set of agents the
 * person writes to at once. A message to a group starts one ordinary task per member (each in its own chat).
 * Stored next to the agents: filesDir/outlaw-agents/groups.json, whole-file atomic writes.
 */
data class AgentGroup(
    val id: String,
    val name: String,
    val members: List<String>,
    val createdAt: Long = 0L,
    /** One of [AgentHue] names. */
    val hue: String = AgentHue.INDIGO.name,
    /** 0.1.1 groups (Guest 31 Oct, « il n'y a pas de canal de groupe »): the group's ONE conversation, or null before its first message. */
    val thread: GroupThreadRef? = null,
)

/** Where a group's conversation lives: one chat of one project. */
data class GroupThreadRef(val projectId: String, val chatId: String)

class AgentGroupStore(private val root: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val file = File(root, "groups.json")

    @Synchronized
    fun all(): List<AgentGroup> = runCatching {
        if (!file.isFile) return emptyList()
        val arr = JSONArray(file.readText())
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val m = o.optJSONArray("members")
            AgentGroup(
                id = id,
                name = o.optString("name"),
                members = if (m == null) emptyList() else (0 until m.length()).mapNotNull { k -> m.optString(k).takeIf { it.isNotBlank() } }.distinct(),
                createdAt = o.optLong("createdAt", 0L),
                hue = o.optString("hue").takeIf { h -> AgentHue.entries.any { it.name == h } } ?: AgentHue.INDIGO.name,
                thread = o.optJSONObject("thread")?.let { t ->
                    val p = t.optString("project"); val c = t.optString("chat")
                    if (p.isBlank() || c.isBlank()) null else GroupThreadRef(p, c)
                },
            )
        }
    }.getOrDefault(emptyList())

    /** A group of at least one member; the name defaults to the members' names when blank. */
    @Synchronized
    fun create(name: String, members: List<String>, fallbackName: String, hue: AgentHue = AgentHue.INDIGO): AgentGroup? {
        val ms = members.filter { it.isNotBlank() }.distinct()
        if (ms.isEmpty()) return null
        val g = AgentGroup(UUID.randomUUID().toString().take(12), name.trim().take(40).ifEmpty { fallbackName.take(40) }, ms, clock(), hue.name)
        save(all() + g)
        return g
    }

    @Synchronized
    fun update(id: String, name: String, members: List<String>, hue: AgentHue? = null) {
        save(all().map { if (it.id == id) it.copy(name = name.trim().take(40).ifEmpty { it.name }, members = members.distinct(), hue = hue?.name ?: it.hue) else it })
    }

    @Synchronized
    fun delete(id: String) = save(all().filterNot { it.id == id })

    /** 0.1.1 groups: [projectId]/[chatId] is the group's conversation from now on. */
    @Synchronized
    fun recordThread(id: String, projectId: String, chatId: String) =
        save(all().map { if (it.id == id) it.copy(thread = GroupThreadRef(projectId, chatId)) else it })

    /** The group whose conversation is [projectId]/[chatId], or null (an ordinary chat). */
    fun groupOfChat(projectId: String?, chatId: String?): AgentGroup? {
        if (projectId == null || chatId == null) return null
        return all().firstOrNull { it.thread?.projectId == projectId && it.thread?.chatId == chatId }
    }

    /** Drops members that no longer exist (a deleted agent); a group left empty goes too. */
    @Synchronized
    fun prune(existing: Set<String>) {
        val before = all()
        val after = before.map { it.copy(members = it.members.filter { m -> m in existing }) }.filter { it.members.isNotEmpty() }
        if (after != before) save(after)
    }

    private fun save(groups: List<AgentGroup>) {
        root.mkdirs()
        val text = JSONArray().apply {
            groups.forEach { g ->
                put(
                    JSONObject().put("id", g.id).put("name", g.name).put("createdAt", g.createdAt).put("hue", g.hue)
                        .put("members", JSONArray().apply { g.members.forEach { put(it) } })
                        .also { o -> g.thread?.let { t -> o.put("thread", JSONObject().put("project", t.projectId).put("chat", t.chatId)) } },
                )
            }
        }.toString()
        val tmp = File(root, "groups.json.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) { file.writeText(text); tmp.delete() }
    }
}
