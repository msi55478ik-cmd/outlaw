package com.jarves.mh.ui

import android.app.Application
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.mission.MissionSummary
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectChat
import com.jarves.mh.model.ProjectKind
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * UX-B S4 (chat-first): a conversation can be attached to a project or to nothing. Real files, real AppPreferences,
 * real MainViewModel, real sheet. RED on de5cb356 with the stubs (nothing moves, the sheet shows nothing).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class UxBAttachChatRedTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val filesDir get() = app.filesDir
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun waitUntil(what: () -> Boolean): Boolean {
        repeat(300) { if (what()) return true; idle(); Thread.sleep(10) }
        idle()
        return what()
    }

    private fun chatFile(projectId: String, chatId: String) = File(File(File(filesDir, "chats"), projectId), "$chatId.json")
    private fun toolFile(projectId: String, chatId: String) = File(File(File(File(File(filesDir, "chats"), projectId), "$chatId.older"), "tool"), "out.txt")

    private fun seed(vm: MainViewModel, projectId: String, chat: ProjectChat) {
        vm.preferences.saveProjectChats(projectId, listOf(chat))
        chatFile(projectId, chat.id).apply { parentFile?.mkdirs(); writeText("[\"Bonjour\"]") }
        toolFile(projectId, chat.id).apply { parentFile?.mkdirs(); writeText("sortie longue") }
    }

    private fun addProject(vm: MainViewModel, name: String, kind: ProjectKind): Project {
        val p = Project(name = name, description = "", language = "", kind = kind)
        vm._state.update { it.copy(projects = it.projects + p) }
        vm.preferences.saveProjects(vm.state.value.projects)
        return p
    }

    @Test fun theMoverCarriesFilesListAndPin() {
        val vm = MainViewModel(app)
        idle()
        val chat = ProjectChat(title = "Coroutines")
        seed(vm, "pA", chat)
        ChatIndexStore.forProject(filesDir, "pA").setPinned(chat.id, true)
        assertTrue(ConversationMover.move(filesDir, vm.preferences, chat.id, "pA", "pB"))
        assertEquals(listOf(chat.id), vm.preferences.loadProjectChats("pB").map { it.id })
        assertTrue(vm.preferences.loadProjectChats("pA").none { it.id == chat.id })
        assertEquals("[\"Bonjour\"]", chatFile("pB", chat.id).readText())
        assertEquals("sortie longue", toolFile("pB", chat.id).readText())
        assertFalse("source files removed", chatFile("pA", chat.id).exists() || toolFile("pA", chat.id).exists())
        assertTrue("pin follows", ChatIndexStore.forProject(filesDir, "pB")[chat.id].pinned)
    }

    @Test fun aFreeChatAttachedToAProjectLeavesNoEmptyContainer() {
        val vm = MainViewModel(app)
        idle()
        val site = addProject(vm, "Site", ProjectKind.PROJECT)
        val free = addProject(vm, "Coroutines", ProjectKind.QUICK_PROJECT)
        val chat = ProjectChat(title = "Coroutines")
        seed(vm, free.id, chat)
        assertTrue(vm.attachChat(chat.id, free.id, site.id))
        assertTrue("moved", waitUntil { vm.preferences.loadProjectChats(site.id).any { it.id == chat.id } })
        assertTrue("messages follow", chatFile(site.id, chat.id).isFile)
        assertTrue("empty free container gone", waitUntil { vm.state.value.projects.none { it.id == free.id } })
    }

    @Test fun attachedToNothingItBecomesItsOwnFreeChat() {
        val vm = MainViewModel(app)
        idle()
        val site = addProject(vm, "Site", ProjectKind.PROJECT)
        val chat = ProjectChat(title = "Question rapide")
        seed(vm, site.id, chat)
        val before = vm.state.value.projects.map { it.id }.toSet()
        assertTrue(vm.attachChat(chat.id, site.id, null))
        // RV_UXB2 SHOULD 3: the container is made off the main thread now.
        assertTrue("container made", waitUntil { vm.state.value.projects.any { it.id !in before } })
        val created = vm.state.value.projects.filter { it.id !in before }
        assertEquals(1, created.size)
        assertEquals(ProjectKind.QUICK_PROJECT, created.single().kind)
        assertTrue("moved", waitUntil { vm.preferences.loadProjectChats(created.single().id).map { it.id } == listOf(chat.id) })
        // ConversationMover writes the target list first, then the source list (never lose the chat): wait for the second write.
        assertTrue("left the project", waitUntil { vm.preferences.loadProjectChats(site.id).none { it.id == chat.id } })
    }

    @Test fun aChatThatAsksIsRefusedOutLoudAndNothingMoves() {
        val vm = MainViewModel(app)
        idle()
        val site = addProject(vm, "Site", ProjectKind.PROJECT)
        val free = addProject(vm, "Coroutines", ProjectKind.QUICK_PROJECT)
        val chat = ProjectChat(title = "Coroutines")
        seed(vm, free.id, chat)
        vm.poste.index.upsert(MissionSummary(id = chat.id, projectId = free.id, title = chat.title, pendingAskId = "ask-1"))
        vm._state.update { it.copy(toastMessage = null) }
        assertFalse("refused", vm.attachChat(chat.id, free.id, site.id))
        // RV_UXB2 NIT 6: a chat waiting on a question is not « still working »: it waits for the answer.
        assertEquals(app.getString(R.string.uxb_attach_asking), vm.state.value.toastMessage)
        idle()
        assertTrue("messages stay", chatFile(free.id, chat.id).isFile)
        assertTrue("not listed in the project", vm.preferences.loadProjectChats(site.id).none { it.id == chat.id })
    }

    /** RV_UXB2 SHOULD 1: the last turn is still being saved (finalize / resend): refused, nothing moves. RED on 009099f0. */
    @Test fun aChatWhoseLastTurnIsStillSavingIsRefused() {
        val vm = MainViewModel(app)
        idle()
        val site = addProject(vm, "Site", ProjectKind.PROJECT)
        val free = addProject(vm, "Coroutines", ProjectKind.QUICK_PROJECT)
        val chat = ProjectChat(title = "Coroutines")
        seed(vm, free.id, chat)
        val session = vm.sessions.open(free, chat.id, emptyList())
        // A resend is under way (its setter is private): the same flag ChatSession.resend sets.
        com.jarves.mh.session.ChatSession::class.java.getDeclaredField("resendInFlight").apply { isAccessible = true }.setBoolean(session, true)
        assertTrue(session.resendInFlight)
        vm._state.update { it.copy(toastMessage = null) }
        assertFalse("refused", vm.attachChat(chat.id, free.id, site.id))
        assertEquals(app.getString(R.string.uxb_attach_busy), vm.state.value.toastMessage)
        idle()
        assertTrue("messages stay", chatFile(free.id, chat.id).isFile)
        assertTrue("not listed in the project", vm.preferences.loadProjectChats(site.id).none { it.id == chat.id })
        assertNotNull("its session is kept", vm.sessions.session(chat.id))
    }

    /** RV_UXB2 SHOULD 4: a move that fails leaves the chat where it was AND in Récent. RED on 009099f0. */
    @Test fun aFailedMoveKeepsTheChatInRecent() {
        val vm = MainViewModel(app)
        idle()
        val site = addProject(vm, "Site", ProjectKind.PROJECT)
        val free = addProject(vm, "Coroutines", ProjectKind.QUICK_PROJECT)
        val chat = ProjectChat(title = "Coroutines")
        seed(vm, free.id, chat)
        vm.poste.index.upsert(MissionSummary(id = chat.id, projectId = free.id, title = chat.title))
        File(File(filesDir, "chats"), site.id).apply { deleteRecursively(); writeText("pas un dossier") } // the target cannot be written
        vm._state.update { it.copy(toastMessage = null) }
        assertTrue(vm.attachChat(chat.id, free.id, site.id))
        assertTrue("failure said", waitUntil { vm.state.value.toastMessage == app.getString(R.string.uxb_attach_failed) })
        assertTrue("messages stay", chatFile(free.id, chat.id).isFile)
        assertEquals("still in Récent, under its own place", free.id, vm.poste.index.get(chat.id)?.projectId)
    }

    /**
     * RV_UXB2 SHOULD 2 / D-UXB10-1: a free chat with files of its own, attached to a project: its attachments follow it
     * (same relative path), and its container is never orphaned: it becomes a project listed in Projets, still
     * « Demander » even if an old Auto was stored. RED on 009099f0.
     */
    @Test fun aFreeChatsFilesAndAttachmentsStayReachable() {
        val vm = MainViewModel(app)
        idle()
        val site = addProject(vm, "Site", ProjectKind.PROJECT)
        val free = addProject(vm, "Coroutines", ProjectKind.QUICK_PROJECT)
        val chat = ProjectChat(title = "Coroutines")
        seed(vm, free.id, chat)
        val ws = File(filesDir, "workspaces/${free.id}")
        File(ws, "notes.md").apply { parentFile?.mkdirs(); writeText("faite par l’agent") }
        File(ws, "attachments/${chat.id}/photo.png").apply { parentFile?.mkdirs(); writeText("png") }
        vm.preferences.saveProjectAgentSettings(free.id, com.jarves.mh.hooks.ModeMigration.withMode("", com.jarves.mh.hooks.ProjectApprovalMode.AUTO, 1L))
        assertTrue(vm.attachChat(chat.id, free.id, site.id))
        assertTrue("moved", waitUntil { vm.preferences.loadProjectChats(site.id).any { it.id == chat.id } })
        val moved = File(filesDir, "workspaces/${site.id}/attachments/${chat.id}/photo.png")
        assertTrue("attachment follows the chat", waitUntil { moved.isFile })
        assertEquals("png", moved.readText())
        assertFalse("no second copy left behind", File(ws, "attachments/${chat.id}").exists())
        assertTrue("container kept as a project", waitUntil { vm.state.value.projects.firstOrNull { it.id == free.id }?.kind == ProjectKind.PROJECT })
        assertTrue("listed in Projets", projectsTabList(vm.state.value.projects).any { it.id == free.id })
        assertEquals("faite par l’agent", File(ws, "notes.md").readText())
        assertEquals(com.jarves.mh.hooks.ProjectApprovalMode.DEMANDER,
            vm.projectSettings.approvalMode(free.id, com.jarves.mh.hooks.ModeMigration.Engine.OTHER))
    }

    @Test fun theSheetOffersNothingAndRealProjectsOnly() {
        val site = Project(name = "Site", description = "", language = "")
        val free = Project(name = "Conteneur caché", description = "", language = "", kind = ProjectKind.QUICK_PROJECT)
        var picked: String? = "unset"
        compose.setContent { ScreenshotFrame(false) { Column { AttachChatSheetContent(listOf(site, free), free.id, onPick = { picked = it }, onClose = {}) } } }
        compose.onNodeWithText("Aucun projet").assertExists()
        compose.onNodeWithContentDescription("Sélectionné").assertExists()
        compose.onNodeWithText("Aucun projet").assertIsSelected() // RV_UXB2 NIT 6: the state is announced
        compose.onNodeWithText("Site").assertIsNotSelected()
        assertTrue(compose.onAllNodesWithTextCount("Conteneur caché") == 0)
        compose.onNodeWithText("Site").performClick()
        compose.waitForIdle()
        assertEquals(site.id, picked)
        assertNotNull(picked)
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String): Int =
        onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size
}
