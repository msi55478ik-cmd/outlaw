package com.jarves.mh.ui.obsidian

import org.json.JSONObject

/**
 * OBSIDIAN Smart Tool Cards (spec v2.0.0 « CRITICAL_BUG_FIX_2 »): what a tool step shows instead of raw JSON
 * arguments. Pure (SmartToolTest): the cards in ChatScreen read these.
 */
object SmartTool {
    enum class Kind { READ, SEARCH, WRITE, EDIT, COMMAND, BUILD, OTHER }

    private val readNames = setOf("read", "read_file", "view_file", "view", "read file", "readfile", "cat", "list files", "list_dir", "ls",
        "list directory", "list_directory", "view file", "view_file_outline", "view_code_item")
    private val searchNames = setOf("grep", "glob", "search", "find", "find_by_name", "grep_search", "codebase_search", "search files")
    private val writeNames = setOf("write", "write_file", "write file", "create_file", "write_to_file", "notebookedit")
    private val editNames = setOf("edit", "edit_file", "edit file", "replace_file_content", "multi_edit", "multiedit", "str_replace", "apply_patch")
    private val commandNames = setOf("bash", "run_command", "run command", "shell", "terminal", "exec", "command")

    private val pathKeys = listOf("TargetFile", "AbsolutePath", "Path", "path", "file_path", "filePath", "file", "target_file", "SearchPath", "DirectoryPath", "notebook_path")
    private val commandKeys = listOf("CommandLine", "command", "Command", "cmd", "commandLine")
    private val queryKeys = listOf("Query", "query", "pattern", "Pattern", "regex", "SearchQuery")

    fun kind(tool: String?, isCommand: Boolean, detail: String): Kind {
        val t = tool.orEmpty().trim().lowercase()
        val command = if (isCommand || t in commandNames) cleanTarget(tool, detail) else null
        return when {
            command != null && isGradleBuild(command) -> Kind.BUILD
            command != null -> Kind.COMMAND
            t in readNames -> Kind.READ
            t in searchNames -> Kind.SEARCH
            t in writeNames -> Kind.WRITE
            t in editNames -> Kind.EDIT
            else -> Kind.OTHER
        }
    }

    fun isGradleBuild(command: String): Boolean {
        val c = command.lowercase()
        return (c.contains("gradle") || c.contains("outlaw-build")) && (c.contains("assemble") || c.contains("outlaw-build") || c.contains("bundle"))
    }

    /** A step's target in human words: a file's basename, a command line, a search query. Never `{"Path":…}`. */
    fun cleanTarget(tool: String?, detail: String): String {
        val d = detail.trim()
        if (!d.startsWith("{")) return d
        val obj = runCatching { JSONObject(d) }.getOrNull()
        if (obj != null) {
            commandKeys.firstNotNullOfOrNull { k -> obj.optString(k).takeIf { it.isNotBlank() } }?.let { return it.trim() }
            pathKeys.firstNotNullOfOrNull { k -> obj.optString(k).takeIf { it.isNotBlank() } }?.let { return basename(it) }
            queryKeys.firstNotNullOfOrNull { k -> obj.optString(k).takeIf { it.isNotBlank() } }?.let { return it.trim() }
            val first = obj.keys().asSequence().map { obj.opt(it) }.firstOrNull { it is String && it.isNotBlank() } as String?
            return first?.let { if (it.contains('/')) basename(it) else it.take(80) } ?: tool.orEmpty()
        }
        // Truncated JSON (« {"Path"…SPEC.md"} »): the quoted value after a known key, else the last path-looking token.
        Regex("\"(?:" + (commandKeys).joinToString("|") + ")\"\\s*:\\s*\"([^\"]+)").find(d)?.let { return it.groupValues[1] }
        Regex("\"(?:" + (pathKeys).joinToString("|") + ")\"\\s*:\\s*\"([^\"]+)").find(d)?.let { return basename(it.groupValues[1]) }
        Regex("([\\w.\\-/]+\\.[A-Za-z0-9]{1,8})").findAll(d).lastOrNull()?.let { return basename(it.groupValues[1]) }
        return d.trim('{', '}', ' ', '"').replace(Regex("\"\\w+\"\\s*:\\s*"), "").take(80)
    }

