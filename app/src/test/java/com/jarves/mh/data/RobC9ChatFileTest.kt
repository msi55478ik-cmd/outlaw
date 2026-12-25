package com.jarves.mh.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ChatMessage
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * C9 (whole-app audit): a torn or empty chat file (battery death mid-write) used to read as an empty chat that the
 * next save wrote over. It is now set aside as `.corrupt-<time>` and never overwritten.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class RobC9ChatFileTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val prefs = AppPreferences(app)
    private val project = "p-c9"
    private val dir = File(app.filesDir, "chats/$project")

    @After fun done() { dir.deleteRecursively() }

    private fun keptCopies(): List<File> = dir.walkTopDown().filter { it.isFile && it.name.contains(".corrupt-") }.toList()

    @Test fun aTornChatFileSurvivesTheNextSave() {
        dir.mkdirs()
        val torn = "[{\"id\":\"m1\",\"fromUser\":true,\"text\":\"Corrige le bug du paiem"
        File(dir, "c1.json").writeText(torn)
        assertEquals(emptyList<ChatMessage>(), prefs.loadMessages(project, "c1"))
        prefs.saveMessages(project, "c1", listOf(ChatMessage(id = "m2", fromUser = true, text = "nouveau")))
        val copies = keptCopies()
        assertEquals(1, copies.size)
        assertEquals(torn, copies.single().readText())
        assertEquals(listOf("m2"), prefs.loadMessages(project, "c1").map { it.id })
    }

    @Test fun anEmptyChatFileIsSetAsideNotReadAsAnEmptyChat() {
        dir.mkdirs()
        File(dir, "c2.json").writeText("")
        assertEquals(emptyList<ChatMessage>(), prefs.loadRecentMessages(project, "c2").messages)
        assertEquals(1, keptCopies().size)
    }

    @Test fun aGoodChatRoundTripsAtomicallyWithNoTempFileLeft() {
        val msgs = (1..30).map { ChatMessage(id = "m$it", fromUser = it % 2 == 0, text = "message $it é") }
        prefs.saveMessages(project, "c3", msgs)
        assertEquals(msgs.map { it.id }, prefs.loadMessages(project, "c3").map { it.id })
        assertEquals(listOf("c3.json"), dir.listFiles()!!.map { it.name }.filter { !it.startsWith("index") })
        assertEquals(0, keptCopies().size)
    }

    @Test fun aTornArchiveChunkIsSetAsideAndTheRestStillLoads() {
        val msgs = (1..300).map { ChatMessage(id = "m$it", fromUser = it % 2 == 0, text = "t$it") }
        prefs.saveMessages(project, "c4", msgs)
        prefs.loadRecentMessages(project, "c4") // archives the oldest 100
        val chunk = File(dir, "c4.older").listFiles()!!.single { it.name.endsWith(".json") }
        chunk.writeText("[{\"id\":")
        val all = prefs.loadMessages(project, "c4")
        assertEquals(AppPreferences.RECENT_WINDOW, all.size)
        assertEquals(1, keptCopies().size)
    }
}
