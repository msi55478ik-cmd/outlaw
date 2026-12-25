package com.jarves.mh.outlaw.agent

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.tools.ApprovalKind
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * « Quêtes annexes » (scope 22, NATIVE_HARNESS §9): a bug seen in passing is noted, not chased. Outlaw (not the agent's
 * write tools) appends one line to `.outlaw/side-quests.md`; the list is shown after the run. Nothing in the project's
 * code changes, so it is READ and works in Plan. Caps: [maxEntries] lines, 200 chars per field; a symlinked `.outlaw`
 * or file is refused (no write outside the project).
 */
class SideQuests(private val maxEntries: Int = 50) {
    data class Quest(val title: String, val where: String)

    fun file(context: ToolContext) = File(File(context.hostWorkspace, ".outlaw"), FILE_NAME)

    suspend fun add(context: ToolContext, title: String, where: String): Result<Quest> = withContext(Dispatchers.IO) {
        val dir = File(context.hostWorkspace, ".outlaw")
        val f = File(dir, FILE_NAME)
        if (isLink(dir) || isLink(f)) return@withContext Result.failure(IllegalStateException("refused: .outlaw is a link"))
        val q = Quest(clean(title), clean(where))
        if (q.title.isEmpty()) return@withContext Result.failure(IllegalArgumentException("title is missing"))
        synchronized(LOCK) {
            val existing = list0(f)
            if (existing.size >= maxEntries) return@withContext Result.failure(IllegalStateException("the side-quest list is full ($maxEntries)"))
            if (existing.any { it == q }) return@withContext Result.success(q)
            dir.mkdirs()
            if (!f.exists()) f.writeText(HEADER)
            f.appendText("- [ ] ${q.title}${if (q.where.isNotEmpty()) " — ${q.where}" else ""}\n")
        }
        Result.success(q)
    }

    suspend fun list(context: ToolContext): List<Quest> = withContext(Dispatchers.IO) { if (isLink(file(context))) emptyList() else list0(file(context)) }

    private fun list0(f: File): List<Quest> {
        if (!f.isFile) return emptyList()
        return f.readLines().mapNotNull { l ->
            LINE.matchEntire(l)?.let { m -> Quest(m.groupValues[1].trim(), m.groupValues[2].trim()) }
        }
    }

    private fun clean(s: String) = s.replace(Regex("\\s+"), " ").replace("—", "-").trim().take(200)

    private fun isLink(f: File) = Files.isSymbolicLink(f.toPath()) || (f.exists() && !Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS))

    companion object {
        const val FILE_NAME = "side-quests.md"
        private const val HEADER = "# Quêtes annexes\n\nBugs vus en passant par l’agent, à traiter plus tard.\n\n"
        private val LINE = Regex("""^- \[[ x]\] (.+?)(?: — (.*))?$""")
        private val LOCK = Any()
    }
}

class NoteSideQuestTool(private val quests: SideQuests) : Tool {
    override val spec = ToolSpec(
        NAME,
        "Note a bug or a problem you saw in passing that is NOT part of the current task, instead of fixing it now. " +
            "It goes to the person's side-quest list; keep working on the task.",
        """{"type":"object","properties":{"title":{"type":"string"},"file":{"type":"string"},"line":{"type":"integer"}},"required":["title"],"additionalProperties":false}""",
        ToolAccess.READ,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, NAME, NAME)

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val o = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrNull()
            ?: return ToolOutcome("error: arguments must be a JSON object", "$NAME : arguments invalides", isError = true)
        val file = o.optString("file").trim()
        val where = if (file.isEmpty()) "" else file + (if (o.has("line")) ":${o.optInt("line")}" else "")
        return quests.add(context, o.optString("title"), where).fold(
            onSuccess = { ToolOutcome("noted as a side quest; continue with the task", "quête annexe : ${it.title.take(60)}") },
            onFailure = { ToolOutcome("error: ${it.message}", "$NAME : refusé", isError = true) },
        )
    }

    companion object {
        const val NAME = "note_side_quest"
    }
}
