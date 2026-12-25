package com.jarves.mh.ui.approval

import com.jarves.mh.hooks.AndonProtocol
import com.jarves.mh.hooks.ApprovalNoticePlanner
import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.tools.ApprovalKind
import java.net.URI

/**
 * Broker data → Te demande states. Pure (no Android), so the states lanes N and F1 render are unit-tested.
 * [agent] names who asks (preset · engine · model · mission); with one run slot it is the Parked mission's.
 */
object TeDemandeMapper {
    fun fromPending(p: ApprovalProtocol.Pending, agent: AgentIdentity): TeDemandeUiState {
        val r = p.request
        val always = r.canAlwaysAllow
        return when (r.kind) {
            ApprovalKind.COMMAND, ApprovalKind.OTHER -> TeDemandeUiState.AskShell(
                requestId = r.id,
                agent = agent,
                scope = p.slug,
                createdAt = r.createdAt,
                command = r.commandOrPath,
                alwaysScope = if (always) alwaysCommandScope(r.commandOrPath) else null,
                wants = p.askKind,
                family = p.family,
            )
            ApprovalKind.NETWORK -> {
                val site = siteOf(r.commandOrPath)
                TeDemandeUiState.AskNetwork(
                    requestId = r.id,
                    agent = agent,
                    scope = site,
                    createdAt = r.createdAt,
                    site = site,
                    url = r.commandOrPath,
                    alwaysScope = if (always) site else null,
                    wants = p.askKind,
                )
            }
            ApprovalKind.FILE_EDIT, ApprovalKind.FILE_DELETE -> {
                val lines = parsePreview(r.diffPreview)
                val shown = lines.take(TeDemandeUiState.PREVIEW_LINES)
                val hidden = (lines.size - shown.size) + hiddenCount(r.diffPreview)
                val path = r.commandOrPath
                TeDemandeUiState.AskFile(
                    requestId = r.id,
                    agent = agent,
                    scope = folderOf(path),
                    createdAt = r.createdAt,
                    files = listOf(
                        AskFileRow(
                            path,
                            added = lines.count { it.kind == PreviewLineKind.Added },
                            removed = lines.count { it.kind == PreviewLineKind.Removed },
                        ),
                    ),
                    preview = shown,
                    moreLines = hidden,
                    delete = r.kind == ApprovalKind.FILE_DELETE,
                    alwaysScope = if (always && r.kind == ApprovalKind.FILE_EDIT) path else null,
                    // H8: per-hunk review only when the card holds the whole diff (never on a truncated preview).
                    hunks = if (r.kind == ApprovalKind.FILE_EDIT && hiddenCount(r.diffPreview) == 0) hunkChoices(r.diffPreview) else emptyList(),
                    wants = p.askKind,
                )
            }
        }
    }

    /** H8: two or more hunks become checkboxes; a single hunk stays a plain « Autoriser ». */
    internal fun hunkChoices(diff: String?): List<HunkChoice> =
        com.jarves.mh.outlaw.ux.HunkReview.parse(diff).takeIf { it.size > 1 }
            ?.map { HunkChoice(it.id, it.path, it.header, it.added, it.removed) }.orEmpty()

    fun fromQuestion(q: AndonProtocol.Question, agent: AgentIdentity): TeDemandeUiState.AskAndon =
        TeDemandeUiState.AskAndon(
            requestId = q.id,
            agent = agent,
            scope = q.slug,
            createdAt = q.createdAt,
            question = q.question,
            options = q.options,
            recommended = q.recommended,
            multiple = q.multiple,
        )

    /** ADR 0007 §6: what was waiting when the process died → « Demande expirée » + Reprendre. */
    fun expired(p: ApprovalProtocol.Pending, agent: AgentIdentity, reason: ExpiredReason): TeDemandeUiState.AskExpired =
        TeDemandeUiState.AskExpired(
            requestId = p.request.id,
            agent = agent,
            scope = p.slug,
            createdAt = p.request.createdAt,
            what = p.request.commandOrPath.ifBlank { p.request.tool },
            reason = reason,
        )

    /**
     * What « Toujours autoriser » remembers: the whole command (the hook then also matches it followed by more
     * arguments without shell operators, ApprovalProtocol.matchesAllow), shown short.
     */
    internal fun alwaysCommandScope(command: String): String = ApprovalNoticePlanner.shortCommand(command)

    internal fun siteOf(url: String): String =
        runCatching { URI(url.trim()).host }.getOrNull()?.removePrefix("www.")?.takeIf { it.isNotBlank() } ?: url.take(60)

    internal fun folderOf(path: String): String {
        val dir = path.trim().substringBeforeLast('/', "")
        if (dir.isEmpty()) return "./"
        return dir.substringAfterLast('/') + "/"
    }

    internal fun parsePreview(diff: String?): List<PreviewLine> = diff.orEmpty().lines()
        .filter { it.isNotEmpty() && !it.startsWith("… +") }
        .map { l ->
            when (l.first()) {
                '+' -> PreviewLine(l.drop(1), PreviewLineKind.Added)
                '-' -> PreviewLine(l.drop(1), PreviewLineKind.Removed)
                else -> PreviewLine(l, PreviewLineKind.Context)
            }
        }

    /** ApprovalProtocol caps its preview with a « … +N » line: those N lines are behind « Voir tout » too. */
    internal fun hiddenCount(diff: String?): Int =
        diff.orEmpty().lines().lastOrNull { it.startsWith("… +") }?.removePrefix("… +")?.trim()?.toIntOrNull() ?: 0
}
