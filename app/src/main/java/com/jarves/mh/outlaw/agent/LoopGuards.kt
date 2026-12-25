package com.jarves.mh.outlaw.agent

/**
 * 0.2.5 item 7 (LOOP_STUDY_025 §7, ports with credit — block/buzz Apache-2.0 « reply guard », OpenMausBot Apache-2.0
 * « announced an action without calling a tool », NousResearch/hermes-agent MIT « 3 invalid tool calls »): the guards
 * around a turn's end. Pure; [OutlawAgentLoop] asks them before it ends a turn and when a call is malformed.
 */
object LoopGuards {
    /** At most this many nudges per run: a model that still says nothing ends as it is. */
    const val MAX_NUDGES = 2

    /** Hermes: the third malformed call in a row ends the run (each one before gets the reason and the valid tools). */
    const val MAX_STRIKES = 3

    const val SILENT_NUDGE =
        "[Outlaw] You ended your turn without a word for the person. Answer them now in one or two sentences: what you did, or what is blocking you."
    const val ANNOUNCED_NUDGE =
        "[Outlaw] You said you would do something, but you called no tool. Do it now with the right tool, or say plainly why you cannot."

    /** Hermes « tool error reflection »: after a failed call, look for the cause before trying again. */
    const val REFLECTION = "\n[Outlaw] Before retrying, find the cause of this error and change your approach; do not repeat the same call."

    private val fence = Regex("```[a-zA-Z0-9_-]*[ \\t]*\\n.*?(\\n```|$)", RegexOption.DOT_MATCHES_ALL)

    // The last sentence announces a step it did not take: « je vais lancer… », « je m’en occupe », « let me check ».
    private val announce = Regex(
        "(?i)(\\bje\\s+vais\\s+\\p{L}+|\\bje\\s+m[’']en\\s+occupe|\\bje\\s+(lance|regarde|v[ée]rifie|cherche|m[’']y\\s+mets)\\b|" +
            "\\blet\\s+me\\s+\\p{L}+|\\bi[’']ll\\s+\\p{L}+|\\bi\\s+will\\s+\\p{L}+|\\bi\\s+am\\s+going\\s+to\\s+\\p{L}+|\\bon\\s+y\\s+va\\b)",
    )

    /** True when the answer's last sentence announces an action — not a question to the person. */
    fun announcesAction(text: String): Boolean {
        val words = fence.replace(text, " ").trim()
        if (words.isEmpty()) return false
        val last = words.split(Regex("(?<=[.!…])\\s+|\\n+")).map { it.trim() }.lastOrNull { it.isNotEmpty() } ?: return false
        if (last.trimEnd().endsWith("?")) return false
        return announce.containsMatchIn(last)
    }

    /** The nudge to send instead of ending the turn, or null when the answer may stand. */
    fun nudge(text: String, nudgesSoFar: Int): String? {
        if (nudgesSoFar >= MAX_NUDGES) return null
        val words = fence.replace(text, " ").trim()
        if (words.isEmpty()) return SILENT_NUDGE
        if (announcesAction(text)) return ANNOUNCED_NUDGE
        return null
    }

    /** Malformed calls in a row (unknown tool, arguments that are not a JSON object); a good call resets it. */
    /**
     * 0.2.7 (Guest, Nov 9 « pas digne d'un agent IA »; Hermes turn_tool_validation.py L134 « 3 failures → partial stop »,
     * Buzz agent.rs [Reflect] then stop): the same tool failing [MAX_STRIKES] times in a row is not retried a fourth time —
     * the run stops cleanly and the agent ASKS the person, with the last error, instead of looping or failing silently.
     * A success of that tool resets its count; another tool's failure does not count against it.
     */
    /** How the 3-failure question starts: the thread reads it as « waiting for you » (✋), not as done. */
    const val ASK_PREFIX = "Je n’arrive pas à "
    /** The 0.2.7 first-draft question (« J’ai essayé 3 fois « bash »… »), still read as waiting in old threads. */
    const val LEGACY_ASK_PREFIX = "J’ai essayé "

    class FailStreak {
        private val row = HashMap<String, Int>()

        /** Records one outcome of [tool] (its [args] JSON); the question for the person once it failed [MAX_STRIKES] times in a row. */
        @Synchronized fun record(tool: String, failed: Boolean, error: String, args: String = ""): String? {
            if (!failed) { row.remove(tool); return null }
            val n = (row[tool] ?: 0) + 1
            row[tool] = n
            return if (n >= MAX_STRIKES) ask(tool, error, args) else null
        }

        /**
         * 0.2.7 polish (root review 20:10Z; Guest « pas pro »): the question in a person's words — what could not be done and
         * why — never the tool's name nor the raw error (the error stays in the run's own record, behind the scenes).
         * « Je n’arrive pas à installer ffmpeg : il me manque une autorisation. Je change d’approche ou tu m’aides ? »
         */
        fun ask(tool: String, error: String, args: String = ""): String =
            ASK_PREFIX + PlainAsk.what(tool, args) + " : " + PlainAsk.why(error, PlainAsk.isTests(tool, args)) + ". Je change d’approche ou tu m’aides ?"
    }