    /** The full path a file step names (for the media bridge); null when the arguments carry none. */
    fun fullPath(detail: String): String? {
        val d = detail.trim()
        if (!d.startsWith("{")) return d.lineSequence().firstOrNull()?.trim()?.takeIf { it.startsWith("/") && !it.contains(' ') }
        runCatching { JSONObject(d) }.getOrNull()?.let { obj ->
            return pathKeys.firstNotNullOfOrNull { k -> obj.optString(k).takeIf { it.isNotBlank() } }
        }
        return Regex("\"(?:" + pathKeys.joinToString("|") + ")\"\\s*:\\s*\"([^\"]+)").find(d)?.groupValues?.get(1)
    }

    fun basename(path: String): String = path.trim().trimEnd('/').substringAfterLast('/').ifEmpty { path.trim() }

    /** +added / −removed of a unified diff (or of a tool body made of +/- lines); null when there is none. */
    fun diffCounts(body: String): Pair<Int, Int>? {
        var add = 0
        var del = 0
        for (line in body.lineSequence()) {
            if (line.startsWith("+++") || line.startsWith("---")) continue
            if (line.startsWith("+")) add++ else if (line.startsWith("-")) del++
        }
        return if (add + del == 0) null else add to del
    }

    /** One step of a turn as the capsule lists it: a lone step, or consecutive reads/searches folded into one row. */
    sealed interface Entry<T> {
        data class Single<T>(val item: T) : Entry<T>
        data class Reads<T>(val items: List<T>) : Entry<T>
        /** v22-chatfix: a run of quiet steps that are not all reads (« 9 actions · 1 min 12 s »). */
        data class Actions<T>(val items: List<T>) : Entry<T>
    }

    /**
     * v22-chatfix (Guest 2026-10-26 13:03Z, 5 screenshots of an 18-min run: dozens of « A exécuté ls…/null ✓ », « Read
     * file », « Manage subagents » cards): what folds into the one quiet row. A step that finished well and only looked —
     * a read, a search, a read-only shell line ([isReadOnlyCommandLine]) that took at most [LONG_COMMAND_MS], or the agent's
     * own bookkeeping (waiting, listing or stopping its tasks and subagents; starting a subagent is real work and keeps its card). Never quiet: a write, an edit, a build, a failure, a command that
     * changes something or ran longer, a step still running.
     */
    const val LONG_COMMAND_MS = 30_000L

    private val quietOtherNames = setOf(
        "wait", "schedule", "manage task", "manage_task", "manage subagents", "manage_subagents",
        "list directory", "list_directory", "todowrite", "todo_write",
    )

    /** Programs that only read or print (display only: what may run without asking is SafeAutoAllow's, not this). */
    private val readOnlyPrograms = setOf(
        "ls", "cat", "head", "tail", "grep", "egrep", "fgrep", "rg", "find", "wc", "pwd", "stat", "file", "du", "df", "tree",
        "realpath", "readlink", "basename", "dirname", "nl", "cut", "tr", "echo", "which", "sha256sum", "md5sum",
        "true", "cd", "uname", "whoami", "id", "date", "free", "ps",
    )
    private val readOnlyGit = setOf("status", "diff", "log", "show")

    fun isReadOnlyCommandLine(command: String): Boolean {
        val commands = com.jarves.mh.hooks.ReadOnlyShell.commands(command.trim()) ?: return false
        return commands.all { raw ->
            val words = if (raw.firstOrNull() == "timeout" && raw.size >= 3) raw.drop(2) else raw
            // Critic R1 S6: the bare name only — `./cat` or `.outlaw/bin/ls` is a script the agent may have written.
            val prog = words.firstOrNull()?.takeIf { '/' !in it } ?: return@all false
            when (prog) {
                "git" -> words.getOrNull(1) in readOnlyGit
                // `find -exec` / `-delete` change things.
                "find" -> words.none { it in setOf("-exec", "-execdir", "-ok", "-okdir", "-delete", "-fprint", "-fprint0", "-fprintf", "-fls") }
                else -> prog in readOnlyPrograms
            }
        }
    }

