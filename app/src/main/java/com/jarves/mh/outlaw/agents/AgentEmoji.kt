package com.jarves.mh.outlaw.agents

import kotlin.random.Random

/**
 * OUTLAW 0.2.2 B2 item 5 (Guest's screenshot: the tinted blob in the agent's header): an agent's avatar may be a
 * full-colour emoji — drawn as the system draws it, never tinted — on a soft neutral tile. The agent's colour stays an
 * accent elsewhere; the person's bubble stays emerald. New agents get a random tasteful one; existing agents keep theirs.
 */
object AgentEmoji {
    /** The picker's set: calm, readable, no faces that mock, no flags, no hand gestures that read rude anywhere. */
    val CURATED: List<String> = listOf(
        "🦊", "🐼", "🦉", "🐙", "🦋", "🐢", "🐳", "🦜", "🐝", "🦄", "🐧", "🦁",
        "🌿", "🌵", "🍀", "🌻", "🌙", "⭐", "🔥", "🌊", "❄️", "🌈", "☀️", "⚡",
        "🚀", "🛰️", "🧭", "🗺️", "🔭", "🧪", "🧠", "💡", "🔧", "🛠️", "🎯", "🧩",
        "📚", "✏️", "🎨", "🎧", "📷", "🎬", "💼", "📈", "🗂️", "🧾", "✉️", "🏡",
    )

    /** What a new agent starts with when the person picks nothing. */
    fun random(random: Random = Random.Default): String = CURATED[random.nextInt(CURATED.size)]

    /**
     * Whether [s] is one emoji the avatar may show (one grapheme of pictographic code points, variation selectors and
     * joiners allowed); letters, digits and text are refused so a stored value never draws as words.
     */
    fun isEmoji(s: String?): Boolean {
        if (s.isNullOrBlank() || s.length > 16) return false
        if (s in CURATED) return true
        var pictographic = false
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            when {
                cp == 0x200D || cp == 0xFE0F || cp == 0xFE0E || cp in 0x1F3FB..0x1F3FF -> Unit
                cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF || cp in 0x2B00..0x2BFF || cp in 0x2190..0x21FF || cp in 0x2300..0x23FF -> pictographic = true
                else -> return false
            }
            i += Character.charCount(cp)
        }
        return pictographic
    }
}