    /** The plain words of [FailStreak.ask]: the action from the tool and its arguments, the cause from the error. */
    object PlainAsk {
        private fun arg(args: String, vararg keys: String): String? = keys.firstNotNullOfOrNull { k ->
            Regex("\"" + k + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(args)?.groupValues?.get(1)?.replace("\\\"", "\"")?.trim()?.takeIf { it.isNotEmpty() }
        }
        private fun base(path: String): String? = path.trim().trimEnd('/').substringAfterLast('/').takeIf { it.isNotBlank() && it.length <= 60 }
        private fun host(url: String): String? = Regex("https?://([^/\\s:?#]+)").find(url)?.groupValues?.get(1)?.removePrefix("www.")
        private val INSTALL = Regex("(?:apt-get|apt|pkg|pip3?|npm|pnpm|yarn|brew|dnf|apk)\\s+(?:install|add|i)\\s+(?:-\\S+\\s+)*([A-Za-z0-9][A-Za-z0-9._+-]*)")
        private val TESTS = Regex("(gradlew?\\s+\\S*(test|check)|npm (run )?test|pnpm test|yarn test|pytest|jest|vitest|cargo test|go test|mvn test)")
        private val NAME = Regex("[A-Za-z0-9][A-Za-z0-9._+-]*")

        private fun command(args: String): String = arg(args, "command", "cmd", "script").orEmpty()

        fun isTests(tool: String, args: String): Boolean = TESTS.containsMatchIn(command(args).lowercase())

        fun what(tool: String, args: String): String {
            val t = tool.lowercase()
            val cmd = command(args)
            val path = arg(args, "path", "file_path", "file", "filename", "target_file")?.let(::base)
            val url = arg(args, "url", "uri")?.let(::host)
            return when {
                cmd.isNotEmpty() -> INSTALL.find(cmd)?.groupValues?.get(1)?.let { "installer $it" }
                    ?: if (TESTS.containsMatchIn(cmd.lowercase())) "lancer les tests"
                    else "terminer cette étape"
                t.contains("browser") || t.contains("navigate") -> if (url != null) "ouvrir le site $url" else "utiliser le navigateur"
                t.contains("fetch") || t.contains("url") -> if (url != null) "ouvrir la page de $url" else "ouvrir cette page"
                t.contains("search") && t.contains("web") -> "chercher sur le web"
                t.contains("read") || t.contains("view") || t == "cat" -> if (path != null && NAME.matches(path)) "lire $path" else "lire ce fichier"
                t.contains("edit") || t.contains("write") || t.contains("replace") -> if (path != null && NAME.matches(path)) "modifier $path" else "modifier ce fichier"
                t.contains("grep") || t.contains("search") || t.contains("find") || t.contains("glob") -> "trouver ce que je cherche dans le projet"
                t.startsWith("mcp") -> "utiliser ce service"
                else -> "terminer cette étape"
            }
        }

        fun why(error: String, tests: Boolean = false): String {
            val e = error.lowercase()
            return when {
                Regex("permission denied|eacces|not permitted|operation not permitted|are you root|requires root|superuser|sudo").containsMatchIn(e) -> "il me manque une autorisation"
                Regex("\\b(401|403)\\b|unauthori[sz]ed|forbidden|access denied|not accessible|authentication").containsMatchIn(e) -> "l’accès m’est refusé"
                Regex("no space|enospc|disk full|quota").containsMatchIn(e) -> "il n’y a plus de place"
                Regex("timed? ?out|etimedout|err_timed_out|deadline").containsMatchIn(e) -> "ça met trop de temps à répondre"
                Regex("unknownhost|unable to resolve|could not resolve|name or service not known|enotfound|network|connection (refused|reset)|econnrefused|unreachable|err_name|err_internet|no route").containsMatchIn(e) -> "la connexion ne passe pas"
                Regex("command not found|not installed|no such command").containsMatchIn(e) -> "l’outil qu’il faut n’est pas là"
                Regex("no such file|enoent|not found|404|does not exist|doesn’t exist|cannot find|can't find").containsMatchIn(e) -> "je ne le trouve pas"
                tests -> "ils échouent à chaque essai"
                else -> "ça échoue à chaque essai"
            }
        }
    }

    class Strikes {
        private var row = 0

        @Synchronized fun good() { row = 0 }

        /** Counts one bad call; the end detail once [MAX_STRIKES] are in a row, else null. */
        @Synchronized fun bad(why: String): String? {
            row++
            return if (row >= MAX_STRIKES) "$MAX_STRIKES appels d’outil invalides de suite (dernier : ${why.take(120)})" else null
        }
    }

    /** Null when [json] is empty or a JSON object; else the reason, for the model. */
    fun badArguments(json: String): String? {
        val t = json.trim()
        if (t.isEmpty()) return null
        return runCatching { org.json.JSONObject(t); null }.getOrElse { "the arguments are not a valid JSON object (${it.message?.take(80)})" }
    }

    /** Hermes: the unknown name, then the tools that exist (nearest first), so the next call can be right. */
    fun unknownTool(name: String, available: List<String>): String {
        val near = available.sortedBy { distance(it.lowercase(), name.lowercase()) }.take(12)
        return "error: unknown tool '$name'; the action did not happen. Available tools: " + near.joinToString(", ")
    }

    private fun distance(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]; d[0] = i
            for (j in 1..b.length) {
                val t = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = t
            }
        }
        return d[b.length]
    }
}
