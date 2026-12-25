package com.jarves.mh.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** N-B1 / N-M6 / minor 4: a restore never deletes what the snapshot failed to store. */
class CheckpointSafetyTest {
    @get:Rule val tmp = TemporaryFolder()

    private var t = 1_000_000L
    private val clock = { t += 10_000; t }

    private fun store(failing: Set<String> = emptySet(), maxStoreBytes: Long = Long.MAX_VALUE, minKeep: Int = 8, maxFileBytes: Long = 8L * 1024 * 1024) =
        CheckpointStore(
            tmp.newFolder(),
            clock = clock,
            maxStoreBytes = maxStoreBytes,
            minKeep = minKeep,
            maxFileBytes = maxFileBytes,
            copyBody = { source, target ->
                if (source.name in failing) throw java.io.IOException("injected failure")
                source.copyTo(target, overwrite = true)
            },
        )

    @Test fun fileThatFailsToStoreIsMarkedAndNeverDeletedByRestore() {
        val ws = tmp.newFolder("ws")
        File(ws, "keep.txt").writeText("precious, written by a dev server")
        File(ws, "a.txt").writeText("a")
        val cp = store(failing = setOf("keep.txt"))
        val before = cp.snapshot(ws, "Before turn")
        assertFalse(before.complete)
        assertTrue("keep.txt" in before.skipped)
        assertFalse("keep.txt" in before.files)

        File(ws, "new.txt").writeText("created by the turn")
        File(ws, "a.txt").writeText("a2")
        val result = cp.restore(before.id, ws)

        assertTrue(File(ws, "keep.txt").isFile)
        assertEquals("precious, written by a dev server", File(ws, "keep.txt").readText())
        assertEquals(listOf("keep.txt"), result.keptSkipped)
        assertFalse(File(ws, "new.txt").exists())
        assertEquals("a", File(ws, "a.txt").readText())
        // The diff does not list the skipped file as "added since" either.
        assertFalse("keep.txt" in cp.diff(before.id, ws))
    }

    @Test fun undoOfRestoreKeepsSkippedFileToo() {
        val ws = tmp.newFolder("ws")
        File(ws, "a.txt").writeText("a")
        val cp = store(failing = setOf("keep.txt"))
        val first = cp.snapshot(ws, "Before turn")
        File(ws, "keep.txt").writeText("appeared later, cannot be stored")
        // keep.txt is new since "first" but no copy of it could be stored: restore keeps it, so no
        // file is ever deleted without a stored body the undo could bring back.
        val r = cp.restore(first.id, ws)
        assertTrue(File(ws, "keep.txt").exists())
        assertEquals(listOf("keep.txt"), r.keptSkipped)

        File(ws, "keep.txt").writeText("again")
        val before = cp.snapshot(ws, "Before turn 2")
        File(ws, "b.txt").writeText("b")
        cp.restore(before.id, ws)
        val beforeRestore = cp.list().last { it.label == "Before restore" }
        assertTrue("keep.txt" in beforeRestore.skipped)
        cp.restore(beforeRestore.id, ws)
        assertEquals("again", File(ws, "keep.txt").readText())
        assertEquals("b", File(ws, "b.txt").readText())
    }

    @Test fun oversizedFileIsSkippedNotDeleted() {
        val ws = tmp.newFolder("ws")
        File(ws, "big.bin").writeBytes(ByteArray(2048))
        val cp = store(maxFileBytes = 1024)
        val before = cp.snapshot(ws, "Before turn")
        assertTrue("big.bin" in before.skipped)
        File(ws, "big.bin").writeBytes(ByteArray(10)) // shrinks under the cap during the turn
        cp.restore(before.id, ws)
        assertTrue(File(ws, "big.bin").exists())
    }

