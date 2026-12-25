package com.jarves.mh.harness

import com.jarves.mh.model.DiffLineType
import com.jarves.mh.runtime.CheckpointStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TurnDiffTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun lines(vararg l: String) = l.toList()

    @Test fun countsAdditionsAndDeletions() {
        val before = lines("a", "b", "c", "d")
        val after = lines("a", "B", "c", "d", "e")
        assertEquals(2 to 1, TurnDiff.counts(before, after))
    }

    @Test fun equalFilesHaveNoHunks() {
        assertTrue(TurnDiff.unified(lines("x", "y"), lines("x", "y")).isEmpty())
    }

    @Test fun unifiedHasHunkHeaderAndContext() {
        val before = (1..20).map { "line $it" }
        val after = before.toMutableList().also { it[9] = "changed" }
        val diff = TurnDiff.unified(before, after)
        assertEquals(DiffLineType.INFO, diff.first().type)
        assertEquals("@@ -7,7 +7,7 @@", diff.first().text)
        // 3 context lines, the deletion, the addition, 3 context lines.
        assertEquals(1 + 3 + 2 + 3, diff.size)
        val deletion = diff.single { it.type == DiffLineType.DELETION }
        assertEquals("line 10", deletion.text)
        assertEquals(10, deletion.oldLine)
        val addition = diff.single { it.type == DiffLineType.ADDITION }
        assertEquals(10, addition.newLine)
    }

    @Test fun distantChangesMakeTwoHunks() {
        val before = (1..40).map { "l$it" }
        val after = before.toMutableList().also { it[2] = "x"; it[35] = "y" }
        assertEquals(2, TurnDiff.unified(before, after).count { it.type == DiffLineType.INFO })
    }

    @Test fun editsReconstructBothSides() {
        val before = lines("a", "b", "c", "a", "b", "b", "a")
        val after = lines("c", "b", "a", "b", "a", "c")
        val ops = TurnDiff.edits(before, after)
        assertEquals(before, ops.filter { it.type != DiffLineType.ADDITION }.map { it.text })
        assertEquals(after, ops.filter { it.type != DiffLineType.DELETION }.map { it.text })
        // Myers finds the shortest script for this classic example: 5 edits.
        assertEquals(5, ops.count { it.type != DiffLineType.CONTEXT })
    }

    @Test fun newAndDeletedFiles() {
        val read = mapOf("s1" to "one\ntwo\n".toByteArray(), "s2" to "gone\n".toByteArray())
        val files = TurnDiff.compute(
            before = mapOf("old.txt" to "s2", "same.txt" to "s0"),
            after = mapOf("new.txt" to "s1", "same.txt" to "s0"),
            read = { read[it] },
            decision = FileDecision.PENDING,
        )
        assertEquals(listOf("new.txt", "old.txt"), files.map { it.path })
        val added = files[0]
        assertEquals(FileChangeKind.ADDED, added.kind)
        assertEquals(2, added.additions)
        assertNull(added.beforeSha)
        val deleted = files[1]
        assertEquals(FileChangeKind.DELETED, deleted.kind)
        assertEquals(1, deleted.deletions)
        assertTrue(files.all { it.decision == FileDecision.PENDING })
    }

    @Test fun binaryFilesAreFlagged() {
        val files = TurnDiff.compute(mapOf("a.png" to "x"), mapOf("a.png" to "y"),
            { if (it == "x") byteArrayOf(1, 0, 2) else byteArrayOf(3, 0, 4) }, FileDecision.KEPT)
        assertTrue(files.single().binary)
        assertEquals(0, files.single().additions)
    }

    @Test fun crlfAndTrailingNewlineDoNotCount() {
        assertEquals(listOf("a", "b"), TurnDiff.lines("a\r\nb\r\n".toByteArray()))
    }

    @Test fun hugeRewriteFallsBackToReplaceWhole() {
        val before = (1..3_000).map { "a$it" }
        val after = (1..3_000).map { "b$it" }
        assertEquals(3_000 to 3_000, TurnDiff.counts(before, after))
    }

    @Test fun jsonRoundTrip() {
        val changes = TurnChanges("c1", "c2", AgyMode.REVIEW, listOf(
            TurnFileChange("src/a.kt", FileChangeKind.MODIFIED, 3, 1, "s1", "s2", decision = FileDecision.PENDING),
            TurnFileChange("b.txt", FileChangeKind.ADDED, 1, 0, null, "s3", decision = FileDecision.REVERTED),
        ))
        assertEquals(changes, TurnChanges.fromJson(JSONObject(changes.toJson().toString())))
    }

    @Test fun decisionsOnlyMoveFromAllowedStates() {
        val changes = TurnChanges("c1", "c2", AgyMode.REVIEW, listOf(
            TurnFileChange("a", FileChangeKind.MODIFIED, 1, 1, "s1", "s2", decision = FileDecision.PENDING),
            TurnFileChange("b", FileChangeKind.MODIFIED, 1, 1, "s1", "s2", decision = FileDecision.REVERTED),
        ))
        val kept = changes.withDecision(null, FileDecision.KEPT, setOf(FileDecision.PENDING))
        assertEquals(listOf(FileDecision.KEPT, FileDecision.REVERTED), kept.files.map { it.decision })
        assertFalse(kept.pending)
    }

    @Test fun watchdogWatchesCommandsOnly() {
        assertTrue(ReviewWatchdog.mayNeedConsent("Bash"))
        assertTrue(ReviewWatchdog.mayNeedConsent("Browser subagent"))
        assertFalse(ReviewWatchdog.mayNeedConsent("Write"))
        assertFalse(ReviewWatchdog.mayNeedConsent("Read"))
    }

    /** Per-file undo against real checkpoints: Annuler restores, Rétablir re-applies, deleted files come back. */
    @Test fun perFileUndoAndRedo() {
        val workspace = tmp.newFolder("ws")
        val store = CheckpointStore(tmp.newFolder("cp"))
        File(workspace, "keep.txt").writeText("same\n")
        File(workspace, "edit.txt").writeText("v1\n")
        File(workspace, "gone.txt").writeText("bye\n")
        val before = store.snapshot(workspace, "before")
        // The agent's turn.
        File(workspace, "edit.txt").writeText("v2\nmore\n")
        File(workspace, "gone.txt").delete()
        File(workspace, "src").mkdirs()
        File(workspace, "src/new.kt").writeText("fun x() = 1\n")
        val after = store.snapshot(workspace, "after")
        val files = TurnDiff.compute(before.files.mapValues { it.value.sha }, after.files.mapValues { it.value.sha }, store::read, FileDecision.PENDING)
        assertEquals(listOf("edit.txt", "gone.txt", "src/new.kt"), files.map { it.path })
        val edit = files[0]
        assertEquals(2 to 1, edit.additions to edit.deletions)

        // Annuler on one file only.
        assertEquals(edit.afterSha, store.currentSha(workspace, "edit.txt"))
        assertTrue(store.writeFile(workspace, "edit.txt", edit.beforeSha))
        assertEquals("v1\n", File(workspace, "edit.txt").readText())
        assertTrue(File(workspace, "src/new.kt").isFile)
        // Rétablir (undo of the undo).
        assertTrue(store.writeFile(workspace, "edit.txt", edit.afterSha))
        assertEquals("v2\nmore\n", File(workspace, "edit.txt").readText())

        // Tout annuler: every file back, the added one removed, the deleted one restored.
        files.forEach { assertTrue(store.writeFile(workspace, it.path, it.beforeSha)) }
        assertEquals("v1\n", File(workspace, "edit.txt").readText())
        assertEquals("bye\n", File(workspace, "gone.txt").readText())
        assertFalse(File(workspace, "src/new.kt").exists())
        assertEquals("same\n", File(workspace, "keep.txt").readText())
    }
}
