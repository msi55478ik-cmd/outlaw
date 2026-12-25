package com.jarves.mh.v2arch.reason

import java.io.File

/**
 * Outlaw 2.0 item 5 — Reason Machines (v2.4.0 spec): progressive-disclosure skills, the session directory with the
 * file-overlap warning, the opt-in Reason Network contracts and outlaw-batch.
 */

/** One skill as the prefix shows it: its name and ONE line; the body is read only when the agent asks for it. */
data class SkillCard(val name: String, val description: String, val file: File)

object ProgressiveSkills {
    /** `skills/<name>/SKILL.md` (front matter `name:` / `description:`) and `skills/<name>.md`, sorted by name. */
    fun index(skillsDir: File): List<SkillCard> {
        if (!skillsDir.isDirectory) return emptyList()
        val files = skillsDir.listFiles().orEmpty().flatMap { f ->
            when {
                f.isDirectory -> listOfNotNull(File(f, "SKILL.md").takeIf { it.isFile })
                f.isFile && f.name.endsWith(".md") -> listOf(f)
                else -> emptyList()
            }
        }
        return files.mapNotNull { card(it) }.sortedBy { it.name }
    }

    fun card(f: File): SkillCard? {
        if (f.name.startsWith(".")) return null
        val text = runCatching { f.readText() }.getOrNull() ?: return null
        val front = frontMatter(text)
        val fallback = if (f.name == "SKILL.md") f.parentFile?.name.orEmpty() else f.nameWithoutExtension
        val name = front["name"]?.takeIf { it.isNotBlank() } ?: fallback
        val desc = (front["description"] ?: body(text).lineSequence().map { it.trim().trimStart('#').trim() }.firstOrNull { it.isNotEmpty() }.orEmpty())
            .replace(Regex("\\s+"), " ").trim().take(MAX_DESC)
        return SkillCard(name, desc, f)
    }

    /** The prefix block: one line per skill (name + description), never a body. */
    fun prefixBlock(cards: List<SkillCard>): String =
        if (cards.isEmpty()) "" else cards.joinToString("\n", prefix = "Skills (load one with skill_load <name>):\n") { "- ${it.name}: ${it.description}" }

    /** The body of [name], loaded on demand (front matter stripped), or null. */
    fun load(cards: List<SkillCard>, name: String): String? =
        cards.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }?.let { runCatching { body(it.file.readText()) }.getOrNull() }

    private fun frontMatter(text: String): Map<String, String> {
        if (!text.startsWith("---")) return emptyMap()
        val end = text.indexOf("\n---", 3).takeIf { it > 0 } ?: return emptyMap()
        return text.substring(3, end).lines().mapNotNull { l ->
            val i = l.indexOf(':')
            if (i <= 0) null else l.substring(0, i).trim() to l.substring(i + 1).trim().trim('"', '\'')
        }.toMap()
    }

    private fun body(text: String): String {
        if (!text.startsWith("---")) return text
        val end = text.indexOf("\n---", 3).takeIf { it > 0 } ?: return text
        return text.substring(text.indexOf('\n', end + 4).let { if (it < 0) text.length else it + 1 })
    }

    const val MAX_DESC = 140
}

enum class SessionStatus { BUSY, IDLE }

/** How a session hears from the others: push (interrupt), turn (at its next turn), pull (only when it checks its inbox). */
enum class SessionTier { PUSH, TURN, PULL }

/** One entry of the session directory: {name repo-engine, engine, repo, branch, status, doing, tier}. */
data class SessionEntry(
    val engine: String,
    val repo: String,
    val branch: String,
    val status: SessionStatus = SessionStatus.IDLE,
    val doing: String = "",
    val tier: SessionTier = SessionTier.TURN,
    val remote: Boolean = false,
    /** Files this session is changing now (repo-relative), for the overlap warning. */
    val editing: Set<String> = emptySet(),
) {
    /** `<repo>-<engine>`, the same rule as the composer's @ mentions ([com.jarves.mh.ui.mention.Mentions.sessionName]). */
    val name: String get() = com.jarves.mh.ui.mention.Mentions.sessionName(repo, engine)

    companion object {
        fun slug(s: String) = s.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "x" }
    }
}

/** The directory of live sessions (local and, when Reason Network is on, remote), with the file-overlap check. */
class SessionDirectory {
    private val entries = LinkedHashMap<String, SessionEntry>()

    @Synchronized fun upsert(e: SessionEntry) { entries[e.name] = e }
    @Synchronized fun remove(name: String) { entries.remove(name) }
    @Synchronized fun all(): List<SessionEntry> = entries.values.toList()

    /** Other sessions changing [file] in the same repo (paths compared normalized). */
    @Synchronized
    fun overlaps(self: String, repo: String, file: String): List<SessionEntry> {
        val f = norm(file)
        return entries.values.filter { it.name != self && SessionEntry.slug(it.repo) == SessionEntry.slug(repo) && it.editing.any { e -> norm(e) == f } }
    }