    @Test fun restoreRemovesEmptyFoldersCreatedByTheTurnOnly() {
        val ws = tmp.newFolder("ws")
        File(ws, "keepme").mkdirs()
        File(ws, "src").mkdirs(); File(ws, "src/a.kt").writeText("a")
        val cp = store()
        val before = cp.snapshot(ws, "Before turn")
        File(ws, "src/feature/deep").mkdirs()
        File(ws, "src/feature/deep/new.kt").writeText("x")
        File(ws, "empty-new").mkdirs()
        cp.restore(before.id, ws)
        assertFalse(File(ws, "src/feature").exists())
        assertFalse(File(ws, "empty-new").exists())
        assertTrue(File(ws, "keepme").isDirectory)
        assertTrue(File(ws, "src/a.kt").isFile)
    }

    @Test(expected = CheckpointStore.CheckpointExpiredException::class)
    fun restoringAPrunedCheckpointSaysExpired() {
        val ws = tmp.newFolder("ws")
        store().restore("0000000000001-abcd", ws)
    }

    @Test fun sizeBudgetPrunesOldestButKeepsNewest() {
        val ws = tmp.newFolder("ws")
        val cp = store(maxStoreBytes = 3_000, minKeep = 2)
        val ids = (1..6).map { i ->
            File(ws, "f.txt").writeText("x".repeat(1_000) + i)
            cp.snapshot(ws, "turn $i").id
        }
        val left = cp.list().map { it.id }
        assertTrue(left.size >= 2)
        assertTrue(left.size < 6)
        assertEquals(ids.takeLast(left.size), left)
        assertFalse(cp.exists(ids.first()))
        assertTrue(cp.exists(ids.last()))
    }

    @Test fun legacyManifestWithoutSkippedOrDirsStillRestores() {
        val ws = tmp.newFolder("ws")
        val root = tmp.newFolder("legacy")
        val cp = CheckpointStore(root, clock = clock)
        File(ws, "a.txt").writeText("a")
        val first = cp.snapshot(ws, "x")
        // Rewrite the manifest the 0.3.0-rc1 way (no "skipped", no "dirs").
        val manifest = File(root, "manifests/${first.id}.json")
        val json = org.json.JSONObject(manifest.readText())
        json.remove("skipped"); json.remove("dirs")
        manifest.writeText(json.toString())
        val legacy = cp.get(first.id)!!
        assertTrue(legacy.complete)
        assertEquals(null, legacy.dirs)
        File(ws, "a.txt").writeText("changed")
        cp.restore(first.id, ws)
        assertEquals("a", File(ws, "a.txt").readText())
    }

    /**
     * CRITIC_F5 M2 (AUDIT A P0 #2): the "Before restore" snapshot skips a file over 8 MB, so a restore that wrote over it
     * could not be undone. A 9 MB file is left as it is now and listed as kept; « Annuler la restauration » then finds every
     * byte where it was. Red on 3bc1252e: the restore wrote the 5 MB version over the 9 MB one.
     */
    @Test fun restoreNeverOverwritesAFileTheSafetyCopyCannotHold() {
        val ws = tmp.newFolder("ws9")
        val small = ByteArray(5 * 1024 * 1024) { (it % 251).toByte() }
        val big = ByteArray(9 * 1024 * 1024) { (it % 241).toByte() }
        File(ws, "scene.blend").writeBytes(small)
        File(ws, "notes.txt").writeText("v1")
        val cp = store()
        val before = cp.snapshot(ws, "Before turn")
        assertTrue("scene.blend" in before.files)

        File(ws, "scene.blend").writeBytes(big)
        File(ws, "notes.txt").writeText("v2")
        val result = cp.restore(before.id, ws)

        assertTrue(File(ws, "scene.blend").readBytes().contentEquals(big))
        assertTrue("scene.blend" in result.keptSkipped)
        assertFalse("scene.blend" in result.written)
        assertEquals("v1", File(ws, "notes.txt").readText())

        // « Annuler la restauration »: back to what was there just before, the 9 MB file included.
        cp.restore(result.safetyId!!, ws)
        assertTrue(File(ws, "scene.blend").readBytes().contentEquals(big))
        assertEquals("v2", File(ws, "notes.txt").readText())
    }
}
