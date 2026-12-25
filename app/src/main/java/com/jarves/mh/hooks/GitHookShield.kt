package com.jarves.mh.hooks

import java.io.File

/**
 * 0.4 L8: Outlaw's managed approval hook ("outlaw-approval" in the project's `.agents/hooks.json`)
 * must never end up in the person's commits. Two local-only git mechanisms, nothing committed:
 *
 * - The file holds only the managed hook and git does not track it: its path goes to
 *   `.git/info/exclude` (git status / `git add -A` / agy's own commits never see it).
 * - The file also holds the person's own hooks, or it is already tracked: a clean filter
 *   (`.git/info/attributes` + `filter.outlaw-hooks.clean` in `.git/config`) strips the managed key
 *   whenever git reads the file into the index, so the commit keeps their hooks only and the working
 *   copy keeps the approval hook.
 *
 * A moved global hooks file was not an option: agy probes the three global files before the
 * project's (AGY_FEATURES.md §4), and whether it merges them or stops at the first is not known, so a
 * global entry could hide the person's project hooks. Everything here is idempotent and kept between
 * our own marker lines; a project that is not in a git repository is left alone (no `.git` created).
 */
object GitHookShield {
    const val FILTER = "outlaw-hooks"
    const val BEGIN = "# >>> outlaw: managed approval hook (local only, not committed)"
    const val END = "# <<< outlaw"
    const val HOME_CLEAN_SCRIPT = ".outlaw/hooks-clean.sh"
    const val GUEST_CLEAN_SCRIPT = "/root/.outlaw/hooks-clean.sh"
    const val GUEST_CLEAN_COMMAND = "sh $GUEST_CLEAN_SCRIPT"

    /**
     * Reads JSON as written by HooksJson (top-level keys at two spaces) on stdin and drops the
     * "outlaw-approval" member, fixing the comma before it when it was the last one. Anything it does
     * not recognise passes through unchanged.
     */
    val CLEAN_SCRIPT: String = """#!/bin/sh
# Outlaw: git clean filter, strips the managed approval hook from .agents/hooks.json.
exec awk '
function last(s) { sub(/[ \t\r]+${'$'}/, "", s); return substr(s, length(s), 1) }
function dropcomma() { if (have && last(prev) == ",") { sub(/[ \t\r]+${'$'}/, "", prev); prev = substr(prev, 1, length(prev) - 1) } }
BEGIN { skip = 0; have = 0; key = "  \"${ApprovalProtocol.HOOK_NAME}\"" }
{
  if (skip) {
    c = substr(${'$'}0, 1, 3)
    if (c == "  }" || c == "  ]") { skip = 0; if (last(${'$'}0) != ",") dropcomma() }
    next
  }
  if (index(${'$'}0, key) == 1) {
    rest = substr(${'$'}0, length(key) + 1); sub(/^[ \t]*/, "", rest)
    if (substr(rest, 1, 1) == ":") {
      l = last(${'$'}0)
      if (l == "{" || l == "[") { skip = 1; next }
      if (l != ",") dropcomma()
      next
    }
  }
  if (have) print prev
  prev = ${'$'}0; have = 1
}
END { if (have) print prev }
'
"""

    /** Where git keeps this checkout's metadata: the worktree root and the (common) git dir. */
    data class Repo(val worktree: File, val commonDir: File)

    fun findRepo(start: File): Repo? {
        var d: File? = start.absoluteFile
        while (d != null) {
            val dotGit = File(d, ".git")
            if (dotGit.isDirectory) return Repo(d, dotGit)
            if (dotGit.isFile) {
                // A linked worktree / submodule: "gitdir: <path>"; info/ lives in the common dir.
                val line = runCatching { dotGit.readText().trim() }.getOrNull().orEmpty()
                if (line.startsWith("gitdir:")) {
                    val gitDir = File(line.removePrefix("gitdir:").trim()).let { if (it.isAbsolute) it else File(d, it.path) }
                    val common = File(gitDir, "commondir").takeIf { it.isFile }?.readText()?.trim()
                        ?.let { File(it).let { c -> if (c.isAbsolute) c else File(gitDir, c.path) } }
                    return Repo(d, (common ?: gitDir).canonicalFile)
                }
            }
            d = d.parentFile
        }
        return null
    }

    /**
     * Brings the repository's local git config in line with [hooksFile]'s current content.
     * [managed]: the approval hook is in the file; [own]: the person's own hooks are too. (An
     * already tracked file ignores the exclude line; the filter covers it.)
     * [cleanCommand] is how git (inside Linux) runs [CLEAN_SCRIPT].
     */
    fun sync(hooksFile: File, managed: Boolean, own: Boolean, cleanCommand: String = GUEST_CLEAN_COMMAND): Boolean {
        val repo = findRepo(hooksFile.parentFile ?: return false) ?: return false
        val rel = "/" + hooksFile.absoluteFile.relativeTo(repo.worktree).invariantSeparatorsPath
        val info = File(repo.commonDir, "info")
        writeBlock(File(info, "exclude"), if (managed && !own) listOf(rel) else emptyList())
        writeBlock(File(info, "attributes"), if (managed) listOf("$rel filter=$FILTER") else emptyList())
        if (managed) ensureFilterConfig(File(repo.commonDir, "config"), cleanCommand)
        return true
    }

    internal fun writeBlock(file: File, lines: List<String>) {
        val old = if (file.isFile) file.readText() else ""
        val kept = removeBlock(old)
        val next = if (lines.isEmpty()) kept else {
            val base = if (kept.isEmpty() || kept.endsWith("\n")) kept else kept + "\n"
            base + BEGIN + "\n" + lines.joinToString("\n") + "\n" + END + "\n"
        }
        if (next == old) return
        if (next.isEmpty() && !file.exists()) return
        file.parentFile?.mkdirs()
        file.writeText(next)
    }

    internal fun removeBlock(text: String): String {
        val out = StringBuilder()
        var inside = false
        text.lineSequence().forEachIndexed { i, line ->
            when {
                line == BEGIN -> inside = true
                line == END && inside -> inside = false
                !inside -> { if (i > 0 && out.isNotEmpty()) out.append('\n'); out.append(line) }
            }
        }
        var s = out.toString()
        if (text.endsWith("\n") && s.isNotEmpty() && !s.endsWith("\n")) s += "\n"
        return s
    }

    private fun ensureFilterConfig(config: File, cleanCommand: String) {
        if (!config.isFile) return
        val text = config.readText()
        val header = "[filter \"$FILTER\"]"
        // HF126: `required` makes a clean filter that fails (or cannot start) fail the `git add`, instead of git
        // silently storing the file unfiltered with the managed approval hook in it.
        val section = "$header\n\tclean = $cleanCommand\n\trequired = true\n"
        val start = text.indexOf(header)
        val next = if (start < 0) {
            (if (text.endsWith("\n") || text.isEmpty()) text else text + "\n") + section
        } else {
            val end = Regex("\n\\[").find(text, start + header.length)?.range?.first?.plus(1) ?: text.length
            if (text.substring(start, end) == section) return
            text.substring(0, start) + section + text.substring(end)
        }
        config.writeText(next)
    }
}
