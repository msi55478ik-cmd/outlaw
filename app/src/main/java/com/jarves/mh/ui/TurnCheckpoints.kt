package com.jarves.mh.ui

import com.jarves.mh.session.ChatSessionState

import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.FileDecision
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.harness.TurnDiff
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.DiffLine
import com.jarves.mh.model.Project
import com.jarves.mh.runtime.CheckpointStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** What [TurnCheckpoints] needs from the app; the view model implements it. */
internal interface TurnCheckpointHost {
    fun workspaceRoot(project: Project): File
    fun checkpointStore(project: Project): CheckpointStore
    fun persistMessages()
    /** Files of [projectId] were rewritten by an undo or redo: refresh the tree and folder counts. */
    fun projectFilesChanged(projectId: String, paths: List<String>)
    fun conflictMessage(count: Int): String
    /** Appends [message] to a chat that is not on screen (the turn's own chat after a switch). */
    fun appendToSavedChat(projectId: String, chatId: String, message: ChatMessage)
    fun logFailure(what: String, error: Throwable)
    /** A short message for the person (snackbar). */
    fun toast(text: String) {}
}

/** The turn in flight: where its diff card goes, and its pre-turn checkpoint once taken. */
internal class TurnRef(val projectId: String, val chatId: String?, val mode: AgyMode) {
    @Volatile var checkpointId: String? = null
}

/**
 * Checkpoints, turn diffs and undo (B2), split out of MainViewModel (M14): the snapshot before a
 * turn, the diff card after it, Garder / Annuler / Rétablir per file or for the whole turn, the
 * diff viewer's data, and "restore to before this message". Disk work runs on [io].
 */
