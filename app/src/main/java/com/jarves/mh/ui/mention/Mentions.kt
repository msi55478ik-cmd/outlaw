package com.jarves.mh.ui.mention

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import java.io.File

/**
 * beta2 (Guest 2026-10-24): « @ » in « Demande à Outlaw » mentions (a) a file of the open project — short name, never a
 * raw /root path — attached as context on send, or (b) another live agent session of Outlaw on this phone
 * (`<repo>-<engine>`, busy / idle), handed to the engine as a reference.
 *
 * The session list comes from a [SessionDirectory]. This build has ONE source, [LocalSessionDirectory] (the chats open in
 * Outlaw). The Reason Network bus (MCP `list_team` / `send_message` on https://mcp.reasonmachines.com/mcp) is a second
 * source for a later build: it implements the same interface (remote entries carry `remote = true`) and the composer
 * needs no change. Not wired here on purpose.
 */
@Immutable
data class SessionEntry(
    /** `<repo>-<engine>`, Reason Network's naming (`panier-antigravity`). */
    val name: String,
    val engine: String,
    val repo: String,
    val busy: Boolean,
    /** One line of what it is doing (its current request), or empty. */
    val doing: String = "",
    val chatId: String? = null,
    val remote: Boolean = false,
)

/** Where the « @ » list reads agent sessions from. */
fun interface SessionDirectory {
    fun sessions(): List<SessionEntry>
}

sealed interface MentionCandidate {
    /** What « @ » inserts in the text (no spaces). */
    val token: String

    @Immutable
    data class FileRef(val relativePath: String) : MentionCandidate {
        val shortName: String get() = relativePath.substringAfterLast('/')
        /** The folder, relative to the project (« src/ui »), empty at the root. Never a /root path. */
        val folder: String get() = relativePath.substringBeforeLast('/', "")
        override val token: String get() = shortName.replace(' ', '_')
    }

    @Immutable
    data class SessionRef(val entry: SessionEntry) : MentionCandidate {
        override val token: String get() = entry.name
    }
}

/** What the composer needs: the project's files, the live sessions, and where a picked mention goes. */
interface MentionSource {
    /** Project-relative paths of the open project (bounded walk, no .git / node_modules / build). */
    suspend fun files(): List<String>
    val directory: SessionDirectory
    /** A file → attached to the next message (its chip shows); a session → a reference for the engine. */
    fun onPick(candidate: MentionCandidate)
}

/** Null = no « @ » list (previews, read-only chats). */
val LocalMentionSource = staticCompositionLocalOf<MentionSource?> { null }

/** The « @query » being typed at the cursor. */
@Immutable
data class ActiveMention(val start: Int, val end: Int, val query: String)

object Mentions {
    const val MAX_SUGGESTIONS: Int = 6
    const val MAX_FILES_WALKED: Int = 4_000
    private val SKIP_DIRS = setOf(".git", "node_modules", "build", ".gradle", ".outlaw", ".claude", ".idea", "__pycache__", ".venv", "dist", ".dart_tool", ".next")

    /** The « @… » word that ends at [cursor], when « @ » starts the text or follows a space/newline. */
    fun active(text: String, cursor: Int): ActiveMention? {
        if (cursor < 1 || cursor > text.length) return null
        var i = cursor - 1
        while (i >= 0 && !text[i].isWhitespace() && text[i] != '@') i--
        if (i < 0 || text[i] != '@') return null
        if (i > 0 && !text[i - 1].isWhitespace()) return null
        val query = text.substring(i + 1, cursor)
        return ActiveMention(i, cursor, query)
    }

    /**
     * Fuzzy: every query character in order (case-insensitive) in the candidate's token; prefix and contiguous hits rank
     * first, shorter names next. An empty query lists everything (sessions first).
     */
    fun score(query: String, name: String): Int? {
        if (query.isEmpty()) return 0
        val q = query.lowercase(); val n = name.lowercase()
        if (n.startsWith(q)) return 1000 - n.length
        val at = n.indexOf(q)
        if (at >= 0) return 800 - at - n.length
        var qi = 0; var gaps = 0; var last = -1
        for ((idx, ch) in n.withIndex()) {
            if (qi < q.length && ch == q[qi]) { if (last >= 0 && idx != last + 1) gaps++; last = idx; qi++ }
        }
        return if (qi == q.length) 500 - gaps * 10 - n.length else null
    }

