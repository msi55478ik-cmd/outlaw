package com.jarves.mh.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.data.AppPreferences
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Code critic r8 M1: a typed send that first CREATES a chat (home / Poste composer, agent card, mission brief,
 * « Nouveau chat ») wrote the chat index on the main thread, unguarded: on a full disk the app crashed and the brief was
 * lost. Now the creation is refused with a toast, nothing half-made is left, and the composer keeps the brief (the
 * existing « false = not sent, kept » contract). A chat is never kept in memory without its index entry: the transcript
 * writer would read it as deleted and drop its messages.
 * Full disk = a folder the app cannot write in (setWritable(false)); needs a non-root test JVM. Red on 8d5de532
 * (IOException escapes).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class RobR8NewChatFullDiskTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private val refused get() = app.getString(R.string.rob_storage_full_new_chat)
    private fun workspaces() = File(app.filesDir, "workspaces").list()?.toSet().orEmpty()
    private fun chatDirs() = File(app.filesDir, "chats").list()?.toSet().orEmpty()

    /** Home composer with no project: startFreeChat makes a quick project, whose chat index cannot be written. */
    @Test fun aFreeChatOnAFullDiskIsRefusedAndKeepsTheBrief() {
        val vm = MainViewModel(app)
        idle()
        val inState = vm.state.value.projects.map { it.id }.toSet()
        val saved = AppPreferences(app).loadProjects().map { it.id }.toSet()
        val ws = workspaces()
        val cd = chatDirs()
        val chats = File(app.filesDir, "chats")
        try {
            assertTrue(chats.isDirectory && chats.setWritable(false))
            val left = vm.startFreeChat("bonjour le monde")
            idle()
            assertFalse("the brief did not leave: the composer keeps it", left)
            assertEquals(refused, vm.state.value.toastMessage)
            assertEquals("no project added", inState, vm.state.value.projects.map { it.id }.toSet())
            assertEquals("no project saved", saved, AppPreferences(app).loadProjects().map { it.id }.toSet())
            assertEquals("no empty workspace left behind", ws, workspaces())
            assertEquals("no empty chat folder left behind", cd, chatDirs())
        } finally {
            chats.setWritable(true)
        }
        assertTrue("space back: the same brief starts", vm.startFreeChat("bonjour le monde"))
    }

    /** Poste composer / agent card in a project: startMission makes a new chat in it. */
    @Test fun aNewMissionOnAFullDiskIsRefusedAndTheChatListIsUnchanged() {
        val vm = MainViewModel(app)
        idle()
        vm.createQuickProject()
        idle()
        val project = vm.state.value.activeProject!!
        val chatsBefore = vm.state.value.projectChats
        val activeBefore = vm.state.value.activeChatId
        val dir = File(app.filesDir, "chats/${project.id}")
        try {
            assertTrue(dir.isDirectory && dir.setWritable(false))
            val left = vm.startMission(project.id, "Ajoute des tests")
            idle()
            assertFalse("the brief did not leave: the composer keeps it", left)
            assertEquals(refused, vm.state.value.toastMessage)
            assertEquals(chatsBefore, vm.state.value.projectChats)
            assertEquals(activeBefore, vm.state.value.activeChatId)
            assertEquals(chatsBefore.map { it.id }, AppPreferences(app).loadProjectChats(project.id).map { it.id })
        } finally {
            dir.setWritable(true)
        }
        assertTrue("space back: the brief starts", vm.startMission(project.id, "Ajoute des tests"))
        assertEquals(chatsBefore.size + 1, vm.state.value.projectChats.size)
    }

    /** « Nouveau chat » in the drawer. */
    @Test fun newChatOnAFullDiskIsRefusedOutLoud() {
        val vm = MainViewModel(app)
        idle()
        vm.createQuickProject()
        idle()
        val project = vm.state.value.activeProject!!
        val chatsBefore = vm.state.value.projectChats
        val activeBefore = vm.state.value.activeChatId
        val dir = File(app.filesDir, "chats/${project.id}")
        try {
            assertTrue(dir.isDirectory && dir.setWritable(false))
            vm.createChat()
            idle()
            assertEquals(refused, vm.state.value.toastMessage)
            assertEquals(chatsBefore, vm.state.value.projectChats)
            assertEquals(activeBefore, vm.state.value.activeChatId)
        } finally {
            dir.setWritable(true)
        }
    }
}
