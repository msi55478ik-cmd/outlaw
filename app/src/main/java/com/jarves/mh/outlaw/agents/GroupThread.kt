package com.jarves.mh.outlaw.agents

import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.PromptWrap

/**
 * Outlaw 0.1.1 groups (Guest 31 Oct: « dans les discussions de groupe c'est un seul qui regarde », « il n'y a pas de canal
 * de groupe »). A group is ONE conversation: the person's message is one bubble; every member answers it in turn in that
 * same thread, each answer signed with its member. The first member's turn carries the person's bubble; each next member
 * gets the same words as a silent turn (no second bubble) queued behind it, with what the others already said.
 * The members' own 1:1 chats are never touched. Pure: no Android.
 */
object GroupThread {
    /** One member's turn: whose, and whether it is the silent copy (every member after the first). */
    data class Turn(val memberId: String, val silent: Boolean)

    /** The members of [group] that exist, in the group's order (a deleted agent is skipped, a non-member never added). */
    fun members(group: AgentGroup, agents: List<PersonalAgent>): List<PersonalAgent> =
        group.members.mapNotNull { id -> agents.firstOrNull { it.id == id && !it.archived } }

    /** The turns one message of the person starts in [group]: one per member, the first visible, the others silent. */
    fun turns(group: AgentGroup, agents: List<PersonalAgent>): List<Turn> =
        members(group, agents).mapIndexed { i, a -> Turn(a.id, silent = i > 0) }

    /** What the engine is told about the group around the member's own brief (French, like the other briefs). */
    fun framing(groupName: String, memberNames: List<String>, me: String): String =
        "Tu es « $me » dans la discussion de groupe « $groupName » avec : ${memberNames.joinToString(", ")}. " +
            "La personne écrit à tout le groupe ; chaque membre répond à son tour dans ce même fil. " +
            "Réponds en ton nom, court, sans répéter ce que les autres ont déjà dit.\n\n"

    /** The wrap of [member]'s turn: its own brief, the group framing, the speaker and whether the bubble is silent. */
    fun wrap(member: PersonalAgent, own: PromptWrap, groupName: String, memberNames: List<String>, silent: Boolean): PromptWrap =
        own.copy(before = own.before + framing(groupName, memberNames, member.name), speaker = member.id, silent = silent)

    /**
     * Who said each answer in a group thread: an answer belongs to the member whose turn started it (the [PromptWrap.speaker]
     * of the nearest person's message above it, silent or not). Answers with no speaker above are absent.
     */
    fun speakers(messages: List<ChatMessage>): Map<String, String> {
        val out = HashMap<String, String>()
        var speaker: String? = null
        for (m in messages) {
            if (m.fromUser) { speaker = m.brief?.speaker; continue }
            if (speaker != null && !m.welcome) out[m.id] = speaker
        }
        return out
    }

    /**
     * What the members already answered to the person's latest group message (for the next member's turn, so it sees
     * the group history whatever engine it runs on): « Nom : réponse » lines, oldest first, or null when nobody answered.
     */
    fun soFar(messages: List<ChatMessage>, nameOf: (String) -> String?): String? {
        val start = messages.indexOfLast { it.fromUser && it.autoKind != com.jarves.mh.model.AutoKind.GROUP_TURN }
        if (start < 0) return null
        val who = speakers(messages)
        val lines = messages.drop(start + 1).filter { !it.fromUser && it.text.isNotBlank() }.mapNotNull { m ->
            val name = who[m.id]?.let(nameOf) ?: return@mapNotNull null
            "$name : " + m.text.trim().take(MAX_ANSWER_CHARS)
        }
        if (lines.isEmpty()) return null
        return "Déjà répondu dans le groupe :\n" + lines.joinToString("\n") + "\n\n"
    }

    /** A silent member turn never shows as « En attente » under the composer: the person sent one message, not three. */
    fun <T> visibleQueue(items: List<T>, wrapOf: (T) -> PromptWrap?): List<T> = items.filterNot { wrapOf(it)?.silent == true }

    /** The members' names joined for the header and the list (« Jules, Mariner, Opal »). */
    fun names(members: List<PersonalAgent>): String = members.joinToString(", ") { it.name }

    /** Set by the app: an agent id to its name (the session layer has no agent store). */
    @Volatile var nameOf: (String) -> String? = { null }

    private const val MAX_ANSWER_CHARS = 1_200
}
