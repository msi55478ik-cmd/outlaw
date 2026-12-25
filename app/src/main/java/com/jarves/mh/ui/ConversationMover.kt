package com.jarves.mh.ui

import com.jarves.mh.data.AppPreferences
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * UX-B S4 (chat-first): moves one resting conversation from one container to another (a project, or a free chat’s
 * hidden container). Its saved files — `<chat>.json` and `<chat>.older/` (older chunks and long tool outputs) — are
 * copied and synced into the target first, then the chat is listed in the target, then unlisted from the source, and
 * only then are the source files removed. A kill at any point leaves the conversation whole in at least one place (at
 * worst listed in both); it is never lost. Its drawer meta (pin, rename, archive) goes with it. Runs off the main
 * thread; the caller refuses a chat that runs, waits in the queue or asks.
 */
internal object ConversationMover {
    fun move(filesDir: File, prefs: AppPreferences, chatId: String, fromProjectId: String, toProjectId: String): Boolean {
        if (fromProjectId == toProjectId) return false
        val chatsDir = File(filesDir, "chats")
        val fromDir = File(chatsDir, fromProjectId)
        val toDir = File(chatsDir, toProjectId)
        val sourceList = prefs.loadProjectChats(fromProjectId)
        val chat = sourceList.firstOrNull { it.id == chatId } ?: return false
        return runCatching {
            toDir.mkdirs()
            val json = File(fromDir, "$chatId.json")
            if (json.isFile) copySynced(json, File(toDir, "$chatId.json"))
            val older = File(fromDir, "$chatId.older")
            if (older.isDirectory) {
                val staged = File(toDir, "$chatId.older.moving").also { it.deleteRecursively() }
                older.walkTopDown().forEach { f ->
                    val dst = File(staged, f.relativeTo(older).path)
                    if (f.isDirectory) dst.mkdirs() else copySynced(f, dst)
                }
                val dst = File(toDir, "$chatId.older").also { it.deleteRecursively() }
                check(staged.renameTo(dst)) { "older chunks not renamed" }
            }
            ChatIndexStore.forProject(filesDir, toProjectId).put(chatId, ChatIndexStore.forProject(filesDir, fromProjectId)[chatId])
            // A target with no chat list yet starts empty (loadProjectChats would invent a « main » chat there).
            val targetList = if (File(toDir, "index.json").exists()) prefs.loadProjectChats(toProjectId) else emptyList()
            prefs.saveProjectChats(toProjectId, listOf(chat) + targetList.filter { it.id != chatId })
            prefs.saveProjectChats(fromProjectId, sourceList.filter { it.id != chatId })
            ChatIndexStore.forProject(filesDir, fromProjectId).forget(listOf(chatId))
            prefs.deleteChatMessages(fromProjectId, chatId)
            true
        }.getOrDefault(false)
    }

    /**
     * D-UXB10-1 (RV_UXB2 SHOULD 2): the chat’s attachments (`.outlaw/attachments/<chat>/`, or `attachments/<chat>/` before v2f, under the workspace root) follow it, at
     * the same relative path, so the paths its messages store stay right. Each file is copied and synced first; the
     * source goes only once every file is in place. A name already in the target is kept (never overwritten); RV_UXB3
     * NIT 1: when its bytes differ, the moved file is kept beside it under a free name (« photo-2.jpg »), never dropped.
     */
    fun moveAttachments(fromRoot: File, toRoot: File, chatId: String) {
        if (fromRoot.canonicalFile == toRoot.canonicalFile) return
        // v2f: `.outlaw/attachments/<chat>/` (new) and `attachments/<chat>/` (before v2f) both follow the chat.
        com.jarves.mh.ui.obsidian.ChatMediaB2.attachmentDirs(chatId).forEach { rel ->
            val src = File(fromRoot, rel)
            if (!src.isDirectory) return@forEach
            val dst = File(toRoot, rel)
            src.walkTopDown().filter { it.isFile }.forEach { f ->
                val out = File(dst, f.relativeTo(src).path)
                when {
                    !out.exists() -> copySynced(f, out)
                    !sameBytes(f, out) -> copySynced(f, freeName(out))
                }
            }
            src.deleteRecursively()
        }
    }

    private fun sameBytes(a: File, b: File): Boolean =
        a.length() == b.length() && FileInputStream(a).use { x -> FileInputStream(b).use { y -> x.readBytes().contentEquals(y.readBytes()) } }

    private fun freeName(taken: File): File {
        val base = taken.nameWithoutExtension
        val ext = taken.extension.let { if (it.isEmpty()) "" else ".$it" }
        return generateSequence(2) { it + 1 }.map { File(taken.parentFile, "$base-$it$ext") }.first { !it.exists() }
    }

    /** Copy to a temporary name, sync it to disk, then rename: the target is either absent or whole. RV_UXB3 NIT 2: no .tmp left. */
    private fun copySynced(src: File, dst: File) {
        dst.parentFile?.mkdirs()
        val tmp = File(dst.parentFile, dst.name + ".tmp")
        try {
            FileInputStream(src).use { input ->
                FileOutputStream(tmp).use { out ->
                    input.copyTo(out)
                    out.flush()
                    out.fd.sync()
                }
            }
            check(tmp.renameTo(dst)) { "copy not renamed" }
        } finally {
            tmp.delete()
        }
    }
}