    fun isQuiet(tool: String?, isCommand: Boolean, detail: String, complete: Boolean, failed: Boolean, durationMillis: Long?): Boolean {
        if (!complete || failed) return false
        return when (kind(tool, isCommand, detail)) {
            Kind.READ, Kind.SEARCH -> true
            Kind.COMMAND -> (durationMillis ?: 0L) <= LONG_COMMAND_MS && isReadOnlyCommandLine(cleanTarget(tool, detail))
            Kind.OTHER -> tool.orEmpty().trim().lowercase() in quietOtherNames
            Kind.WRITE, Kind.EDIT, Kind.BUILD -> false
        }
    }

    /**
     * v22-chatfix: runs of 2+ consecutive quiet steps fold into one row — « N fichiers inspectés » when every one is a
     * read or a search ([isRead]), else « N actions ». A lone quiet step keeps its card.
     */
    fun <T> groupQuiet(items: List<T>, isQuiet: (T) -> Boolean, isRead: (T) -> Boolean): List<Entry<T>> =
        group(items, isQuiet).map { e -> if (e is Entry.Reads && !e.items.all(isRead)) Entry.Actions(e.items) else e }

    /** Folds runs of 2+ consecutive finished READ/SEARCH steps (« ✓ 3 fichiers inspectés · 0,8 s »). */
    fun <T> group(items: List<T>, isRead: (T) -> Boolean): List<Entry<T>> {
        val out = mutableListOf<Entry<T>>()
        var run = mutableListOf<T>()
        fun flush() {
            when (run.size) {
                0 -> Unit
                1 -> out += Entry.Single(run[0])
                else -> out += Entry.Reads(run.toList())
            }
            run = mutableListOf()
        }
        for (it in items) {
            if (isRead(it)) run += it else { flush(); out += Entry.Single(it) }
        }
        flush()
        return out
    }
}

/** The Android Build Pipeline card's stages, read from Gradle's own output (pure, SmartToolTest). */
object GradlePipeline {
    enum class Stage { CONFIGURE, RESOLVE, COMPILE, PACKAGE, READY }

    fun stage(output: String, finished: Boolean, failed: Boolean): Stage {
        val o = output
        return when {
            finished && !failed && (o.contains("BUILD SUCCESSFUL") || apkPath(o) != null) -> Stage.READY
            Regex("> Task :[\\w:-]*(package|assemble|dex|mergeDex|zipalign|sign)", RegexOption.IGNORE_CASE).containsMatchIn(o) -> Stage.PACKAGE
            Regex("> Task :[\\w:-]*(compile\\w*Kotlin|compile\\w*Java|kapt|ksp)", RegexOption.IGNORE_CASE).containsMatchIn(o) -> Stage.COMPILE
            Regex("> Task :[\\w:-]*(process\\w*Resources|merge\\w*Resources|aapt|preBuild|check\\w*Aar|generate)", RegexOption.IGNORE_CASE).containsMatchIn(o) ||
                o.contains("Download", ignoreCase = true) || o.contains("Resolv", ignoreCase = true) -> Stage.RESOLVE
            else -> Stage.CONFIGURE
        }
    }

    /** 0..1 for the gauge (the middle of the current stage; READY = 1). */
    fun progress(stage: Stage): Float = if (stage == Stage.READY) 1f else (stage.ordinal + 0.5f) / Stage.entries.size

    /** The APK Gradle reported or that the standard debug output path names. */
    fun apkPath(output: String): String? =
        Regex("([\\w./\\-]*app/build/outputs/apk/[\\w./\\-]+\\.apk)").findAll(output).lastOrNull()?.groupValues?.get(1)
}

/**
 * OBSIDIAN bug fix 4: stray bytes some CLI streams leak at chunk boundaries (« ]$!]ϵ », « 점 », U+FFFD, C0 controls).
 * Applied to text the chat shows, never to tool output kept for the agent.
 */
object StreamText {
    private val control = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F\\uFFFD\\uFEFF]")
    /** A short run of punctuation + one non-Latin glyph glued to the end of a chunk right before a tool call. */
    private val framingTail = Regex("[\\]\\[\\$!%#]{2,}[\\p{InGreek}\\p{InHangul_Syllables}]?\\s*$")

    fun clean(text: String): String = control.replace(text, "")

    /** For the text that ends right before a tool call: also drops a dangling framing tail. */
    fun cleanBeforeTool(text: String): String = framingTail.replace(clean(text), "").trimEnd()
}