internal class TurnCheckpoints(
    private val state: MutableStateFlow<ChatSessionState>,
    private val scope: CoroutineScope,
    private val host: TurnCheckpointHost,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** Snapshots the project before the agent touches it; null if the snapshot failed (the turn still runs). */
    suspend fun snapshotBeforeTurn(project: Project, label: String): String? = withContext(io) {
        runCatching { host.checkpointStore(project).snapshot(host.workspaceRoot(project), label).id }
            .onFailure { host.logFailure("checkpoint failed", it) }
            .getOrNull()
    }

    /**
     * N-M6: flags messages whose restore point was pruned, so the chat hides "Restaurer ici" and
     * Retry/Edit say "expired" up front instead of failing with a raw id. Cheap: one stat per id.
     */
    fun refreshExpired(): Job? {
        val project = state.value.project ?: return null
        val ids = state.value.messages.mapNotNull { it.checkpointId }.toSet()
        if (ids.isEmpty()) return null
        return scope.launch {
            val gone = withContext(io) {
                runCatching { host.checkpointStore(project).let { store -> ids.filterNot(store::exists).toSet() } }.getOrDefault(emptySet())
            }
            state.update { s ->
                if (s.project?.id != project.id) return@update s
                if (s.messages.none { m -> m.checkpointId != null && (m.checkpointId in gone) != m.checkpointExpired }) return@update s
                s.copy(messages = s.messages.map { m ->
                    val expired = m.checkpointId != null && m.checkpointId in gone
                    if (expired != m.checkpointExpired) m.copy(checkpointExpired = expired) else m
                })
            }
        }
    }

    /** Puts the project files back as they were in [checkpointId]. */
    suspend fun restore(project: Project, checkpointId: String): Result<CheckpointStore.RestoreResult> = withContext(io) {
        runCatching {
            host.checkpointStore(project).restore(checkpointId, host.workspaceRoot(project)).also {
                // H6b shell rewind: dependency folders (not in checkpoints) follow the restored lock files.
                runCatching { com.jarves.mh.outlaw.run.Autonomy.env?.rewind(host.workspaceRoot(project)) }
            }
        }
    }

    /**
     * After a turn: snapshots the project again and records which files differ from the pre-turn
     * checkpoint as a diff card under the turn. In Valider the files wait for Garder/Annuler.
     * Returns true when the turn changed files.
     */
    suspend fun recordTurn(turn: TurnRef?): Boolean {
        val before = turn?.checkpointId ?: return false
        val project = state.value.project?.takeIf { it.id == turn.projectId } ?: return false
        val store = host.checkpointStore(project)
        val changes = withContext(io) {
            runCatching {
                val beforeCheckpoint = store.get(before) ?: return@runCatching null
                val after = store.snapshot(host.workspaceRoot(project), "After turn")
                val decision = if (turn.mode == AgyMode.REVIEW) FileDecision.PENDING else FileDecision.KEPT
                // N-B1: a path either snapshot could not store is left out of the diff, so no per-file
                // Annuler ever deletes a file that only looks "added" because it was skipped before.
                val unsure = { path: String -> beforeCheckpoint.wasSkipped(path) || after.wasSkipped(path) }
                val files = TurnDiff.compute(
                    beforeCheckpoint.files.filterKeys { !unsure(it) }.mapValues { it.value.sha },
                    after.files.filterKeys { !unsure(it) }.mapValues { it.value.sha },
                    store::read,
                    decision,
                ).filterNot { f ->
                    // critic R2 S-A / NIT: the project's slug names the hook the app installs; a stored copy that
                    // cannot be read throws (never read as « absent », which could hide a real edit).
                    com.jarves.mh.harness.AgentInternalPaths.isAppOnlyEdit(
                        f.path,
                        project.slug,
                        { beforeCheckpoint.files[f.path]?.sha?.let { sha -> store.read(sha) ?: throw com.jarves.mh.harness.AgentInternalPaths.Unreadable(f.path) } },
                        { after.files[f.path]?.sha?.let { sha -> store.read(sha) ?: throw com.jarves.mh.harness.AgentInternalPaths.Unreadable(f.path) } },
                    )
                }
                // v22-dupimg: what the app writes itself (.outlaw-harness/, .outlaw/, its approval hook in .agents/hooks.json)
                // is not the turn's change for the person: no row, no count, no card when nothing else changed, never
                // reverted by Annuler. The person's own files (AGENTS.md, hooks, settings) stay (critic R1 S7).
                files.takeIf { it.isNotEmpty() }?.let { TurnChanges(before, after.id, turn.mode, it) }
            }.onFailure { host.logFailure("turn diff failed", it) }.getOrNull()
        } ?: return false
        val card = ChatMessage(fromUser = false, text = "", changes = changes)
        val current = state.value
        if (current.project?.id == turn.projectId && (turn.chatId == null || current.chatId == turn.chatId)) {
            state.update { it.copy(messages = it.messages + card) }
            host.persistMessages()
        } else if (turn.chatId != null) {
            // The person switched chats meanwhile: the card still lands in the turn's own chat.
            withContext(io) { runCatching { host.appendToSavedChat(turn.projectId, turn.chatId, card) } }
        }
        return true
    }

    /**
     * A new message from the person keeps whatever the last turn left waiting (Valider), and the
     * diff card then says "Modifications gardées (N fichiers)" with Annuler still there (N-M4).
     */
    fun keepAllPending() {
        if (state.value.messages.none { it.changes?.pending == true }) return
        state.update { s ->
            s.copy(messages = s.messages.map { m ->
                val c = m.changes
                if (c != null && c.pending) m.copy(changes = c.keptBySending()) else m
            })
        }
        host.persistMessages()
    }

    /** Garder: the file (or every waiting file when [path] is null) stays as the agent left it. */
    fun keep(messageId: String, path: String?) {
        update(messageId) { it.withDecision(path, FileDecision.KEPT, setOf(FileDecision.PENDING)) }
    }

    /**
     * Annuler (revert = true): puts the file (or all of the turn's files) back as it was before the
     * turn. Rétablir (revert = false): writes the turn's version back. A file changed again since
     * the turn is left alone and reported. Returns the job doing the disk work, or null if nothing to do.
     */
    fun apply(messageId: String, path: String?, revert: Boolean): Job? {
        val project = state.value.project ?: return null
        val changes = state.value.messages.firstOrNull { it.id == messageId }?.changes ?: return null
        // v22-dupimg: a card saved before the harness filter never reverts or reapplies those files either.
        val targets = changes.files.filter { f ->
            !com.jarves.mh.harness.AgentInternalPaths.isInternal(f.path) && (path == null || f.path == path) &&
                if (revert) f.decision != FileDecision.REVERTED else f.decision == FileDecision.REVERTED
        }
        if (targets.isEmpty()) return null
        return scope.launch {
            val store = host.checkpointStore(project)
            val root = host.workspaceRoot(project)
            val (done, skipped) = withContext(io) {
                val done = mutableListOf<String>()
                var skipped = 0
                for (f in targets) {
                    val expected = if (revert) f.afterSha else f.beforeSha
                    val wanted = if (revert) f.beforeSha else f.afterSha
                    val ok = runCatching {
                        // Never overwrite a newer edit: the file must still be what this card shows.
                        store.currentSha(root, f.path) == expected && store.writeFile(root, f.path, wanted)
                    }.getOrDefault(false)
                    if (ok) done += f.path else skipped++
                }
                done to skipped
            }
            if (done.isNotEmpty()) {
                val decision = if (revert) FileDecision.REVERTED else FileDecision.KEPT
                update(messageId) { c -> c.copy(files = c.files.map { if (it.path in done) it.copy(decision = decision) else it }) }
                host.projectFilesChanged(project.id, done)
            }
            if (skipped > 0) host.toast(host.conflictMessage(skipped))
        }
    }

    /** The unified diff of one file of a turn, read from the turn's checkpoints (for the viewer). */
    suspend fun fileDiff(messageId: String, path: String): List<DiffLine> {
        val project = state.value.project ?: return emptyList()
        val file = state.value.messages.firstOrNull { it.id == messageId }?.changes?.files?.firstOrNull { it.path == path }
            ?: return emptyList()
        return withContext(io) {
            val store = host.checkpointStore(project)
            val before = file.beforeSha?.let(store::read) ?: ByteArray(0)
            val after = file.afterSha?.let(store::read) ?: ByteArray(0)
            TurnDiff.unified(TurnDiff.lines(before), TurnDiff.lines(after))
        }
    }

    private fun update(messageId: String, change: (TurnChanges) -> TurnChanges) {
        state.update { s ->
            s.copy(messages = s.messages.map { m -> m.changes?.let { c -> if (m.id == messageId) m.copy(changes = change(c)) else m } ?: m })
        }
        host.persistMessages()
    }
}
