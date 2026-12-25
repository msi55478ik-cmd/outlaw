package com.jarves.mh.harness

/**
 * OUTLAW 0.2.2 E — smart titles, like ChatGPT / Claude / Gemini mobile: a greeting (« Salut », « hi », « مرحبا »,
 * « 你好 »… in the app's 7 languages) never names a conversation; the first real request does, in 3 to 6 words; the
 * agent may name it once with a hidden ```outlaw-title fence; a conversation still titled by a greeting is retitled by
 * the next real request.
 */
object SmartTitles {
    const val LANG = "outlaw-title"
    const val MAX_WORDS = 6

    private val GREETING_WORDS: Set<String> = setOf(
        // fr
        "salut", "bonjour", "bonsoir", "coucou", "cc", "slt", "bjr", "re", "wesh", "yo", "hello", "hey", "ça", "ca", "va", "comment", "vas", "tu",
        "allez", "vous", "merci", "ok", "okay", "d\u0027accord", "toi", "et", "bien", "beaucoup", "à", "tous",
        // en
        "hi", "hiya", "howdy", "good", "morning", "evening", "afternoon", "how", "are", "you", "u", "r", "whats", "what's", "up", "sup", "thanks",
        "thank", "there", "doing", "is", "it", "going", "all",
        // es
        "hola", "buenas", "buenos", "días", "dias", "tardes", "noches", "qué", "que", "tal", "cómo", "como", "estás", "estas", "gracias",
        // ar
        "مرحبا", "مرحباً", "اهلا", "أهلا", "أهلاً", "السلام", "عليكم", "سلام", "صباح", "الخير", "مساء", "كيف", "حالك", "شكرا", "شكراً",
        // hi
        "नमस्ते", "नमस्कार", "हेलो", "हाय", "कैसे", "हो", "आप", "धन्यवाद", "कैसी",
        // ru
        "привет", "здравствуйте", "здравствуй", "добрый", "день", "вечер", "доброе", "утро", "как", "дела", "спасибо", "хай", "ты",
    )
    private val CJK_GREETINGS = listOf("你好", "您好", "大家好", "早上好", "晚上好", "下午好", "哈喽", "嗨", "谢谢", "在吗", "在不在", "呀", "啊", "吗", "哦", "嘛")

    private val PUNCT = Regex("[\\p{P}\\p{S}\\p{Cf}]+")

    private fun words(text: String): List<String> =
        text.lowercase().replace('’', '\'').split(Regex("\\s+")).map { it.trim { c -> c.isWhitespace() || (!c.isLetterOrDigit() && c != '\'' && !isMark(c)) } }.filter { it.isNotEmpty() }

    private fun isMark(c: Char): Boolean = Character.getType(c).let { it == Character.NON_SPACING_MARK.toInt() || it == Character.COMBINING_SPACING_MARK.toInt() }

    /** True when [text] is only a greeting or small talk (no request in it). */
    fun isGreeting(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return true
        val cjk = PUNCT.replace(t, "").replace(Regex("\\s+"), "")
        if (cjk.isNotEmpty() && cjk.all { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }) return segments(cjk)
        val w = words(t)
        return w.isNotEmpty() && w.size <= 7 && w.all { it in GREETING_WORDS }
    }

    private fun segments(s: String): Boolean {
        if (s.isEmpty()) return true
        return CJK_GREETINGS.any { s.startsWith(it) && segments(s.substring(it.length)) }
    }

    private val FILLERS = listOf(
        "est-ce que tu peux", "est-ce que tu pourrais", "peux-tu", "pourrais-tu", "tu peux", "tu pourrais", "je voudrais", "j\u0027aimerais", "je veux",
        "s\u0027il te plaît", "s\u0027il te plait", "stp", "svp", "can you", "could you", "would you", "please", "i want to", "i'd like to", "i want", "i'd like",
        "puedes", "podrías", "por favor", "quiero",
    )

    /** A 1–6 word title cut from the person's first real request, or null for a greeting. */
    fun fromPrompt(prompt: String): String? {
        if (isGreeting(prompt)) return null
        var t = prompt.replace(Regex("\\s+"), " ").trim()
        // A greeting in front (« Salut ! Fais-moi… ») goes.
        val first = Regex("^(.{1,40}?)[,!.?;:]\\s+").find(t)
        if (first != null && isGreeting(first.groupValues[1])) t = t.substring(first.range.last + 1)
        // The first sentence, without polite fillers.
        t = t.split(Regex("(?<=[.!?\\n])\\s")).first().trim()
        var changed = true
        while (changed) {
            changed = false
            for (f in FILLERS) if (t.lowercase().replace('’', '\'').startsWith("$f ")) { t = t.substring(f.length).trim(); changed = true }
        }
        t = t.trim().trimEnd('.', '!', '?', ':', ';', ',', '…').trim()
        if (t.isEmpty()) return null
        val parts = t.split(' ')
        val cut = if (parts.size > MAX_WORDS) parts.take(MAX_WORDS).joinToString(" ").trimEnd(',', ';', ':') + "…" else t
        val title = if (cut.length > ChatTitles.MAX_CHARS) cut.take(ChatTitles.MAX_CHARS - 1).trimEnd() + "…" else cut
        return title.replaceFirstChar { it.uppercase() }
    }

    private val FENCE = Regex("```[ \\t]*$LANG[ \\t]*\\n([\\s\\S]*?)\\n?```", RegexOption.IGNORE_CASE)

    /** The agent's hidden title (``` outlaw-title fence), cleaned, or null. */
    fun fromFence(answer: String): String? {
        val raw = FENCE.find(answer)?.groupValues?.get(1)?.trim() ?: return null
        val text = runCatching { org.json.JSONObject(raw).optString("title") }.getOrNull()?.takeIf { raw.startsWith("{") } ?: raw
        return ChatTitles.clean(text)?.takeIf { !isGreeting(it) }
    }

    /** [text] without its outlaw-title fence (for previews, copies and shares). */
    fun strip(text: String): String = if (!text.contains(LANG)) text else FENCE.replace(text, "").trim()

    /** The rule taught to the agent (one line; applied once by the app). */
    const val NOTE: String = "[Outlaw title] In your first answer to a real request (never to a greeting), add once, at the end, a hidden fence ```outlaw-title with a 3 to 6 word title in the person's language, e.g. ```outlaw-title\nAppli de recettes Compose\n```. Outlaw hides it and names the conversation with it."
}