    fun suggest(query: String, files: List<String>, sessions: List<SessionEntry>): List<MentionCandidate> {
        val s = sessions.mapNotNull { e -> score(query, e.name)?.let { MentionCandidate.SessionRef(e) to it + 50 } }
        val f = files.mapNotNull { p -> MentionCandidate.FileRef(p).let { c -> score(query, c.shortName)?.let { c to it } } }
        return (s + f).sortedByDescending { it.second }.take(MAX_SUGGESTIONS).map { it.first }
    }

    /** Replaces « @query » with « @token » and one space; returns the new text and the cursor after it. */
    fun insert(text: String, active: ActiveMention, candidate: MentionCandidate): Pair<String, Int> {
        val piece = "@" + candidate.token + " "
        val after = text.substring(active.end).let { if (it.startsWith(" ")) it.substring(1) else it }
        val next = text.substring(0, active.start) + piece + after
        return next to (active.start + piece.length)
    }

    /** Bounded project walk: project-relative paths, files only, hidden build/vendor folders skipped. */
    fun walk(root: File, max: Int = MAX_FILES_WALKED): List<String> {
        if (!root.isDirectory) return emptyList()
        val out = ArrayList<String>()
        val base = root.absolutePath.trimEnd('/') + "/"
        root.walkTopDown()
            .onEnter { d -> d == root || (d.name !in SKIP_DIRS && !java.nio.file.Files.isSymbolicLink(d.toPath())) }
            .filter { it.isFile }
            .take(max)
            .forEach { out += it.absolutePath.removePrefix(base) }
        return out.sorted()
    }

    /** `<repo>-<engine>` with the repo's name made token-safe (Reason Network's `name`). */
    fun sessionName(repo: String, engine: String): String {
        val r = repo.trim().lowercase().replace(Regex("[^a-z0-9._-]+"), "-").trim('-').ifEmpty { "projet" }
        val e = engine.trim().lowercase().replace(Regex("[^a-z0-9._-]+"), "-").trim('-')
        return "$r-$e"
    }

    /** The block the engine reads for the sessions the person mentioned (no paths, nothing secret). */
    fun referencesBlock(refs: List<SessionEntry>): String? {
        if (refs.isEmpty()) return null
        return buildString {
            appendLine("<referenced_sessions>")
            refs.forEach { e ->
                append("- @").append(e.name).append(" — ").append(e.engine).append(", project « ").append(e.repo).append(" », ")
                append(if (e.busy) "busy" else "idle")
                if (e.doing.isNotBlank()) append(": ").append(e.doing.lineSequence().first().take(140))
                appendLine()
            }
            appendLine("The user mentioned these other agent sessions running in Outlaw on this phone, as context for this request. You cannot message them from here.")
            append("</referenced_sessions>")
        }
    }
}

/** « @token » words the person picked are drawn as accent chips in the field (text unchanged: identity offsets). */
class MentionHighlight(private val tokens: Set<String>, private val fg: Color, private val bg: Color) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        if (tokens.isEmpty() || !text.text.contains('@')) return TransformedText(text, OffsetMapping.Identity)
        val b = AnnotatedString.Builder(text)
        Regex("""(^|\s)@([^\s@]+)""").findAll(text.text).forEach { m ->
            val g = m.groups[2] ?: return@forEach
            if (g.value in tokens) b.addStyle(SpanStyle(color = fg, background = bg), g.range.first - 1, g.range.last + 1)
        }
        return TransformedText(b.toAnnotatedString(), OffsetMapping.Identity)
    }

    override fun equals(other: Any?): Boolean = other is MentionHighlight && other.tokens == tokens && other.fg == fg && other.bg == bg
    override fun hashCode(): Int = tokens.hashCode() * 31 + fg.hashCode()
}
