package com.jarves.mh.data

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectChat
import com.jarves.mh.ui.MainViewModel
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 1.0 memory (0.4 L8): a 5,000-message chat. Only the last [AppPreferences.RECENT_WINDOW] messages are read into
 * memory (and into the view model's state); older ones stay in chunk files and come back a page at a time.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class LongChatMemoryTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val prefs = AppPreferences(app)
    private val project = Project(id = "p-long", name = "Long", description = "", language = "Kotlin")
    private val chat = ProjectChat(id = "c-long", title = "Long chat")

    private fun longChat(n: Int = 5_000): List<ChatMessage> = (0 until n).map { i ->
        val user = i % 2 == 0
        ChatMessage(
            id = "m$i",
            fromUser = user,
            text = (if (user) "Corrige le bug numéro $i dans PaymentScreen. " else "J'ai modifié PaymentScreen.kt et relancé les tests. ").repeat(4),
            workItems = if (user) emptyList() else List(3) { k -> ActivityItem("Ran gradle test", "> Task :app:test $i/$k\n" + "BUILD SUCCESSFUL in 41s\n".repeat(20), isCommand = true) },
        )
    }

    private fun usedHeap(): Long {
        val rt = Runtime.getRuntime()
        repeat(4) { System.gc(); Thread.sleep(40) }
        return rt.totalMemory() - rt.freeMemory()
    }

    @Test fun storageKeepsTheWindowAndPagesTheRest() {
        val all = longChat()
        // A 0.3 chat: everything in <chat>.json.
        prefs.saveMessages(project.id, chat.id, all)

        val base = usedHeap()
        val full = prefs.loadMessages(project.id, chat.id) // what 0.3 held in memory for this chat
        val fullBytes = usedHeap() - base
        assertEquals(5_000, full.size)

        val recent = prefs.loadRecentMessages(project.id, chat.id) // first open trims and archives
        assertEquals(AppPreferences.RECENT_WINDOW, recent.messages.size)
        assertEquals(4_800, recent.olderCount)
        assertEquals("m4800", recent.messages.first().id)
        assertEquals("m4999", recent.messages.last().id)
        val base2 = usedHeap()
        val again = prefs.loadRecentMessages(project.id, chat.id)
        val windowBytes = usedHeap() - base2
        assertEquals(200, again.messages.size)
        println("L8 heap: full 5000-message chat ${fullBytes / 1024} KB, window of 200 ${windowBytes / 1024} KB")
        assertTrue("window $windowBytes vs full $fullBytes", windowBytes * 5 < fullBytes)

        // The main file holds the window only; the rest is in chunks.
        val dir = File(File(app.filesDir, "chats"), project.id)
        assertEquals(200, org.json.JSONArray(File(dir, "${chat.id}.json").readText()).length())
        assertEquals(4_800, prefs.archivedCount(project.id, chat.id))
        // Nothing lost, nothing doubled, order kept.
        assertEquals(all.map { it.id }, prefs.loadMessages(project.id, chat.id).map { it.id })
        // Paging back: the 100 just above the window, then a page that spans two chunks.
        assertEquals((4_700 until 4_800).map { "m$it" }, prefs.loadArchivedPage(project.id, chat.id, 4_800, 100).map { it.id })
        assertEquals((50 until 150).map { "m$it" }, prefs.loadArchivedPage(project.id, chat.id, 150, 100).map { it.id })
        // A writer that still passes paged-in (archived) messages does not duplicate them.
        prefs.saveMessages(project.id, chat.id, prefs.loadArchivedPage(project.id, chat.id, 4_800, 10) + again.messages)
        assertEquals(5_000, prefs.loadMessages(project.id, chat.id).size)
        // Search reads the archive too.
        assertEquals(5_000, com.jarves.mh.ui.readChatTexts(app.filesDir, project.id, chat.id).size)
        // Deleting the chat deletes its chunks.
        prefs.deleteChatMessages(project.id, chat.id)
        assertEquals(0, prefs.archivedCount(project.id, chat.id))
    }

    @Test fun killBetweenChunkAndMainWriteLeavesNoDuplicate() {
        val all = longChat(300)
        prefs.saveMessages(project.id, chat.id, all)
        // The chunk was written, the process died before <chat>.json was rewritten without those messages.
        prefs.archiveMessages(project.id, chat.id, all.take(100))
        assertEquals(all.map { it.id }, prefs.loadMessages(project.id, chat.id).map { it.id })
        val recent = prefs.loadRecentMessages(project.id, chat.id)
        assertEquals(100, recent.olderCount)
        assertEquals(200, recent.messages.size)
        assertEquals("m100", recent.messages.first().id)
    }

    @Test fun theViewModelHoldsAtMostTheWindow() {
        prefs.saveProjects(listOf(project))
        prefs.saveProjectChats(project.id, listOf(chat))
        prefs.saveMessages(project.id, chat.id, longChat())
        val vm = MainViewModel(app)
        vm.openProject(project)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(200, vm.state.value.messages.size)
        assertEquals(4_800, vm.state.value.chat.olderCount)
        // "Messages précédents": one page comes back above.
        vm.loadOlderMessages()
        val deadline = System.currentTimeMillis() + 10_000
        while (vm.state.value.messages.size == 200 && System.currentTimeMillis() < deadline) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        assertEquals(300, vm.state.value.messages.size)
        assertEquals("m4700", vm.state.value.messages.first().id)
        assertEquals(4_700, vm.state.value.chat.olderCount)
        // The next turn start trims back to the window; nothing is lost on disk.
        vm.sessions.active.value!!.trimToWindow()
        assertEquals(200, vm.state.value.messages.size)
        assertEquals(4_800, vm.state.value.chat.olderCount)
        assertEquals(5_000, prefs.loadMessages(project.id, chat.id).size)
    }

    @Test fun longToolOutputKeepsItsTailInMemoryAndTheWholeOnDisk() {
        val huge = (1..3_000).joinToString("\n") { "line $it of the gradle log" }
        val msg = ChatMessage(id = "t1", fromUser = false, text = "ok", workItems = listOf(
            ActivityItem("Ran gradle", "./gradlew test", isCommand = true, output = huge),
            ActivityItem("Ran ls", "ls", isCommand = true, output = "a\nb"),
        ))
        prefs.saveMessages(project.id, chat.id, listOf(ChatMessage(id = "u1", fromUser = true, text = "go"), msg))
        val shown = prefs.loadRecentMessages(project.id, chat.id).messages.last()
        val big = shown.workItems[0]
        assertTrue(big.output!!.length <= ToolOutputStore.MEMORY_CHARS + 2)
        assertTrue(big.output.endsWith("line 3000 of the gradle log"))
        val ref = big.fullRef!!
        assertEquals(null, shown.workItems[1].fullRef)
        // "Voir tout" reads what was saved (the transcript keeps the last 4,000 chars of an output).
        val (_, output) = ToolOutputStore.read(ToolOutputStore.dir(app.filesDir, project.id, chat.id), ref)!!
        assertTrue(output!!.length > ToolOutputStore.MEMORY_CHARS)
        assertTrue(output.endsWith("line 3000 of the gradle log"))
        // The reference survives a save/load; deleting the chat removes the file.
        prefs.saveMessages(project.id, chat.id, prefs.loadRecentMessages(project.id, chat.id).messages)
        assertEquals(ref, prefs.loadRecentMessages(project.id, chat.id).messages.last().workItems[0].fullRef)
        prefs.deleteChatMessages(project.id, chat.id)
        assertEquals(null, ToolOutputStore.read(ToolOutputStore.dir(app.filesDir, project.id, chat.id), ref))
    }
}
