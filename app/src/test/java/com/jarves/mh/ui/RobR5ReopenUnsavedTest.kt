package com.jarves.mh.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProjectChat
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Code critic r5, through the real [VmSessionHost] and [MainViewModel]. A full disk is a chat folder the app cannot
 * write in (the atomic write's temporary file cannot be made), so every save of that chat throws, as on Guest's phone.
 * S2: a chat reopened while its own snapshot is unsaved shows that snapshot and keeps it (red on 42fd7fe1).
 * N5: the card overlay is tested through the host itself, and closeProject's guard in its KEEP direction.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class RobR5ReopenUnsavedTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun user(text: String) = ChatMessage(id = text, fromUser = true, text = text)
    private fun bot(text: String) = ChatMessage(id = text, fromUser = false, text = text)
    private fun texts(messages: List<ChatMessage>) = messages.joinToString(",") { it.text }

    private fun waitUntil(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!condition() && System.currentTimeMillis() < end) Thread.sleep(20)
    }

    /** A project of its own (not in the view model's list), with one listed chat whose file holds [saved]. */
    private fun chatOnDisk(vm: MainViewModel, projectId: String, saved: List<ChatMessage>): File {
        vm.preferences.saveProjectChats(projectId, listOf(ProjectChat(id = "c")))
        vm.preferences.saveMessages(projectId, "c", saved)
        return File(app.filesDir, "chats/$projectId")
    }

    /** r5 S2: the person's last messages live only in the writer; reopening the chat must neither hide nor lose them. */
    @Test fun aChatReopenedWhileItsSnapshotIsUnsavedShowsItAndKeepsIt() {
        val vm = MainViewModel(app)
        idle()
        val host = VmSessionHost(vm)
        val dir = chatOnDisk(vm, "rob-r5-s2", listOf(user("q")))
        try {
            assertTrue("the disk can be made full", dir.setWritable(false))
            host.saveTranscript("rob-r5-s2", "c", listOf(user("q"), bot("a"), user("q2")))
            waitUntil { vm.state.value.transcriptSaveFailed }
            assertTrue("the save failed (banner up)", vm.state.value.transcriptSaveFailed)
            assertEquals("the file still has the old chat", "q", texts(vm.preferences.loadMessages("rob-r5-s2", "c")))
            val reopened = host.loadMessages("rob-r5-s2", "c")
            assertEquals("the reopened chat shows the unsaved messages", "q,a,q2", texts(reopened))
            dir.setWritable(true) // space freed
            host.saveTranscript("rob-r5-s2", "c", reopened + user("q3"))
            waitUntil { texts(vm.preferences.loadMessages("rob-r5-s2", "c")) == "q,a,q2,q3" }
            assertEquals("nothing the person typed is lost", "q,a,q2,q3", texts(vm.preferences.loadMessages("rob-r5-s2", "c")))
            waitUntil { !vm.state.value.transcriptSaveFailed }
            assertFalse("banner down once saved", vm.state.value.transcriptSaveFailed)
        } finally {
            dir.setWritable(true)
        }
    }

    /** r5 N5: the r4 S1 card overlay, through VmSessionHost.loadMessages itself (not re-implemented in the test). */
    @Test fun aCardStillOnItsWayIsGivenToAReopenedChatByTheHost() {
        val vm = MainViewModel(app)
        idle()
        val host = VmSessionHost(vm)
        val dir = chatOnDisk(vm, "rob-r5-card", listOf(user("q"), bot("a")))
        try {
            assertTrue(dir.setWritable(false))
            host.appendToSavedChat("rob-r5-card", "c", bot("card"))
            waitUntil { vm.state.value.transcriptSaveFailed }
            assertTrue("the save failed (banner up)", vm.state.value.transcriptSaveFailed)
            val reopened = host.loadMessages("rob-r5-card", "c")
            assertEquals("q,a,card", texts(reopened))
            dir.setWritable(true)
            host.saveTranscript("rob-r5-card", "c", reopened + user("q2"))
            waitUntil { texts(vm.preferences.loadMessages("rob-r5-card", "c")) == "q,a,card,q2" }
            assertEquals("the card is written once", "q,a,card,q2", texts(vm.preferences.loadMessages("rob-r5-card", "c")))
        } finally {
            dir.setWritable(true)
        }
    }

    /**
     * r5 N5: the KEEP direction of closeProject's guard. The person typed a first message, the disk is full, so the file
     * has no message of theirs: the project must stay (replacing the writer's answer with false deletes it).
     */
    @Test fun closingAProjectWhoseFirstMessageIsUnsavedKeepsIt() {
        val vm = MainViewModel(app)
        idle()
        val before = vm.state.value.projects.map { it.id }.toSet()
        vm.createQuickProject()
        idle()
        val id = vm.state.value.projects.single { it.id !in before }.id
        val chat = vm.state.value.activeChatId!!
        val dir = File(app.filesDir, "chats/$id")
        try {
            assertTrue(dir.isDirectory && dir.setWritable(false))
            val session = vm.activeSession!!
            session.update { it.copy(messages = it.messages + user("bonjour")) }
            session.persistMessages()
            waitUntil { vm.state.value.transcriptSaveFailed }
            assertTrue("the save failed (banner up)", vm.state.value.transcriptSaveFailed)
            assertTrue("the file has no message of the person's", vm.preferences.loadMessages(id, chat).none { it.fromUser })
            vm.closeProject()
            idle()
            assertTrue("the project holding an unsaved first message is kept", vm.state.value.projects.any { it.id == id })
        } finally {
            dir.setWritable(true)
        }
    }
}
