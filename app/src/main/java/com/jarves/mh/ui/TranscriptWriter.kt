package com.jarves.mh.ui

import com.jarves.mh.model.ChatMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * The chat transcript writer (moved out of VmSessionHost for C8). Writes are drained into a per-chat batch so rapid
 * activity frames do not serialize hundreds of obsolete snapshots.
 *
 * C8 (whole-app audit, MUST): a write that throws (disk full: the rootfs and node_modules share filesDir) used to
 * escape the coroutine and kill the app, and again on every launch while the disk stayed full. Now each chat's write
 * is caught, the loop keeps running, and [onSaved] says whether every chat is saved now (the chat shows a sticky
 * « Stockage plein — la discussion n’est plus enregistrée » banner until a write works again).
 *
 * Code critic r3 S1: this loop is the only writer of a chat's live transcript. A snapshot ([offer]) and a direct
 * append ([append], the « changes » card of a turn whose chat is no longer open) travel through the same channel, in
 * the order they were made, and the loop alone decides what is written; nothing else writes [failed]. (Code critic r4
 * N4: launch-time restore notes, archive trims and the legacy migration also write the file, under AppPreferences'
 * lock, without dropping content.)
 */
internal class TranscriptWriter(
    private val save: (projectId: String, chatId: String, messages: List<ChatMessage>) -> Unit,
    private val onSaved: (ok: Boolean, error: Throwable?) -> Unit,
    private val debounceMs: Long,
    /**
     * Code critic r2 N-S2: a failed chat is retried only while its chat still exists (a deleted chat stays deleted).
     * Code critic r3 M1: must be a pure read; it may throw, and an answer that cannot be had keeps the chat pending.
     */
    private val exists: (projectId: String, chatId: String) -> Boolean = { _, _ -> true },
    /** The chat's saved messages: the base of an [append] when the writer holds no newer snapshot of that chat. */
    private val load: (projectId: String, chatId: String) -> List<ChatMessage> = { _, _ -> emptyList() },
) {
    private sealed class Op(val projectId: String, val chatId: String)
    private class Write(projectId: String, chatId: String, val messages: List<ChatMessage>) : Op(projectId, chatId)
    private class Append(projectId: String, chatId: String, val message: ChatMessage) : Op(projectId, chatId)

    /**
     * What a chat still needs on disk: a snapshot ([base], or the saved file when null) followed by the messages
     * appended after it. A later snapshot replaces the base but keeps those appends (minus any it already carries,
     * by id): it was taken from a file that did not have them yet, so dropping them would lose the card.
     */
    private class Pending(val projectId: String, val chatId: String, val base: List<ChatMessage>?, val appends: List<ChatMessage>) {
        fun then(op: Op): Pending = when (op) {
            is Write -> Pending(projectId, chatId, op.messages, appends.filter { a -> op.messages.none { it.id == a.id } })
            is Append -> Pending(projectId, chatId, base, appends + op.message)
        }
    }

    private val ops = Channel<Op>(Channel.UNLIMITED)

    /**
     * Code critic r1 S3: a chat whose last write failed is kept here and written again with the next batch, and the
     * banner stays up while any chat is unsaved (a good save of chat B no longer hides chat A's lost turn).
     * Written by the loop only; the lock is for [hasPending].
     */
    private val failed = linkedMapOf<Pair<String, String>, Pending>()

    /** Ops sent and not yet settled by a batch, per project (code critic r3 N6: [hasPending]). */
    private val unsettled = HashMap<String, Int>()

    /** Of those, the ops that carry a message of the person's (code critic r4 M1: [holdsUserMessage]). */
    private val unsettledUser = HashMap<String, Int>()

    /** Appended messages not on disk yet, per chat (code critic r4 S1: [pendingAppends]). */
    private val unwritten = HashMap<Pair<String, String>, List<ChatMessage>>()

    /**
     * The newest snapshot [offer]ed per chat, until a save writes that very snapshot (code critic r5 S2:
     * [pendingTranscript]). Kept while it is queued, being written, or failed (full disk).
     */
    private val unsavedBase = HashMap<Pair<String, String>, List<ChatMessage>>()

    /** Projects deleted while the writer still held something of theirs (code critic r4 N1: [forget]). */
    private val forgotten = HashSet<String>()

    fun offer(projectId: String, chatId: String, messages: List<ChatMessage>) {
        synchronized(failed) {
            if (projectId in forgotten) return // a deleted project's chat is never written (r4 N1)
            unsavedBase[projectId to chatId] = messages
        }
        send(Write(projectId, chatId, messages))
    }

    /** Adds [message] at the end of the chat's transcript, after every snapshot and append sent before it. */
    fun append(projectId: String, chatId: String, message: ChatMessage) {
        synchronized(failed) {
            // Code critic r5 N1: a card for a deleted project would sit in [unwritten] for good (its op is never written).
            if (projectId in forgotten) return
            unwritten[projectId to chatId] = unwritten[projectId to chatId].orEmpty() + message
        }
        send(Append(projectId, chatId, message))
    }

    /**
     * Code critic r5 S2: what the chat is while its newest snapshot is not on disk yet (debounce, or a full disk):
     * that snapshot, then any card appended after it. Null when every snapshot of the chat is saved (the file is then
     * the truth, plus [pendingAppends]). A chat reopened meanwhile starts from this, so it shows the person's unsaved
     * messages and its next snapshot carries them instead of replacing them with the stale file.
     */
    fun pendingTranscript(projectId: String, chatId: String): List<ChatMessage>? = synchronized(failed) {
        val key = projectId to chatId
        unsavedBase[key]?.let { base -> base + unwritten[key].orEmpty().filter { a -> base.none { it.id == a.id } } }
    }

    /**
     * Code critic r4 S1: messages [append]ed to this chat that are not on disk yet (queued, or unsaved on a full disk).
     * A chat opened meanwhile reads its file without them; the session adds them, so its next snapshot keeps them.
     */
    fun pendingAppends(projectId: String, chatId: String): List<ChatMessage> =
        synchronized(failed) { unwritten[projectId to chatId].orEmpty() }

    /**
     * Code critic r3 N6: true while a snapshot or append of a chat of [projectId] is queued, being written, or failed.
     * The project's files on disk do not show that turn yet, so the project must not be judged empty and deleted.
     */
    fun hasPending(projectId: String): Boolean = synchronized(failed) {
        (unsettled[projectId] ?: 0) > 0 || failed.keys.any { it.first == projectId }
    }

    /**
     * Code critic r4 M1: true while a message of the person's in [projectId] is not on disk yet (queued, being written,
     * or failed). Unlike [hasPending], a snapshot holding only the app's own messages (the welcome that closeProject
     * itself queues) does not count: such a project is still empty.
     */
    fun holdsUserMessage(projectId: String): Boolean = synchronized(failed) {
        (unsettledUser[projectId] ?: 0) > 0 ||
            failed.any { (key, p) -> key.first == projectId && (p.base == null || (p.base + p.appends).any { it.fromUser }) }
    }

    /**
     * Code critic r4 N1: the project's chats are being deleted: what the writer still holds for it is dropped, never
     * written (a queued snapshot would bring the deleted folder back as an orphan).
     */
    fun forget(projectId: String) {
        synchronized(failed) {
            forgotten += projectId
            val hadFailed = failed.keys.removeAll { it.first == projectId }
            unwritten.keys.removeAll { it.first == projectId }
            unsavedBase.keys.removeAll { it.first == projectId }
            // Code critic r5 N4: the deleted project held the only unsaved chat: the « Stockage plein » banner goes now,
            // not at the next write. Code critic r6 N1: published under the lock, like the loop's, so a failure the loop
            // records meanwhile cannot be overtaken by this « saved ».
            if (hadFailed && failed.isEmpty()) runCatching { onSaved(true, null) }
        }
    }

    private fun Op.fromUser(): Boolean = when (this) {
        is Write -> messages.any { it.fromUser }
        is Append -> message.fromUser
    }

    private fun send(op: Op) {
        synchronized(failed) {
            unsettled[op.projectId] = (unsettled[op.projectId] ?: 0) + 1
            if (op.fromUser()) unsettledUser[op.projectId] = (unsettledUser[op.projectId] ?: 0) + 1
        }
        if (ops.trySend(op).isFailure) settle(listOf(op))
    }

    private fun settle(consumed: List<Op>) = synchronized(failed) {
        consumed.forEach { op ->
            unsettled.decrement(op.projectId)
            if (op.fromUser()) unsettledUser.decrement(op.projectId)
        }
    }

    private fun HashMap<String, Int>.decrement(projectId: String) {
        val left = (this[projectId] ?: 1) - 1
        if (left > 0) this[projectId] = left else remove(projectId)
    }

    /** Code critic r3 M1: [exists] failing never stops the loop (the C8 crash), and an unknown answer keeps the chat. */
    private fun stillExists(projectId: String, chatId: String): Boolean = try {
        exists(projectId, chatId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        true
    }

    fun start(scope: CoroutineScope, context: CoroutineContext = EmptyCoroutineContext): Job = scope.launch(context) {
        for (first in ops) {
            delay(debounceMs)
            val consumed = mutableListOf(first)
            while (true) consumed += ops.tryReceive().getOrNull() ?: break
            // Code critic r4 N6: settled even when the batch is cancelled midway, so hasPending cannot stick at true.
            try {
                writeBatch(consumed)
            } finally {
                settle(consumed)
            }
        }
    }

    private fun writeBatch(consumed: List<Op>) {
        val batch = LinkedHashMap<Pair<String, String>, Pending>()
        // Asked outside the lock: [exists] reads the disk, and only this loop changes [failed].
        synchronized(failed) { LinkedHashMap(failed) }.forEach { (key, p) ->
            if (stillExists(p.projectId, p.chatId)) batch[key] = p else drop(key)
        }
        val gone = synchronized(failed) { HashSet(forgotten) }
        consumed.filter { it.projectId !in gone }.forEach { op ->
            val key = op.projectId to op.chatId
            batch[key] = (batch[key] ?: Pending(op.projectId, op.chatId, null, emptyList())).then(op)
        }
        // A card for a chat deleted meanwhile has no snapshot to ride on: it must not bring the chat's file back.
        batch.entries.removeAll { (key, p) -> (p.base == null && !stillExists(p.projectId, p.chatId)).also { if (it) drop(key) } }
        if (batch.isEmpty()) {
            // Code critic r4 N3: the last unsaved chat may just have been dropped as deleted: the banner follows.
            synchronized(failed) { runCatching { onSaved(failed.isEmpty(), null) } }
            return
        }
        batch.forEach { (key, p) ->
            if (synchronized(failed) { p.projectId in forgotten }) return@forEach
            var written: List<ChatMessage>? = null
            val error = try {
                written = (p.base ?: load(p.projectId, p.chatId)) + p.appends
                save(p.projectId, p.chatId, written)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e
            }
            synchronized(failed) {
                if (error == null) {
                    failed.remove(key)
                    // r5 S2: only the snapshot just written; a newer one offered meanwhile is still unsaved.
                    if (unsavedBase[key] === p.base) unsavedBase.remove(key)
                    val ids = written.orEmpty().mapTo(HashSet()) { it.id }
                    unwritten[key]?.filterNot { it.id in ids }?.let { if (it.isEmpty()) unwritten.remove(key) else unwritten[key] = it }
                } else if (p.projectId !in forgotten) {
                    failed[key] = p
                }
                // Code critic r6 N1: under the lock, so the banner's last word always matches [failed].
                runCatching { onSaved(failed.isEmpty(), error) }
            }
        }
    }

    private fun drop(key: Pair<String, String>) {
        synchronized(failed) {
            failed.remove(key)
            unwritten.remove(key)
            unsavedBase.remove(key)
        }
    }

    companion object {
        /**
         * Code critic r3 M1: the app's [exists] over a read-only index lookup ([com.jarves.mh.data.AppPreferences.chatListed]).
         * An answer that cannot be had (null: the index is missing or unreadable; or a throw) keeps the chat, so nothing
         * pending is dropped on a bad read.
         */
        fun listedOrUnknown(chatListed: (projectId: String, chatId: String) -> Boolean?): (String, String) -> Boolean =
            { projectId, chatId -> runCatching { chatListed(projectId, chatId) }.getOrNull() ?: true }
    }
}
