package com.jarves.mh.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProjectChat
import com.jarves.mh.ui.TranscriptWriter
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Code critic r3 M1: the transcript writer asks « is this chat still there? » with a read that changes nothing on disk.
 * The r3 predicate (loadProjectChats) made the folder, migrated a "main" chat into a deleted project, and copied a broken
 * index aside on every call.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class RobR4ChatListedTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val chats get() = File(app.filesDir, "chats")
    private fun msg(text: String) = ChatMessage(id = text, fromUser = true, text = text)

    @Test fun chatListedIsReadOnlyAndSaysUnknownWhenItCannotTell() {
        val prefs = AppPreferences(app)
        assertEquals(false, prefs.chatListed("r4-gone", "main"))
        assertFalse("no folder made for a deleted project", File(chats, "r4-gone").exists())

        prefs.saveProjectChats("r4-p", listOf(ProjectChat(id = "c1", title = "Projet", createdAtMillis = 1, updatedAtMillis = 1)))
        assertEquals(true, prefs.chatListed("r4-p", "c1"))
        assertEquals(false, prefs.chatListed("r4-p", "c2"))

        File(chats, "r4-p/index.json").writeText("[{\"id\":")
        assertNull("a broken index cannot tell", prefs.chatListed("r4-p", "c1"))
        assertTrue("and nothing is copied aside", File(chats, "r4-p").listFiles().orEmpty().none { it.name.startsWith("index.json.corrupt-") })

        // A project from before per-chat files (only <project>.json): its one conversation is "main".
        File(chats, "r4-legacy.json").writeText("[]")
        assertEquals(true, prefs.chatListed("r4-legacy", "main"))
        assertEquals(false, prefs.chatListed("r4-legacy", "c1"))
        assertFalse("still not migrated", File(chats, "r4-legacy").exists())

        File(chats, "r4-q").mkdirs()
        assertNull("no index yet cannot tell", prefs.chatListed("r4-q", "main"))
        assertFalse("and none is migrated in", File(chats, "r4-q/index.json").exists())

        val exists = TranscriptWriter.listedOrUnknown(prefs::chatListed)
        assertTrue("unknown keeps the chat", exists("r4-p", "c1"))
        assertFalse("a deleted project's chat goes", exists("r4-gone", "main"))
        val throwing = TranscriptWriter.listedOrUnknown { _, _ -> throw IOException("EIO") }
        assertTrue("a throw keeps the chat", throwing("r4-p", "c1"))
    }

    /** The critic's case: a failed « main » transcript, then the person deletes the project to free space. */
    @Test fun aDeletedProjectsFolderIsNotRecreatedByTheWriter() = runBlocking {
        val prefs = AppPreferences(app)
        prefs.saveProjectChats("r4-del", listOf(ProjectChat(id = "main", title = "Main chat", createdAtMillis = 1, updatedAtMillis = 1)))
        val full = AtomicBoolean(true)
        val results = CopyOnWriteArrayList<Boolean>()
        val w = TranscriptWriter(
            save = { p, c, m -> if (full.get()) throw IOException("ENOSPC (No space left on device)") else prefs.saveMessages(p, c, m) },
            onSaved = { ok, _ -> results += ok },
            debounceMs = 0,
            exists = TranscriptWriter.listedOrUnknown(prefs::chatListed),
            load = { p, c -> prefs.loadRecentMessages(p, c).messages },
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val job = w.start(scope)
        w.offer("r4-del", "main", listOf(msg("x")))
        withTimeout(5_000) { while (results.isEmpty()) delay(10) }
        assertFalse(results.single())
        prefs.deleteProjectChats("r4-del")
        full.set(false)
        w.offer("r4-other", "c", listOf(msg("o")))
        w.append("r4-del", "main", msg("card"))
        withTimeout(5_000) { while (w.hasPending("r4-del") || w.hasPending("r4-other")) delay(10) }
        assertFalse("the deleted project's folder stays gone", File(chats, "r4-del").exists())
        assertEquals(listOf("o"), prefs.loadMessages("r4-other", "c").map { it.text })
        assertTrue(results.last())
        assertTrue(job.isActive)
        scope.cancel()
    }
}
