package com.jarves.mh.runtime

import java.io.File

/**
 * v22-ag (Guest 2026-10-26 12:05Z: « pour Antigravity on n'utilise pas les avantages comme les commandes / ou @, les
 * fonctionnalités boost mode… »): agy's slash commands, as the pinned agy 1.3.4 really takes them in Outlaw's headless
 * stream-json session. Sources (ANTIGRAVITY_FEATURES.md): the binary's embedded changelog and `--help`, and
 * antigravity.google/docs (slash-commands, boost, cli/headless, skills), read 2026-10-26.
 *
 * - Workflow commands and skills are expanded only when they LEAD the prompt (« slash-command and skill expansion to print
 *   mode », « stacking multiple leading slash commands … `/plan /grill-me <prompt>` »). [leading] finds them; the bridge
 *   puts them before its `<pocketdev_workspace>` block ([antigravityWorkspacePrompt]) and the chat before its preambles.
 * - Commands agy answers itself ([Kind.REPORT]: /usage, /credits…) end a stream-json session with an ERROR result (« /model
 *   is answered by the CLI itself and is unavailable with --input-format stream-json; run it as its own --print /model
 *   invocation »): they never enter the session; alone they run as their own `agy --print /x` ([agySlashReportCommand]).
 * - Interactive-only commands ([Kind.INTERACTIVE]) are refused by print mode: Outlaw blocks them before sending.
 * - Any other name is a skill (a skill « automatically converts into a slash command »): sent as typed.
 *
 * NOT verified with a real account (none on the build box): that a hoisted `/boost` really starts Boost on Guest's plan.
 */
object AgySlash {
    enum class Kind {
        WORKFLOW, REPORT, INTERACTIVE,
        /** 0.2.1: agy's command answered by Outlaw itself on the phone (/compact: summarize and continue; /btw: side sheet). */
        OUTLAW,
    }

    data class Known(
        val name: String,
        val kind: Kind,
        /** Google AI Pro / Ultra / Enterprise only (docs: /boost, /teamwork-preview « Paid plans »). */
        val paid: Boolean = false,
        /** Needs something the phone's Ubuntu may not have (/browser: Chrome); shown « non vérifié sur téléphone ». */
        val phoneUnverified: Boolean = false,
    )

    data class Leading(
        /** Lower-case names without the slash, in the typed order. */
        val commands: List<String>,
        /** The leading command tokens as they will lead the prompt (« /plan /boost »), empty when none. */
        val tokens: String,
        /** What follows them, trimmed. */
        val rest: String,
    )

    data class Skill(val name: String, val description: String)

    sealed interface Verdict {
        /** Send to the session; [commands] lead the prompt (empty = a plain message). */
        data class Send(val commands: List<String>) : Verdict
        /** Alone and answered by agy itself: run apart from the session with [agySlashReportCommand]. */
        data class Report(val command: String) : Verdict
        /** Interactive-only, or a report command with arguments / beside others: never sent. */
        data class Blocked(val command: String) : Verdict
        /** 0.2.1: alone at the start, answered by Outlaw on the phone ([Kind.OUTLAW]); [rest] is what follows it. */
        data class Local(val command: String, val rest: String) : Verdict
    }

    private val KNOWN: List<Known> = listOf(
        Known("boost", Kind.WORKFLOW, paid = true),
        Known("goal", Kind.WORKFLOW),
        Known("plan", Kind.WORKFLOW),
        Known("learn", Kind.WORKFLOW),
        Known("browser", Kind.WORKFLOW, phoneUnverified = true),
        Known("grill-me", Kind.WORKFLOW),
        Known("btw", Kind.OUTLAW),
        Known("compact", Kind.OUTLAW),
        Known("schedule", Kind.WORKFLOW),
        Known("teamwork-preview", Kind.WORKFLOW, paid = true),
    ) + listOf("usage", "quota", "credits", "model", "effort", "skills", "help", "permissions", "hooks", "config", "changelog")
        .map { Known(it, Kind.REPORT) } +
        listOf(
            "resume", "rewind", "diff", "copy", "agents", "plugin", "mcp", "remote-control", "voice", "title", "statusline",
            "keybindings", "login", "logout", "clear", "add-dir", "tasks", "artifact", "codesearch", "context", "exit", "quit",
        ).map { Known(it, Kind.INTERACTIVE) }

    private val BY_NAME = KNOWN.associateBy { it.name }

    /** The composer's « / » list for Antigravity, in this order (skills follow it). */
    // OUTLAW 0.2.2 G (Guest rejected boost): « /boost », a paid workflow, is no longer offered in the « / » menu.
    val MENU: List<Known> = listOf("plan", "grill-me", "goal", "schedule", "btw", "learn", "compact", "browser", "usage", "credits").map(BY_NAME::getValue)

    fun known(name: String): Known? = BY_NAME[name.lowercase()]

    /** A slash name: letters/digits first, then letters, digits, `- _ : .` (plugin skills are `/<plugin>:<skill>`). */
    private val NAME = Regex("[A-Za-z0-9][A-Za-z0-9:_.-]*")

