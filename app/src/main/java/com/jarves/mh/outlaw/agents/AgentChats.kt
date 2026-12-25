package com.jarves.mh.outlaw.agents

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 2.2 (Guest 2026-10-26 09:52Z « enlève les discussions avec les agents dans la partie normale »): which chats are an
 * agent's — its tasks, and the per-member tasks a group message starts. The normal part (Récent, drawer, search) leaves
 * them out; the Agents space lists them under their agent. A filter only: nothing is moved or deleted, so turning it
 * off would show every chat again. [PersonalAgentStore] publishes the set on every write; the app loads it at start.
 */
object AgentChats {
    private val _ids = MutableStateFlow<Set<String>>(emptySet())
    val ids: StateFlow<Set<String>> = _ids.asStateFlow()

    /** Every chat id an agent owns. */
    fun of(agents: List<PersonalAgent>): Set<String> = agents.flatMapTo(mutableSetOf()) { a -> a.tasks.map { it.chatId } }

    fun publish(agents: List<PersonalAgent>) { _ids.value = of(agents) }
}
