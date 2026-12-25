package com.jarves.mh.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.data.AppPreferences
import com.jarves.mh.model.ChatMessage
import java.io.File
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 2.2-C robustness (code critics r7 S1, r8 N1, r9 S1/S2/N1/N2/N3), through the real MainViewModel. A full disk is a
 * folder the app cannot write in (setWritable(false)); this needs a non-root test JVM (as root the refusals do not
 * happen and the assertions fail loudly). Red on 95d1e3f6 (2.2.0-beta1): an IOException escapes, or the state is wrong.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class RobR9FullDiskTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun workspaces() = File(app.filesDir, "workspaces").list()?.toSet().orEmpty()
    private fun chatDirs() = File(app.filesDir, "chats").list()?.toSet().orEmpty()
    private fun projectIds(vm: MainViewModel) = vm.state.value.projects.map { it.id }.toSet()
    private fun indexOnDisk(projectId: String) = AppPreferences(app).loadProjectChats(projectId)
    private fun chatDir(projectId: String) = File(app.filesDir, "chats/$projectId")

    private fun <T> unwritable(dir: File, block: () -> T): T {
        dir.mkdirs()
        assertTrue("$dir made read-only", dir.isDirectory && dir.setWritable(false))
        try {
            return block()
        } finally {
            dir.setWritable(true)
        }
    }

    private fun waitForToast(vm: MainViewModel): String? {
        val end = System.currentTimeMillis() + 10_000
        while (vm.state.value.toastMessage == null && System.currentTimeMillis() < end) { idle(); Thread.sleep(20) }
        return vm.state.value.toastMessage
    }

    /**
     * r9 S1: the chat index (a few bytes) fits, the projects list does not. The list's save used to fail silently
     * (apply): the free chat went on in memory only, and with the next app start its project and chat were gone, its
     * folders orphaned. Now the save is checked: nothing is created, the fresh folders go, the composer keeps the brief.
     */
    @Test fun aFreeChatWhoseProjectListCannotBeSavedIsRefusedAndLeavesNothing() {
        val vm = MainViewModel(app)
        idle()
        val inState = projectIds(vm)
        val ws = workspaces()
        val cd = chatDirs()
        val left = unwritable(File(app.filesDir.parentFile, "shared_prefs")) {
            vm.startFreeChat("bonjour le monde").also { idle() }
        }
        assertFalse("the brief did not leave: the composer keeps it", left)
        assertEquals(app.getString(R.string.rob_storage_full_new_chat), vm.state.value.toastMessage)
        assertEquals("no project added", inState, projectIds(vm))
        assertEquals("the in-memory list is the saved one", inState, AppPreferences(app).loadProjects().map { it.id }.toSet())
        assertEquals("no workspace left behind", ws, workspaces())
        assertEquals("its index folder (written, then rolled back) is gone", cd, chatDirs())
        assertTrue("space back: the same brief starts", vm.startFreeChat("bonjour le monde"))
    }

    /** r7 S1: « Nouveau projet » on a full disk used to crash on the chat index write. */
    @Test fun aNewProjectOnAFullDiskIsRefusedOutLoud() {
        val vm = MainViewModel(app)
        idle()
        val inState = projectIds(vm)
        val activeBefore = vm.state.value.activeProject?.id
        val ws = workspaces()
        unwritable(File(app.filesDir, "chats")) {
            vm.createProject("Site perso")
            idle()
        }
        assertEquals(app.getString(R.string.rob_storage_full_new_project), vm.state.value.toastMessage)
        assertEquals("no project added", inState, projectIds(vm))
        assertEquals("the open project is unchanged", activeBefore, vm.state.value.activeProject?.id)
        assertEquals("no workspace left behind", ws, workspaces())
        vm.createProject("Site perso")
        idle()
        assertEquals("space back: it is created and opened", "Site perso", vm.state.value.activeProject?.name)
    }

    /** r9 S2: purging the last chat on a full disk used to refuse the replacement chat, then crash on an empty index. */
    @Test fun deletingTheLastChatOnAFullDiskKeepsIt() {
        val vm = MainViewModel(app)
        idle()
        vm.createProject("Notes")
        idle()
        val p = vm.state.value.activeProject!!.id
        val only = vm.state.value.activeChatId!!
        assertEquals(listOf(only), vm.state.value.projectChats.map { it.id })
        unwritable(chatDir(p)) {
            vm.deleteChat(only)
            idle()
        }
        assertEquals(app.getString(R.string.rob_storage_full_delete_chat), vm.state.value.toastMessage)
        assertEquals("still listed", listOf(only), vm.state.value.projectChats.map { it.id })
        assertEquals("still open", only, vm.state.value.activeChatId)
        assertEquals("still in the index on disk", listOf(only), indexOnDisk(p).map { it.id })
        assertTrue("no temporary file left", chatDir(p).list().orEmpty().none { it.endsWith(".tmp") })
        vm.deleteChat(only)
        idle()
        val after = vm.state.value.projectChats.map { it.id }
        assertEquals("space back: deleted, a fresh chat takes its place", 1, after.size)
        assertNotEquals(only, after.single())
    }

    /** r7 S1 / r9 S2: deleting another chat on a full disk used to crash on the index write; its messages are kept. */
    @Test fun deletingAChatOnAFullDiskKeepsItAndItsMessages() {
        val vm = MainViewModel(app)
        idle()
        vm.createProject("Notes")
        idle()
        val p = vm.state.value.activeProject!!.id
        val older = vm.state.value.activeChatId!!
        vm.preferences.saveMessages(p, older, listOf(ChatMessage(id = "q", fromUser = true, text = "garde-moi")))
        vm.createChat()
        idle()
        val chats = vm.state.value.projectChats.map { it.id }
        assertEquals(2, chats.size)
        unwritable(chatDir(p)) {
            vm.deleteChat(older)
            idle()
        }
        assertEquals(app.getString(R.string.rob_storage_full_delete_chat), vm.state.value.toastMessage)
        assertEquals(chats, vm.state.value.projectChats.map { it.id })
        assertEquals(chats.toSet(), indexOnDisk(p).map { it.id }.toSet())
        assertEquals(listOf("garde-moi"), vm.preferences.loadMessages(p, older).map { it.text })
    }

    /** r9 N3: a refused « Nouveau chat » leaves the index on disk as it was, with no temporary file. */
    @Test fun aRefusedNewChatLeavesTheIndexOnDiskAsItWas() {
        val vm = MainViewModel(app)
        idle()
        vm.createProject("Notes")
        idle()
        val p = vm.state.value.activeProject!!.id
        val before = indexOnDisk(p)
        unwritable(chatDir(p)) {
            vm.createChat()
            idle()
        }
        assertEquals(app.getString(R.string.rob_storage_full_new_chat), vm.state.value.toastMessage)
        assertEquals(before, indexOnDisk(p))
        assertTrue("no temporary file left", chatDir(p).list().orEmpty().none { it.endsWith(".tmp") })
    }

    /**
     * r7 S1: a project whose index lists no chat (a move container whose move failed, a damaged index set aside) gets a
     * fresh chat when opened. On a full disk that write crashed every open (and every launch restoring it). Now the
     * project opens; the index that lists no chat cannot say the new chat was deleted, so the writer keeps its messages.
     */
    @Test fun openingAProjectWithAnEmptyIndexOnAFullDiskDoesNotCrash() {
        val vm = MainViewModel(app)
        idle()
        vm.createProject("Ancien")
        idle()
        val a = vm.state.value.activeProject!!
        vm.createProject("Récent")
        idle()
        File(chatDir(a.id), "index.json").writeText("[]")
        unwritable(chatDir(a.id)) {
            vm.openProject(a)
            idle()
        }
        assertEquals(a.id, vm.state.value.activeProject?.id)
        val chat = vm.state.value.activeChatId!!
        assertEquals(listOf(chat), vm.state.value.projectChats.map { it.id })
        assertNull("unknown, so the writer keeps it", AppPreferences(app).chatListed(a.id, chat))
    }

    /** r7 S1: the pre-0.3 migration (one file per project) wrote the index unguarded; the old file is never lost. */
    @Test fun theLegacyMigrationOnAFullDiskDoesNotCrashAndLosesNothing() {
        val prefs = AppPreferences(app)
        prefs.saveMessages("rob-r9-src", "c", listOf(ChatMessage(id = "q", fromUser = true, text = "ancien message")))
        val legacy = File(app.filesDir, "chats/rob-r9-legacy.json")
        File(chatDir("rob-r9-src"), "c.json").copyTo(legacy)
        val chats = unwritable(File(app.filesDir, "chats")) { prefs.loadProjectChats("rob-r9-legacy") }
        assertEquals(listOf("main"), chats.map { it.id })
        assertTrue("the old file is kept", legacy.isFile)
        assertEquals(true, prefs.chatListed("rob-r9-legacy", "main"))
        // Space back: the migration runs again and the old conversation is there.
        assertEquals(listOf("main"), prefs.loadProjectChats("rob-r9-legacy").map { it.id })
        assertEquals(listOf("ancien message"), prefs.loadMessages("rob-r9-legacy", "main").map { it.text })
    }

    /** r9 N1 + N3: a refused Poste brief leaves the person where they typed it (Poste, same open project). */
    @Test fun aRefusedPosteBriefStaysOnPoste() {
        val vm = MainViewModel(app)
        idle()
        vm.createProject("Cible")
        idle()
        val target = vm.state.value.activeProject!!
        val targetIndex = indexOnDisk(target.id)
        vm.createProject("Ouvert")
        idle()
        val open = vm.state.value.activeProject!!
        vm._state.update { it.copy(workspaceVisible = false) }
        // Another project than the open one.
        val left = unwritable(chatDir(target.id)) { vm.startMission(target.id, "Ajoute des tests").also { idle() } }
        assertFalse(left)
        assertEquals(app.getString(R.string.rob_storage_full_new_chat), vm.state.value.toastMessage)
        assertEquals("the open project is unchanged", open.id, vm.state.value.activeProject?.id)
        assertFalse("still on Poste", vm.state.value.workspaceVisible)
        assertEquals(targetIndex, indexOnDisk(target.id))
        // The open project itself.
        vm._state.update { it.copy(toastMessage = null) }
        val chatsBefore = vm.state.value.projectChats
        val left2 = unwritable(chatDir(open.id)) { vm.startMission(open.id, "Ajoute des tests").also { idle() } }
        assertFalse(left2)
        assertEquals(app.getString(R.string.rob_storage_full_new_chat), vm.state.value.toastMessage)
        assertFalse("still on Poste", vm.state.value.workspaceVisible)
        assertEquals(chatsBefore, vm.state.value.projectChats)
    }

    /** r9 N2: a move to a free chat refused for lack of space says so (not the generic « couldn’t move »). */
    @Test fun aMoveToAFreeChatOnAFullDiskSaysWhy() {
        val vm = MainViewModel(app)
        idle()
        vm.createProject("Source")
        idle()
        val p = vm.state.value.activeProject!!.id
        val chat = vm.state.value.activeChatId!!
        vm._state.update { it.copy(toastMessage = null) }
        val toast = unwritable(File(app.filesDir, "chats")) {
            assertTrue("the move starts", vm.attachChat(chat, p, null))
            waitForToast(vm)
        }
        assertEquals(app.getString(R.string.rob_storage_full_move), toast)
        assertTrue("the chat is still in its project", indexOnDisk(p).any { it.id == chat })
    }

    /** r8 N1: a failed title save keeps the chat listed under its old title on disk; a later save writes the new one. */
    @Test fun aFailedTitleSaveKeepsTheChatListedAndALaterSaveWritesIt() {
        val vm = MainViewModel(app)
        idle()
        vm.createProject("Titres")
        idle()
        val p = vm.state.value.activeProject!!.id
        val chat = vm.state.value.activeChatId!!
        val host = VmSessionHost(vm)
        val oldTitle = indexOnDisk(p).single { it.id == chat }.title
        unwritable(chatDir(p)) {
            host.titleChatFromPrompt(p, chat, "bonjour le monde")
            host.saveGeneratedTitle(p, chat, "Salutations")
        }
        assertEquals("Salutations", vm.state.value.projectChats.single { it.id == chat }.title)
        assertEquals("listed, old title", oldTitle, indexOnDisk(p).single { it.id == chat }.title)
        assertEquals(true, AppPreferences(app).chatListed(p, chat))
        host.titleChatFromPrompt(p, chat, "encore")
        assertEquals("space back: the next list save writes the new title", "Salutations", indexOnDisk(p).single { it.id == chat }.title)
    }
}