    /** [text]'s leading slash commands (at most [max] of them; the rest stays in [Leading.rest]). */
    fun leading(text: String, max: Int = Int.MAX_VALUE): Leading {
        val names = ArrayList<String>()
        val tokens = ArrayList<String>()
        var i = 0
        val s = text
        while (names.size < max) {
            while (i < s.length && s[i].isWhitespace()) i++
            if (i >= s.length || s[i] != '/') break
            var end = i + 1
            while (end < s.length && !s[end].isWhitespace()) end++
            val word = s.substring(i + 1, end)
            if (!NAME.matches(word)) break
            names += word.lowercase()
            tokens += "/" + word.lowercase()
            i = end
        }
        if (names.isEmpty()) return Leading(emptyList(), "", text.trim())
        return Leading(names, tokens.joinToString(" "), s.substring(i).trim())
    }

    fun check(text: String): Verdict {
        val l = leading(text)
        if (l.commands.isEmpty()) return Verdict.Send(emptyList())
        l.commands.firstOrNull { known(it)?.kind == Kind.INTERACTIVE }?.let { return Verdict.Blocked(it) }
        // 0.2.1: /compact (alone) and /btw <question> are Outlaw's; beside other commands they are not sent either.
        l.commands.firstOrNull { known(it)?.kind == Kind.OUTLAW }?.let { local ->
            val ok = l.commands.size == 1 && (if (local == "btw") l.rest.isNotEmpty() else l.rest.isEmpty())
            return if (ok) Verdict.Local(local, l.rest) else Verdict.Blocked(local)
        }
        l.commands.firstOrNull { known(it)?.kind == Kind.REPORT }?.let { report ->
            return if (l.commands.size == 1 && l.rest.isEmpty()) Verdict.Report(report) else Verdict.Blocked(report)
        }
        return Verdict.Send(l.commands)
    }

    /** True when [command] is one of [text]'s leading commands (the composer's Boost chip state). */
    fun isOn(text: String, command: String): Boolean = command.lowercase() in leading(text).commands

    /** Adds [command] in front of [text]'s leading commands, or removes it when it is already one of them. */
    fun toggle(text: String, command: String): String {
        val c = command.lowercase()
        val l = leading(text)
        if (c in l.commands) {
            val left = l.commands.filter { it != c }.joinToString(" ") { "/$it" }
            return listOf(left, l.rest).filter(String::isNotEmpty).joinToString(" ")
        }
        return if (text.isBlank()) "/$c " else "/$c " + text.trimStart()
    }

    private const val MAX_SKILLS = 40

    /**
     * The skills agy turns into slash commands (docs/skills, « CLI skill locations »): the project's `.agents/skills/<x>/`
     * (and the older `.agent/skills/`), then the global `~/.gemini/antigravity-cli/skills/<x>/` under [home] (the guest's
     * /root). A folder needs a SKILL.md; the name is its frontmatter `name` or the folder's; a name that is one of agy's
     * own commands is left out (the built-in wins in the menu). Sorted by name, at most [MAX_SKILLS].
     */
    fun skills(workspace: File?, home: File?): List<Skill> {
        val roots = listOfNotNull(
            workspace?.let { File(it, ".agents/skills") },
            workspace?.let { File(it, ".agent/skills") },
            home?.let { File(it, ".gemini/antigravity-cli/skills") },
        )
        val out = LinkedHashMap<String, Skill>()
        for (root in roots) {
            val dirs = runCatching { root.listFiles { f -> f.isDirectory }?.sortedBy { it.name } }.getOrNull().orEmpty()
            for (dir in dirs) {
                val md = File(dir, "SKILL.md")
                if (!md.isFile || md.length() > 256 * 1024) continue
                val front = frontMatter(runCatching { md.readText() }.getOrDefault(""))
                val name = (front["name"] ?: dir.name).trim().lowercase()
                if (!NAME.matches(name) || name in BY_NAME || name in out) continue
                out[name] = Skill(name, front["description"].orEmpty().trim())
                if (out.size >= MAX_SKILLS) break
            }
        }
        return out.values.sortedBy { it.name }
    }

    private fun frontMatter(text: String): Map<String, String> {
        if (!text.startsWith("---")) return emptyMap()
        val end = text.indexOf("\n---", 3)
        if (end < 0) return emptyMap()
        return text.substring(3, end).lines().mapNotNull { l ->
            val i = l.indexOf(':')
            if (i <= 0) null else l.substring(0, i).trim().lowercase() to l.substring(i + 1).trim().trim('"', '\'')
        }.toMap()
    }

    private val ANSI = Regex("\u001B\\[[0-9;?]*[A-Za-z]")

    /** `agy --print /usage` prints « one tab-separated record per line » (embedded changelog): rows of cells, no colours. */
    fun reportRows(output: String): List<List<String>> = output.lineSequence()
        .map { it.replace(ANSI, "").trimEnd('\r') }
        .filter { it.isNotBlank() }
        .map { line -> line.split('\t').map(String::trim) }
        .toList()
}

/** The separate print run for a [AgySlash.Kind.REPORT] command: no stream-json, no permissions flag, no turn. */
internal fun agySlashReportCommand(command: String): List<String> {
    val name = command.removePrefix("/").lowercase()
    require(AgySlash.known(name)?.kind == AgySlash.Kind.REPORT) { "not an agy report command: $name" }
    return listOf(RuntimeInstaller.AGY_GUEST_PATH, "--print-timeout", "1m", "--print", "/$name")
}
