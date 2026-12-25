package com.jarves.mh.outlaw.agents

/**
 * OUTLAW 0.2.0 N2: what the person has not seen yet in an agent's chat — a task the agent started on its own (a routine,
 * another agent's request: [AgentTask.origin] set) after the person last opened that agent. Their own messages never
 * count as unread. [seenAt] is kept per agent in the app's private preferences.
 */
class AgentSeen(private val prefs: android.content.SharedPreferences, private val clock: () -> Long = System::currentTimeMillis) {
    fun seenAt(agentId: String): Long = prefs.getLong(agentId, 0L)
    fun markSeen(agentId: String) { prefs.edit().putLong(agentId, clock()).apply() }
    fun unread(agent: PersonalAgent): Boolean = unread(agent, seenAt(agent.id))

    companion object {
        fun unread(agent: PersonalAgent, seenAt: Long): Boolean = agent.tasks.any { it.origin != null && it.startedAt > seenAt }
        fun forApp(context: android.content.Context) = AgentSeen(context.getSharedPreferences("outlaw_agent_seen", android.content.Context.MODE_PRIVATE))
    }
}

/** OUTLAW 0.2.0 N1: at most three pinned agents; they lead the row at the top of Agents. */
object AgentPins {
    const val MAX = 3
    fun canPin(agents: List<PersonalAgent>): Boolean = agents.count { it.pinned && !it.archived && !it.hidden } < MAX
}
