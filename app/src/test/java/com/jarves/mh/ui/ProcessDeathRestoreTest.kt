package com.jarves.mh.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.data.AppPreferences
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.harness.TurnFileChange
import com.jarves.mh.hooks.ApprovalBroker
import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectChat
import com.jarves.mh.session.AppRestore
import com.jarves.mh.session.RestoreStore
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 1.0 process death (0.4 L8): the system killed Outlaw mid-turn (no onDestroy, nothing in memory survives).
 * Everything below is written to disk the way the dead process left it; then a brand-new [MainViewModel] is
 * created from that disk state only and must bring the person back to where they were.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ProcessDeathRestoreTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val project = Project(id = "p-wave", name = "Wave Shop", description = "", language = "Kotlin", slug = "wave-shop")
    private val chatA = ProjectChat(id = "c-a", title = "Accueil")
    private val chatB = ProjectChat(id = "c-b", title = "Paiement Wave")
    private val changes = TurnChanges(
        beforeCheckpointId = "cp-1", afterCheckpointId = "cp-2", mode = AgyMode.REVIEW,
        files = listOf(TurnFileChange("app/Pay.kt", FileChangeKind.MODIFIED, 12, 3, "a1", "b2")),
    )

    private fun seedDiskAsTheKilledProcessLeftIt(): File {
        val prefs = AppPreferences(app)
        prefs.saveProjects(listOf(project))
        prefs.saveProjectChats(project.id, listOf(chatA, chatB))
        prefs.saveMessages(project.id, chatA.id, listOf(ChatMessage(id = "a1", fromUser = true, text = "Bonjour")))
        prefs.saveMessages(
            project.id, chatB.id,
            listOf(
                ChatMessage(id = "m1", fromUser = true, text = "Ajoute le paiement Wave.", checkpointId = "cp-1"),
                ChatMessage(id = "m2", fromUser = false, text = "C'est fait.", changes = changes),
                ChatMessage(id = "m3", fromUser = true, text = "Lance les tests."),
                // What ChatSession.persistMessages saves for a turn in flight.
                ChatMessage(
                    id = AppRestore.INTERRUPTED_PREFIX + "s1", fromUser = false, text = "",
                    workItems = listOf(
                        ActivityItem("Ran npm test", "npm test", isCommand = true),
                        ActivityItem(app.getString(R.string.vm_task_interrupted), app.getString(R.string.vm_task_interrupted_detail)),
                    ),
                ),
            ),
        )
        prefs.queuedSends = SendQueueStore.encode(listOf(QueuedFollowUp(projectId = project.id, prompt = "Puis déploie", attachments = emptyList(), chatId = chatB.id)))
        RestoreStore(app).apply {
            lastProjectId = project.id
            setLastChatId(project.id, chatB.id)
            saveDraft(chatB.id, "et ajoute un reçu PDF")
            saveScroll(chatB.id, RestoreStore.ScrollAnchor(fromEnd = 2, offset = 40))
            runningChat = project.id to chatB.id
        }
        // agy's approval hook had asked for "npm install" when the process died.
        val approvals = File(app.filesDir, "home/" + ApprovalProtocol.HOME_DIR).apply { File(this, "requests").mkdirs() }
        File(approvals, "requests/wave-shop__r1.json").apply {
            writeText("""{"toolCall":{"name":"run_command","args":{"CommandLine":"npm install stripe"}}}""")
            setLastModified(System.currentTimeMillis() - 60_000)
        }
        return approvals
    }

    @Test fun aNewViewModelRestoresEverythingFromDisk() {
        val approvals = seedDiskAsTheKilledProcessLeftIt()

        // The new process. READY needs the arm64 Linux, which the JVM has not: run what the first READY runs —
        // the approval drain the tools controller does before its broker starts, then the restore.
        val vm = MainViewModel(app)
        val orphans = ApprovalBroker.drainOrphans(approvals, startedBefore = System.currentTimeMillis())
        runBlocking { vm.restore.restore(orphans) }
        shadowOf(Looper.getMainLooper()).idle()
        val st = vm.state.value

        // Open project + chat.
        assertEquals(project.id, st.activeProject?.id)
        assertTrue(st.workspaceVisible)
        assertEquals(chatB.id, st.activeChatId)
        // Diff card and undo stack (restore point ids) are in the transcript.
        val msgs = st.messages
        assertEquals(changes, msgs.first { it.id == "m2" }.changes)
        assertEquals("cp-1", msgs.first { it.id == "m1" }.checkpointId)
        // Running turn: interrupted block kept, resume offered, the approval it waited for is listed.
        val last = msgs.last()
        assertTrue(last.id.startsWith(AppRestore.INTERRUPTED_PREFIX))
        assertTrue(AppRestore.canOfferResume(msgs, st.isRunning))
        val titles = last.workItems.map { it.title }
        assertEquals(app.getString(R.string.l8_restore_waiting_approval), titles[1])
        assertEquals("npm install stripe", last.workItems[1].detail)
        assertEquals(app.getString(R.string.vm_task_interrupted), titles.last())
        // The orphaned request was answered "deny" (its hook died with the process) and removed.
        assertFalse(File(approvals, "requests/wave-shop__r1.json").exists())
        assertEquals("deny", JSONObject(File(approvals, "replies/wave-shop__r1.json").readText()).getString("decision"))
        // Queued message.
        assertEquals(1, vm.sessions.queuedCount)
        assertEquals(listOf(chatB.id), st.queuedChatIds.toList())
        // Draft and scroll (read by the chat screen from the same store).
        val store = RestoreStore(app)
        assertEquals("et ajoute un reçu PDF", store.draft(chatB.id))
        assertEquals(RestoreStore.ScrollAnchor(2, 40), store.scroll(chatB.id))
        // The running marker is consumed.
        assertNull(store.runningChat)
    }

    @Test fun homeStaysHomeAndAMissingChatFallsBack() {
        val prefs = AppPreferences(app)
        prefs.saveProjects(listOf(project))
        prefs.saveProjectChats(project.id, listOf(chatA, chatB))
        // The person was on Home when the process died.
        val vm = MainViewModel(app)
        runBlocking { vm.restore.restore(emptyList()) }
        assertNull(vm.state.value.activeProject)
        // The remembered chat was deleted meanwhile: the first chat opens.
        RestoreStore(app).apply { lastProjectId = project.id; setLastChatId(project.id, "gone") }
        val vm2 = MainViewModel(app)
        runBlocking { vm2.restore.restore(emptyList()) }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(chatA.id, vm2.state.value.activeChatId)
    }

    @Test fun pureRules() {
        val user = ChatMessage(id = "u", fromUser = true, text = "x")
        val answer = ChatMessage(id = "a", fromUser = false, text = "y")
        val marker = ChatMessage(id = AppRestore.INTERRUPTED_PREFIX + "s", fromUser = false, text = "")
        assertTrue(AppRestore.canOfferResume(listOf(answer, user), isRunning = false))
        assertTrue(AppRestore.canOfferResume(listOf(user, marker), isRunning = false))
        assertFalse(AppRestore.canOfferResume(listOf(user, answer), isRunning = false))
        assertFalse(AppRestore.canOfferResume(listOf(user, marker), isRunning = true))
        assertFalse(AppRestore.canOfferResume(listOf(user), isRunning = false))

        assertEquals("b", AppRestore.chatToOpen(listOf("a", "b"), "b"))
        assertEquals("a", AppRestore.chatToOpen(listOf("a", "b"), "zz"))
        assertNull(AppRestore.chatToOpen(emptyList(), "zz"))

        // Anchors count from the end: 200 more old messages paged in above do not move the reader.
        val anchor = AppRestore.anchorFor(firstVisible = 40, offset = 7, count = 50, atBottom = false)!!
        assertEquals(RestoreStore.ScrollAnchor(9, 7), anchor)
        assertEquals(40, AppRestore.scrollIndex(anchor, 50))
        assertEquals(240, AppRestore.scrollIndex(anchor, 250))
        assertNull(AppRestore.anchorFor(49, 0, 50, atBottom = true))
        assertNull(AppRestore.scrollIndex(null, 50))
        assertEquals(0, AppRestore.scrollIndex(RestoreStore.ScrollAnchor(99, 0), 10))

        val wait = ActivityItem("Attendait ton autorisation", "rm -rf build")
        val stop = ActivityItem("Tâche interrompue", "…")
        val appended = AppRestore.withWaitingApprovals(listOf(user), listOf(wait), stop)
        assertEquals(listOf(wait, stop), appended.last().workItems)
        assertTrue(appended.last().id.startsWith(AppRestore.INTERRUPTED_PREFIX))
        val patched = AppRestore.withWaitingApprovals(listOf(user, marker.copy(workItems = listOf(answerItem(), stop))), listOf(wait), stop)
        assertEquals(listOf("Ran ls", "Attendait ton autorisation", "Tâche interrompue"), patched.last().workItems.map { it.title })
    }

    private fun answerItem() = ActivityItem("Ran ls", "ls")
}