    /** « Conflit : la session <nom> modifie aussi <fichier> » for each overlap (the French UI string is the resource). */
    fun conflictWarnings(self: String, repo: String, file: String, format: (String, String) -> String): List<String> =
        overlaps(self, repo, file).map { format(it.name, norm(file)) }

    private fun norm(p: String) = p.trim().removePrefix("./").replace(Regex("/+"), "/")
}

/**
 * Reason Network (https://mcp.reasonmachines.com/mcp): OFF unless the person opts in. Only the contracts live here —
 * the server entry for the engines' MCP config, and the checks Outlaw applies before a send leaves the phone.
 */
object ReasonNetwork {
    const val URL = "https://mcp.reasonmachines.com/mcp"
    const val SERVER_ID = "reason-network"
    const val MAX_FILES = 10
    const val MAX_FILE_BYTES = 256 * 1024
    val TOOLS = listOf("list_team", "send_message", "check_inbox", "ask_user")

    /** The MCP server entry, or null while the person has not opted in (the default). */
    fun serverEntry(optedIn: Boolean): String? =
        if (!optedIn) null else """{"$SERVER_ID":{"type":"http","url":"$URL"}}"""

    /**
     * send_message(to, msg, notify, files): at most 10 files, text only, no dotfile and no path inside a dot folder
     * (.env, .git, .ssh…), each under 256 KB. Returns the refusals (empty = may be sent).
     */
    fun checkAttachments(files: List<File>): List<String> {
        val out = mutableListOf<String>()
        if (files.size > MAX_FILES) out += "${files.size} fichiers (max $MAX_FILES)"
        for (f in files) {
            val parts = f.path.split('/', '\\')
            when {
                parts.any { it.startsWith(".") && it != "." && it != ".." } -> out += "${f.name} : fichier caché refusé"
                !f.isFile -> out += "${f.name} : introuvable"
                f.length() > MAX_FILE_BYTES -> out += "${f.name} : trop gros"
                !isText(f) -> out += "${f.name} : pas un fichier texte"
            }
        }
        return out
    }

    fun isText(f: File): Boolean {
        val head = runCatching { f.inputStream().use { s -> ByteArray(4096).let { b -> b.copyOf(s.read(b).coerceAtLeast(0)) } } }.getOrNull() ?: return false
        if (head.any { it == 0.toByte() }) return false
        return runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(head)); true }.getOrDefault(head.size == 4096)
    }

    /** check_inbox for a pull-tier session: the « [X non lus] » suffix (no emoji), or nothing when there is nothing unread. */
    fun unreadSuffix(unread: Int, tier: SessionTier, format: (Int) -> String): String =
        if (tier != SessionTier.PULL || unread <= 0) "" else " " + format(unread)

    /** Inbox files are private to the app (mode 0600: owner read/write only). */
    fun writeInbox(dir: File, id: String, body: String): File {
        require(Regex("[A-Za-z0-9_-]{1,64}").matches(id)) { "bad id" }
        dir.mkdirs()
        val f = File(dir, "$id.msg")
        f.writeText(body)
        f.setReadable(false, false); f.setWritable(false, false); f.setExecutable(false, false)
        f.setReadable(true, true); f.setWritable(true, true)
        return f
    }
}

/** outlaw-batch: several reads in one tool call (bounded per file), installed in .outlaw-harness/scripts/. */
object OutlawBatch {
    const val NAME = "outlaw-batch"

    val SCRIPT: String = """#!/bin/sh
# outlaw-batch FILE... : prints each file with a header, up to 400 lines each, read in parallel (Outlaw 2.0).
max="${'$'}{OUTLAW_BATCH_LINES:-400}"
tmp="${'$'}(mktemp -d 2>/dev/null || echo /tmp/outlaw-batch.${'$'}${'$'})"; mkdir -p "${'$'}tmp"
i=0
for f in "${'$'}@"; do
  i=${'$'}((i + 1))
  ( if [ -f "${'$'}f" ]; then n=${'$'}(wc -l < "${'$'}f"); printf '==> %s (%s lines) <==\n' "${'$'}f" "${'$'}n"; head -n "${'$'}max" "${'$'}f"; [ "${'$'}n" -gt "${'$'}max" ] && printf '… %s lines omitted …\n' "${'$'}((n - max))"; else printf '==> %s (missing) <==\n' "${'$'}f"; fi ) > "${'$'}tmp/${'$'}i" 2>&1 &
done
wait
j=1
while [ "${'$'}j" -le "${'$'}i" ]; do cat "${'$'}tmp/${'$'}j"; echo; j=${'$'}((j + 1)); done
rm -rf "${'$'}tmp"
"""

    /** Writes the script into [projectDir]/.outlaw-harness/scripts/ (executable); returns it. */
    fun install(projectDir: File): File {
        val f = File(projectDir, ".outlaw-harness/scripts/$NAME")
        f.parentFile?.mkdirs()
        if (!f.isFile || f.readText() != SCRIPT) f.writeText(SCRIPT)
        f.setExecutable(true, false)
        return f
    }
}
