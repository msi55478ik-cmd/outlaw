package com.jarves.mh.ui

import com.jarves.mh.session.ChatSessionState

import com.jarves.mh.harness.AgyMode
import com.jarves.mh.hooks.ApprovalGuard
import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.hooks.HooksJson
import com.jarves.mh.harness.FileDecision
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.Project
import com.jarves.mh.runtime.CheckpointStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject

/** M14: the checkpoint / turn-diff / undo logic, out of the view model, on a real CheckpointStore. */
class TurnCheckpointsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val project = Project(id = "p1", name = "site", description = "", language = "ts")
    private lateinit var workspace: File
    private lateinit var store: CheckpointStore
    private val saved = mutableListOf<Pair<String, ChatMessage>>()
    private val changedPaths = mutableListOf<String>()
    private var persists = 0
    private val state = MutableStateFlow(ChatSessionState(project = project, chatId = "c1"))

    private fun checkpoints(): TurnCheckpoints {
        workspace = tmp.newFolder("ws")
        store = CheckpointStore(tmp.newFolder("cp"))
        val host = object : TurnCheckpointHost {
            override fun workspaceRoot(project: Project) = workspace
            override fun checkpointStore(project: Project) = store
            override fun persistMessages() { persists++ }
            override fun projectFilesChanged(projectId: String, paths: List<String>) { changedPaths += paths }
            override fun conflictMessage(count: Int) = "conflict $count"
            override fun appendToSavedChat(projectId: String, chatId: String, message: ChatMessage) { saved += chatId to message }
            override fun logFailure(what: String, error: Throwable) = throw AssertionError(what, error)
            override fun toast(text: String) { toasts += text }
        }
        return TurnCheckpoints(state, CoroutineScope(Dispatchers.Unconfined), host, Dispatchers.Unconfined)
    }

    private val toasts = mutableListOf<String>()

    private fun write(path: String, text: String) = File(workspace, path).apply { parentFile?.mkdirs(); writeText(text) }
    private fun read(path: String) = File(workspace, path).takeIf(File::exists)?.readText()
    private fun card() = state.value.messages.last { it.changes != null }

    private fun runTurn(cp: TurnCheckpoints, mode: AgyMode, chatId: String? = "c1"): TurnRef = runBlocking {
        write("a.txt", "un\ndeux\n")
        write("src/old.txt", "vieux\n")
        val turn = TurnRef(project.id, chatId, mode)
        turn.checkpointId = cp.snapshotBeforeTurn(project, "Ajoute b")
        // The agent edits a, adds b, deletes old.
        write("a.txt", "un\ndeux\ntrois\n")
        write("b.txt", "nouveau\n")
        File(workspace, "src/old.txt").delete()
        assertTrue(cp.recordTurn(turn))
        turn
    }

    @Test fun recordTurn_reviewMode_pendingCardWithCounts() {
        val cp = checkpoints()
        runTurn(cp, AgyMode.REVIEW)
        val changes = card().changes!!
        assertEquals(setOf("a.txt", "b.txt", "src/old.txt"), changes.files.map { it.path }.toSet())
        assertTrue(changes.pending)
        assertEquals(1, changes.files.single { it.path == "a.txt" }.additions)
        assertTrue(persists > 0)
    }

    @Test fun keepThenRevertOneFile_thenRedo() {
        val cp = checkpoints()
        runTurn(cp, AgyMode.REVIEW)
        val id = card().id
        cp.keep(id, "a.txt")
        assertEquals(FileDecision.KEPT, card().changes!!.files.single { it.path == "a.txt" }.decision)
        cp.apply(id, "b.txt", revert = true)
        assertEquals(null, read("b.txt"))
        assertEquals(FileDecision.REVERTED, card().changes!!.files.single { it.path == "b.txt" }.decision)
        assertEquals(listOf("b.txt"), changedPaths)
        cp.apply(id, "b.txt", revert = false)
        assertEquals("nouveau\n", read("b.txt"))
        assertEquals(FileDecision.KEPT, card().changes!!.files.single { it.path == "b.txt" }.decision)
    }

    @Test fun revertAll_restoresPreTurnTree_andSkipsNewerEdits() {
        val cp = checkpoints()
        runTurn(cp, AgyMode.AUTO)
        assertFalse(card().changes!!.pending)
        write("a.txt", "édité à la main\n") // newer than the turn: must not be overwritten
        cp.apply(card().id, null, revert = true)
        assertEquals("édité à la main\n", read("a.txt"))
        assertEquals(null, read("b.txt"))
        assertEquals("vieux\n", read("src/old.txt"))
        assertEquals("conflict 1", toasts.lastOrNull())
    }

    @Test fun keepAllPending_onNewMessage() {
        val cp = checkpoints()
        runTurn(cp, AgyMode.REVIEW)
        cp.keepAllPending()
        assertTrue(card().changes!!.files.all { it.decision == FileDecision.KEPT })
    }

    @Test fun fileDiff_readsBothSides() = runBlocking {
        val cp = checkpoints()
        runTurn(cp, AgyMode.AUTO)
        val diff = cp.fileDiff(card().id, "a.txt")
        assertTrue(diff.isNotEmpty())
        assertTrue(diff.any { "trois" in it.text })
    }

    @Test fun cardGoesToTheTurnsOwnChat_afterSwitch() {
        val cp = checkpoints()
        state.value = state.value.copy(chatId = "c2")
        runTurn(cp, AgyMode.AUTO, chatId = "c1")
        assertTrue(state.value.messages.none { it.changes != null })
        assertEquals("c1", saved.single().first)
    }

    @Test fun restore_putsTheCheckpointBack() = runBlocking {
        val cp = checkpoints()
        val turn = runTurn(cp, AgyMode.AUTO)
        val result = cp.restore(project, turn.checkpointId!!).getOrThrow()
        assertTrue(result.written.isNotEmpty() || result.deleted.isNotEmpty())
        assertEquals("un\ndeux\n", read("a.txt"))
        assertEquals(null, read("b.txt"))
    }

    @Test fun noCheckpoint_noCard() = runBlocking {
        val cp = checkpoints()
        assertFalse(cp.recordTurn(TurnRef(project.id, "c1", AgyMode.AUTO)))
        assertFalse(cp.recordTurn(null))
    }

    // critic R3 S2: the app's own approval hook, written by the real installer and writer, through recordTurn (slug wiring).
    private val home by lazy { tmp.newFolder("home") }
    private val hooksPath = ".agents/hooks.json"
    private fun installAppsHook() = ApprovalGuard.install(home, workspace, project.slug) { f, root ->
        f.parentFile?.mkdirs(); f.writeText(HooksJson.write(root))
    }
    // A real person's hook: hooks.json's top-level keys are hook names (HooksJson), each holding its events.
    private val personsHooks = """{"lint":{"PreToolUse":[{"matcher":"Bash","hooks":[{"type":"command","command":"./lint.sh"}]}]}}"""

    /** One turn: [setup] before the checkpoint, [turn] during the turn (a dog is always drawn); the card's paths. */
    private fun cardPaths(setup: () -> Unit = {}, beforeRecord: () -> Unit = {}, turn: () -> Unit): Set<String> = runBlocking {
        val cp = checkpoints()
        setup()
        val ref = TurnRef(project.id, "c1", AgyMode.AUTO)
        ref.checkpointId = cp.snapshotBeforeTurn(project, "Génère l'image d'un chien")
        turn()
        write("chien.png", "png")
        beforeRecord()
        assertTrue(cp.recordTurn(ref))
        card().changes!!.files.map { it.path }.toSet()
    }

    @Test fun theAppsHookInstalledInAnEmptyProjectIsNotOnTheCard() {
        assertEquals(setOf("chien.png"), cardPaths { installAppsHook() })
        assertTrue("the installer really wrote it", read(hooksPath)!!.contains(ApprovalProtocol.HOOK_NAME))
    }

    @Test fun theAppsHookAddedBesideThePersonsHookIsNotOnTheCard() {
        assertEquals(setOf("chien.png"), cardPaths(setup = { write(hooksPath, personsHooks) }) { installAppsHook() })
        assertTrue("the person's hook is kept", read(hooksPath)!!.contains("./lint.sh"))
    }

    @Test fun aTurnThatRemovesTheAppsHookIsOnTheCard() {
        val paths = cardPaths(setup = { installAppsHook() }) {
            // The turn takes the approval hook out (the guard it relies on to ask before acting).
            write(hooksPath, JSONObject(read(hooksPath)!!).apply { remove(ApprovalProtocol.HOOK_NAME) }.toString(2))
        }
        assertEquals(setOf("chien.png", hooksPath), paths)
    }

    @Test fun aHooksFileWhoseStoredCopyIsGoneIsOnTheCard() {
        // Before: the person's hook beside the app's. The turn deletes the person's hook and leaves the app's alone, and
        // the stored « before » copy is pruned. Read as {} it would look like « only the app's hook was added » and hide
        // the deletion (critic R4 S-1); recordTurn must treat the missing copy as unreadable and show hooks.json.
        var beforeBytes = ByteArray(0)
        val paths = cardPaths(
            setup = { write(hooksPath, personsHooks); installAppsHook(); beforeBytes = File(workspace, hooksPath).readBytes() },
            beforeRecord = {
                val sha = MessageDigest.getInstance("SHA-256").digest(beforeBytes).joinToString("") { "%02x".format(it) }
                assertTrue("the stored copy existed", store.read(sha) != null)
                assertTrue("pruned", File(tmp.root, "cp/objects/${sha.take(2)}/$sha").delete())
            },
        ) {
            write(hooksPath, JSONObject(read(hooksPath)!!).apply { remove("lint") }.toString(2))
            assertTrue("only the app's hook is left", read(hooksPath)!!.contains(ApprovalProtocol.HOOK_NAME) && !read(hooksPath)!!.contains("lint.sh"))
        }
        assertEquals(setOf("chien.png", hooksPath), paths)
    }
}
