package com.jarves.mh.outlaw.agents

import org.json.JSONArray
import org.json.JSONObject

/**
 * 0.2.0 Z5: an agent as a file to share — its name, look (mascot, colour, flat face, outfit), tag, role, personality and
 * never-list. Never a secret: no memory, no tasks, no engine or model, no mailbox, no connector, no key. Opening the
 * file adds the agent (a new id; a taken name gets « 2 »).
 */
object AgentShare {
    const val EXT = "outlawagent"
    const val MIME = "application/vnd.outlaw.agent+json"
    private const val FORMAT = "outlaw-agent"
    private const val MAX_BYTES = 64 * 1024

    /** The only fields that leave the phone. */
    val FIELDS = listOf("name", "title", "role", "personality", "mascot", "hue", "tint", "shape", "face", "outfit", "never")

    fun encode(a: PersonalAgent): String {
        val o = JSONObject().put("format", FORMAT).put("version", 1)
            .put("name", a.name).put("role", a.role).put("hue", a.hue)
        a.title?.let { o.put("title", it) }
        a.personality?.let { o.put("personality", it) }
        a.mascot?.let { o.put("mascot", it) }
        a.tint?.let { o.put("tint", it) }
        a.shape?.let { o.put("shape", it) }
        a.face?.let { o.put("face", it) }
        a.outfit?.let { o.put("outfit", it) }
        if (a.never.isNotEmpty()) o.put("never", JSONArray(a.never))
        return o.toString(2)
    }

    /** The shared agent, or null when the text is not one (or too big). [taken] = names already used. */
    fun decode(text: String, taken: Set<String> = emptySet(), now: Long = System.currentTimeMillis()): PersonalAgent? {
        if (text.length > MAX_BYTES) return null
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return null
        if (o.optString("format") != FORMAT) return null
        val base = o.optString("name").trim().take(40).ifBlank { return null }
        val lower = taken.map { it.lowercase() }.toSet()
        val name = if (base.lowercase() !in lower) base else (2..99).map { "$base $it" }.firstOrNull { it.lowercase() !in lower } ?: base
        fun opt(k: String, max: Int) = o.optString(k).trim().take(max).takeIf { it.isNotEmpty() && !o.isNull(k) }
        val hue = opt("hue", 20)?.takeIf { h -> AgentHue.entries.any { it.name == h } } ?: AgentHue.INDIGO.name
        val never = o.optJSONArray("never")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).trim().take(120).takeIf { s -> s.isNotEmpty() } } }.orEmpty().take(12)
        return PersonalAgent(
            id = java.util.UUID.randomUUID().toString().take(12),
            name = name,
            role = opt("role", 600).orEmpty(),
            hue = hue,
            createdAt = now,
            mascot = opt("mascot", 20)?.takeIf { m -> AgentMascot.entries.any { it.name == m } },
            title = opt("title", 24),
            shape = opt("shape", 20),
            tint = opt("tint", 20)?.takeIf { h -> AgentHue.entries.any { it.name == h } },
            outfit = opt("outfit", 200),
            face = opt("face", 200),
            never = never,
            personality = opt("personality", 400),
        )
    }

    fun fileName(a: PersonalAgent): String = a.name.filter { it.isLetterOrDigit() || it == ' ' || it == '-' }.trim().replace(' ', '-').ifBlank { "agent" } + "." + EXT
}

/**
 * 0.2.0 Z3/Z4: the first days. Z3: the main agent's very first chat asks what the person works on and suggests ONE agent,
 * in plain sentences. Z4: at most one tip a day during the first five days, said in the answer's own bubble.
 */
object FirstDays {
    const val DAYS = 5
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /**
     * 0.2.3 (Guest 12:35 PM, x-refs/videos/grokbot-onboarding, AGENT_SCREENS_023 #20): the first chat is a short welcome —
     * one line about itself, at most 3 questions with choice rows, a first real task with its sources, one routine offer
     * (« Pas maintenant » always there). Grok Bot's weak points fixed: no wall of text, no fourth question.
     */
    const val FIRST_CHAT = "Premier échange avec la personne, comme un accueil : phrases courtes, une idée par bulle. " +
        "Présente-toi en une phrase (ce que tu fais, ton propre ordinateur). Puis 3 questions au plus pour la connaître, " +
        "une par message, chacune dans un bloc outlaw-question avec ses choix à toucher. Ensuite fais une première vraie tâche " +
        "utile pour elle, avec tes sources (outlaw-sources {items:[{title,url}]}). Enfin propose UNE routine dans un bloc " +
        "outlaw-routine {title,prompt,repeat:daily|weekdays|weekly,hour,minute} ; elle peut " +
        "dire « Pas maintenant ». Si un autre agent l’aiderait mieux, propose UN agent en une phrase. Aucune autre carte, " +
        "aucun long texte. Elle décide.\n"

    /** The tip's index (0..4) for [now], or null after five days or when today's tip was already given. */
    fun tipIndex(installedAt: Long, lastTipDay: Int, now: Long): Int? {
        if (installedAt <= 0 || now < installedAt) return null
        val day = ((now - installedAt) / DAY_MS).toInt()
        if (day >= DAYS || day <= lastTipDay) return null
        return day
    }

    fun tipLine(tip: String): String = "Astuce du jour, à glisser en une phrase simple à la fin de ta réponse (pas de carte) : $tip\n"
}
