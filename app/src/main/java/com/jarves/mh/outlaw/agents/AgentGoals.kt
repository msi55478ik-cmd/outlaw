package com.jarves.mh.outlaw.agents

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 0.2.0 T1/T2: an agent's goals and what it follows (« Suivi »), each with a concrete dated state (« Brouillon prêt à
 * valider »). The agent writes them in a fenced block outlaw-goal {"title":"…","state":"…","kind":"goal|follow","done":false};
 * the person ticks one done on the agent page. One file per agent, next to its other files.
 */
data class AgentGoal(
    val title: String,
    val state: String,
    val follow: Boolean,
    val done: Boolean,
    val updatedAt: Long,
) : AgentCard {
    val key: String get() = "g" + Integer.toHexString(title.trim().lowercase().hashCode())
}

class AgentGoalStore(private val dir: File) {
    private fun file(agentId: String) = File(dir, "goals-" + agentId.filter { it.isLetterOrDigit() || it == '-' }.take(40) + ".json")

    /** Open goals first, newest change first; done ones last. */
    fun all(agentId: String): List<AgentGoal> = runCatching {
        val f = file(agentId)
        if (!f.isFile) return emptyList()
        val a = JSONArray(f.readText())
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(::read) }
    }.getOrDefault(emptyList()).let(::sorted)

    /** Adds the goal, or updates the one with the same title (state, date, done). At most [MAX] kept. */
    fun upsert(agentId: String, g: AgentGoal) = synchronized(this) {
        val list = all(agentId).filterNot { it.key == g.key } + g
        save(agentId, sorted(list).take(MAX))
    }

    fun setDone(agentId: String, key: String, done: Boolean, now: Long = System.currentTimeMillis()) = synchronized(this) {
        save(agentId, all(agentId).map { if (it.key == key) it.copy(done = done, updatedAt = now) else it })
    }

    private fun save(agentId: String, list: List<AgentGoal>) {
        dir.mkdirs()
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("title", it.title).put("state", it.state).put("follow", it.follow).put("done", it.done).put("at", it.updatedAt)) }
        val f = file(agentId)
        val tmp = File(f.path + ".tmp")
        tmp.writeText(a.toString())
        if (!tmp.renameTo(f)) { f.writeText(a.toString()); tmp.delete() }
    }

    companion object {
        const val MAX = 60
        /** Rows shown per section before « Voir n de plus ». */
        const val SHOWN = 5

        fun sorted(list: List<AgentGoal>): List<AgentGoal> = list.sortedWith(compareBy<AgentGoal> { it.done }.thenByDescending { it.updatedAt })

        private fun read(o: JSONObject): AgentGoal? {
            val t = o.optString("title").takeIf { it.isNotBlank() } ?: return null
            return AgentGoal(t, o.optString("state"), o.optBoolean("follow"), o.optBoolean("done"), o.optLong("at"))
        }

        fun parse(o: JSONObject, now: Long = System.currentTimeMillis()): AgentGoal? {
            val t = o.optString("title").trim().takeIf { it.isNotBlank() } ?: return null
            return AgentGoal(t.take(120), o.optString("state").trim().take(120), o.optString("kind") == "follow", o.optBoolean("done", false), now)
        }

        /** T2: what « Avancer » asks the agent — a short plan, helpers allowed, every risky step through its usual card. */
        fun planPrompt(goal: AgentGoal): String =
            "Avance sur l’objectif « " + goal.title + " ». Fais d’abord un petit plan (3 à 5 étapes) dans un bloc outlaw-task par étape ; " +
                "tu peux confier une étape à une aide (sous-agent) et elle reste visible dans le fil ; chaque action risquée passe par sa carte d’approbation. " +
                "Puis mets l’objectif à jour avec un bloc outlaw-goal (état concret)."

        const val BRIEF = "Tes objectifs et ce que tu suis : un bloc outlaw-goal {\"title\":\"…\",\"state\":\"Brouillon prêt à valider\",\"kind\":\"goal|follow\",\"done\":false} crée ou met à jour la ligne de ta page (un état concret, jamais vague).\n"
    }
}
