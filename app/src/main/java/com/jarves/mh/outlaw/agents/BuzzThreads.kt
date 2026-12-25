package com.jarves.mh.outlaw.agents

import com.jarves.mh.model.AutoKind
import com.jarves.mh.model.ChatMessage

/**
 * OUTLAW 0.2.5 item 5 A (Buzz threads, block/buzz Apache-2.0 — see NOTICE): in a group room a message can open a thread.
 * The person's message in a thread carries its parent in [com.jarves.mh.model.PromptWrap.thread] (as do the silent copies
 * the room hands the next members); an agent's answer belongs to the thread of the nearest person message above it, the
 * same rule as [GroupThread.speakers]. So the room keeps ONE conversation file; the main line simply leaves the thread out,
 * and the parent shows « 2 réponses ». Pure: no Android.
 */
object BuzzThreads {
    /** Every message that sits in a thread → its parent's id. Messages of the main line are absent. */
    fun index(messages: List<ChatMessage>): Map<String, String> {
        val out = HashMap<String, String>()
        var current: String? = null
        val ids = messages.mapTo(HashSet()) { it.id }
        for (m in messages) {
            if (m.fromUser) {
                current = m.brief?.thread?.takeIf { it in ids && it != m.id }
            }
            if (current != null && !m.welcome) out[m.id] = current
        }
        return out
    }

    /** The replies under [parentId], oldest first (the person's silent room copies are never shown). */
    fun replies(messages: List<ChatMessage>, parentId: String, index: Map<String, String> = index(messages)): List<ChatMessage> =
        messages.filter { index[it.id] == parentId && it.autoKind != AutoKind.GROUP_TURN && it.text.isNotBlank() }

    /** Parent id → how many replies it has (what the « 2 réponses » pill says). */
    fun counts(messages: List<ChatMessage>, index: Map<String, String> = index(messages)): Map<String, Int> =
        messages.filter { it.id in index && it.autoKind != AutoKind.GROUP_TURN && it.text.isNotBlank() }
            .groupingBy { index.getValue(it.id) }.eachCount()

    /** One line of the parent, for the room brief and the « prendre à part » seed. */
    fun excerpt(text: String, max: Int = 90): String {
        val one = text.replace(Regex("\\s+"), " ").trim()
        return if (one.length <= max) one else one.take(max - 1).trimEnd() + "…"
    }

    /** What the member is told when it answers inside a thread (French, like the other briefs). */
    fun framing(parentText: String, parentBy: String?): String =
        "Tu réponds DANS LE FIL ouvert sur ce message" + (parentBy?.let { " de $it" } ?: "") + " : « ${excerpt(parentText, 240)} ». " +
            "Reste sur ce sujet ; le reste du salon ne voit pas ce fil.\n\n"

    /** « Prendre à part »: 1 agent = a private chat, 2 to [MAX_ASIDE] = a small group; never more, never the same twice. */
    fun asideMembers(ids: List<String>): List<String> = ids.distinct().take(MAX_ASIDE)

    /** The small group's name: « Fil · <extrait> ». */
    fun asideGroupName(parentText: String): String = "Fil · " + excerpt(parentText, 32)

    const val MAX_ASIDE = 9

    /**
     * 0.2.5 Buzz D (« message privé » to one member of a room): the member's own latest 1:1 chat — never a room's chat
     * ([isRoom]) — or null when it has none (a new one is made).
     */
    fun privateChat(tasks: List<AgentTask>, isRoom: (projectId: String, chatId: String) -> Boolean): AgentTask? =
        tasks.sortedByDescending { it.startedAt }.firstOrNull { !isRoom(it.projectId, it.chatId) }
}
